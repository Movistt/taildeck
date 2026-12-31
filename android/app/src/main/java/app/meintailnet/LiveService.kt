package app.meintailnet

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Hält das NAS-Widget live und schaltet Tailscale unterwegs ein, siehe [watchHome]. Android lässt im Hintergrund sonst nur etwa alle 15 Minuten etwas laufen,
 * ein solcher Dienst braucht dafür eine dauernde Benachrichtigung. Bei ausgeschaltetem Bildschirm ruht er.
 */
class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val screen = MutableStateFlow(true)
    private var shown = ""
    private var servicesAt = 0L
    private val onScreen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { screen.value = intent.action == Intent.ACTION_SCREEN_ON }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        running = true
        registerReceiver(onScreen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        screen.value = getSystemService(PowerManager::class.java).isInteractive
        try {
            ServiceCompat.startForeground(this, ID, notification(), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        } catch (_: IllegalStateException) {
            // Nach einem Neustart durch das System nicht immer erlaubt. Beim nächsten Öffnen der App läuft er wieder.
            return stopSelf()
        }
        scope.launch { app.home.collectLatest { if (it != null) watchHome(app, it, scope) } }
        scope.launch {
            while (true) {
                screen.first { it }
                if (!wanted(this@LiveService)) break
                if (live(this@LiveService)) tick() else show()
                services()
                delay(EVERY_MS)
            }
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        running = false
        scope.cancel()
        unregisterReceiver(onScreen)
        super.onDestroy()
    }

    private suspend fun tick() {
        try {
            // Bei offenem NAS-Bereich misst schon die App.
            val last = app.nas.state.value.history.lastOrNull()?.time ?: 0
            if (System.currentTimeMillis() - last >= EVERY_MS - 1_000) app.nas.poll()
            app.nas.state.value.status?.takeIf { System.currentTimeMillis() - it.time < 2 * EVERY_MS }?.let { warnNas(app, it, live = true) }
            show()
            // Hängt das Zeichnen einmal, geht es mit der nächsten Messung weiter.
            withTimeoutOrNull(EVERY_MS) { NasWidget().updateAll(this@LiveService) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Ein einzelner Fehler soll den Dienst nicht beenden.
        }
    }

    /** Das Dienste-Widget fährt mit, einmal pro Minute genügt. */
    private suspend fun services() {
        val now = SystemClock.elapsedRealtime()
        if (now < servicesAt) return
        servicesAt = now + 60_000
        try {
            withTimeoutOrNull(20_000) { app.checkServices() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Ein einzelner Fehler soll den Dienst nicht beenden.
        }
    }

    private fun show() = notification().let { n ->
        val text = "${n.extras.getCharSequence(Notification.EXTRA_TITLE)}${n.extras.getCharSequence(Notification.EXTRA_TEXT)}"
        if (text != shown) { shown = text; getSystemService(NotificationManager::class.java).notify(ID, n) }
    }

    private fun notification(): Notification {
        if (!live(this)) return Notification.Builder(this, "live").setSmallIcon(R.drawable.ic_power)
            .setContentTitle("TailDeck").setContentText("Schaltet Tailscale ein, sobald du dein WLAN zuhause verlässt")
            .setContentIntent(PendingIntent.getActivity(this, 4, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).build()
        val n = app.nas.state.value
        val s = n.status
        val text = n.power ?: n.error ?: if (s == null) "Verbinde mit dem NAS…" else listOfNotNull(
            "CPU ${s.cpu}%", "RAM ${s.ram}%", s.degrees?.let { "$it °C" },
        ).joinToString("   ")
        return Notification.Builder(this, "live").setSmallIcon(R.drawable.ic_server)
            .setContentTitle(n.name.ifEmpty { "NAS" }).setContentText(text)
            .setContentIntent(PendingIntent.getActivity(this, 2, MainActivity.showNas(this), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).build()
    }

    companion object {
        const val EVERY_MS = 5_000L
        private const val ID = 7

        @Volatile
        var running = false
            private set

        fun wanted(ctx: Context) = ctx.app.home.value != null || live(ctx)

        private fun live(ctx: Context): Boolean {
            val s = ctx.app.nas.state.value
            return s.login && s.live && !s.blocked &&
                AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, NasWidgetReceiver::class.java)).isNotEmpty()
        }

        /** Startet den Dienst bei Bedarf. Beenden tut er sich selbst. */
        fun sync(ctx: Context) {
            if (running || !wanted(ctx)) return
            try {
                ctx.startForegroundService(Intent(ctx, LiveService::class.java))
            } catch (_: IllegalStateException) {
                // Aus dem Hintergrund nicht erlaubt, dann beim nächsten Öffnen der App.
            }
        }
    }
}

/** Nach einem Neustart des Handys oder einem Update der App geht es ohne Öffnen weiter. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = LiveService.sync(context)
}
