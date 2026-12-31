package app.meintailnet

import android.app.PendingIntent
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.RemoteViews
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import androidx.lifecycle.lifecycleScope
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

enum class WidgetKind(val title: String, val receiver: Class<out WidgetReceiver>, val size: DpSize) {
    TOGGLE("Ein/Aus", ToggleWidgetReceiver::class.java, DpSize(160.dp, 72.dp)),
    LIST("Geräteliste", DevicesWidgetReceiver::class.java, DpSize(330.dp, 180.dp)),
    NAS("NAS", NasWidgetReceiver::class.java, DpSize(330.dp, 120.dp)),
    SERVICES("Dienste", ServicesWidgetReceiver::class.java, DpSize(330.dp, 180.dp)),
    DEVICE("Gerät", DeviceWidgetReceiver::class.java, DpSize(92.dp, 108.dp));

    fun widget(cfg: WidgetConfig): GlanceAppWidget = when (this) {
        TOGGLE -> ToggleWidget(cfg)
        LIST -> DevicesWidget(cfg)
        NAS -> NasWidget(cfg)
        SERVICES -> ServicesWidget(cfg)
        DEVICE -> DeviceWidget(cfg)
    }
}

/** Gestaltet ein vorhandenes Widget oder legt ein neues auf den Startbildschirm. */
class WidgetConfigActivity : ComponentActivity() {
    private var error by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val isNew = id == AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        val kind = if (isNew) intent.getStringExtra("kind")?.let { k -> WidgetKind.entries.firstOrNull { it.name == k } }
        else AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.className?.let { c -> WidgetKind.entries.firstOrNull { it.receiver.name == c } }
        if (kind == null) return finish()
        val start = app.widgets.value[id] ?: WidgetConfig(device = intent.getStringExtra(EXTRA_DEVICE))
        setContent {
            val devices by app.repo.devices.collectAsState()
            val links by app.repo.links.collectAsState()
            AppTheme {
                WidgetEditor(kind, start, sortDevices(devices), links, isNew, error, ::finish) { cfg ->
                    if (isNew) pin(kind, cfg) else {
                        app.setWidget(id, cfg)
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                        finish()
                    }
                }
            }
        }
    }

    private fun pin(kind: WidgetKind, cfg: WidgetConfig) {
        val done = PendingIntent.getBroadcast(
            this, System.currentTimeMillis().toInt(),
            Intent(this, PinReceiver::class.java).putExtra("config", AppJson.encodeToString(cfg)),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT,
        )
        lifecycleScope.launch {
            val preview = try {
                Bundle().apply { putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, kind.widget(cfg).compose(this@WidgetConfigActivity, size = kind.size)) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            val m = AppWidgetManager.getInstance(this@WidgetConfigActivity)
            if (m.isRequestPinAppWidgetSupported && m.requestPinAppWidget(ComponentName(this@WidgetConfigActivity, kind.receiver), preview, done)) finish()
            else error = "Dein Startbildschirm nimmt hier keine Widgets an. Halte ihn lange gedrückt und wähle «Widgets» und «TailDeck»."
        }
    }

    companion object {
        fun add(ctx: Context, kind: WidgetKind, device: String?): Intent =
            Intent(ctx, WidgetConfigActivity::class.java).putExtra("kind", kind.name).putExtra(EXTRA_DEVICE, device)

        fun edit(ctx: Context, widget: Int): Intent =
            Intent(ctx, WidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
    }
}

/** Erhält nach dem Ablegen die Nummer des neuen Widgets und speichert seine Einstellungen. */
class PinReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val cfg = runCatching { AppJson.decodeFromString<WidgetConfig>(intent.getStringExtra("config")!!) }.getOrNull() ?: return
        context.app.setWidget(id, cfg)
    }
}

