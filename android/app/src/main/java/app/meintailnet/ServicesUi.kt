package app.meintailnet

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/** Alle Dienste mit Symbol. Der Punkt zeigt, ob der Dienst antwortet. */
@Composable
fun Services(s: UiState, a: Actions) {
    val order = s.devices.map { it.key }
    val list = s.links.entries.sortedBy { order.indexOf(it.key) }.flatMap { it.value }
    val owner = LocalLifecycleOwner.current
    val actions by rememberUpdatedState(a)
    LaunchedEffect(owner, list, s.vpn.on) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { actions.pollServices(); delay(15_000) } }
    }
    val columns = if (LocalConfiguration.current.screenWidthDp < 380) 3 else 4
    Column {
        Header("Dienste")
        Group {
            list.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    row.forEach { ServiceTile(it, s, a, Modifier.weight(1f)) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ServiceTile(l: Link, s: UiState, a: Actions, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val up = s.up[l.url]
    val state = when (up) { true -> "erreichbar"; false -> "nicht erreichbar"; null -> "Zustand unbekannt" }
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).clickable { a.open(l.url) }.padding(vertical = 10.dp, horizontal = 4.dp)
            .clearAndSetSemantics { contentDescription = "${l.label}, $state" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Box(Modifier.padding(4.dp).size(52.dp).clip(RoundedCornerShape(16.dp)).background(c.surfaceContainerHighest), Alignment.Center) {
                val icon = s.icons[l.url]
                if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(32.dp))
                else Text(l.label.trim().take(1).uppercase(), style = MaterialTheme.typography.titleLarge)
            }
            if (up != null) Box(Modifier.align(Alignment.TopEnd).background(c.surfaceContainer, RoundedCornerShape(50)).padding(2.dp)) { Dot(up) }
        }
        Text(l.label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, color = if (up == false) c.onSurfaceVariant else c.onSurface)
    }
}

@Composable
fun LockScreen(onUnlock: () -> Unit) = Column(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Image(painterResource(R.drawable.ic_fg), null, Modifier.size(140.dp))
    Text("TailDeck ist gesperrt", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
    Button(onUnlock) { Text("Entsperren") }
}
