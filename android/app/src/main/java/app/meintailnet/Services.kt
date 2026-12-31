package app.meintailnet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.net.toUri
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

fun portOf(uri: Uri): Int? = when {
    uri.port > 0 -> uri.port
    else -> mapOf("http" to 80, "https" to 443, "ssh" to 22, "ftp" to 21, "sftp" to 22, "smb" to 445, "rdp" to 3389, "vnc" to 5900)[uri.scheme?.lowercase()]
}

/** Alle Dienste in der Reihenfolge der Geräte. */
fun allLinks(devices: List<Device>, links: Map<String, List<Link>>): List<Link> {
    val order = devices.map { it.key }
    return links.entries.sortedBy { order.indexOf(it.key) }.flatMap { it.value }
}

/** Prüft, ob die eigenen Dienste antworten, und holt einmal ihr Symbol. */
class ServiceWatch(private val ctx: Context) {
    /** Adresse zu erreichbar. Fehlt sie, ist es nicht bekannt. */
    val up = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val icons = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    private val tried = mutableSetOf<String>()
    /** App, Widget und Hintergrund prüfen nie gleichzeitig. */
    private val one = Mutex()

    /** Schon geholte Symbole vom Speicher des Handys, ohne Netz. */
    suspend fun loadIcons(links: Collection<Link>) = withContext(Dispatchers.IO) {
        for (l in links) if (l.url !in icons.value) saved(l.url)?.let { bmp -> icons.update { it + (l.url to bmp) } }
    }

    fun clear() {
        up.value = emptyMap(); icons.value = emptyMap(); tried.clear()
        dir().deleteRecursively()
    }

    suspend fun check(links: Collection<Link>, connected: Boolean) = one.withLock { coroutineScope {
        // Ohne Tailscale gehören die Adressen im Netz jemand anderem.
        if (!connected) { up.value = emptyMap(); return@coroutineScope }
        val urls = links.map { it.url }.distinct()
        val now = urls.map { u -> async(Dispatchers.IO) { u to reachable(u) } }.awaitAll()
        up.value = now.mapNotNull { (u, r) -> r?.let { u to it } }.toMap()
        for ((url, ok) in now) if (url !in icons.value && (File(dir(), name(url)).exists() || ok == true && tried.add(url))) {
            val bmp = withContext(Dispatchers.IO) { icon(url) }
            if (bmp != null) icons.update { it + (url to bmp) }
        }
    } }

    private fun reachable(url: String): Boolean? {
        val uri = url.toUri()
        val host = uri.host ?: return null
        val port = portOf(uri) ?: return null
        return try { Socket(Proxy.NO_PROXY).use { it.connect(InetSocketAddress(host, port), 3_000) }; true } catch (_: IOException) { false }
    }

    private fun dir() = File(ctx.filesDir, "icons").apply { mkdirs() }
    private fun name(url: String) = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) } + ".png"

    private fun saved(url: String): Bitmap? = File(dir(), name(url)).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }?.let(::shrink)

    /** Höchstens 144 Pixel, sonst wird das Widget für Android zu gross. */
    private fun shrink(b: Bitmap): Bitmap {
        val k = 144f / maxOf(b.width, b.height)
        return if (k >= 1) b else b.scale((b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1))
    }

    private fun icon(url: String): Bitmap? {
        saved(url)?.let { return it }
        if (!url.startsWith("http", true)) return null
        val base = URL(url)
        val page = load(base)
        val found = page?.let { iconLinks(String(it.first)) }.orEmpty().mapNotNull { runCatching { URL(page!!.second, it) }.getOrNull() }
        for (u in found + URL(base, "/favicon.ico")) {
            // Symbole kommen nur vom Dienst selbst, nicht von fremden Servern.
            if (u.host != base.host) continue
            val bytes = load(u)?.first ?: continue
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.takeIf { it.width >= 16 } ?: continue
            val small = shrink(bmp)
            File(dir(), name(url)).outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return small
        }
        return null
    }

    private fun load(start: URL): Pair<ByteArray, URL>? {
        var url = start
        repeat(4) {
            var c: HttpURLConnection? = null
            try {
                c = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
                // Im Tunnel bestätigt Tailscale das Gegenüber, sonst gilt die normale Prüfung.
                if (c is HttpsURLConnection && isTailscaleIp(InetAddress.getByName(url.host))) c.trustTunnel()
                c.connectTimeout = 4_000; c.readTimeout = 5_000; c.instanceFollowRedirects = false; c.useCaches = false
                if (c.responseCode in 300..399) {
                    val next = URL(url, c.getHeaderField("Location") ?: return null)
                    if (next.host != start.host || !next.protocol.startsWith("http")) return null
                    url = next
                    return@repeat
                }
                return if (c.responseCode == 200) c.inputStream.use { it.readAtMost(1_000_000) } to url else null
            } catch (_: IOException) {
                return null
            } finally {
                c?.disconnect()
            }
        }
        return null
    }
}

private fun InputStream.readAtMost(max: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(16_384)
    while (out.size() < max) { val n = read(buf); if (n < 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}

/** Adressen der Symbole aus einer Webseite, die besten zuerst. SVG kann Android hier nicht zeichnen. */
fun iconLinks(html: String): List<String> {
    fun attr(tag: String, name: String) = Regex("\\b$name\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.drop(2)?.firstOrNull { it.isNotEmpty() }
    return Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html).map { it.value }.mapNotNull { t ->
        val rel = attr(t, "rel")?.lowercase() ?: return@mapNotNull null
        val href = attr(t, "href")?.replace("&amp;", "&") ?: return@mapNotNull null
        if ("icon" !in rel || "mask" in rel || href.substringBefore('?').endsWith(".svg", true) || href.startsWith("data:")) return@mapNotNull null
        val size = attr(t, "sizes")?.lowercase()?.substringBefore('x')?.toIntOrNull() ?: if ("apple" in rel) 180 else 32
        href to size
    }.sortedByDescending { it.second }.map { it.first }.toList()
}