/** Zeichnet das echte Widget, darum stimmt die Vorschau immer. */
@Composable
private fun WidgetPreview(kind: WidgetKind, cfg: WidgetConfig) {
    val ctx = LocalContext.current
    val views by produceState<RemoteViews?>(null, kind, cfg) { value = kind.widget(cfg).compose(ctx, size = kind.size) }
    Box(Modifier.size(kind.size).semantics { contentDescription = "Vorschau" }) {
        AndroidView({ AppWidgetHostView(it) }, Modifier.fillMaxSize()) { host ->
            views?.let { v ->
                val view = v.apply(host.context, host)
                host.removeAllViews()
                host.addView(view)
            }
        }
        // Tippen in der Vorschau soll nichts auslösen.
        Box(Modifier.matchParentSize().pointerInput(Unit) {
            awaitEachGesture { awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
        })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServiceOptions(cfg: WidgetConfig, services: List<Link>, set: (WidgetConfig) -> Unit) {
    if (services.isEmpty()) Text("Noch keine Dienste. Öffne in TailDeck ein Gerät und wähle «Dienst hinzufügen».")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        services.distinctBy { it.url }.forEach { l ->
            val on = l.url !in cfg.hidden
            Chip(l.label, on) { set(cfg.copy(hidden = if (on) cfg.hidden + l.url else cfg.hidden - l.url)) }
        }
    }
    Toggle("Namen anzeigen", cfg.showLabel) { set(cfg.copy(showLabel = it)) }
    Text(
        "Ist Tailscale aus, wird es beim Antippen zuerst eingeschaltet.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WidgetEditor(
    kind: WidgetKind, start: WidgetConfig, devices: List<Device>, links: Map<String, List<Link>>,
    isNew: Boolean, error: String?, onClose: () -> Unit, onSave: (WidgetConfig) -> Unit,
) {
    var json by rememberSaveable { mutableStateOf(AppJson.encodeToString(start)) }
    val cfg = AppJson.decodeFromString<WidgetConfig>(json)
    fun set(c: WidgetConfig) { json = AppJson.encodeToString(c) }
    val services = allLinks(devices, links)

    Column(Modifier.fillMaxSize().imePadding()) {
        Box(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 236.dp), Alignment.Center) { WidgetPreview(kind, cfg) }
        Surface(Modifier.weight(1f), RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp), MaterialTheme.colorScheme.background) {
            Column(Modifier.navigationBarsPadding()) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp),
                ) {
                    Text(kind.title, style = MaterialTheme.typography.headlineSmall)
                    if (kind == WidgetKind.DEVICE) DeviceOptions(cfg, devices, links, ::set)
                    if (kind == WidgetKind.SERVICES) ServiceOptions(cfg, services, ::set)
                    if (kind == WidgetKind.LIST) Either("Mit Schalter", "Nur Liste", cfg.listOnly) { set(cfg.copy(listOnly = it)) }

                    Text("Design", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Preset.entries.forEach { p -> Chip(p.label, p.matches(cfg)) { set(p.on(cfg)) } }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Deckkraft", Modifier.weight(1f))
                        Text("${cfg.opacity}%", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Slider(
                        cfg.opacity.toFloat(), { set(cfg.copy(opacity = (it / 5).roundToInt() * 5)) },
                        Modifier.semantics { contentDescription = "Deckkraft" }, valueRange = 0f..100f,
                    )
                    Toggle("Orange als Akzent", cfg.orange) { set(cfg.copy(orange = it)) }
                }
                if (error != null) Text(error, Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth().padding(24.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    TextButton(onClose) { Text("Abbrechen") }
                    Button(
                        { onSave(cfg.copy(label = cfg.label.trim())) }, Modifier.weight(1f),
                        enabled = when (kind) {
                            WidgetKind.DEVICE -> cfg.device != null
                            WidgetKind.SERVICES -> services.isEmpty() || services.any { it.url !in cfg.hidden }
                            else -> true
                        },
                    ) { Text(if (isNew) "Auf den Startbildschirm" else "Speichern") }
                }
            }
        }
    }
}

@Composable
private fun DeviceOptions(cfg: WidgetConfig, devices: List<Device>, links: Map<String, List<Link>>, set: (WidgetConfig) -> Unit) {
    val ctx = LocalContext.current
    var uri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(PickVisualMedia()) { uri = it }
    LaunchedEffect(uri) {
        val u = uri ?: return@LaunchedEffect
        try {
            set(cfg.copy(image = WidgetImages.add(ctx, u)))
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            problem = "Dieses Bild lässt sich nicht öffnen. Wähle ein anderes."
        }
        uri = null
    }

    if (devices.isEmpty()) Text("Noch keine Geräte. Öffne zuerst TailDeck und verbinde dein Konto.")
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        devices.forEach { d -> Chip(d.shortName, d.key == cfg.device) { set(cfg.copy(device = d.key, tap = null)) } }
    }
    Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({ pick.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }) { Text(if (cfg.image == null) "Eigenes Bild wählen" else "Anderes Bild") }
        if (cfg.image != null) TextButton({ set(cfg.copy(image = null)) }) { Text("Bild entfernen") }
    }
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (cfg.image != null) Either("Zugeschnitten", "Ganzes Bild", !cfg.crop) { set(cfg.copy(crop = !it)) }
    Toggle("Name anzeigen", cfg.showLabel) { set(cfg.copy(showLabel = it)) }
    if (cfg.showLabel) OutlinedTextField(
        cfg.label, { set(cfg.copy(label = it.take(30))) }, Modifier.fillMaxWidth(), label = { Text("Eigener Name") },
        placeholder = { Text(devices.firstOrNull { it.key == cfg.device }?.shortName.orEmpty()) }, singleLine = true,
    )
    if (cfg.device == null) return
    val own = links[cfg.device].orEmpty()
    val target = cfg.target(own)
    Text("Beim Antippen", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
    Text(
        "Ist Tailscale aus, wird es zuerst eingeschaltet." + if (own.isEmpty()) " Lege beim Gerät einen Dienst an, um ihn direkt zu öffnen." else "",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column {
        own.forEach { l -> Choice(target == l.url, "${l.label} öffnen", l.url) { set(cfg.copy(tap = l.url)) } }
        Choice(target == TAP_SHOW, "Gerät in TailDeck zeigen") { set(cfg.copy(tap = TAP_SHOW)) }
        Choice(target == TAP_VPN, "Nur Tailscale einschalten") { set(cfg.copy(tap = TAP_VPN)) }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) =
    FilterChip(selected, onClick, { Text(text, Modifier.padding(vertical = 8.dp)) }, shape = CircleShape)

@Composable
private fun Toggle(text: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 52.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f))
    Switch(on, null)
}

@Composable
private fun Either(first: String, second: String, isSecond: Boolean, onChange: (Boolean) -> Unit) =
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(!isSecond, { onChange(false) }, SegmentedButtonDefaults.itemShape(0, 2), icon = {}) { Text(first) }
        SegmentedButton(isSecond, { onChange(true) }, SegmentedButtonDefaults.itemShape(1, 2), icon = {}) { Text(second) }
    }
