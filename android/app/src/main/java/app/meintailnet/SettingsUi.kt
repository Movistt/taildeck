package app.meintailnet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.Instant

/** Eigene Seite statt eines Fensters, nach Themen gruppiert. */
@Composable
fun SettingsScreen(s: UiState, a: Actions, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.padding(start = 12.dp, end = 20.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose, Modifier.size(48.dp)) { Icon(painterResource(R.drawable.ic_back), "Zurück") }
            Text("Einstellungen", Modifier.padding(start = 4.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 40.dp)) {
            Section("Darstellung") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    listOf("Dunkel" to NightMode.DARK, "Hell" to NightMode.LIGHT, "Auto" to NightMode.AUTO).forEachIndexed { i, (label, mode) ->
                        SegmentedButton(s.night == mode, { a.night(mode) }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(label) }
                    }
                }
            }
            Section("Verbindung") { AwayLine(s, a) }
            Section("Meldungen") {
                SwitchLine("Neue Geräte melden", "Meldung, sobald ein Gerät oder eine Person dazukommt", s.newWarn, a::warnNew)
                Note("Meldungen zum NAS stellst du im Bereich «NAS» ein, solche zu einem Gerät beim Gerät selbst.")
            }
            Section("Sicherheit") {
                SwitchLine("App-Sperre", "TailDeck öffnet nur mit Fingerabdruck, Gesicht oder PIN", s.lock, a::lock)
                KeyLines(s, a)
            }
            Section("Widgets hinzufügen") {
                Line("Dienste", "Deine Dienste mit Symbol, direkt zum Öffnen") { a.addWidget(WidgetKind.SERVICES) }
                Line("Ein/Aus", "Schaltet Tailscale um") { a.addWidget(WidgetKind.TOGGLE) }
                Line("Geräteliste", "Alle Geräte mit IP") { a.addWidget(WidgetKind.LIST) }
                Line("Einzelnes Gerät", "Mit eigenem Bild und Namen") { a.addWidget(WidgetKind.DEVICE) }
                Line("NAS", "CPU, RAM, Speicher und Temperatur") { a.addWidget(WidgetKind.NAS) }
            }
            Section("Updates") {
                Line("Nach Updates suchen", s.updateNote ?: "Installiert ist Version ${s.version}", a::checkUpdate)
                if (s.update != null) {
                    if (s.progress == null) Button({ a.update(s.update) }, Modifier.padding(bottom = 10.dp)) { Text("${s.update.version} installieren") }
                    else Text("Wird geladen, ${(s.progress * 100).toInt()}%", Modifier.padding(bottom = 10.dp), color = MaterialTheme.colorScheme.primary)
                }
            }
            Section("Daten") { ActionLine("Schlüssel und Daten löschen", danger = true, onClick = a::logout) }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Header(title)
    Group { Column(Modifier.padding(horizontal = 22.dp), content = content) }
}

@Composable
private fun Note(text: String) =
    Text(text, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Line(title: String, text: String, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(vertical = 8.dp), Arrangement.Center,
) {
    Text(title)
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun KeyLines(s: UiState, a: Actions) {
    // Der Schlüssel wird beim Drehen bewusst nicht gespeichert.
    var token by remember { mutableStateOf("") }
    var edit by rememberSaveable { mutableStateOf(false) }
    if (!edit) return Line(
        "Neuen Schlüssel eingeben",
        if (s.expires == 0L) "Ablauf des Zugangsschlüssels unbekannt" else "Zugangsschlüssel gültig bis ${Day.format(Instant.ofEpochMilli(s.expires))}",
    ) { edit = true }
    fun close() { edit = false; token = "" }
    Column(Modifier.padding(vertical = 8.dp)) {
        TokenField(token) { token = it }
        ActionLine("Schlüsselseite öffnen") { a.open(KEYS_URL) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ a.login(token); close() }, enabled = isToken(token)) { Text("Speichern") }
            TextButton(::close) { Text("Abbrechen") }
        }
    }
}

@Composable
private fun AwayLine(s: UiState, a: Actions) {
    var explain by rememberSaveable { mutableStateOf(false) }
    SwitchLine(
        "Unterwegs automatisch einschalten", if (s.home != null) "Zuhause ist «${s.home}»" else "Schaltet Tailscale ein, sobald du dein WLAN zuhause verlässt", s.home != null,
    ) { if (it) explain = true else a.autoVpn(false) }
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
}
