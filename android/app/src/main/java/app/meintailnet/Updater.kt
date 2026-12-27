package app.meintailnet

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable data class ReleaseAsset(val name: String = "", @SerialName("browser_download_url") val url: String = "")

@Serializable data class Release(@SerialName("tag_name") val tag: String = "", val assets: List<ReleaseAsset> = emptyList())

class HttpException(val code: Int) : IOException("Download nicht möglich ($code)")

data class Update(val version: String, val url: String)

/** Neue Version? Verglichen wird Zahl für Zahl, damit 1.10 neuer ist als 1.9. */
fun isNewer(candidate: String, installed: String): Boolean {
    fun parts(v: String): List<Int>? =
        v.removePrefix("v").split('.').map { it.toIntOrNull() }.let { p -> p.filterNotNull().takeIf { it.size == p.size } }
    val a = parts(candidate) ?: return false
    val b = parts(installed) ?: return false
    for (i in 0 until maxOf(a.size, b.size)) {
        val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (d != 0) return d > 0
    }
    return false
}

fun updateFrom(json: String, installed: String): Update? {
    val r = AppJson.decodeFromString<Release>(json)
    val apk = r.assets.firstOrNull { it.name.endsWith(".apk") && it.url.startsWith("https://github.com/") } ?: return null
    return if (isNewer(r.tag, installed)) Update(r.tag.removePrefix("v"), apk.url) else null
}

/** Holt neue Versionen aus den GitHub-Releases. Android installiert nur Pakete mit derselben Signatur. */
class Updater(private val ctx: Context) {
    val available = MutableStateFlow<Update?>(null)

    /** 0 bis 1 während des Ladens, sonst null. */
    val progress = MutableStateFlow<Float?>(null)
    private var checked = 0L

    suspend fun check(everyHours: Int = 6) {
        if (System.currentTimeMillis() - checked >= everyHours * 3_600_000L) checkNow()
    }

    /** Sucht sofort und sagt, was dabei herauskam. */
    suspend fun checkNow(): String {
        if (BuildConfig.REPO.isEmpty()) return "Diese Version kennt keine Update-Quelle"
        return try {
            val json = withContext(Dispatchers.IO) {
                open("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest").inputStream.bufferedReader().use { it.readText() }
            }
            checked = System.currentTimeMillis()
            available.value = updateFrom(json, BuildConfig.VERSION_NAME)
            available.value?.let { "TailDeck ${it.version} ist da" } ?: "Du hast die neueste Version"
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            when (e.code) {
                404 -> "Es ist noch keine Version veröffentlicht"
                403, 429 -> "GitHub lässt gerade keine Abfrage zu. Versuche es später nochmals."
                else -> "GitHub antwortet nicht richtig (${e.code})"
            }
        } catch (_: Exception) {
            "Keine Verbindung zu GitHub"
        }
    }

    suspend fun install(update: Update) {
        if (progress.value != null) return
        progress.value = 0f
        try {
            withContext(Dispatchers.IO) { download(update) }
        } finally {
            progress.value = null
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        if (responseCode != 200) throw HttpException(responseCode)
    }

    private fun download(update: Update) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                val c = open(update.url)
                val size = c.contentLengthLong
                c.inputStream.use { input ->
                    session.openWrite("taildeck.apk", 0, size).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (size > 0) progress.value = done.toFloat() / size
                        }
                        session.fsync(out)
                    }
                }
                val result = PendingIntent.getBroadcast(
                    ctx, id, Intent(ctx, InstallReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(result.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}

/** Android fragt hier nach, wenn die Installation bestätigt werden muss. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            else -> Toast.makeText(context, "Das Update konnte nicht installiert werden", Toast.LENGTH_LONG).show()
        }
    }
}
