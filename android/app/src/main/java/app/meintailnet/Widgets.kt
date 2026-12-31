package app.meintailnet

import android.content.ClipData
import android.content.ClipboardManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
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

/** Räumt die Einstellungen auf, wenn ein Widget vom Startbildschirm entfernt wird. */
abstract class WidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        context.app.removeWidgets(appWidgetIds.toSet())
    }
}

class ToggleWidgetReceiver : WidgetReceiver() { override val glanceAppWidget = ToggleWidget() }
class DevicesWidgetReceiver : WidgetReceiver() { override val glanceAppWidget = DevicesWidget() }
class NasWidgetReceiver : WidgetReceiver() {
    override val glanceAppWidget = NasWidget()

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        LiveService.sync(context)
    }
}
class ServicesWidgetReceiver : WidgetReceiver() { override val glanceAppWidget = ServicesWidget() }
class DeviceWidgetReceiver : WidgetReceiver() { override val glanceAppWidget = DeviceWidget() }

private class Look(
    /** Fläche mit Verlauf, nur bei voller Deckkraft. */
    val gradient: Int?, val fill: ColorProvider?,
    val text: ColorProvider, val muted: ColorProvider, val accent: ColorProvider, val off: ColorProvider, val line: ColorProvider,
)

/** «TailDeck» folgt der Darstellung der App, die anderen Farben sind fest. */
private fun look(cfg: WidgetConfig, night: Int): Look {
    val mode = when (cfg.base) { Base.TAILDECK -> night; Base.BLACK -> NightMode.DARK; Base.LIGHT -> NightMode.LIGHT }
    val plain = cfg.base != Base.TAILDECK
    fun pick(light: Long, dark: Long, alpha: Float = 1f): ColorProvider {
        val l = Color(light).let { it.copy(it.alpha * alpha) }
        val d = Color(dark).let { it.copy(it.alpha * alpha) }
        return when (mode) { NightMode.DARK -> ColorProvider(d, d); NightMode.LIGHT -> ColorProvider(l, l); else -> ColorProvider(l, d) }
    }
    val alpha = cfg.opacity.coerceIn(0, 100) / 100f
    val text = if (plain) pick(0xFF111111, 0xFFFFFFFF) else pick(0xFF2A2235, 0xFFF4F0F8)
    return Look(
        if (plain || cfg.opacity < 100) null
        else when (mode) { NightMode.DARK -> R.drawable.widget_dark; NightMode.LIGHT -> R.drawable.widget_light; else -> R.drawable.widget_auto },
        if (cfg.opacity <= 0) null else if (plain) pick(0xFFFFFFFF, 0xFF000000, alpha) else pick(0xFFF6F1FA, 0xFF382F46, alpha),
        text,
        if (plain) pick(0xB3111111, 0xB3FFFFFF) else pick(0xFF63586F, 0xFFC2B8CE),
        if (cfg.orange) pick(0xFFBF3F12, 0xFFFF8157) else text,
        // Deckend, weil Android durchsichtige Farben auf Symbolen mit deren Weiss mischt.
        if (plain) pick(0xFF8A8A8A, 0xFF8A8A8A) else pick(0xFF63586F, 0xFFC2B8CE),
        if (plain) pick(0x26000000, 0x33FFFFFF) else pick(0xFFD5CADF, 0xFF5A4F69),
    )
}

private fun GlanceModifier.surface(l: Look) = when {
    l.gradient != null -> background(ImageProvider(l.gradient))
    l.fill != null -> background(l.fill)
    else -> this
}.cornerRadius(28.dp)

private val Thin = FontFamily("sans-serif-light")

private fun idOf(ctx: Context, id: GlanceId) = runCatching { GlanceAppWidgetManager(ctx).getAppWidgetId(id) }.getOrDefault(0)

/** [preview] zeigt Einstellungen, die noch nicht gespeichert sind. */
@Composable
private fun config(app: App, id: Int, preview: WidgetConfig?): WidgetConfig {
    val all by app.widgets.collectAsState()
    return preview ?: all[id] ?: WidgetConfig()
}

class ToggleWidget(private val preview: WidgetConfig? = null) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(57.dp, 57.dp), DpSize(140.dp, 57.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.app
        app.vpn.value = Vpn.read(app)
        provideContent {
            val vpn by app.vpn.collectAsState()
            val pending by app.pending.collectAsState()
            val night by app.night.collectAsState()
            ToggleContent(vpn.on, pending, look(config(app, idOf(context, id), preview), night))
        }
    }
}

