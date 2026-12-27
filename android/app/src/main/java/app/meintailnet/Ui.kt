package app.meintailnet

import android.content.ClipboardManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

const val KEYS_URL = "https://login.tailscale.com/admin/settings/keys"

data class UiState(
    val ready: Boolean,
    val vpn: VpnState = VpnState(),
    val pending: Boolean? = null,
    val devices: List<Device> = emptyList(),
    val users: List<User> = emptyList(),
    val invites: List<Invite> = emptyList(),
    val links: Map<String, List<Link>> = emptyMap(),
    val watched: Set<String> = emptySet(),
    val expires: Long = 0,
    val lastSync: Long = 0,
    val exitNode: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val newInvite: Invite? = null,
    val night: Int = NightMode.DARK,
    val update: Update? = null,
    val progress: Float? = null,
    val version: String = "",
    /** Ergebnis der letzten Suche nach Updates von Hand. */
    val updateNote: String? = null,
    val nas: NasState = NasState(),
    val newWarn: Boolean = true,
    val up: Map<String, Boolean> = emptyMap(),
    val icons: Map<String, android.graphics.Bitmap> = emptyMap(),
    val home: String? = null,
    val lock: Boolean = false,
)

interface Actions {
    fun toggle(on: Boolean) {}
    fun refresh() {}
    fun login(token: String) {}
    fun logout() {}
    fun copy(label: String, text: String) {}
    fun share(text: String) {}
    fun open(url: String) {}
    fun setLinks(device: Device, links: List<Link>) {}
    fun watch(device: Device, on: Boolean) {}
    fun exitNode(name: String?, allowLan: Boolean) {}
    fun night(mode: Int) {}
    fun addWidget(kind: WidgetKind, device: Device? = null) {}
    fun update(update: Update) {}
    fun checkUpdate() {}
    suspend fun pollNas() {}
    fun connectNas(device: Device, port: Int, user: String, password: String, otp: String) {}
    fun closeNasLogin() {}
    fun warnNas(on: Boolean, limit: Int) {}
    fun liveNas(on: Boolean) {}
    fun forgetNas() {}
    fun container(name: String, what: ContainerCommand) {}
    fun powerNas(restart: Boolean) {}
    fun keepSignedIn(device: Device, on: Boolean) {}
    fun warnNew(on: Boolean) {}
    suspend fun pollServices() { kotlinx.coroutines.awaitCancellation() }
    fun autoVpn(on: Boolean) {}
    fun lock(on: Boolean) {}
    fun rename(device: Device, name: String) {}
    fun authorize(device: Device) {}
    fun remove(device: Device) {}
    fun invite(role: String) {}
    fun inviteSeen() {}
    fun revoke(invite: Invite) {}
    fun setRole(user: User, role: String) {}
    fun approve(user: User) {}
    fun suspend(user: User) {}
    fun restore(user: User) {}
    fun remove(user: User) {}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen(
    s: UiState, a: Actions, snackbar: SnackbarHostState = remember { SnackbarHostState() }, startTab: Int = 0,
    show: String? = null, onShown: () -> Unit = {},
) {
    var settings by rememberSaveable { mutableStateOf(false) }
    var exitDialog by rememberSaveable { mutableStateOf(false) }
    var invite by rememberSaveable { mutableStateOf(false) }
    var openDevice by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(show) { if (show != null && show != SHOW_NAS) { openDevice = show; onShown() } }
    val c = MaterialTheme.colorScheme
    // Ein warmer Schein oben rechts zeigt, dass die Verbindung steht.
    val glow by animateFloatAsState(if (s.ready && s.vpn.on) 0.28f else 0f, tween(600), label = "glow")

    Scaffold(
        Modifier.background(Brush.verticalGradient(listOf(c.background, c.surfaceContainerLowest))).drawBehind {
            drawRect(
                Brush.radialGradient(
                    listOf(c.primary.copy(alpha = glow), Color.Transparent), Offset(size.width, 0f), size.width * 0.9f,
                )
            )
        },
        containerColor = Color.Transparent, contentColor = c.onBackground,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            s.update?.let { UpdateRow(it, s.progress, a) }
            if (!s.ready) {
                Setup(s, a)
                return@Column
            }
            val pager = rememberPagerState(startTab) { 3 }
            val scope = rememberCoroutineScope()
            LaunchedEffect(show) { if (show == SHOW_NAS) { pager.scrollToPage(2); onShown() } }
            Status(s, a)
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp), Arrangement.spacedBy(12.dp)) {
                Tile(R.drawable.ic_invite, "Einladen", Modifier.weight(1f), badge = s.invites.size) { invite = true }
                Tile(R.drawable.ic_globe, "Exit Node", Modifier.weight(1f), active = s.vpn.exitNode) { exitDialog = true }
                Tile(R.drawable.ic_settings, "Einstellungen", Modifier.weight(1f)) { settings = true }
            }
            Row(Modifier.padding(20.dp, 16.dp, 20.dp, 8.dp).selectableGroup(), Arrangement.spacedBy(4.dp)) {
                listOf("Geräte", "Personen", "NAS").forEachIndexed { i, t ->
                    TabLabel(t, pager.currentPage == i) { scope.launch { pager.animateScrollToPage(i) } }
                }
            }
            PullToRefreshBox(s.busy, a::refresh, Modifier.fillMaxSize()) {
                HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                    when (page) {
                        0 -> DevicesTab(s, a) { openDevice = it.key }
                        1 -> PeopleTab(s, a)
                        else -> NasTab(s, a)
                    }
                }
            }
        }
    }
    if (invite) InviteDialog({ invite = false }, a::invite)

    s.devices.firstOrNull { it.key == openDevice }?.let { d -> DeviceSheet(d, s, a) { openDevice = null } }
    if (exitDialog) ExitNodeDialog(s, a) { exitDialog = false }
    if (settings) SettingsDialog(s, a) { settings = false }
    s.newInvite?.let { InviteReady(it, a) }
}

