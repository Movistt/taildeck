package app.meintailnet

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
class ScreenTest {
    @get:Rule val rule = createComposeRule()

    private fun ago(h: Long) = Instant.now().minusSeconds(h * 3600).toString()
    private val nas = Device(nodeId = "n1", name = "nas.tail1.ts.net", user = "ich@example.com", os = "linux", clientVersion = "1.90.1",
        addresses = listOf("100.101.10.1", "fd7a:115c:a1e0::1"), connectedToControl = true, enabledRoutes = listOf("0.0.0.0/0"))
    private val state = UiState(
        ready = true, vpn = VpnState(true, "100.101.10.2", false),
        devices = listOf(
            nas,
            Device(nodeId = "n2", name = "handy.tail1.ts.net", user = "ich@example.com", addresses = listOf("100.101.10.2"), connectedToControl = true),
            Device(nodeId = "n3", name = "laptop-mit-sehr-langem-namen.tail1.ts.net", user = "anna@example.com", addresses = listOf("100.127.210.113"), connectedToControl = false, lastSeen = ago(3)),
        ),
        users = listOf(
            User("u1", "Ich", "ich@example.com", role = "owner", currentlyConnected = true),
            User("u2", "Anna", "anna@example.com", role = "member"),
            User("u3", "Ben", "ben@example.com", role = "admin", status = "suspended"),
        ),
        invites = listOf(Invite("i1", "member", inviteUrl = "https://login.tailscale.com/uinv/abcdef123")),
        links = mapOf("n1" to listOf(Link("NAS-Oberfläche", "http://100.101.10.1:5000"))), watched = setOf("n1"),
    )

    private fun show(dark: Boolean = true, content: @Composable () -> Unit) =
        rule.setContent { AppTheme(dark) { Surface { content() } } }

    private fun shot(name: String) = rule.onRoot().captureRoboImage("build/shots/$name.png")

    @Test fun devices() {
        val copied = mutableListOf<String>()
        show { AppScreen(state, object : Actions { override fun copy(label: String, text: String) { copied += text } }) }
        shot("geraete")
        rule.onNodeWithText("100.101.10.1").performClick()
        assertEquals(listOf("100.101.10.1"), copied)
    }

    @Test fun people() { show { AppScreen(state, object : Actions {}, startTab = 1) }; shot("personen") }

    @Test fun light() { show(dark = false) { AppScreen(state, object : Actions {}) }; shot("hell") }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun small() { show { AppScreen(state, object : Actions {}) }; shot("schmal") }

    private val nasState = NasState(
        true, "n1", "nas", NasStatus(System.currentTimeMillis(), "DS918+", 40, false, 12, 24, 4294967296, 2109549, 45097, listOf(NasSpace("volume1", 70)),
            listOf(NasContainer("homeassistant", true, 1.2, 412106688), NasContainer("pihole", true, 0.0, 21106688), NasContainer("alt", false)),
            listOf(NasDisk("Laufwerk 1", "WD80EFAX", 36), NasDisk("Laufwerk 2", "WD80EFAX", 38, trouble = "Zu viele defekte Sektoren"))),
        (60 downTo 0).filter { it !in 30..36 }.map { i -> NasSample(System.currentTimeMillis() - i * 4000L, 12 + (i * 7) % 23, 24 + i % 3, 2_100_000L + (i * 7919L % 13) * 90_000, 400_000L + (i * 31L % 7) * 60_000) },
    )

    private var polls = 0

    /** Misst einmal und wartet dann, sonst liefe die Testuhr endlos weiter. */
    private val once = object : Actions { override suspend fun pollNas() { polls++; kotlinx.coroutines.awaitCancellation() } }

    @Test fun nas() {
        show { AppScreen(state.copy(nas = nasState), once, startTab = 2) }
        rule.onAllNodesWithText("38 °C").onFirst().assertExists(); rule.onNodeWithText("12%").assertExists(); rule.onNodeWithText("24%").assertExists()
        assertEquals(true, polls > 0)
        shot("nas")
        rule.onAllNodes(androidx.compose.ui.test.hasScrollToIndexAction()).onLast().performScrollToIndex(3)
        rule.onNodeWithText("Zu viele defekte Sektoren").assertExists(); shot("nas_mitte")
        rule.onAllNodes(androidx.compose.ui.test.hasScrollToIndexAction()).onLast().performScrollToIndex(4)
        rule.onNodeWithText("Gestoppt").assertExists()
        rule.onNodeWithText("homeassistant").assertExists()
        shot("nas_unten")
    }