@Composable
private fun ToggleContent(on: Boolean, pending: Boolean?, l: Look) {
    val label = when (pending) { true -> "Verbinde…"; false -> "Trenne…"; null -> if (on) "Verbunden" else "Getrennt" }
    Row(
        GlanceModifier.fillMaxSize().surface(l).padding(horizontal = 12.dp)
            .clickable(actionStartActivity<ToggleActivity>())
            .semantics { contentDescription = "Tailscale $label, tippen zum Umschalten" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            ImageProvider(R.drawable.ic_power), null, GlanceModifier.size(30.dp),
            colorFilter = ColorFilter.tint(if (pending ?: on) l.accent else l.off),
        )
        if (LocalSize.current.width >= 140.dp) {
            Spacer(GlanceModifier.width(10.dp))
            Text(label, style = TextStyle(color = l.text, fontSize = 17.sp, fontFamily = Thin), maxLines = 1)
        }
    }
}

/** Ein Gerät wie ein App-Symbol, mit eigenem Bild. Antippen schaltet Tailscale bei Bedarf zuerst ein. */
class DeviceWidget(private val preview: WidgetConfig? = null) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.app
        val widget = idOf(context, id)
        provideContent {
            val devices by app.repo.devices.collectAsState()
            val night by app.night.collectAsState()
            val cfg = config(app, widget, preview)
            val image = remember(cfg.image) { WidgetImages.load(app, cfg.image) }
            DeviceContent(widget, cfg, devices.firstOrNull { it.key == cfg.device }, image, look(cfg, night))
        }
    }
}

@Composable
private fun DeviceContent(widget: Int, cfg: WidgetConfig, d: Device?, image: Bitmap?, l: Look) {
    val size = LocalSize.current
    val set = cfg.device != null
    val label = if (set) cfg.title(d) else "Gerät wählen"
    val withLabel = (cfg.showLabel || !set) && label.isNotEmpty() && size.height >= 64.dp
    val pad = if (cfg.opacity > 0) 9.dp else 2.dp
    val side = minOf(size.width - pad * 2, size.height - pad * 2 - (if (withLabel) 22.dp else 0.dp), 160.dp).coerceAtLeast(24.dp)
    val online = d?.isOnline() == true
    Column(
        GlanceModifier.fillMaxSize().surface(l)
            .clickable(actionStartActivity(OpenDeviceActivity.intent(LocalContext.current, widget)))
            .semantics { contentDescription = if (set) "$label, ${if (online) "online" else "offline"}, öffnen" else label },
        Alignment.CenterVertically, Alignment.CenterHorizontally,
    ) {
        Box(GlanceModifier.size(side), Alignment.Center) {
            if (image != null) Image(
                ImageProvider(image), null, GlanceModifier.size(side).cornerRadius(if (cfg.crop) side * 0.28f else 0.dp),
                contentScale = if (cfg.crop) ContentScale.Crop else ContentScale.Fit,
            ) else Image(
                ImageProvider(if (set) deviceIcon(d) else R.drawable.ic_add), null, GlanceModifier.size(side * 0.68f),
                colorFilter = ColorFilter.tint(l.text),
            )
        }
        if (withLabel) Row(GlanceModifier.height(22.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (set) {
                Image(
                    ImageProvider(if (online) R.drawable.ic_dot else R.drawable.ic_ring), null, GlanceModifier.size(12.dp),
                    colorFilter = ColorFilter.tint(if (online) l.accent else l.off),
                )
                Spacer(GlanceModifier.width(2.dp))
            }
            Text(label, style = TextStyle(color = l.text, fontSize = 12.sp), maxLines = 1)
        }
    }
}

fun deviceIcon(d: Device?) = when (d?.os?.lowercase()) {
    "android", "ios" -> R.drawable.ic_phone
    "windows", "macos" -> R.drawable.ic_computer
    else -> R.drawable.ic_server
}

class DevicesWidget(private val preview: WidgetConfig? = null) : GlanceAppWidget() {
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
            val cfg = config(app, idOf(context, id), preview)
            DevicesContent(pending ?: vpn.on, sortDevices(devices), ready, cfg.listOnly, look(cfg, night))
        }
    }
}

private val IP = ActionParameters.Key<String>("ip")