@Composable
private fun UpdateRow(u: Update, progress: Float?, a: Actions) = Row(
    Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp).fillMaxWidth().panel().padding(start = 20.dp, end = 10.dp).heightIn(min = 60.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text("TailDeck ${u.version} ist da", Modifier.weight(1f))
    if (progress == null) Button({ a.update(u) }) { Text("Installieren") }
    else Text("${(progress * 100).toInt()}%", Modifier.padding(end = 10.dp), color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun TabLabel(text: String, selected: Boolean, onClick: () -> Unit) = Box(
    Modifier.clip(CircleShape).background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
        .selectable(selected, role = Role.Tab, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = if (LocalConfiguration.current.screenWidthDp < 380) 14.dp else 22.dp),
    Alignment.Center,
) {
    Text(
        text, style = MaterialTheme.typography.titleMedium,
        color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Tile(icon: Int, label: String, modifier: Modifier, badge: Int = 0, active: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(
        modifier.clip(RoundedCornerShape(28.dp, 28.dp, 14.dp, 14.dp)).clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().height(68.dp).panel(), Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(28.dp), tint = if (active) c.primary else c.onSurface)
            if (badge > 0) Box(
                Modifier.align(Alignment.TopEnd).padding(10.dp).heightIn(min = 20.dp).widthIn(min = 20.dp).background(c.primary, CircleShape),
                Alignment.Center,
            ) { Text("$badge", style = MaterialTheme.typography.labelSmall, color = c.onPrimary) }
        }
        Text(label, Modifier.padding(vertical = 8.dp), maxLines = 1, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun Setup(s: UiState, a: Actions) {
    var token by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        Text("Mit deinem Tailscale-Konto verbinden", style = MaterialTheme.typography.headlineSmall)
        Text("1. Öffne die Schlüsselseite und melde dich an.\n2. Scrolle zu «API access tokens», nicht «Auth keys».\n3. Tippe auf «Generate access token» und wähle 90 Tage.\n4. Kopiere den Schlüssel und füge ihn hier ein. Er beginnt mit tskey-api-.")
        FilledTonalButton({ a.open(KEYS_URL) }) { Text("Schlüsselseite öffnen") }
        TokenField(token) { token = it }
        Button({ a.login(token) }, Modifier.fillMaxWidth(), enabled = isToken(token) && !s.busy) {
            Text(if (s.busy) "Wird geprüft…" else "Verbinden")
        }
        Text(
            "Der Schlüssel hat dieselben Rechte wie dein Konto. Er bleibt verschlüsselt auf diesem Handy und geht nur an Tailscale.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TokenField(value: String, onChange: (String) -> Unit) {
    val ctx = LocalContext.current
    val problem = tokenProblem(value)
    Column {
        OutlinedTextField(
            value, { onChange(cleanToken(it)) }, Modifier.fillMaxWidth(), label = { Text("Zugangsschlüssel") },
            placeholder = { Text("tskey-api-…") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            isError = problem != null, supportingText = problem?.let { { Text(it) } },
        )
        TextButton({
            val clip = ctx.getSystemService(ClipboardManager::class.java).primaryClip
            onChange(cleanToken(clip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()))
        }) { Text("Aus Zwischenablage einfügen") }
    }
}

@Composable
private fun Status(s: UiState, a: Actions) {
    val on = s.pending ?: s.vpn.on
    val c = MaterialTheme.colorScheme
    val narrow = LocalConfiguration.current.screenWidthDp < 380
    Row(
        Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp).fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 136.dp)
            .panel(RoundedCornerShape(32.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(if (narrow) 96.dp else 112.dp).padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${s.devices.count { it.isOnline() }}", style = MaterialTheme.typography.displayLarge, maxLines = 1)
            Text("online", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
        VerticalDivider(Modifier.padding(vertical = 24.dp), color = c.outlineVariant)
        Row(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp))
                .toggleable(on, enabled = s.pending == null, role = Role.Switch, onValueChange = a::toggle)
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    when (s.pending) { true -> "Verbinde…"; false -> "Trenne…"; null -> if (on) "Verbunden" else "Getrennt" },
                    style = MaterialTheme.typography.titleLarge, maxLines = 1,
                )
                s.vpn.ip?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.primary) }
                if (s.vpn.exitNode) Text(
                    "Internet über ${s.exitNode ?: "Exit Node"}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant,
                )
                if (narrow) Switch(on, null, Modifier.padding(top = 8.dp), enabled = s.pending == null)
            }
            if (!narrow) Switch(on, null, enabled = s.pending == null)
        }
    }
    if (s.error != null) Text(s.error, Modifier.padding(start = 28.dp, end = 28.dp, top = 12.dp), color = c.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun Group(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(PanelShape).panel().padding(vertical = 6.dp), content = content)

@Composable
private fun DevicesTab(s: UiState, a: Actions, onOpen: (Device) -> Unit) {
    val (waiting, rest) = s.devices.partition { !it.authorized }
    val (online, offline) = rest.partition { it.isOnline() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 40.dp)) {
        if (s.links.values.any { it.isNotEmpty() }) item("Dienste") { Services(s, a) }
        listOf("Wartet auf Freigabe" to waiting, "Online" to online, "Offline" to offline).forEach { (title, list) ->
            if (list.isNotEmpty()) item(title) {
                Header(title)
                Group { list.forEach { d -> DeviceRow(d, a, Modifier.clickable { onOpen(d) }) } }
            }
        }
        item {
            Text(
                if (s.devices.isEmpty()) "Noch keine Geräte. Melde ein Gerät in der Tailscale-App an." else "Tippe auf eine IP, um sie zu kopieren.",
                Modifier.padding(28.dp, 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun Header(text: String) = Text(
    text, Modifier.padding(start = 28.dp, end = 28.dp, top = 12.dp, bottom = 8.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Online ist ein gefüllter Punkt, offline ein Ring: auch ohne Farbe unterscheidbar. */
@Composable
internal fun Dot(online: Boolean) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier.size(10.dp).semantics { contentDescription = if (online) "online" else "offline" }.then(
            if (online) Modifier.background(c.primary, CircleShape) else Modifier.border(1.5.dp, c.outline, CircleShape)
        )
    )
}

@Composable
private fun DeviceRow(d: Device, a: Actions, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val online = d.isOnline()
    Row(modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(online)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(d.shortName, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (online) c.onSurface else c.onSurfaceVariant)
            if (!online) Text(
                agoLabel(d.lastSeen).replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant,
            )
            signOutLabel(d)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.error) }
        }
        d.ipv4?.let { ip ->
            Box(
                Modifier.clip(CircleShape).clickable(onClickLabel = "IP kopieren") { a.copy("IP", ip) }
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp),
                Alignment.CenterEnd,
            ) { Text(ip, style = MaterialTheme.typography.bodyMedium, color = if (online) c.primary else c.onSurfaceVariant) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceSheet(d: Device, s: UiState, a: Actions, onClose: () -> Unit) =
    ModalBottomSheet(onClose) { DeviceDetails(d, s, a, onClose) }

@Composable
fun ColumnScope.DeviceDetails(d: Device, s: UiState, a: Actions, onClose: () -> Unit) {
    var dialog by remember { mutableStateOf<String?>(null) }
    val links = s.links[d.key].orEmpty()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        Text(d.shortName, style = MaterialTheme.typography.headlineSmall)
        Text(
            if (d.isOnline()) "Online" else "Offline, zuletzt ${agoLabel(d.lastSeen)}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (d.updateAvailable) Text("Tailscale-Update verfügbar", color = MaterialTheme.colorScheme.primary)
        if (!d.authorized) Button({ a.authorize(d); onClose() }, Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Gerät freigeben") }

        Spacer(Modifier.size(12.dp))
        d.ipv4?.let { CopyLine("IP-Adresse", it, a) }
        if (d.name.isNotEmpty()) CopyLine("Name im Netz", d.name.trimEnd('.'), a)
        d.ipv6?.let { CopyLine("IPv6", it, a) }
        if (d.user.isNotEmpty() && d.tags.isEmpty()) CopyLine("Gehört zu", d.user, a)

        Text("Dienste", Modifier.padding(top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium)
        links.forEach { l ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton({ a.open(l.url) }, Modifier.weight(1f)) { Text(l.label, maxLines = 1) }
                IconButton({ a.setLinks(d, links - l) }) { Icon(painterResource(R.drawable.ic_delete), "${l.label} löschen") }
            }
        }
        ActionLine("Dienst hinzufügen") { dialog = "link" }
        ActionLine("Auf den Startbildschirm") { a.addWidget(WidgetKind.DEVICE, d); onClose() }

        Row(
            Modifier.fillMaxWidth().toggleable(d.key in s.watched, role = Role.Switch) { a.watch(d, it) }.heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Melden, wenn offline", Modifier.weight(1f))
            Switch(d.key in s.watched, null)
        }
        if (!d.isExternal) {
            if (d.tags.isEmpty()) SwitchLine(
                "Immer angemeldet lassen",
                signOutLabel(d) ?: d.signOut?.let { "Sonst meldet Tailscale es am ${Day.format(it)} ab" } ?: "Sinnvoll für Geräte wie dein NAS",
                d.keyExpiryDisabled,
            ) { a.keepSignedIn(d, it) }
            ActionLine("Umbenennen") { dialog = "rename" }
            ActionLine("Entfernen", danger = true) { dialog = "remove" }
        }
    }
    when (dialog) {
        "link" -> LinkDialog(d, { dialog = null }) { a.setLinks(d, links + it) }
        "rename" -> RenameDialog(d, { dialog = null }) { a.rename(d, it) }
        "remove" -> Confirm(
            "${d.shortName} entfernen?", "Das Gerät verliert den Zugang und muss sich neu anmelden.", "Entfernen", { dialog = null },
        ) { a.remove(d); onClose() }
    }
}

private val Day = DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneId.systemDefault())

@Composable
internal fun ActionLine(text: String, danger: Boolean = false, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().clip(CircleShape).clickable(onClick = onClick).heightIn(min = 52.dp), Alignment.CenterStart,
) { Text(text, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }

@Composable
private fun CopyLine(label: String, value: String, a: Actions) = Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = "Kopieren") { a.copy(label, value) }.padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value)
    }
    Icon(painterResource(R.drawable.ic_copy), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Confirm(title: String, text: String, action: String, onClose: () -> Unit, onOk: () -> Unit) = AlertDialog(
    onClose, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton({ onClose(); onOk() }) { Text(action, color = MaterialTheme.colorScheme.error) } },
    dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
)

@Composable
private fun LinkDialog(d: Device, onClose: () -> Unit, onSave: (Link) -> Unit) {
    var label by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("http://${d.ipv4 ?: d.shortName}:") }
    AlertDialog(
        onClose, title = { Text("Dienst hinzufügen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(label, { label = it }, label = { Text("Name") }, placeholder = { Text("NAS-Oberfläche") }, singleLine = true)
                OutlinedTextField(
                    url, { url = it.trim() }, label = { Text("Adresse mit Port") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
        },
        confirmButton = {
            TextButton(
                { onSave(Link(label.trim(), url.trimEnd(':'))); onClose() },
                enabled = label.isNotBlank() && Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.+").matches(url),
            ) { Text("Speichern") }
        },
        dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
    )
}

@Composable
private fun RenameDialog(d: Device, onClose: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(d.shortName) }
    val ok = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$").matches(name)
    AlertDialog(
        onClose, title = { Text("Gerät umbenennen") },
        text = {
            OutlinedTextField(
                name, { name = it.lowercase() }, label = { Text("Name") }, singleLine = true, isError = !ok,
                supportingText = { Text("Kleinbuchstaben, Zahlen und Bindestriche") },
            )
        },
        confirmButton = { TextButton({ onSave(name); onClose() }, enabled = ok && name != d.shortName) { Text("Speichern") } },
        dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
    )
}

@Composable
internal fun Choice(selected: Boolean, title: String, text: String? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, null)
    Column(Modifier.padding(start = 12.dp)) {
        Text(title)
        if (text != null) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ExitNodeDialog(s: UiState, a: Actions, onClose: () -> Unit) {
    val nodes = s.devices.filter { it.isExitNode }
    var pick by remember { mutableStateOf(if (s.vpn.exitNode) s.exitNode else null) }
    var lan by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onClose, title = { Text("Exit Node") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (nodes.isEmpty()) {
                    Text("Kein Gerät ist als Exit Node freigegeben. Schalte es auf dem NAS in Tailscale ein und bestätige es auf login.tailscale.com.")
                } else {
                    Text("Dein ganzer Internetverkehr läuft über das gewählte Gerät.")
                }
                Choice(pick == null, "Aus") { pick = null }
                nodes.forEach { d -> Choice(pick == d.shortName, d.shortName, if (d.isOnline()) null else "offline") { pick = d.shortName } }
                if (pick != null) Row(
                    Modifier.fillMaxWidth().toggleable(lan, role = Role.Switch) { lan = it }.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Geräte im aktuellen WLAN bleiben erreichbar", Modifier.weight(1f).padding(end = 12.dp))
                    Switch(lan, null)
                }
            }
        },
        confirmButton = { TextButton({ a.exitNode(pick, pick != null && lan); onClose() }) { Text("Übernehmen") } },
        dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
    )
}

@Composable
private fun PeopleTab(s: UiState, a: Actions) {
    var openUser by rememberSaveable { mutableStateOf<String?>(null) }
    var openInvite by rememberSaveable { mutableStateOf<String?>(null) }
    val c = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (s.invites.isNotEmpty()) item("invites") {
            Group {
                s.invites.forEach { i ->
                    Row(
                        Modifier.fillMaxWidth().clickable { openInvite = i.id }.heightIn(min = 60.dp).padding(start = 20.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Offene Einladung")
                            Text(i.email?.ifEmpty { null } ?: "Als ${roleLabel(i.role)}", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                        }
                        i.inviteUrl?.let { url -> TextButton({ a.copy("Einladungslink", url) }) { Text("Link kopieren") } }
                    }
                }
            }
        }
        items(s.users, { it.id }) { u ->
            Group {
                Row(
                    Modifier.fillMaxWidth().clickable { openUser = u.id }.heightIn(min = 56.dp).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        u.displayName.ifEmpty { u.loginName }, Modifier.weight(1f).padding(end = 12.dp), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge,
                    )
                    Text(userLabel(u), style = MaterialTheme.typography.bodyMedium, color = if (u.status == "suspended") c.error else c.onSurfaceVariant)
                }
                devicesOf(u, s).forEach { DeviceRow(it, a) }
            }
        }
    }
    s.users.firstOrNull { it.id == openUser }?.let { PersonSheet(it, a) { openUser = null } }
    s.invites.firstOrNull { it.id == openInvite }?.let { InviteSheet(it, a) { openInvite = null } }
}

private fun devicesOf(u: User, s: UiState) = s.devices.filter { it.user == u.loginName && it.tags.isEmpty() }

private fun userLabel(u: User) = when {
    u.status == "suspended" -> "Gesperrt"
    u.status == "needs-approval" -> "Wartet auf Freigabe"
    u.status == "over-billing-limit" -> "Über dem Tariflimit"
    u.type == "shared" -> "Geteilter Zugriff"
    else -> roleLabel(u.role)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InviteSheet(i: Invite, a: Actions, onClose: () -> Unit) = ModalBottomSheet(onClose) {
    var ask by remember { mutableStateOf(false) }
    Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        Text("Offene Einladung", style = MaterialTheme.typography.headlineSmall)
        Text("Wer den Link öffnet, tritt als ${roleLabel(i.role)} bei.", Modifier.padding(bottom = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        i.inviteUrl?.let { url ->
            ActionLine("Link kopieren") { a.copy("Einladungslink", url); onClose() }
            ActionLine("Link teilen") { a.share(url); onClose() }
        }
        ActionLine("Einladung zurückziehen", danger = true) { ask = true }
    }
    if (ask) Confirm("Einladung zurückziehen?", "Der Link funktioniert danach nicht mehr.", "Zurückziehen", { ask = false }) { a.revoke(i); onClose() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PersonSheet(u: User, a: Actions, onClose: () -> Unit) =
    ModalBottomSheet(onClose) { PersonDetails(u, a, onClose) }

@Composable
fun PersonDetails(u: User, a: Actions, onClose: () -> Unit) {
    var dialog by remember { mutableStateOf<String?>(null) }
    val name = u.displayName.ifEmpty { u.loginName }
    Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        Text(name, style = MaterialTheme.typography.headlineSmall)
        Text(userLabel(u), Modifier.padding(bottom = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        CopyLine("Konto", u.loginName, a)
        if (u.role != "owner" && u.type != "shared") {
            if (u.status == "needs-approval") ActionLine("Freigeben") { a.approve(u); onClose() }
            ActionLine("Rolle ändern") { dialog = "role" }
            if (u.status == "suspended") ActionLine("Sperre aufheben") { a.restore(u); onClose() }
            else ActionLine("Sperren") { dialog = "suspend" }
            ActionLine("Entfernen", danger = true) { dialog = "remove" }
        }
    }
    when (dialog) {
        "role" -> RoleDialog("Rolle von $name", "Ändern", u.role, { dialog = null }) { a.setRole(u, it); onClose() }
        "suspend" -> Confirm("$name sperren?", "Die Person verliert den Zugang, bis du die Sperre aufhebst.", "Sperren", { dialog = null }) { a.suspend(u); onClose() }
        "remove" -> Confirm("$name entfernen?", "Die Person und ihre Geräte werden endgültig aus dem Netzwerk gelöscht.", "Entfernen", { dialog = null }) { a.remove(u); onClose() }
    }
}

@Composable
private fun InviteDialog(onClose: () -> Unit, onInvite: (String) -> Unit) =
    RoleDialog("Person einladen", "Link erstellen", "member", onClose, onInvite)

@Composable
private fun RoleDialog(title: String, action: String, current: String, onClose: () -> Unit, onOk: (String) -> Unit) {
    var role by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onClose, title = { Text(title) },
        text = {
            Column {
                Choice(role == "member", "Benutzer", "Kann dein Netzwerk nutzen") { role = "member" }
                Choice(role == "admin", "Admin", "Kann auch Geräte, Personen und Einstellungen verwalten") { role = "admin" }
            }
        },
        confirmButton = { TextButton({ onClose(); onOk(role) }) { Text(action) } },
        dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
    )
}

@Composable
private fun InviteReady(i: Invite, a: Actions) = AlertDialog(
    a::inviteSeen, title = { Text("Einladungslink bereit") },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Wer den Link öffnet, tritt als ${roleLabel(i.role)} bei. Er gilt für eine Person.")
            Text(i.inviteUrl ?: "Tailscale hat keinen Link geliefert. Versuche es nochmals.")
        }
    },
    confirmButton = { i.inviteUrl?.let { url -> Button({ a.copy("Einladungslink", url); a.inviteSeen() }) { Text("Kopieren") } } },
    dismissButton = { i.inviteUrl?.let { url -> TextButton({ a.share(url); a.inviteSeen() }) { Text("Teilen") } } },
)

@Composable
private fun SettingsDialog(s: UiState, a: Actions, onClose: () -> Unit) {
    var explain by rememberSaveable { mutableStateOf(false) }
    if (explain) AlertDialog(
        { explain = false }, title = { Text("Unterwegs automatisch einschalten") },
        text = {
            Text(
                "Verbinde das Handy jetzt mit deinem WLAN zuhause. TailDeck merkt sich dessen Namen.\n\nDen Namen gibt Android nur mit der Standort-Berechtigung «Immer zulassen» heraus. " +
                    "Deinen Standort liest TailDeck nicht. Solange die Funktion an ist, zeigt Android eine dauernde Benachrichtigung."
            )
        },
        confirmButton = { TextButton({ explain = false; a.autoVpn(true) }) { Text("Weiter") } },
        dismissButton = { TextButton({ explain = false }) { Text("Abbrechen") } },
    )
    var token by remember { mutableStateOf("") }
    var edit by rememberSaveable { mutableStateOf(false) }
    val fmt = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ZoneId.systemDefault()) }
    AlertDialog(
        onClose, title = { Text("Einstellungen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    listOf("Dunkel" to NightMode.DARK, "Hell" to NightMode.LIGHT, "Auto" to NightMode.AUTO).forEachIndexed { i, (label, mode) ->
                        SegmentedButton(s.night == mode, { a.night(mode) }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(label) }
                    }
                }
                Text(
                    if (s.expires == 0L) "Ablauf des Schlüssels unbekannt"
                    else "Schlüssel gültig bis ${fmt.format(Instant.ofEpochMilli(s.expires))}"
                )
                if (edit) {
                    TokenField(token) { token = it }
                    ActionLine("Schlüsselseite öffnen") { a.open(KEYS_URL) }
                } else {
                    ActionLine("Neuen Schlüssel eingeben") { edit = true }
                }
                SwitchLine("Neue Geräte melden", "Meldung, sobald ein Gerät oder eine Person dazukommt", s.newWarn, a::warnNew)
                SwitchLine("App-Sperre", "TailDeck öffnet nur mit Fingerabdruck, Gesicht oder PIN", s.lock, a::lock)
                SwitchLine(
                    "Unterwegs automatisch einschalten", if (s.home != null) "Zuhause ist «${s.home}»" else "Schaltet Tailscale ein, sobald du dein WLAN zuhause verlässt", s.home != null,
                ) { if (it) explain = true else a.autoVpn(false) }
                ActionLine("Nach Updates suchen", onClick = a::checkUpdate)
                Text(
                    s.updateNote ?: "Installiert ist Version ${s.version}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (s.update != null) {
                    if (s.progress == null) Button({ a.update(s.update) }) { Text("${s.update.version} installieren") }
                    else Text("Wird geladen, ${(s.progress * 100).toInt()}%", color = MaterialTheme.colorScheme.primary)
                }
                ActionLine("Ein/Aus-Widget hinzufügen") { onClose(); a.addWidget(WidgetKind.TOGGLE) }
                ActionLine("Geräteliste als Widget hinzufügen") { onClose(); a.addWidget(WidgetKind.LIST) }
                ActionLine("Schlüssel und Daten löschen", danger = true) { onClose(); a.logout() }
            }
        },
        confirmButton = {
            if (edit) TextButton({ a.login(token); onClose() }, enabled = isToken(token)) { Text("Speichern") }
        },
        dismissButton = { TextButton(onClose) { Text("Schliessen") } },
    )
}
