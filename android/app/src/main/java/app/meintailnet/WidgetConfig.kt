package app.meintailnet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

enum class Base { TAILDECK, BLACK, LIGHT }

/** Einstellungen eines einzelnen Widgets auf dem Startbildschirm. */
@Serializable
data class WidgetConfig(
    val base: Base = Base.TAILDECK,
    /** Deckkraft der Fläche in Prozent, 0 = nur Schrift und Symbole. */
    val opacity: Int = 100,
    val orange: Boolean = true,
    /** Geräteliste ohne Anzahl und Schalter. */
    val listOnly: Boolean = false,
    // Nur für ein einzelnes Gerät:
    val device: String? = null,
    /** Leer = Name des Geräts. */
    val label: String = "",
    val showLabel: Boolean = true,
    /** Dateiname in [WidgetImages]. */
    val image: String? = null,
    val crop: Boolean = true,
    /** Adresse eines Dienstes, [TAP_SHOW] oder [TAP_VPN]. Ohne Angabe der erste Dienst des Geräts. */
    val tap: String? = null,
    /** Nur für die Dienste: Adressen, die dieses Widget nicht zeigt. */
    val hidden: Set<String> = emptySet(),
) {
    fun target(links: List<Link>) = tap ?: links.firstOrNull()?.url ?: TAP_SHOW
    fun title(d: Device?) = label.ifBlank { d?.shortName.orEmpty() }
}

const val TAP_SHOW = "show"
const val TAP_VPN = "vpn"

enum class Preset(val label: String, val base: Base, val opacity: Int, val orange: Boolean) {
    TAILDECK("TailDeck", Base.TAILDECK, 100, true),
    BLACK("Schwarz", Base.BLACK, 100, false),
    CLEAR("Durchsichtig", Base.BLACK, 40, false),
    BARE("Ohne Fläche", Base.BLACK, 0, false),
    LIGHT("Hell", Base.LIGHT, 100, false),
    BARE_DARK("Dunkle Schrift", Base.LIGHT, 0, false);

    fun matches(c: WidgetConfig) = c.base == base && c.opacity == opacity && c.orange == orange
    fun on(c: WidgetConfig) = c.copy(base = base, opacity = opacity, orange = orange)
}

/** Eigene Bilder, verkleinert im privaten Speicher der App. */
object WidgetImages {
    private const val SIZE = 384
    private fun dir(ctx: Context) = File(ctx.filesDir, "widgets").apply { mkdirs() }

    suspend fun add(ctx: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Bild fehlt")
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = SIZE.toFloat() / max(info.size.width, info.size.height)
            if (scale < 1) d.setTargetSize(max(1, (info.size.width * scale).toInt()), max(1, (info.size.height * scale).toInt()))
        }
        val name = "${UUID.randomUUID()}.png"
        File(dir(ctx), name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        name
    }

    fun load(ctx: Context, name: String?): Bitmap? = name?.let { BitmapFactory.decodeFile(File(dir(ctx), it).path) }

    /** Löscht Bilder, die kein Widget mehr braucht. Ganz neue bleiben, sie können noch in Bearbeitung sein. */
    fun prune(ctx: Context, used: Set<String>, olderThanMs: Long = 3_600_000) {
        val limit = System.currentTimeMillis() - olderThanMs
        dir(ctx).listFiles()?.filter { it.name !in used && it.lastModified() <= limit }?.forEach { it.delete() }
    }
}
