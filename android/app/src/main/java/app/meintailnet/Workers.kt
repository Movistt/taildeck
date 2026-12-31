package app.meintailnet

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.Duration
import kotlinx.coroutines.delay

/** Wartet nach dem Umschalten, bis Tailscale so weit ist, und führt die Widgets nach. */
class SettleWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val target = inputData.getBoolean("on", false)
        for (i in 0 until 25) {
            app.vpn.value = Vpn.read(app)
            if (app.vpn.value.on == target) break
            delay(800)
        }
        app.pending.value = null
        app.updateWidgets()
        if (app.vpn.value.on) {
            // Gleich nach dem Verbinden ist der Weg zu den Diensten noch nicht offen.
            delay(5_000)
            app.checkServices()
        }
        return Result.success()
    }

    companion object {
        fun start(ctx: Context, on: Boolean) {
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "settle", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SettleWorker>().setInputData(workDataOf("on" to on))
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build(),
            )
        }
    }
}

/** Alle 15 Minuten: Geräte laden, überwachte Geräte und Schlüsselablauf prüfen. */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val app = applicationContext.app

    override suspend fun doWork(): Result {
        if (!app.repo.hasToken.value) return Result.success()
        app.vpn.value = Vpn.read(app)
        checkExpiry()
        checkUpdate()
        checkNas()
        try {
            var devices = app.repo.refreshDevices()
            checkSignOut(devices)
            checkNew(devices)
            val suspects = offlineWatched(devices) - app.store.offlineNotified
            if (suspects.isNotEmpty()) {
                // Kurze Unterbrüche, z. B. ein Neustart, nicht melden.
                delay(60_000)
                devices = app.repo.refreshDevices()
            }
            checkOffline(devices)
        } catch (e: ApiException) {
            if (e.code == 401 && app.store.expiryNotified > -1) {
                app.store.expiryNotified = -1
                notify(app, "key", 1, "Zugangsschlüssel abgelaufen", "Erstelle einen neuen und füge ihn in den Einstellungen ein.")
            }
        } catch (e: java.io.IOException) {
            // Kein Netz: beim nächsten Durchlauf erneut.
        }
        app.checkServices()
        app.updateWidgets()
        return Result.success()
    }

    private fun offlineWatched(devices: List<Device>) =
        devices.filter { it.key in app.store.watched && !it.isOnline() }.map { it.key }.toSet()

    private fun checkOffline(devices: List<Device>) {
        val offline = offlineWatched(devices)
        val before = app.store.offlineNotified
        val nm = app.getSystemService(NotificationManager::class.java)
        for (d in devices) {
            val id = d.key.hashCode()
            if (d.key in offline && d.key !in before) {
                notify(app, "offline", id, "${d.shortName} ist offline", "Letzter Kontakt ${agoLabel(d.lastSeen)}")
            } else if (d.key in before && d.key !in offline) {
                nm.cancel("offline", id)
            }
        }
        app.store.offlineNotified = offline
    }

    private fun checkSignOut(devices: List<Device>) {
        val told = app.store.signOutTold
        val now = signOutStages(devices)
        for (d in devices) {
            val stage = now[d.key] ?: continue
            if (stage >= (told[d.key] ?: Int.MAX_VALUE)) continue
            val label = signOutLabel(d) ?: continue
            notify(app, "device", d.key.hashCode(), "${d.shortName}: $label", if (daysUntil(d.signOut!!) < 0) "Melde es in der Tailscale-App neu an." else "Tippe auf das Gerät und schalte «Immer angemeldet lassen» ein, oder melde es neu an.")
        }
        if (now != told) app.store.signOutTold = now
    }

    /** Neue Geräte und Personen. Beim ersten Mal wird nur gemerkt, wer schon da ist. */
    private suspend fun checkNew(devices: List<Device>) {
        val users = try { app.repo.refreshUsers() } catch (_: ApiException) { emptyList() }
        val known = app.store.known
        // Ohne Rechte für Personen bleibt deren Liste leer. Kommen sie später dazu, sind sie nicht neu.
        val knowsUsers = known?.any { it.startsWith("u:") } == true
        if (known != null && app.store.newWarn) {
            devices.filter { "d:${it.key}" !in known }.forEach {
                notify(app, "device", it.key.hashCode(), "Neues Gerät: ${it.shortName}", if (it.authorized) "Gehört zu ${it.user.ifEmpty { "unbekannt" }}." else "Es wartet auf deine Freigabe.")
            }
            if (knowsUsers) users.filter { "u:${it.id}" !in known }.forEach {
                notify(app, "device", it.id.hashCode(), "Neue Person: ${it.displayName.ifEmpty { it.loginName }}", if (it.status == "needs-approval") "Sie wartet auf deine Freigabe." else "Sie ist jetzt in deinem Netzwerk.")
            }
        }
        val all = known.orEmpty() + devices.map { "d:${it.key}" } + users.map { "u:${it.id}" }
        if (all != known) app.store.known = all
    }

    /** Kurze Spitzen bei CPU und RAM zählen nicht, darum wird bei hoher Last eine Minute lang nachgemessen. */
    private suspend fun checkNas() {
        var s = app.nas.poll() ?: return
        val limit = app.store.nasLimit
        repeat(3) {
            if (s.cpu < limit && s.ram < limit) return@repeat
            delay(20_000)
            s = app.nas.poll() ?: return
        }
        warnNas(app, s)
    }

    private suspend fun checkUpdate() {
        app.updater.check(everyHours = 24)
        val u = app.updater.available.value ?: return
        if (app.store.updateNotified == u.version) return
        app.store.updateNotified = u.version
        notify(app, "update", 1, "TailDeck ${u.version} ist da", "Öffne die App, um das Update zu installieren.")
    }

    private fun checkExpiry() {
        val left = daysLeft(app.store.tokenExpires) ?: return
        val stage = when { left < 1 -> 1; left < 7 -> 7; else -> return }
        if (stage >= app.store.expiryNotified) return
        app.store.expiryNotified = stage
        val text = if (left < 1) "in weniger als einem Tag" else if (left == 1L) "in 1 Tag" else "in $left Tagen"
        notify(app, "key", 1, "Zugangsschlüssel läuft ab", "Er läuft $text ab. Erstelle rechtzeitig einen neuen.")
    }

    companion object {
        fun schedule(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "sync", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(Duration.ofMinutes(15))
                    .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build(),
            )
        }

        fun cancel(ctx: Context) { WorkManager.getInstance(ctx).cancelUniqueWork("sync") }
    }
}

/** Meldet neue Probleme des NAS. */
fun warnNas(app: App, s: NasStatus, live: Boolean = false) {
    val texts = app.nas.newProblems(s, live)
    // Eigene Nummer, damit eine spätere Meldung die über eine kranke Platte nicht ersetzt.
    if (texts.isNotEmpty()) notify(app, "nas", texts.hashCode(), app.nas.state.value.name, texts.joinToString("\n"))
}

private fun notify(ctx: Context, channel: String, id: Int, title: String, text: String) {
    if (Build.VERSION.SDK_INT >= 33 &&
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return
    val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    ctx.getSystemService(NotificationManager::class.java).notify(
        channel, id,
        Notification.Builder(ctx, channel).setSmallIcon(R.drawable.ic_power)
            .setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build(),
    )
}