    @Test fun nasContainer() {
        var sent = ""
        show { AppScreen(state.copy(nas = nasState), object : Actions {
            override suspend fun pollNas() = kotlinx.coroutines.awaitCancellation()
            override fun container(name: String, what: ContainerCommand) { sent = "$name $what" }
        }, startTab = 2) }
        rule.onAllNodes(androidx.compose.ui.test.hasScrollToIndexAction()).onLast().performScrollToIndex(4)
        rule.onNodeWithText("pihole").performClick()
        rule.onNode(isDialog()).captureRoboImage("build/shots/nas_container.png")
        rule.onNodeWithText("Stoppen").performClick()
        assertEquals("pihole STOP", sent)
    }

    @Test fun signOutSoon() {
        val d = state.devices.first { it.shortName == "nas" }.copy(expires = java.time.Instant.now().plusSeconds(5 * 86400 + 600).toString())
        var kept = false
        show { androidx.compose.foundation.layout.Column { DeviceDetails(d, state, object : Actions { override fun keepSignedIn(device: Device, on: Boolean) { kept = on } }) {} } }
        rule.onNodeWithText("Wird in 5 Tagen abgemeldet").assertExists(); shot("geraet_ablauf")
        rule.onNodeWithText("Immer angemeldet lassen").performClick(); assertEquals(true, kept)
    }