/** Aufbau wie die Karte in der App: links Anzahl und Schalter, rechts die Geräte. */
@Composable
private fun DevicesContent(on: Boolean, devices: List<Device>, ready: Boolean, listOnly: Boolean, l: Look) {
    Row(
        GlanceModifier.fillMaxSize().surface(l).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!listOnly) Column(GlanceModifier.width(96.dp).fillMaxHeight(), Alignment.CenterVertically, Alignment.CenterHorizontally) {
            Column(GlanceModifier.clickable(actionStartActivity<MainActivity>()), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${devices.count { it.isOnline() }}", style = TextStyle(color = l.text, fontSize = 44.sp, fontFamily = Thin))
                Text("online", style = TextStyle(color = l.muted, fontSize = 13.sp))
            }
            Box(
                GlanceModifier.size(48.dp).cornerRadius(24.dp).clickable(actionStartActivity<ToggleActivity>()), Alignment.Center,
            ) {
                Image(
                    ImageProvider(R.drawable.ic_power), if (on) "Tailscale trennen" else "Tailscale verbinden",
                    GlanceModifier.size(28.dp), colorFilter = ColorFilter.tint(if (on) l.accent else l.off),
                )
            }
        }
        if (!listOnly) Spacer(GlanceModifier.width(1.dp).fillMaxHeight().background(l.line))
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
                    val click = GlanceModifier.fillMaxWidth()
                            .clickable(actionRunCallback<CopyIpAction>(actionParametersOf(IP to d.ipv4.orEmpty())))
                            .semantics { contentDescription = "${d.shortName}, ${if (online) "online" else "offline"}, ${d.ipv4.orEmpty()}, tippen kopiert die IP" }
                    if (listOnly) Row(click.padding(horizontal = 18.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            d.shortName, GlanceModifier.defaultWeight(), maxLines = 1,
                            style = TextStyle(color = if (online) l.text else l.off, fontSize = 16.sp, fontFamily = Thin),
                        )
                        Spacer(GlanceModifier.width(10.dp))
                        Text(d.ipv4.orEmpty(), style = TextStyle(color = if (online) l.accent else l.off, fontSize = 13.sp), maxLines = 1)
                    } else Column(click.padding(horizontal = 16.dp, vertical = 5.dp)) {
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

/** Letzte Messung des NAS. [LiveService] erneuert sie alle paar Sekunden, sonst der SyncWorker oder der Pfeil. */
class NasWidget(private val preview: WidgetConfig? = null) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.app
        provideContent {
            val nas by app.nas.state.collectAsState()
            val night by app.night.collectAsState()
            NasContent(nas, look(config(app, idOf(context, id), preview), night))
        }
    }
}

@Composable
private fun NasContent(n: NasState, l: Look) {
    val s = n.status
    val open = actionStartActivity(MainActivity.showNas(LocalContext.current))
    if (s == null) {
        Box(GlanceModifier.fillMaxSize().surface(l).padding(16.dp).clickable(open), Alignment.Center) {
            Text(if (n.login) "Noch keine Werte" else "App öffnen und NAS verbinden", style = TextStyle(color = l.muted, fontSize = 15.sp, fontFamily = Thin))
        }
        return
    }
    val cells = listOfNotNull(
        Triple("CPU", "${s.cpu}%", s.cpu), Triple("RAM", "${s.ram}%", s.ram),
        s.space.maxOfOrNull { it.percent }?.let { Triple("Speicher", "$it%", it) },
        s.degrees?.let { Triple("Temperatur", "$it°", null) },
    )
    val size = LocalSize.current
    val rows = if (size.width < 220.dp) cells.chunked(2) else listOf(cells)
    Column(GlanceModifier.fillMaxSize().surface(l).padding(horizontal = 16.dp, vertical = 10.dp).clickable(open), Alignment.CenterVertically) {
        // Auf niedrigen Widgets haben nur die Werte Platz.
        if (size.height >= (if (rows.size > 1) 150.dp else 100.dp)) Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(n.name, GlanceModifier.defaultWeight(), style = TextStyle(color = l.muted, fontSize = 13.sp), maxLines = 1)
            Text(clock(s.time), style = TextStyle(color = l.muted, fontSize = 13.sp), maxLines = 1)
            Image(
                ImageProvider(R.drawable.ic_refresh), "Aktualisieren", GlanceModifier.size(36.dp).padding(9.dp).clickable(actionRunCallback<RefreshNasAction>()),
                colorFilter = ColorFilter.tint(l.text),
            )
        }
        rows.forEach { row ->
            Row(GlanceModifier.fillMaxWidth()) {
                row.forEachIndexed { i, (label, value, percent) ->
                    if (i > 0) Spacer(GlanceModifier.width(14.dp))
                    Column(GlanceModifier.defaultWeight().semantics { contentDescription = "$label $value" }) {
                        Text(value, style = TextStyle(color = l.text, fontSize = 26.sp, fontFamily = Thin), maxLines = 1)
                        Text(label, style = TextStyle(color = l.muted, fontSize = 12.sp), maxLines = 1)
                        if (percent != null) {
                            Spacer(GlanceModifier.height(5.dp))
                            LinearProgressIndicator(percent / 100f, GlanceModifier.fillMaxWidth().height(4.dp).cornerRadius(2.dp), l.accent, l.line)
                        }
                    }
                }
            }
        }
    }
}

