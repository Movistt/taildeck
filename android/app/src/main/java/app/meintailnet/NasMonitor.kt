package app.meintailnet

import android.content.Context
import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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
    /** Das NAS startet gerade neu oder fährt herunter. */
    val power: String? = null,
    /** Container, die gerade einen Befehl ausführen. */
    val working: Set<String> = emptySet(),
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
    private var highSince = 0L
    private var powerAt = 0L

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
            store.nasRan = s.running(); store.nasTold = emptyMap()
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
            // Kurz nach dem Befehl antwortet das NAS noch.
            state.update { it.copy(status = s, history = old + s.sample(), error = null, power = it.power.takeIf { System.currentTimeMillis() - powerAt < 90_000 }) }
            s
        } catch (e: NasException) {
            state.update {
                val power = it.power.takeIf { !e.auth && System.currentTimeMillis() - powerAt < 600_000 }
                it.copy(error = if (power == null) e.message else null, blocked = e.auth, power = power)
            }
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
        store.nas = null; store.nasStatus = null; store.nasRan = emptySet(); store.nasTold = emptyMap()
        state.value = start()
    }

    /**
     * Vergleicht mit dem letzten Mal und gibt nur neue Probleme zurück. [live]: gemessen wird alle paar Sekunden,
     * dann zählt hohe Last erst nach zwei Minuten.
     */
    @Synchronized
    fun newProblems(s: NasStatus, live: Boolean = false, now: Long = System.currentTimeMillis()): Collection<String> {
        // Beim Herunterfahren stoppt das NAS seine Container, das ist kein Problem.
        if (state.value.power != null) return emptyList()
        val told = store.nasTold
        val all = nasProblems(s, store.nasLimit, store.nasRan).toMutableMap()
        highSince = if ("cpu" in all || "ram" in all) (if (highSince == 0L) now else highSince) else 0
        if (live && now - highSince < 120_000) listOf("cpu", "ram").forEach { if (it !in told) all.remove(it) }
        // Schwankt ein Wert um die Grenze, soll nicht jedes Mal eine Meldung kommen.
        val next = told.filter { (k, t) -> k !in all && !k.startsWith("c:") && now - t < 600_000 } + all.keys.associateWith { k -> told[k]?.takeIf { now - it < 60_000 } ?: now }
        if (next != told) store.nasTold = next
        // Gemerkt bleibt ein gestoppter Container, bis er wieder läuft oder gelöscht ist.
        s.containers?.let { c ->
            val ran = (store.nasRan + s.running()).intersect(c.map { it.name }.toSet())
            if (ran != store.nasRan) store.nasRan = ran
        }
        return if (store.nasWarn) (all - told.keys).values else emptyList()
    }

    /** Führt einen Befehl aus und gibt den Fehlertext zurück, oder null bei Erfolg. */
    private suspend fun command(run: suspend (NasClient) -> Unit): String? {
        val c = lock.withLock {
            val l = login
            if (l == null || state.value.blocked) return "Verbinde zuerst das NAS"
            if (tunnel() == null) return "Schalte Tailscale zuerst ein"
            client ?: NasClient(l, viaTunnel).also { client = it }
        }
        return try { run(c); null } catch (e: NasException) { e.message }
    }

    suspend fun container(name: String, what: ContainerCommand): String? {
        // Selbst gestoppt ist kein Problem, darum keine Meldung.
        if (what != ContainerCommand.START) synchronized(this) { store.nasRan -= name }
        state.update { it.copy(working = it.working + name) }
        try {
            return command { it.container(name, what) }.also { poll() }
        } finally {
            state.update { it.copy(working = it.working - name) }
        }
    }

    suspend fun power(restart: Boolean): String? = command { it.power(restart) }.also { e ->
        if (e != null) return@also
        powerAt = System.currentTimeMillis()
        synchronized(this) { store.nasRan = emptySet() }
        state.update { it.copy(power = if (restart) "Das NAS startet neu. Das dauert ein paar Minuten." else "Das NAS fährt herunter.") }
    }

    companion object { const val HISTORY_MS = 5 * 60_000L }
}

private fun NasStatus.sample() = NasSample(time, cpu, ram, rx, tx)
private fun NasStatus.running() = containers.orEmpty().filter { it.running }.map { it.name }.toSet()
