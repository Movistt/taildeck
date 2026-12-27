package app.meintailnet

import android.annotation.SuppressLint
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLEncoder
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Zugang zum NAS, wird nur verschlüsselt gespeichert. */
@Serializable
data class NasLogin(
    val key: String, val name: String, val base: String, val user: String, val password: String,
    /** Merkmal für die Anmeldung in zwei Schritten, damit der Code nur einmal nötig ist. */
    val device: String? = null,
)

@Serializable data class NasSpace(val name: String, val percent: Int, val trouble: String? = null)

/** trouble: was mit der Platte nicht stimmt. life: übrige Lebensdauer von SSDs in Prozent. */
@Serializable
data class NasDisk(val name: String, val model: String = "", val temp: Int? = null, val hot: Boolean = false, val life: Int? = null, val trouble: String? = null)

@Serializable data class NasContainer(val name: String, val running: Boolean, val cpu: Double? = null, val memory: Long? = null)

@Serializable
data class NasStatus(
    val time: Long = 0, val model: String = "", val temperature: Int? = null, val hot: Boolean = false,
    val cpu: Int = 0, val ram: Int = 0, val ramTotal: Long = 0, val rx: Long = 0, val tx: Long = 0,
    val space: List<NasSpace> = emptyList(),
    /** null = Container Manager ist nicht installiert. */
    val containers: List<NasContainer>? = null,
    val disks: List<NasDisk> = emptyList(),
) {
    /** Die Systemtemperatur von DSM steht bei vielen Geräten fest, darum zählt zuerst die wärmste Platte. */
    val degrees: Int? get() = disks.mapNotNull { it.temp }.maxOrNull() ?: temperature
    val tooHot get() = hot || disks.any { it.hot }
}

data class NasSample(val time: Long, val cpu: Int, val ram: Int, val rx: Long, val tx: Long)

/** auth: nicht von selbst nochmals versuchen, sonst sperrt DSM die Adresse. */
class NasException(message: String, val code: Int = 0, val auth: Boolean = false, val otp: Boolean = false) : IOException(message)

private val LOGIN_ERRORS = mapOf(
    400 to "Benutzer oder Passwort stimmt nicht", 401 to "Dieses Konto ist deaktiviert", 402 to "Dieses Konto darf sich nicht anmelden",
    403 to "Gib den Code aus deiner Authenticator-App ein", 404 to "Der Code stimmt nicht oder ist abgelaufen",
    406 to "DSM verlangt für dieses Konto zuerst die Anmeldung in zwei Schritten", 407 to "DSM hat diese Adresse wegen zu vieler Versuche gesperrt",
    408 to "Das Passwort ist abgelaufen", 409 to "Das Passwort ist abgelaufen", 410 to "Das Passwort muss zuerst in DSM geändert werden",
    411 to "Das Konto ist vorübergehend gesperrt",
)

private const val AUTH = "SYNO.API.Auth"
private const val LOAD = "SYNO.Core.System.Utilization"
private const val INFO = "SYNO.DSM.Info"
private const val STORAGE = "SYNO.Storage.CGI.Storage"
private const val DOCKER = "SYNO.Docker.Container"
private const val DOCKER_USE = "SYNO.Docker.Container.Resource"
private const val SYSTEM = "SYNO.Core.System"

/**
 * Liest ein Synology-NAS über die Schnittstelle von DSM. [open] führt durch den Tunnel von Tailscale: Er verschlüsselt
 * und bestätigt das Gegenüber, darum darf das Zertifikat von DSM selbst ausgestellt sein.
 */
class NasClient(var login: NasLogin, private val open: (URL) -> URLConnection) {
    private var apis: JsonObject? = null
    private var sid: String? = null

    suspend fun signIn(otp: String? = null) {
        sid = null
        val known = apis ?: info(login.base, open).apis?.also { apis = it } ?: throw NasException("Das NAS antwortet nicht")
        val params = buildMap {
            put("account", login.user); put("passwd", login.password); put("format", "sid")
            put("enable_device_token", "yes"); put("device_name", "TailDeck Android")
            if (!otp.isNullOrEmpty()) put("otp_code", otp)
            login.device?.let { put("device_id", it) }
        }
        val d = try {
            call(known, AUTH, "login", params, 7, post = true)!!
        } catch (e: NasException) {
            if (e.code == 0) throw e
            throw NasException(LOGIN_ERRORS[e.code] ?: "Anmeldung nicht möglich (${e.code})", e.code, auth = true, otp = e.code == 403 || e.code == 404)
        }
        sid = d.text("sid")
        login = login.copy(device = d.text("device_id") ?: d.text("did") ?: login.device)
    }