/** Eigene Dienste wie App-Symbole. Antippen schaltet Tailscale bei Bedarf zuerst ein. */
class ServicesWidget(private val preview: WidgetConfig? = null) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.app
        app.vpn.value = Vpn.read(app)
        app.services.loadIcons(app.repo.links.value.values.flatten())
        provideContent {
            val devices by app.repo.devices.collectAsState()
            val links by app.repo.links.collectAsState()
            val vpn by app.vpn.collectAsState()
            val up by app.services.up.collectAsState()
            val icons by app.services.icons.collectAsState()
            val night by app.night.collectAsState()
            val cfg = config(app, idOf(context, id), preview)
            val list = allLinks(sortDevices(devices), links).filter { it.url !in cfg.hidden }
            ServicesContent(list, if (vpn.on) up else emptyMap(), icons, cfg.showLabel, look(cfg, night))
        }
    }
}

@Composable
private fun ServicesContent(list: List<Link>, up: Map<String, Boolean>, icons: Map<String, Bitmap>, labels: Boolean, l: Look) {
    if (list.isEmpty()) {
        Box(GlanceModifier.fillMaxSize().surface(l).padding(16.dp).clickable(actionStartActivity<MainActivity>()), Alignment.Center) {
            Text("App öffnen und Dienst hinzufügen", style = TextStyle(color = l.muted, fontSize = 15.sp, fontFamily = Thin))
        }
        return
    }
    val size = LocalSize.current
    // Auf niedrigen Widgets haben nur die Symbole Platz.
    val withLabel = labels && size.height >= 90.dp
    val cell = if (withLabel) 78.dp else 58.dp
    val columns = ((size.width - 16.dp) / 72.dp).toInt().coerceIn(1, 8).coerceAtMost(list.size)
    val rows = list.chunked(columns)
    Column(GlanceModifier.fillMaxSize().surface(l).padding(horizontal = 8.dp, vertical = 2.dp), Alignment.CenterVertically, Alignment.CenterHorizontally) {
        if (rows.size <= 8 && cell * rows.size <= size.height - 4.dp) rows.forEach { ServiceRow(it, columns, cell, up, icons, withLabel, l) }
        else LazyColumn(GlanceModifier.fillMaxSize()) { items(rows) { ServiceRow(it, columns, cell, up, icons, withLabel, l) } }
    }
}

@Composable
private fun ServiceRow(row: List<Link>, columns: Int, cell: Dp, up: Map<String, Boolean>, icons: Map<String, Bitmap>, withLabel: Boolean, l: Look) {
    val ctx = LocalContext.current
    Row(GlanceModifier.fillMaxWidth().height(cell)) {
        row.forEach { link ->
            val on = up[link.url]
            val state = when (on) { true -> ", erreichbar"; false -> ", nicht erreichbar"; null -> "" }
            Column(
                GlanceModifier.defaultWeight().fillMaxHeight().clickable(actionStartActivity(OpenDeviceActivity.service(ctx, link)))
                    .semantics { contentDescription = "${link.label}$state, öffnen" },
                Alignment.CenterVertically, Alignment.CenterHorizontally,
            ) {
                Box(GlanceModifier.size(54.dp), Alignment.TopEnd) {
                    Box(GlanceModifier.size(54.dp), Alignment.Center) {
                        Box(GlanceModifier.size(46.dp).background(l.line).cornerRadius(14.dp), Alignment.Center) {
                            val icon = icons[link.url]
                            if (icon != null) Image(ImageProvider(icon), null, GlanceModifier.size(30.dp))
                            else Text(link.label.trim().take(1).uppercase(), style = TextStyle(color = l.text, fontSize = 21.sp, fontFamily = Thin))
                        }
                    }
                    if (on != null) Image(
                        ImageProvider(if (on) R.drawable.ic_dot else R.drawable.ic_ring), null, GlanceModifier.size(14.dp),
                        colorFilter = ColorFilter.tint(if (on) l.accent else l.off),
                    )
                }
                if (withLabel) Text(link.label, GlanceModifier.padding(horizontal = 2.dp), style = TextStyle(color = if (on == false) l.muted else l.text, fontSize = 12.sp), maxLines = 1)
            }
        }
        repeat(columns - row.size) { Spacer(GlanceModifier.defaultWeight()) }
    }
}

private fun clock(time: Long): String =
    java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(time))

class RefreshNasAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val app = context.app
        LiveService.sync(app)
        if (app.nas.poll() == null) app.nas.state.value.error?.let { text ->
            withContext(Dispatchers.Main) { Toast.makeText(app, text, Toast.LENGTH_SHORT).show() }
        }
        NasWidget().updateAll(app)
    }
}

class CopyIpAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val ip = parameters[IP]?.takeIf { it.isNotEmpty() } ?: return
        withContext(Dispatchers.Main) { copyText(context, "IP", ip) }
    }
}
