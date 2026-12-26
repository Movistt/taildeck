package app.meintailnet

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontFamily
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun copyText(ctx: Context, label: String, text: String) {
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    // Ab Android 13 zeigt das System selbst eine Bestätigung.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "$label kopiert", Toast.LENGTH_SHORT).show()
}

class ToggleWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = ToggleWidget()
}

class DevicesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = DevicesWidget()
}

/** Gleiche Farben wie in der App. «Auto» folgt der Darstellung des Handys. */
private class Look(val background: Int, val text: ColorProvider, val muted: ColorProvider, val accent: ColorProvider, val line: ColorProvider)

private fun look(mode: Int): Look {
    fun pick(light: Long, dark: Long): ColorProvider = when (mode) {
        NightMode.DARK -> ColorProvider(Color(dark), Color(dark))
        NightMode.LIGHT -> ColorProvider(Color(light), Color(light))
        else -> ColorProvider(Color(light), Color(dark))
    }
    return Look(
        when (mode) { NightMode.DARK -> R.drawable.widget_dark; NightMode.LIGHT -> R.drawable.widget_light; else -> R.drawable.widget_auto },
        pick(0xFF2A2235, 0xFFF4F0F8), pick(0xFF63586F, 0xFFC2B8CE), pick(0xFFBF3F12, 0xFFFF8157), pick(0xFFD5CADF, 0xFF5A4F69),
    )
}

private val Thin = FontFamily("sans-serif-light")

class ToggleWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(57.dp, 57.dp), DpSize(140.dp, 57.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.app
        app.vpn.value = Vpn.read(app)
        provideContent {
            val vpn by app.vpn.collectAsState()
            val pending by app.pending.collectAsState()
            val night by app.night.collectAsState()
            ToggleContent(vpn.on, pending, look(night))
        }
    }
}

@Composable
private fun ToggleContent(on: Boolean, pending: Boolean?, l: Look) {
    val label = when (pending) { true -> "Verbinde…"; false -> "Trenne…"; null -> if (on) "Verbunden" else "Getrennt" }
    Row(
        GlanceModifier.fillMaxSize().background(ImageProvider(l.background)).cornerRadius(28.dp).padding(horizontal = 12.dp)
            .clickable(actionStartActivity<ToggleActivity>())
            .semantics { contentDescription = "Tailscale $label, tippen zum Umschalten" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            ImageProvider(R.drawable.ic_power), null, GlanceModifier.size(30.dp),
            colorFilter = ColorFilter.tint(if (pending ?: on) l.accent else l.muted),
        )
        if (LocalSize.current.width >= 140.dp) {
            Spacer(GlanceModifier.width(10.dp))
            Text(label, style = TextStyle(color = l.text, fontSize = 17.sp, fontFamily = Thin), maxLines = 1)
        }
    }
}

class DevicesWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.app
        app.vpn.value = Vpn.read(app)
        provideContent {
            val vpn by app.vpn.collectAsState()
            val pending by app.pending.collectAsState()
            val devices by app.repo.devices.collectAsState()
            val ready by app.repo.hasToken.collectAsState()
            val night by app.night.collectAsState()
            DevicesContent(pending ?: vpn.on, sortDevices(devices), ready, look(night))
        }
    }
}

private val IP = ActionParameters.Key<String>("ip")

/** Aufbau wie die Karte in der App: links Anzahl und Schalter, rechts die Geräte. */
@Composable
private fun DevicesContent(on: Boolean, devices: List<Device>, ready: Boolean, l: Look) {
    Row(
        GlanceModifier.fillMaxSize().background(ImageProvider(l.background)).cornerRadius(28.dp).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(GlanceModifier.width(96.dp).fillMaxHeight(), Alignment.CenterVertically, Alignment.CenterHorizontally) {
            Column(GlanceModifier.clickable(actionStartActivity<MainActivity>()), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${devices.count { it.isOnline() }}", style = TextStyle(color = l.text, fontSize = 44.sp, fontFamily = Thin))
                Text("online", style = TextStyle(color = l.muted, fontSize = 13.sp))
            }
            Box(
                GlanceModifier.size(48.dp).cornerRadius(24.dp).clickable(actionStartActivity<ToggleActivity>()), Alignment.Center,
            ) {
                Image(
                    ImageProvider(R.drawable.ic_power), if (on) "Tailscale trennen" else "Tailscale verbinden",
                    GlanceModifier.size(28.dp), colorFilter = ColorFilter.tint(if (on) l.accent else l.muted),
                )
            }
        }
        Spacer(GlanceModifier.width(1.dp).fillMaxHeight().background(l.line))
        if (!ready || devices.isEmpty()) {
            Box(GlanceModifier.defaultWeight().fillMaxHeight().padding(16.dp).clickable(actionStartActivity<MainActivity>()), Alignment.Center) {
                Text(
                    if (ready) "Noch keine Geräte" else "App öffnen und einrichten",
                    style = TextStyle(color = l.muted, fontSize = 15.sp, fontFamily = Thin),
                )
            }
        } else {
            LazyColumn(GlanceModifier.defaultWeight().fillMaxHeight()) {
                items(devices) { d ->
                    val online = d.isOnline()
                    Column(
                        GlanceModifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)
                            .clickable(actionRunCallback<CopyIpAction>(actionParametersOf(IP to d.ipv4.orEmpty())))
                            .semantics { contentDescription = "${d.shortName}, ${if (online) "online" else "offline"}, ${d.ipv4.orEmpty()}, tippen kopiert die IP" },
                    ) {
                        Text(
                            d.shortName, maxLines = 1,
                            style = TextStyle(color = if (online) l.text else l.muted, fontSize = 17.sp, fontFamily = Thin),
                        )
                        Text(
                            if (online) d.ipv4.orEmpty() else "${d.ipv4.orEmpty()}  offline", maxLines = 1,
                            style = TextStyle(color = if (online) l.accent else l.muted, fontSize = 13.sp),
                        )
                    }
                }
            }
        }
    }
}

class CopyIpAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val ip = parameters[IP]?.takeIf { it.isNotEmpty() } ?: return
        withContext(Dispatchers.Main) { copyText(context, "IP", ip) }
    }
}