    private fun icon(color: Int) = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888).apply {
        android.graphics.Canvas(this).drawCircle(48f, 48f, 44f, android.graphics.Paint().apply { this.color = color })
    }

    @Test fun services() {
        val links = listOf("Home Assistant", "Pi-hole", "Fotos", "NAS", "Drucker mit langem Namen").map { Link(it, "http://100.101.10.1/$it") }
        var opened = ""
        val s = state.copy(
            links = mapOf("n1" to links), up = mapOf(links[0].url to true, links[1].url to true, links[2].url to false, links[4].url to true),
            icons = mapOf(links[0].url to icon(0xFF41BDF5.toInt()), links[1].url to icon(0xFFE0424E.toInt())),
        )
        show { AppScreen(s, object : Actions { override fun open(url: String) { opened = url } }) }
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Fotos, nicht erreichbar")).assertExists()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("NAS, Zustand unbekannt")).assertExists()
        shot("dienste")
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Home Assistant, erreichbar")).performClick()
        assertEquals("http://100.101.10.1/Home Assistant", opened)
    }

    @Test fun lockScreen() { show { LockScreen {} }; shot("gesperrt") }

    @Test fun awayIsExplained() {
        var on = false
        show { AppScreen(state, object : Actions { override fun autoVpn(o: Boolean) { on = o } }) }
        rule.onNodeWithText("Einstellungen").performClick()
        rule.onNodeWithText("Unterwegs automatisch einschalten").performScrollTo().performClick()
        assertEquals(false, on)
        rule.onNodeWithText("Weiter").performClick(); assertEquals(true, on)
    }

    @Test fun nasLight() { show(dark = false) { AppScreen(state.copy(nas = nasState), once, startTab = 2) }; shot("nas_hell") }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun nasSmall() { show { AppScreen(state.copy(nas = nasState), once, startTab = 2) }; shot("nas_schmal") }

    @Test fun nasFromWidget() {
        show { AppScreen(state, object : Actions {}, show = SHOW_NAS) }
        rule.onNodeWithText("NAS verbinden").assertExists(); shot("nas_neu")
        rule.mainClock.autoAdvance = false // der Cursor blinkt endlos
        rule.onNodeWithText("Verbinden").performClick()
        rule.mainClock.advanceTimeBy(500)
        rule.onNode(isDialog()).captureRoboImage("build/shots/nas_anmelden.png")
    }

    @Test fun searchUpdates() {
        var asked = 0; var got: Update? = null
        val a = object : Actions { override fun checkUpdate() { asked++ }; override fun update(update: Update) { got = update } }
        show { AppScreen(state.copy(version = "1.3.0", updateNote = "TailDeck 1.4.0 ist da", update = Update("1.4.0", "x")), a) }
        rule.onNodeWithText("Einstellungen").performClick()
        rule.onNodeWithText("Nach Updates suchen").performScrollTo().performClick()
        rule.onNodeWithText("1.4.0 installieren").performScrollTo().performClick()
        shot("update")
        assertEquals(1, asked); assertEquals("1.4.0", got?.version)
    }

    @Test fun connecting() { show { Connecting("NAS", false, {}, {}) }; shot("verbinde") }

    @Test fun settings() {
        var chosen: Int? = null
        show { AppScreen(state, object : Actions { override fun night(mode: Int) { chosen = mode } }) }
        rule.onNodeWithText("Einstellungen").performClick()
        shot("einstellungen")
        rule.onNodeWithText("Hell").performClick()
        assertEquals(NightMode.LIGHT, chosen)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun settingsSmall() {
        show(dark = false) { AppScreen(state, object : Actions {}) }
        rule.onNodeWithText("Einstellungen").performClick(); shot("einstellungen_schmal")
    }

    @Test fun settingsKeepThePlace() {
        val added = mutableListOf<WidgetKind>(); var used = ""
        var back: androidx.activity.OnBackPressedDispatcher? = null
        show { back = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher; AppScreen(state, object : Actions {
            override fun addWidget(kind: WidgetKind, device: Device?) { added += kind }
            override fun login(token: String) { used = token }
        }) }
        rule.onNodeWithText("Personen").performClick()
        rule.onNodeWithText("Einstellungen").performClick()
        rule.onNodeWithText("Personen").assertDoesNotExist()
        rule.onNodeWithText("Neuen Schlüssel eingeben").performScrollTo().performClick()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false // der Cursor blinkt endlos
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextReplacement("tskey-api-abc123-def456")
        rule.mainClock.advanceTimeBy(500); shot("einstellungen_schluessel")
        rule.onNodeWithText("Speichern").performClick(); rule.mainClock.advanceTimeBy(500); rule.mainClock.autoAdvance = true
        assertEquals("tskey-api-abc123-def456", used)
        for (t in listOf("Dienste", "Ein/Aus", "Geräteliste", "Einzelnes Gerät", "NAS")) rule.onNodeWithText(t).performScrollTo().performClick()
        assertEquals(listOf(WidgetKind.SERVICES, WidgetKind.TOGGLE, WidgetKind.LIST, WidgetKind.DEVICE, WidgetKind.NAS), added)
        shot("einstellungen_unten")
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Zurück")).performClick()
        rule.onNodeWithText("Anna").assertExists() // wieder im Bereich Personen
        rule.onNodeWithText("Einstellungen").performClick()
        rule.waitForIdle()
        rule.runOnUiThread { back!!.onBackPressed() } // Zurück-Geste
        rule.onNodeWithText("Anna").assertExists()
    }

    @Test fun pasteToken() {
        var used: String? = null
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val clip = ctx.getSystemService(android.content.ClipboardManager::class.java)
        show { AppScreen(UiState(false), object : Actions { override fun login(token: String) { used = token } }) }
        clip.setPrimaryClip(android.content.ClipData.newPlainText("", "tskey-auth-kABC-falsch"))
        rule.onNodeWithText("Aus Zwischenablage einfügen").performClick()
        rule.onNodeWithText("Das ist ein «Auth key»", substring = true).assertExists()
        shot("falscher_schluessel")
        clip.setPrimaryClip(android.content.ClipData.newPlainText("", " tskey-api-kABC-richtig\n"))
        rule.onNodeWithText("Aus Zwischenablage einfügen").performClick()
        rule.onNodeWithText("Verbinden").performClick()
        assertEquals("tskey-api-kABC-richtig", used)
    }

    @Test fun setup() { show { AppScreen(UiState(false), object : Actions {}) }; shot("einrichten") }

    @Test fun details() { show { Column { DeviceDetails(nas, state, object : Actions {}) {} } }; shot("details") }

    @Test fun off() { show { AppScreen(state.copy(vpn = VpnState()), object : Actions {}) }; shot("getrennt") }

    @Test fun suspendFromPerson() {
        var hit: User? = null
        show { Column { PersonDetails(state.users[1], object : Actions { override fun suspend(user: User) { hit = user } }) {} } }
        shot("person")
        rule.onNodeWithText("Sperren").performClick()
        rule.onAllNodesWithText("Sperren").onLast().performClick()
        assertEquals("u2", hit?.id)
    }

    @Test fun update() {
        var hit: Update? = null
        show { AppScreen(state.copy(update = Update("1.3.0", "u")), object : Actions { override fun update(update: Update) { hit = update } }) }
        shot("update")
        rule.onNodeWithText("Installieren").performClick()
        assertEquals("1.3.0", hit?.version)
    }

    @Test fun toggle() {
        var target: Boolean? = null
        show { AppScreen(state, object : Actions { override fun toggle(on: Boolean) { target = on } }) }
        rule.onNodeWithText("Verbunden").performClick()
        assertEquals(false, target)
    }

    @Test fun inviteAsAdmin() {
        var picked: String? = null
        show { AppScreen(state, object : Actions { override fun invite(role: String) { picked = role } }, startTab = 1) }
        rule.onNodeWithText("Einladen").performClick()
        rule.onNodeWithText("Kann auch Geräte, Personen und Einstellungen verwalten").performClick()
        rule.onNode(isDialog()).captureRoboImage("build/shots/einladen.png")
        rule.onNodeWithText("Link erstellen").performClick()
        assertEquals("admin", picked)
    }
}
