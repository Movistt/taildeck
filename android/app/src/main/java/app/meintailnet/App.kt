package app.meintailnet

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.glance.appwidget.updateAll
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var store: Store
    lateinit var repo: Repo
    lateinit var updater: Updater
    lateinit var nas: NasMonitor
    lateinit var services: ServiceWatch
    lateinit var home: MutableStateFlow<String?>

    /** Wann die entsperrte App zuletzt verlassen wurde. null = seit dem Start nie entsperrt. */
    var leftAt: Long? = null

    val vpn = MutableStateFlow(VpnState())

    /** Gewünschter Zustand, solange Tailscale noch umschaltet. */
    val pending = MutableStateFlow<Boolean?>(null)

    lateinit var night: MutableStateFlow<Int>
    lateinit var widgets: MutableStateFlow<Map<Int, WidgetConfig>>

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        repo = Repo(store)
        updater = Updater(this)
        nas = NasMonitor(this, store)
        services = ServiceWatch(this)
        home = MutableStateFlow(store.home)
        night = MutableStateFlow(store.night)
        widgets = MutableStateFlow(store.widgets)
        NightMode.apply(this, store.night)
        vpn.value = Vpn.read(this)
        getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel("offline", "Gerät offline", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel("update", "Updates", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel("nas", "NAS", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel("device", "Geräte und Personen", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel("away", "Unterwegs", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel("live", "Läuft im Hintergrund", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
                NotificationChannel("key", "Zugangsschlüssel", NotificationManager.IMPORTANCE_DEFAULT),
            )
        )
        scope.launch {
            Vpn.changes(this@App).distinctUntilChanged().collect {
                vpn.value = it
                if (pending.value == it.on) pending.value = null
                updateWidgets()
            }
        }
        if (repo.hasToken.value) SyncWorker.schedule(this)
    }

    fun setVpn(from: Context, on: Boolean): Boolean {
        if (!Vpn.set(from, on)) return false
        pending.value = on
        SettleWorker.start(this, on)
        scope.launch { updateWidgets() }
        return true
    }

    fun setNight(mode: Int) {
        store.night = mode
        night.value = mode
        NightMode.apply(this, mode)
        scope.launch { updateWidgets() }
    }

    fun setWidget(id: Int, config: WidgetConfig) = saveWidgets(store.widgets + (id to config))

    fun removeWidgets(ids: Set<Int>) = saveWidgets(store.widgets - ids)

    private fun saveWidgets(all: Map<Int, WidgetConfig>) {
        store.widgets = all
        widgets.value = all
        scope.launch {
            withContext(Dispatchers.IO) { WidgetImages.prune(this@App, all.values.mapNotNull { it.image }.toSet()) }
            updateWidgets()
        }
    }

    fun setHome(name: String?) {
        store.home = name
        home.value = name
        LiveService.sync(this)
    }

    fun logout() {
        nas.forget()
        repo.logout()
        services.clear()
        home.value = null
        widgets.value = store.widgets
        WidgetImages.prune(this, emptySet(), 0)
        scope.launch { updateWidgets() }
    }

    /** Prüft die Dienste, sofern ein Widget sie zeigt. */
    suspend fun checkServices() {
        if (AppWidgetManager.getInstance(this).getAppWidgetIds(ComponentName(this, ServicesWidgetReceiver::class.java)).isEmpty()) return
        services.check(repo.links.value.values.flatten(), Vpn.read(this).on)
        ServicesWidget().updateAll(this)
    }

    suspend fun updateWidgets() {
        ToggleWidget().updateAll(this)
        DevicesWidget().updateAll(this)
        DeviceWidget().updateAll(this)
        NasWidget().updateAll(this)
        ServicesWidget().updateAll(this)
        LiveService.sync(this)
    }
}

val Context.app get() = applicationContext as App

/** Startpunkt für das Ein/Aus-Widget. */
class ToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = if (intent.hasExtra("on")) intent.getBooleanExtra("on", true) else !(app.pending.value ?: Vpn.read(this).on)
        if (!app.setVpn(this, target)) {
            Toast.makeText(this, "Die Tailscale-App ist nicht installiert", Toast.LENGTH_LONG).show()
        }
        finish()
    }
}

class Repo(private val store: Store) {
    val hasToken = MutableStateFlow(store.token != null)
    val devices = MutableStateFlow(store.devices)
    val users = MutableStateFlow(store.users)
    val invites = MutableStateFlow<List<Invite>>(emptyList())
    val links = MutableStateFlow(store.links)
    val watched = MutableStateFlow(store.watched)
    val expires = MutableStateFlow(store.tokenExpires)
    val lastSync = MutableStateFlow(store.lastSync)

    fun api(): Api = Api(store.token ?: throw ApiException(401, "Kein Zugangsschlüssel hinterlegt"))

    /** Prüft den Schlüssel zuerst und speichert ihn erst danach. */
    suspend fun login(token: String) {
        val api = Api(token)
        val list = api.devices()
        val exp = keyIdOf(token)?.let { id -> runCatching { parseTime(api.key(id).expires) }.getOrNull() }
        store.token = token
        store.tokenExpires = exp?.toEpochMilli() ?: 0
        store.expiryNotified = Int.MAX_VALUE
        expires.value = store.tokenExpires
        saveDevices(list)
        hasToken.value = true
    }

    fun logout() {
        store.clear()
        hasToken.value = false
        devices.value = emptyList(); users.value = emptyList(); invites.value = emptyList()
        links.value = emptyMap(); watched.value = emptySet()
        expires.value = 0; lastSync.value = 0
    }

    suspend fun refreshDevices(): List<Device> = api().devices().also(::saveDevices)

    suspend fun refreshUsers(): List<User> = api().users().also { store.users = it; users.value = it }

    suspend fun refreshAll() = coroutineScope {
        val api = api()
        val d = async { api.devices() }
        val u = async { api.users() }
        val i = async { api.invites() }
        saveDevices(d.await())
        users.value = u.await().also { store.users = it }
        invites.value = i.await()
    }

    private fun saveDevices(list: List<Device>) {
        store.devices = list
        devices.value = list
        store.lastSync = System.currentTimeMillis()
        lastSync.value = store.lastSync
    }

    fun setLinks(device: String, list: List<Link>) {
        store.links = if (list.isEmpty()) store.links - device else store.links + (device to list)
        links.value = store.links
    }

    fun setWatched(device: String, on: Boolean) {
        store.watched = if (on) store.watched + device else store.watched - device
        store.offlineNotified = store.offlineNotified - device
        watched.value = store.watched
    }
}

fun daysLeft(expires: Long, now: Instant = Instant.now()): Long? =
    if (expires == 0L) null else Duration.between(now, Instant.ofEpochMilli(expires)).toDays()
