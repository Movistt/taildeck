package app.meintailnet

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.SystemClock
import android.os.Bundle
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.net.toUri
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity(), Actions {
    private val snackbar = SnackbarHostState()
    private val busy = mutableStateOf(false)
    private val error = mutableStateOf<String?>(null)
    private val newInvite = mutableStateOf<Invite?>(null)
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) say("Ohne Erlaubnis kann die App keine Meldungen zeigen")
    }

    private val updateNote = mutableStateOf<String?>(null)

    /** Vom Gerät-Widget gewünschtes Gerät. */
    private val show = mutableStateOf<String?>(null)
    private val lock by lazy { mutableStateOf(app.store.lock) }
    private val locked = mutableStateOf(false)
    private val newWarn by lazy { mutableStateOf(app.store.newWarn) }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show.value = intent.getStringExtra(EXTRA_DEVICE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hidePreview()
        if (savedInstanceState == null) show.value = intent.getStringExtra(EXTRA_DEVICE)
        setContent {
            val vpn by app.vpn.collectAsState()
            val pending by app.pending.collectAsState()
            val ready by app.repo.hasToken.collectAsState()
            val devices by app.repo.devices.collectAsState()
            val users by app.repo.users.collectAsState()
            val invites by app.repo.invites.collectAsState()
            val links by app.repo.links.collectAsState()
            val watched by app.repo.watched.collectAsState()
            val expires by app.repo.expires.collectAsState()
            val sync by app.repo.lastSync.collectAsState()
            val night by app.night.collectAsState()
            val update by app.updater.available.collectAsState()
            val nas by app.nas.state.collectAsState()
            val up by app.services.up.collectAsState()
            val icons by app.services.icons.collectAsState()
            val home by app.home.collectAsState()
            val progress by app.updater.progress.collectAsState()
            AppTheme {
                if (locked.value) LockScreen(::unlock) else AppScreen(
                    UiState(
                        ready, vpn, pending, sortDevices(devices), users, invites, links, watched, expires, sync,
                        app.store.lastExitNode, busy.value, error.value, newInvite.value, night, update, progress,
                        BuildConfig.VERSION_NAME, updateNote.value, nas, newWarn.value, up, icons, home, lock.value,
                    ),
                    this, snackbar, show = show.value, onShown = { show.value = null },
                )
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    app.vpn.value = Vpn.read(this@MainActivity)
                    if (app.repo.hasToken.value) load(quiet = true)
                    LiveService.sync(this@MainActivity)
                    app.updater.check()
                    delay(30_000)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Kurz weg, zum Beispiel im Browser oder beim Drehen, sperrt nicht.
        val left = app.leftAt
        // Ohne Bildschirmsperre gibt es nichts zu prüfen, sonst käme niemand mehr hinein.
        val secure = getSystemService(KeyguardManager::class.java).isDeviceSecure
        if (locked.value && !secure) unlocked()
        if (app.store.lock && secure && (left == null || SystemClock.elapsedRealtime() - left > 60_000)) {
            locked.value = true
            unlock()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!locked.value) app.leftAt = SystemClock.elapsedRealtime()
    }

    private fun unlock() = confirm("TailDeck entsperren", ::unlocked)

    private fun unlocked() {
        locked.value = false
        app.leftAt = SystemClock.elapsedRealtime()
    }

    override fun lock(on: Boolean) = confirm(if (on) "App-Sperre einschalten" else "App-Sperre ausschalten") {
        app.store.lock = on
        lock.value = on
        app.leftAt = SystemClock.elapsedRealtime()
        hidePreview()
    }

    /** Gesperrt soll auch die Übersicht der letzten Apps nichts zeigen. */
    private fun hidePreview() {
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!app.store.lock)
    }

    override suspend fun pollServices() {
        val w = app.services
        val before = w.up.value to w.icons.value.keys
        w.check(app.repo.links.value.values.flatten(), Vpn.read(this).on)
        if (before != w.up.value to w.icons.value.keys) ServicesWidget().updateAll(this)
    }

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) autoVpn(true) else noLocation() }
    private val askBackground = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) autoVpn(true) else noLocation() }
    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun noLocation() = say("Ohne die Standort-Berechtigung «Immer zulassen» erkennt TailDeck dein WLAN nicht")

    override fun autoVpn(on: Boolean) {
        if (!on) return app.setHome(null)
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) return askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        if (!granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) return askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        lifecycleScope.launch {
            val name = currentWifi(this@MainActivity) ?: return@launch say("Verbinde dich mit deinem WLAN zuhause, schalte den Standort ein und versuche es nochmals")
            app.setHome(name)
            allowNotifications()
            say("Zuhause ist «$name»")
        }
    }

    companion object {
        fun showNas(ctx: Context): Intent = Intent(ctx, MainActivity::class.java).putExtra(EXTRA_DEVICE, SHOW_NAS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private fun say(text: String) { lifecycleScope.launch { snackbar.showSnackbar(text) } }

    private suspend fun load(quiet: Boolean) {
        if (!quiet) busy.value = true
        try {
            app.repo.refreshAll()
            error.value = null
            app.updateWidgets()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error.value = errorText(e)
        } finally {
            if (!quiet) busy.value = false
        }
    }

    /** Führt eine Änderung aus, lädt neu und meldet das Ergebnis. */
    private fun change(done: String?, block: suspend Repo.() -> Unit) {
        lifecycleScope.launch {
            busy.value = true
            try {
                app.repo.block()
                load(quiet = true)
                done?.let(::say)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(errorText(e))
            } finally {
                busy.value = false
            }
        }
    }

    /** Fingerabdruck, Gesicht oder PIN vor heiklen Aktionen. */
    private fun confirm(title: String, block: () -> Unit) {
        BiometricPrompt.Builder(this).setTitle(title).setSubtitle("TailDeck")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
            .build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = block()
                override fun onAuthenticationError(code: Int, text: CharSequence) {
                    if (locked.value) return
                    when (code) {
                        BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_CANCELED -> {}
                        BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL -> say("Richte zuerst eine Bildschirmsperre ein")
                        else -> say(text.toString())
                    }
                }
            })
    }

    override fun toggle(on: Boolean) {
        if (!app.setVpn(this, on)) open("market://details?id=${Vpn.PKG}")
    }

    override fun refresh() { lifecycleScope.launch { load(quiet = false) } }

    override fun login(token: String) = change(null) {
        login(token)
        SyncWorker.schedule(this@MainActivity)
    }

    override fun logout() = confirm("Schlüssel entfernen") {
        SyncWorker.cancel(this)
        app.logout()
        error.value = null
    }

    override fun copy(label: String, text: String) = copyText(this, label, text)

    override fun share(text: String) = startActivity(
        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
    )

    override fun open(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
            .onFailure { say("Keine App kann diese Adresse öffnen") }
    }

    override fun setLinks(device: Device, links: List<Link>) {
        app.repo.setLinks(device.key, links)
        lifecycleScope.launch { app.updateWidgets() }
    }

    override fun watch(device: Device, on: Boolean) {
        app.repo.setWatched(device.key, on)
        if (on) allowNotifications()
    }

    override fun update(update: Update) {
        lifecycleScope.launch {
            try {
                app.updater.install(update)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "Das Update konnte nicht geladen werden")
            }
        }
    }

    override suspend fun pollNas() { if (app.nas.poll() != null) NasWidget().updateAll(this) }

    override fun connectNas(device: Device, port: Int, user: String, password: String, otp: String) {
        lifecycleScope.launch {
            if (app.nas.connect(device, port, user, password, otp)) {
                app.updateWidgets()
                if (app.store.nasWarn) allowNotifications()
            }
        }
    }

    override fun container(name: String, what: ContainerCommand) {
        lifecycleScope.launch {
            val done = when (what) { ContainerCommand.START -> "gestartet"; ContainerCommand.STOP -> "gestoppt"; ContainerCommand.RESTART -> "neu gestartet" }
            say(app.nas.container(name, what) ?: "$name $done")
        }
    }

    override fun powerNas(restart: Boolean) = confirm(if (restart) "NAS neu starten" else "NAS herunterfahren") {
        lifecycleScope.launch { app.nas.power(restart)?.let(::say) }
    }

    override fun warnNew(on: Boolean) {
        app.store.newWarn = on
        newWarn.value = on
        if (on) allowNotifications()
    }

    override fun keepSignedIn(device: Device, on: Boolean) = confirm("${device.shortName}: Anmeldung ändern") {
        change(if (on) "${device.shortName} bleibt angemeldet" else "Der Ablauf ist eingeschaltet") { api().setExpiryDisabled(device.key, on) }
    }

    override fun closeNasLogin() = app.nas.closeLogin()

    override fun warnNas(on: Boolean, limit: Int) {
        app.nas.setWarn(on, limit)
        if (on) allowNotifications()
    }

    override fun liveNas(on: Boolean) {
        app.nas.setLive(on)
        if (on) allowNotifications()
        LiveService.sync(this)
    }

    override fun forgetNas() {
        app.nas.forget()
        lifecycleScope.launch { app.updateWidgets() }
    }

    private fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun checkUpdate() {
        updateNote.value = "Suche…"
        lifecycleScope.launch { updateNote.value = app.updater.checkNow() }
    }

    override fun addWidget(kind: WidgetKind, device: Device?) = startActivity(WidgetConfigActivity.add(this, kind, device?.key))

    override fun night(mode: Int) = app.setNight(mode)

    override fun exitNode(name: String?, allowLan: Boolean) {
        if (!app.vpn.value.on) return say("Schalte Tailscale zuerst ein")
        app.store.lastExitNode = name
        Vpn.setExitNode(this, name, allowLan)
        say(if (name == null) "Exit Node wird ausgeschaltet" else "Internet läuft gleich über $name")
    }

    override fun rename(device: Device, name: String) =
        change("Umbenannt in $name") { api().renameDevice(device.key, name) }

    override fun authorize(device: Device) = confirm("${device.shortName} freigeben") {
        change("${device.shortName} freigegeben") { api().authorizeDevice(device.key) }
    }

    override fun remove(device: Device) = confirm("${device.shortName} entfernen") {
        change("${device.shortName} entfernt") {
            api().deleteDevice(device.key)
            setLinks(device.key, emptyList())
            setWatched(device.key, false)
        }
    }

    override fun invite(role: String) = confirm("Einladung als ${roleLabel(role)}") {
        change(null) { newInvite.value = api().createInvite(role) }
    }

    override fun inviteSeen() { newInvite.value = null }

    override fun revoke(invite: Invite) = change("Einladung zurückgezogen") { api().deleteInvite(invite.id) }

    override fun setRole(user: User, role: String) = confirm("Rolle auf ${roleLabel(role)} ändern") {
        change("Rolle geändert") { api().setRole(user.id, role) }
    }

    override fun approve(user: User) = confirm("Person freigeben") {
        change("Person freigegeben") { api().approveUser(user.id) }
    }

    override fun suspend(user: User) = confirm("Person sperren") {
        change("Person gesperrt") { api().suspendUser(user.id) }
    }

    override fun restore(user: User) = confirm("Sperre aufheben") {
        change("Sperre aufgehoben") { api().restoreUser(user.id) }
    }

    override fun remove(user: User) = confirm("Person entfernen") {
        change("Person entfernt") { api().deleteUser(user.id) }
    }
}
