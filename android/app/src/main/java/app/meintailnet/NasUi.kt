package app.meintailnet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.delay

@Composable
fun NasTab(s: UiState, a: Actions) {
    val n = s.nas
    val c = MaterialTheme.colorScheme
    var login by rememberSaveable { mutableStateOf(false) }
    var forget by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var power by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val owner = LocalLifecycleOwner.current
    val actions by rememberUpdatedState(a)
    // Gemessen wird nur, solange dieser Bereich sichtbar ist.
    if (n.login && !n.blocked) LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { actions.pollNas(); delay(4_000) } }
    }
    var working by remember { mutableStateOf(false) }
    LaunchedEffect(n.busy) {
        if (working && !n.busy && n.problem == null) login = false
        working = n.busy
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!n.login) item {
            Panel {
                Text("NAS verbinden", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Zeigt CPU, RAM, Netzwerk, Temperatur und Container deines Synology-NAS. Auf dem NAS musst du nichts installieren.",
                    Modifier.padding(top = 8.dp, bottom = 16.dp), color = c.onSurfaceVariant,
                )
                Button({ login = true }) { Text("Verbinden") }
            }
        } else {
            n.power?.let { p -> item { Text(p, Modifier.padding(horizontal = 28.dp), color = c.primary) } }
            n.error?.let { e ->
                item {
                    Column(Modifier.padding(horizontal = 28.dp)) {
                        Text(e, color = c.error, style = MaterialTheme.typography.bodyMedium)
                        if (n.blocked) TextButton({ login = true }) { Text("Neu anmelden") }
                    }
                }
            }
            val v = n.status
            if (v == null) { if (n.error == null && n.power == null) item { Text("Verbinde mit dem NAS…", Modifier.padding(horizontal = 28.dp), color = c.onSurfaceVariant) } }
            else values(n, v) { open = it }
            item { Settings(n, a, { login = true }, { forget = true }, { power = it }) }
        }
    }
    if (login) NasLoginDialog(s, a) { login = false; a.closeNasLogin() }
    if (forget) Confirm("Verbindung zum NAS löschen?", "TailDeck vergisst Benutzer und Passwort. Auf dem NAS ändert sich nichts.", "Löschen", { forget = false }, a::forgetNas)
    n.status?.containers?.firstOrNull { it.name == open }?.let { x -> ContainerDialog(x, a) { open = null } }
    power?.let { restart ->
        if (restart) Confirm("NAS neu starten?", "Alle Dienste und offenen Dateien auf dem NAS werden unterbrochen. Nach ein paar Minuten ist es wieder da.", "Neu starten", { power = null }) { a.powerNas(true) }
        else Confirm("NAS herunterfahren?", "Einschalten kannst du es danach nur am Gerät selbst, nicht von unterwegs.", "Herunterfahren", { power = null }) { a.powerNas(false) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.values(n: NasState, v: NasStatus, onContainer: (String) -> Unit) {
    item {
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(n.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(v.model.ifEmpty { "Synology" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                v.degrees?.let { t -> Column(horizontalAlignment = Alignment.End) {
                    Text("$t °C", style = MaterialTheme.typography.titleLarge, color = if (v.tooHot) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    Text(if (v.tooHot) "Zu heiss" else if (v.disks.any { it.temp != null }) "Wärmste Platte" else "Temperatur", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } }
            }
            v.space.forEach { Text("${it.name} ist zu ${it.percent}% belegt", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    item {
        val gb = v.ramTotal / 1073741824.0
        Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
            Chart("CPU", null, n.history, v.time, listOf(Series("CPU", first()) { it.cpu.toFloat() }), 100f, Modifier.weight(1f)) { "${it.toInt()}%" }
            Chart("RAM", if (gb > 0) "${Math.round(gb)} GB" else null, n.history, v.time, listOf(Series("RAM", first()) { it.ram.toFloat() }), 100f, Modifier.weight(1f)) { "${it.toInt()}%" }
        }
    }
    item {
        Chart("Netzwerk", null, n.history, v.time, listOf(Series("Empfangen", first()) { it.rx.toFloat() }, Series("Gesendet", second()) { it.tx.toFloat() }), null, Modifier.padding(horizontal = 20.dp)) { rateText(it.toLong()) }
    }
    if (v.disks.isNotEmpty()) item {
        Header("Festplatten")
        Group { v.disks.forEach { DiskRow(it) } }
    }
    item {
        Header("Container")
        val list = v.containers
        if (list.isNullOrEmpty()) Text(
            if (list == null) "Container Manager ist auf diesem NAS nicht installiert oder für dieses Konto gesperrt." else "Noch keine Container",
            Modifier.padding(horizontal = 28.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        ) else Group { list.forEach { ContainerRow(it, it.name in n.working) { onContainer(it.name) } } }
    }
}

@Composable
private fun DiskRow(d: NasDisk) = Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.weight(1f).padding(end = 16.dp)) {
        Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(d.trouble ?: ("In Ordnung" + (d.life?.let { ", $it% Lebensdauer übrig" } ?: "")), style = MaterialTheme.typography.bodySmall, color = if (d.trouble != null) c.error else c.onSurfaceVariant)
    }
    d.temp?.let { Text("$it °C", style = MaterialTheme.typography.bodyMedium, color = if (d.hot) c.error else c.onSurfaceVariant) }
}

@Composable
private fun ContainerDialog(x: NasContainer, a: Actions, onClose: () -> Unit) = AlertDialog(
    onClose, title = { Text(x.name) },
    text = {
        Column {
            Text(if (x.running) "Beim Neustart ist der Container kurz nicht erreichbar. Gestoppt bleibt er aus, bis du ihn wieder startest." else "Der Container ist gestoppt.", Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyMedium)
            if (x.running) {
                ActionLine("Neu starten") { a.container(x.name, ContainerCommand.RESTART); onClose() }
                ActionLine("Stoppen", danger = true) { a.container(x.name, ContainerCommand.STOP); onClose() }
            } else ActionLine("Starten") { a.container(x.name, ContainerCommand.START); onClose() }
        }
    },
    confirmButton = {}, dismissButton = { TextButton(onClose) { Text("Schliessen") } },
)

@Composable
private fun ContainerRow(x: NasContainer, working: Boolean, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(enabled = !working, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
    val c = MaterialTheme.colorScheme
    Dot(x.running)
    Text(x.name, Modifier.weight(1f).padding(horizontal = 16.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (x.running) c.onSurface else c.onSurfaceVariant)
    val use = listOfNotNull(x.cpu?.let { "${Math.round(it)}%" }, x.memory?.takeIf { it > 0 }?.let { "${it / 1_048_576} MB" })
    Text(
        if (working) "Moment…" else if (x.running) use.joinToString("   ") else "Gestoppt",
        style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
    )
}

@Composable
internal fun SwitchLine(title: String, text: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(title, color = MaterialTheme.colorScheme.onSurface)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(on, null)
}

@Composable
private fun Settings(n: NasState, a: Actions, onLogin: () -> Unit, onForget: () -> Unit, onPower: (Boolean) -> Unit) = Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 8.dp)) {
    val c = MaterialTheme.colorScheme
    SwitchLine("Live-Widget", "Erneuert das NAS-Widget alle 5 Sekunden, solange der Bildschirm an ist. Android zeigt dafür eine dauernde Benachrichtigung.", n.live, a::liveNas)
    SwitchLine("Bei Problemen melden", "Kranke oder heisse Festplatten, voller Speicher, hohe Last und gestoppte Container. Mit dem Live-Widget sofort bei eingeschaltetem Bildschirm, sonst etwa alle 15 Minuten.", n.warn) { a.warnNas(it, n.limit) }
    if (n.warn) {
        Text("CPU, RAM und Speicher ab", Modifier.padding(top = 12.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            listOf(80, 90, 95).forEachIndexed { i, v -> SegmentedButton(n.limit == v, { a.warnNas(true, v) }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text("$v%") } }
        }
    }
    ActionLine("Als Widget hinzufügen") { a.addWidget(WidgetKind.NAS) }
    ActionLine("NAS neu starten") { onPower(true) }
    ActionLine("NAS herunterfahren", danger = true) { onPower(false) }
    ActionLine("Neu anmelden", onClick = onLogin)
    ActionLine("Verbindung zum NAS löschen", danger = true, onClick = onForget)
}

@Composable
private fun Panel(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) =
    Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().panel().padding(20.dp), content = content)

// Geprüft auf Farbenblindheit und Kontrast zu den Flächen der App.
@Composable private fun first() = if (dark()) Color(0xFFF0703F) else Color(0xFFBF3F12)
@Composable private fun second() = if (dark()) Color(0xFF4C9BE8) else Color(0xFF2F6FD0)
@Composable private fun dark() = MaterialTheme.colorScheme.background.luminance() < 0.5f

private class Series(val label: String, val color: Color, val value: (NasSample) -> Float)

private val Clock = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

/** Verlauf der letzten fünf Minuten. Gedrückt halten und ziehen zeigt einen früheren Wert. */
@Composable
private fun Chart(title: String, note: String?, points: List<NasSample>, now: Long, series: List<Series>, max: Float?, modifier: Modifier, format: (Float) -> String) {
    val c = MaterialTheme.colorScheme
    var at by remember { mutableStateOf<Float?>(null) }
    val data by rememberUpdatedState(points)
    val span = NasMonitor.HISTORY_MS
    val shown = at?.let { x -> val t = now - span + x * span; data.minByOrNull { abs(it.time - t) } } ?: points.lastOrNull()
    Column(modifier.fillMaxWidth().panel().padding(20.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(if (at != null && shown != null) Clock.format(Instant.ofEpochMilli(shown.time)) else note.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
        Row(Modifier.padding(top = 4.dp, bottom = 12.dp), Arrangement.spacedBy(28.dp)) {
            series.forEach { x ->
                Column {
                    if (series.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(14.dp, 3.dp).background(x.color, CircleShape))
                        Text(x.label, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    }
                    Text(shown?.let { format(x.value(it)) } ?: "–", style = if (series.size > 1) MaterialTheme.typography.titleLarge else MaterialTheme.typography.displayLarge.copy(fontSize = if (LocalConfiguration.current.screenWidthDp < 380) 36.sp else 44.sp, lineHeight = 48.sp), maxLines = 1)
                }
            }
        }
        val grid = c.outlineVariant
        Canvas(
            Modifier.fillMaxWidth().height(72.dp)
                .semantics { contentDescription = "Verlauf $title, letzte fünf Minuten" }
                .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        { at = (it.x / size.width).coerceIn(0f, 1f) }, { at = null }, { at = null },
                    ) { e, _ -> at = (e.position.x / size.width).coerceIn(0f, 1f) }
                },
        ) {
            val top = max ?: maxOf(series.maxOf { x -> points.maxOfOrNull { x.value(it) } ?: 0f } * 1.15f, 10_000f)
            fun pos(p: NasSample, v: Float) = Offset((p.time - (now - span)).toFloat() / span * size.width, size.height - (v / top).coerceIn(0f, 1f) * (size.height - 4.dp.toPx()) - 1.dp.toPx())
            drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            drawLine(grid.copy(alpha = 0.5f), Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
            series.forEach { x ->
                // Pausen bleiben als Lücke sichtbar.
                val parts = mutableListOf<MutableList<Offset>>()
                points.forEachIndexed { i, p ->
                    if (i == 0 || p.time - points[i - 1].time > 20_000) parts += mutableListOf<Offset>()
                    parts.last() += pos(p, x.value(p))
                }
                parts.forEach { part ->
                    if (part.size == 1) { drawCircle(x.color, 3.dp.toPx(), part[0]); return@forEach }
                    val line = Path().apply { part.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
                    val area = Path().apply { addPath(line); lineTo(part.last().x, size.height); lineTo(part.first().x, size.height); close() }
                    drawPath(area, x.color, alpha = 0.12f)
                    drawPath(line, x.color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            if (at != null && shown != null) {
                val x = pos(shown, 0f).x
                drawLine(c.onSurfaceVariant, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                series.forEach { drawCircle(it.color, 5.dp.toPx(), pos(shown, it.value(shown))) }
            }
        }
    }
}

@Composable
fun NasLoginDialog(s: UiState, a: Actions, onClose: () -> Unit) {
    val list = remember(s.devices) { s.devices.filter { it.ipv4 != null } }
    var key by rememberSaveable {
        mutableStateOf(
            (list.firstOrNull { it.key == s.nas.key } ?: list.firstOrNull { Regex("nas|syno|diskstation|^ds\\d", RegexOption.IGNORE_CASE).containsMatchIn(it.shortName) }
                ?: list.firstOrNull { it.os.equals("linux", true) })?.key
        )
    }
    var user by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("5000") }
    var otp by rememberSaveable { mutableStateOf("") }
    val device = list.firstOrNull { it.key == key }
    val number = port.toIntOrNull()?.takeIf { it in 1..65535 }
    AlertDialog(
        onClose, title = { Text("NAS verbinden") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                Text(
                    "Nimm ein DSM-Konto aus der Gruppe «administrators», nur diese dürfen die Auslastung sehen. Das Passwort bleibt verschlüsselt auf diesem Handy und geht nur durch den Tailscale-Tunnel.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    list.forEach { d -> FilterChip(d.key == key, { key = d.key }, { Text(d.shortName, Modifier.padding(vertical = 8.dp)) }, shape = CircleShape) }
                }
                OutlinedTextField(user, { user = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Benutzer") }, singleLine = true)
                OutlinedTextField(
                    password, { password = it }, Modifier.fillMaxWidth(), label = { Text("Passwort") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                OutlinedTextField(port, { port = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Port von DSM") }, singleLine = true, isError = number == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (s.nas.otp) OutlinedTextField(otp, { otp = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Code") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                s.nas.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            TextButton({ a.connectNas(device!!, number!!, user, password, otp) }, enabled = !s.nas.busy && device != null && number != null && user.isNotEmpty() && password.isNotEmpty()) {
                Text(if (s.nas.busy) "Verbinde…" else "Verbinden")
            }
        },
        dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
    )
}