    private suspend fun call(known: JsonObject, api: String, method: String, params: Map<String, String>, version: Int = 9, post: Boolean = false, timeout: Int = 8_000): JsonObject? {
        val a = known.obj(api) ?: return null
        val all = mapOf("api" to api, "version" to "${minOf(version, a.number("maxVersion")?.toInt() ?: 1)}", "method" to method) + params +
            (sid?.let { mapOf("_sid" to it) } ?: emptyMap())
        val json = request(login.base, "/webapi/${a.text("path")}", all, post, open, timeout).json ?: throw NasException("Das NAS antwortet nicht")
        if (json.text("success") != "true") {
            val code = json.obj("error")?.number("code")?.toInt() ?: -1
            throw NasException("DSM meldet Fehler $code", code)
        }
        return json.obj("data") ?: JsonObject(emptyMap())
    }

    /** Meldet sich neu an, wenn die Sitzung abgelaufen ist. */
    private suspend fun get(
        api: String, method: String, params: Map<String, String> = emptyMap(), version: Int = 9, post: Boolean = false, timeout: Int = 8_000,
    ): JsonObject? {
        if (sid == null) signIn()
        return try {
            call(apis!!, api, method, params, version, post, timeout)
        } catch (e: NasException) {
            if (e.code !in setOf(106, 107, 119)) throw e
            signIn()
            call(apis!!, api, method, params, version, post, timeout)
        }
    }

    private suspend fun optional(api: String, method: String, params: Map<String, String> = emptyMap()) =
        try { get(api, method, params) } catch (e: NasException) { if (e.auth) throw e else null }

    /** Ein Container darf sich beim Beenden Zeit lassen. DSM liest Angaben als JSON, ein Name wie «123» wäre sonst eine Zahl. */
    suspend fun container(name: String, what: ContainerCommand) =
        command(DOCKER, what.method, mapOf("name" to if (Regex("-?\\d+(\\.\\d+)?|true|false|null").matches(name)) "\"$name\"" else name), 9)

    /** Neu starten und herunterfahren gibt es nur in Version 1. */
    suspend fun power(restart: Boolean) = command(SYSTEM, if (restart) "reboot" else "shutdown", emptyMap(), 1)

    private suspend fun command(api: String, method: String, params: Map<String, String>, version: Int) {
        try {
            get(api, method, params, version, post = true, timeout = 40_000) ?: throw NasException("Dieses NAS kennt den Befehl nicht")
        } catch (e: NasException) {
            throw if (e.code == 105) NasException("Dieses Konto darf das nicht") else e
        }
    }

    private var storage: JsonObject? = null
    private var storageAt = 0L

    suspend fun read(): NasStatus {
        val load = try { get(LOAD, "get") } catch (e: NasException) {
            if (e.code == 105) throw NasException("Dieses Konto darf die Auslastung nicht sehen. Nimm eines aus der Gruppe «administrators».", 105, auth = true)
            throw e
        }
        // Die Belegung ändert sich langsam und ist für das NAS die aufwendigste Abfrage.
        if (System.currentTimeMillis() - storageAt > 60_000) {
            storage = optional(STORAGE, "load_info"); storageAt = System.currentTimeMillis()
        }
        return nasStatus(
            load, optional(INFO, "getinfo"), storage,
            optional(DOCKER, "list", mapOf("limit" to "-1", "offset" to "0", "type" to "all")), optional(DOCKER_USE, "get"),
        )
    }

