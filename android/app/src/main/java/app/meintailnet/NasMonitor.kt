package app.meintailnet

import android.content.Context
import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class NasState(
    val login: Boolean = false, val key: String? = null, val name: String = "",
    val status: NasStatus? = null, val history: List<NasSample> = emptyList(), val error: String? = null,
    /** Die Anmeldung wurde abgelehnt, erst eine neue hilft. */
    val blocked: Boolean = false,
    val warn: Boolean = true, val limit: Int = 90,
    /** Widget alle paar Sekunden erneuern, siehe [LiveService]. */
    val live: Boolean = true,
    // Anmeldung läuft:
    val busy: Boolean = false, val otp: Boolean = false, val problem: String? = null,
)

/** Hält die Verbindung zum NAS. Jede Anfrage geht über das Netz von Tailscale, ohne Verbindung geht nichts hinaus. */
class NasMonitor(private val ctx: Context, private val store: Store) {
    /** Einmal entschlüsselt, denn abgefragt wird alle paar Sekunden. */
    private var login: NasLogin? = store.nas
    val state = MutableStateFlow(start())
    private val lock = Mutex()
    private var client: NasClient? = null

    /** Nur Tests ersetzen den Weg zum NAS. */
    var route: ((URL) -> URLConnection)? = null
    var hostOf: (Device) -> String? = { it.ipv4 }

    private fun start() = login.let {
        NasState(it != null, it?.key, it?.name.orEmpty(), if (it != null) store.nasStatus else null, warn = store.nasWarn, limit = store.nasLimit, live = store.nasLive)
    }

    private fun tunnel(): ((URL) -> URLConnection)? =
        route ?: Vpn.network(ctx)?.let { n -> { url: URL -> n.openConnection(url, Proxy.NO_PROXY) } }

    /** Fragt bei jeder Verbindung neu, denn nach dem Umschalten ist es ein anderes Netz. */
    private val viaTunnel = { url: URL -> (tunnel() ?: throw NasException("Schalte Tailscale ein, um aktuelle Werte zu sehen"))(url) }

    suspend fun connect(d: Device, port: Int, user: String, password: String, otp: String?): Boolean = lock.withLock {
        val host = hostOf(d)
        if (tunnel() == null || host == null) {
            state.value = state.value.copy(problem = "Schalte Tailscale zuerst ein"); return@withLock false
        }
        state.value = state.value.copy(busy = true, problem = null)
        try {
            val c = NasClient(NasLogin(d.key, d.shortName, NasClient.probe(host, port, viaTunnel), user, password), viaTunnel)
            c.signIn(otp)
            val s = c.read()
            client = c
            store.nas = c.login; login = c.login; store.nasStatus = s
            store.nasRan = s.running(); store.nasNotified = emptySet()
            state.value = start().copy(history = listOf(s.sample()))
            true
        } catch (e: NasException) {
            state.value = state.value.copy(busy = false, otp = state.value.otp || e.otp, problem = e.message)
            false
        } catch (e: CancellationException) {
            state.value = state.value.copy(busy = false)
            throw e
        }
    }

    /** Liest neue Werte. Gibt null zurück, wenn das gerade nicht geht. */
    suspend fun poll(): NasStatus? = lock.withLock {
        val login = login ?: return@withLock null
        if (state.value.blocked) return@withLock null
        if (tunnel() == null) {
            state.value = state.value.copy(error = "Schalte Tailscale ein, um aktuelle Werte zu sehen"); return@withLock null
        }
        val c = client ?: NasClient(login, viaTunnel).also { client = it }
        try {
            val s = c.read()
            if (c.login != login) { store.nas = c.login; this.login = c.login }
            store.nasStatus = s
            val old = state.value.history.filter { s.time - it.time < HISTORY_MS }
            state.value = state.value.copy(status = s, history = old + s.sample(), error = null)
            s
        } catch (e: NasException) {
            state.value = state.value.copy(error = e.message, blocked = e.auth)
            null
        }
    }

    fun closeLogin() { state.value = state.value.copy(otp = false, problem = null, busy = false) }

    fun setWarn(on: Boolean, limit: Int) {
        store.nasWarn = on; store.nasLimit = limit
        state.value = state.value.copy(warn = on, limit = limit)
    }

    /** Nur für Tests, dort gibt es keinen Schlüsselspeicher. */
    internal fun use(l: NasLogin) { client = null; login = l; state.value = start() }

    fun setLive(on: Boolean) {
        store.nasLive = on
        state.value = state.value.copy(live = on)
    }

    fun forget() {
        client = null; login = null
        store.nas = null; store.nasStatus = null; store.nasRan = emptySet(); store.nasNotified = emptySet()
        state.value = start()
    }

    /** Vergleicht mit dem letzten Mal und gibt nur neue Probleme zurück. */
    fun newProblems(s: NasStatus): Collection<String> {
        val all = nasProblems(s, store.nasLimit, store.nasRan)
        val fresh = all - store.nasNotified
        store.nasNotified = all.keys.toSet()
        // Gemerkt bleibt ein gestoppter Container, bis er wieder läuft oder gelöscht ist.
        s.containers?.let { c -> store.nasRan = (store.nasRan + s.running()).intersect(c.map { it.name }.toSet()) }
        return if (store.nasWarn) fresh.values else emptyList()
    }

    companion object { const val HISTORY_MS = 5 * 60_000L }
}

private fun NasStatus.sample() = NasSample(time, cpu, ram, rx, tx)
private fun NasStatus.running() = containers.orEmpty().filter { it.running }.map { it.name }.toSet()
