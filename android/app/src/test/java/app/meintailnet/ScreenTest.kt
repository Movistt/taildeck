package app.meintailnet

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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

    @Test fun searchUpdates() {
        var asked = 0; var got: Update? = null
        val a = object : Actions { override fun checkUpdate() { asked++ }; override fun update(update: Update) { got = update } }
        show { AppScreen(state.copy(version = "1.3.0", updateNote = "TailDeck 1.4.0 ist da", update = Update("1.4.0", "x")), a) }
        rule.onNodeWithText("Einstellungen").performClick()
        rule.onNodeWithText("Nach Updates suchen").performClick()
        rule.onNodeWithText("1.4.0 installieren").performClick()
        rule.onNode(isDialog()).captureRoboImage("build/shots/update.png")
        assertEquals(1, asked); assertEquals("1.4.0", got?.version)
    }

    @Test fun connecting() { show { Connecting("NAS", false, {}, {}) }; shot("verbinde") }

    @Test fun settings() {
        var chosen: Int? = null
        show { AppScreen(state, object : Actions { override fun night(mode: Int) { chosen = mode } }) }
        rule.onNodeWithText("Einstellungen").performClick()
        rule.onNode(isDialog()).captureRoboImage("build/shots/einstellungen.png")
        rule.onNodeWithText("Hell").performClick()
        assertEquals(NightMode.LIGHT, chosen)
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
