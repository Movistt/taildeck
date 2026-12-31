package app.meintailnet

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

const val EXTRA_DEVICE = "device"

/** Statt eines Geräts: den NAS-Bereich zeigen. */
const val SHOW_NAS = "#nas"

class OpenDeviceActivity : ComponentActivity() {
    private var failed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widget = intent.getIntExtra("widget", 0)
        val cfg = app.widgets.value[widget]
        // Vom Dienste-Widget kommt die Adresse gleich mit.
        val url = intent.getStringExtra("url")
        if (url == null && cfg?.device == null) {
            startActivity(WidgetConfigActivity.edit(this, widget))
            return finish()
        }
        val target = url ?: cfg!!.target(app.repo.links.value[cfg.device].orEmpty())
        if (Vpn.read(this).on && app.pending.value != false) return go(cfg?.device, target)
        if (savedInstanceState == null && !app.setVpn(this, true)) {
            Toast.makeText(this, "Die Tailscale-App ist nicht installiert", Toast.LENGTH_LONG).show()
            return finish()
        }
        val name = intent.getStringExtra("name") ?: cfg!!.title(app.repo.devices.value.firstOrNull { it.key == cfg.device })
        setContent { AppTheme { Connecting(name, failed, ::openTailscale, ::finish) } }
        lifecycleScope.launch {
            val on = withTimeoutOrNull(25_000) { while (!Vpn.read(app).on) delay(300); true }
            if (on == null) { failed = true; return@launch }
            waitReachable(target)
            // Wer inzwischen etwas anderes geöffnet hat, wird nicht gestört.
            val visible = withTimeoutOrNull(4_000) { lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) } }
            if (visible == null) finish() else go(cfg?.device, target)
        }
    }

    private fun openTailscale() {
        packageManager.getLaunchIntentForPackage(Vpn.PKG)?.let(::startActivity)
        finish()
    }

    private fun go(device: String?, target: String) {
        when (target) {
            TAP_VPN -> Toast.makeText(this, "Tailscale ist verbunden", Toast.LENGTH_SHORT).show()
            TAP_SHOW -> startActivity(
                Intent(this, MainActivity::class.java).putExtra(EXTRA_DEVICE, device)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            else -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, target.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { Toast.makeText(this, "Keine App kann diese Adresse öffnen", Toast.LENGTH_LONG).show() }
        }
        finish()
    }

    companion object {
        fun intent(ctx: Context, widget: Int): Intent = Intent(ctx, OpenDeviceActivity::class.java).putExtra("widget", widget)

        fun service(ctx: Context, l: Link): Intent = Intent(ctx, OpenDeviceActivity::class.java).putExtra("url", l.url).putExtra("name", l.label)
    }
}

/** Gleich nach dem Einschalten dauert der Weg zum Gerät kurz. Wartet höchstens 8 Sekunden. */
private suspend fun waitReachable(url: String) {
    val uri = url.toUri()
    val host = uri.host ?: return
    val port = if (uri.port > 0) uri.port else when (uri.scheme) { "http" -> 80; "https" -> 443; else -> return }
    withContext(Dispatchers.IO) {
        withTimeoutOrNull(8_000) {
            while (true) {
                try {
                    Socket().use { it.connect(InetSocketAddress(host, port), 1_500) }
                    return@withTimeoutOrNull
                } catch (_: IOException) {
                    delay(400)
                }
            }
        }
    }
}

@Composable
fun Connecting(name: String, failed: Boolean, onTailscale: () -> Unit, onClose: () -> Unit) = Box(
    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)), Alignment.Center,
) {
    Surface(Modifier.padding(32.dp).widthIn(max = 360.dp).fillMaxWidth(), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 12.dp), Arrangement.spacedBy(16.dp)) {
            Text(name, style = MaterialTheme.typography.titleLarge)
            if (failed) Text("Tailscale hat sich nicht verbunden. Öffne die Tailscale-App und prüfe, ob du angemeldet bist.")
            else {
                Text("Tailscale wird eingeschaltet…")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                TextButton(onClose) { Text(if (failed) "Schliessen" else "Abbrechen") }
                if (failed) TextButton(onTailscale) { Text("Tailscale öffnen") }
            }
        }
    }
}