    companion object {
        /** Findet heraus, ob DSM an diesem Anschluss mit oder ohne HTTPS antwortet. Sendet noch keine Anmeldung. */
        suspend fun probe(host: String, port: Int, open: (URL) -> URLConnection): String {
            val list = mutableListOf("http://$host:$port", "https://$host:$port")
            if (port == 5001 || port == 443) list.reverse()
            if (port == 5000) list += "https://$host:5001"
            var i = 0
            while (i < list.size && i < 5) {
                val r = try { info(list[i], open) } catch (e: CancellationException) { throw e } catch (_: IOException) { null }
                if (r?.apis != null) return list[i]
                Regex("^https://[^/:]+(?::(\\d+))?").find(r?.location.orEmpty())?.let { m ->
                    val to = "https://$host:${m.groupValues[1].ifEmpty { "443" }}"
                    // Zuerst der Umleitung folgen: HTTPS an einem HTTP-Anschluss antwortet erst nach Ablauf der Wartezeit.
                    if (to !in list.take(i + 1)) { list.remove(to); list.add(i + 1, to) }
                }
                i++
            }
            throw NasException("Unter dieser Adresse antwortet kein DSM. Stimmt der Port?")
        }

        private class Info(val apis: JsonObject?, val location: String?)

        private suspend fun info(base: String, open: (URL) -> URLConnection): Info {
            val names = listOf(AUTH, LOAD, INFO, STORAGE, DOCKER, DOCKER_USE, SYSTEM).joinToString(",")
            val r = request(base, "/webapi/query.cgi", mapOf("api" to "SYNO.API.Info", "version" to "1", "method" to "query", "query" to names), false, open)
            return Info(r.json?.obj("data")?.takeIf { it.obj(AUTH) != null }, r.location)
        }
    }
}

private class Reply(val json: JsonObject?, val location: String?)

private suspend fun request(base: String, path: String, params: Map<String, String>, post: Boolean, open: (URL) -> URLConnection, timeout: Int = 8_000): Reply = withContext(Dispatchers.IO) {
    val body = params.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
    var c: HttpURLConnection? = null
    try {
        c = open(URL(base + path + if (post) "" else "?$body")) as HttpURLConnection
        if (c is HttpsURLConnection) c.trustTunnel()
        c.connectTimeout = 8_000; c.readTimeout = timeout; c.instanceFollowRedirects = false; c.useCaches = false
        if (post) {
            c.requestMethod = "POST"; c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val ok = c.responseCode == 200
        val text = if (ok) c.inputStream.bufferedReader().use { it.readText() } else ""
        Reply(runCatching { AppJson.parseToJsonElement(text).jsonObject }.getOrNull(), c.getHeaderField("Location"))
    } catch (e: CancellationException) {
        throw e
    } catch (e: NasException) {
        throw e
    } catch (_: IOException) {
        throw NasException("Das NAS antwortet nicht")
    } finally {
        c?.disconnect()
    }
}

/** Nur für Gegenüber im Tunnel, siehe [NasClient]. */
fun HttpsURLConnection.trustTunnel() {
    sslSocketFactory = ownCertificates
    setHostnameVerifier { _, _ -> true }
}

private val ownCertificates by lazy { ownCertificates() }

@SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
private fun ownCertificates(): SSLSocketFactory =
    SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }), null)
    }.socketFactory

private fun JsonElement?.asObject() = this as? JsonObject
private fun JsonObject.obj(key: String) = get(key).asObject()
private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() && it != "null" }
private fun JsonObject.number(key: String) = text(key)?.toDoubleOrNull()
private fun JsonObject.list(key: String) = (get(key) as? JsonArray)?.mapNotNull { it.asObject() }.orEmpty()

fun nasStatus(load: JsonObject?, sys: JsonObject?, disk: JsonObject?, list: JsonObject?, use: JsonObject?, now: Long = System.currentTimeMillis()): NasStatus {
    val cpu = load?.obj("cpu")
    val mem = load?.obj("memory")
    val net = load?.list("network")?.firstOrNull { it.text("device") == "total" }
    val used = use?.list("resources").orEmpty().associateBy { it.text("name").orEmpty().trimStart('/') }
    return NasStatus(
        now, sys?.text("model").orEmpty(), sys?.number("temperature")?.roundToInt(), sys?.text("temperature_warn") == "true",
        listOf("user_load", "system_load", "other_load").sumOf { cpu?.number(it) ?: 0.0 }.roundToInt().coerceIn(0, 100),
        (mem?.number("real_usage") ?: 0.0).roundToInt().coerceIn(0, 100),
        ((mem?.number("memory_size") ?: mem?.number("total_real") ?: 0.0) * 1024).toLong(),
        net?.number("rx")?.toLong() ?: 0, net?.number("tx")?.toLong() ?: 0,
        disk?.list("volumes").orEmpty().mapNotNull { v ->
            val total = v.obj("size")?.number("total")?.takeIf { it > 0 } ?: return@mapNotNull null
            val u = v.obj("size")?.number("used") ?: return@mapNotNull null
            NasSpace((v.text("vol_path") ?: v.text("id").orEmpty()).trimStart('/'), (u / total * 100).roundToInt().coerceIn(0, 100), v.text("status")?.takeIf(BAD::containsMatchIn)?.let { "DSM meldet «$it»" })
        },
        list?.list("containers")?.map { c ->
            val name = c.text("name").orEmpty().trimStart('/')
            val state = c.text("status") ?: c.obj("State")?.text("Status")
            NasContainer(name, state.equals("running", true), used[name]?.number("cpu"), used[name]?.number("memory")?.toLong())
        }?.sortedWith(compareByDescending<NasContainer> { it.running }.thenBy { it.name }),
        disk?.list("disks").orEmpty().map(::nasDisk),
    )
}

// DSM kennt viele Zustände. Gemeldet wird nur, was eindeutig schlecht ist.
private val BAD = Regex("fail|crash|crit|warn|abnormal|danger|degrad|error", RegexOption.IGNORE_CASE)

private fun nasDisk(d: JsonObject): NasDisk {
    val temp = d.number("temp")?.roundToInt()?.takeIf { it > 0 }
    val ssd = d.text("isSsd") == "true" || d.text("diskType").orEmpty().contains("nvme", true)
    val state = listOf("status", "overview_status", "smart_status").mapNotNull(d::text).firstOrNull(BAD::containsMatchIn)
    return NasDisk(
        d.text("longName") ?: d.text("name") ?: d.text("id").orEmpty(), d.text("model").orEmpty().trim(), temp, (temp ?: 0) >= if (ssd) 70 else 60,
        d.number("remain_life")?.roundToInt()?.takeIf { it >= 0 },
        when {
            state != null -> "DSM meldet «$state»"
            d.text("exceed_bad_sector_thr") == "true" -> "Zu viele defekte Sektoren"
            d.text("below_remain_life_thr") == "true" -> "Lebensdauer fast aufgebraucht"
            else -> null
        },
    )
}

enum class ContainerCommand(val method: String) { START("start"), STOP("stop"), RESTART("restart") }

/** Was eine Meldung wert ist. [ran]: Container, die vorher liefen. */
fun nasProblems(s: NasStatus, limit: Int, ran: Set<String>): Map<String, String> = buildMap {
    if (s.cpu >= limit) put("cpu", "Die CPU ist zu ${s.cpu}% ausgelastet")
    if (s.ram >= limit) put("ram", "Der RAM ist zu ${s.ram}% belegt")
    s.space.filter { it.percent >= limit }.forEach { put("space:${it.name}", "${it.name} ist zu ${it.percent}% voll") }
    s.space.forEach { v -> v.trouble?.let { put("vol:${v.name}", "Problem mit ${v.name}: $it") } }
    s.disks.forEach { d ->
        d.trouble?.let { put("disk:${d.name}", "Problem mit ${d.name}: $it") }
        if (d.hot) put("heat:${d.name}", "${d.name} ist zu heiss (${d.temp} °C)")
    }
    if (s.hot) put("hot", "Das NAS ist zu heiss" + (s.temperature?.let { " ($it °C)" } ?: ""))
    s.containers.orEmpty().filter { !it.running && it.name in ran }.forEach { put("c:${it.name}", "Der Container ${it.name} läuft nicht mehr") }
}

fun rateText(bytes: Long): String {
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1000 && i < 3) { v /= 1000; i++ }
    val n = if (i > 0 && v < 9.95) "%.1f".format(java.util.Locale.ROOT, v) else "${v.roundToInt()}"
    return "$n ${listOf("B", "KB", "MB", "GB")[i]}/s"
}
