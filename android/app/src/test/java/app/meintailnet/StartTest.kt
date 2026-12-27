package app.meintailnet

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31, 35])
class LaunchTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun showsSetup() { rule.onNodeWithText("Mit deinem Tailscale-Konto verbinden").assertExists() }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35])
class LockTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = RuntimeEnvironment.getApplication() as App

    @Test fun locksAfterAMinute() {
        val s = rule.activityRule.scenario
        fun away(ms: Long) {
            s.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(ms))
            s.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            rule.waitForIdle()
        }
        away(120_000); rule.onNodeWithText("TailDeck ist gesperrt").assertDoesNotExist()
        app.store.lock = true
        away(61_000); rule.onNodeWithText("TailDeck ist gesperrt").assertDoesNotExist() // Handy ohne Bildschirmsperre
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        away(5_000); rule.onNodeWithText("TailDeck ist gesperrt").assertDoesNotExist()
        away(61_000); rule.onNodeWithText("TailDeck ist gesperrt").assertExists()
        rule.onNodeWithText("Mit deinem Tailscale-Konto verbinden").assertDoesNotExist()
        // Kurz weg und zurück entsperrt nicht
        away(1_000); rule.onNodeWithText("TailDeck ist gesperrt").assertExists()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35])
class AwayTest {
    private val app get() = RuntimeEnvironment.getApplication() as App

    @Before fun work() = WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().build())

    private fun commands(vararg events: WifiEvent, waitMs: Long): List<String?> {
        installTailscale(app, false)
        kotlinx.coroutines.runBlocking {
            val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
            watchHome(app, "Zuhause", scope, kotlinx.coroutines.flow.flow { events.forEach { emit(it); kotlinx.coroutines.delay(50) } }, waitMs)
            kotlinx.coroutines.delay(200)
            scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
        }
        return shadowOf(app as Application).broadcastIntents.filter { it.component?.packageName == Vpn.PKG }.map { it.action }
    }

    @Test fun leavingHomeConnects() = assertEquals(listOf("com.tailscale.ipn.CONNECT_VPN"), commands(WifiEvent(1, "Zuhause"), WifiEvent(1, null), waitMs = 10))
    @Test fun leavingOtherWifiDoesNot() = assertEquals(emptyList<String>(), commands(WifiEvent(1, "Büro"), WifiEvent(1, null), waitMs = 10))
    @Test fun shortBreakDoesNot() = assertEquals(emptyList<String>(), commands(WifiEvent(1, "Zuhause"), WifiEvent(1, null), WifiEvent(2, "Zuhause"), waitMs = 80))
    @Test fun changingAccessPointDoesNot() = assertEquals(emptyList<String>(), commands(WifiEvent(1, "Zuhause"), WifiEvent(2, "Zuhause"), WifiEvent(1, null), waitMs = 10))

    @Test fun wifiNames() {
        assertEquals("Mein \"WLAN\"", wifiName("\"Mein \"WLAN\"\"")); assertNull(wifiName("<unknown ssid>")); assertNull(wifiName(null))
    }

    @Test fun servicesAnswer() {
        val png = java.io.ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val web = okhttp3.mockwebserver.MockWebServer()
        web.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = when (request.path) {
                "/" -> okhttp3.mockwebserver.MockResponse().setResponseCode(302).setHeader("Location", "/web/")
                "/web/" -> okhttp3.mockwebserver.MockResponse().setBody("<link rel='icon' href='https://fremd.example/x.png' sizes='512x512'><link rel=icon href=bild.png>")
                "/web/bild.png" -> okhttp3.mockwebserver.MockResponse().setBody(okio.Buffer().write(png))
                else -> okhttp3.mockwebserver.MockResponse().setResponseCode(404)
            }
        }
        web.start()
        val link = Link("Web", "http://${web.hostName}:${web.port}"); val dead = Link("Aus", "http://127.0.0.1:1"); val mail = Link("Mail", "mailto:x@y")
        kotlinx.coroutines.runBlocking { app.services.check(listOf(link, dead, mail), true) }
        assertEquals(mapOf(link.url to true, dead.url to false), app.services.up.value)
        assertEquals(setOf(link.url), app.services.icons.value.keys)
        kotlinx.coroutines.runBlocking { app.services.check(listOf(link), false) }
        assertTrue(app.services.up.value.isEmpty())
        web.shutdown()
        assertEquals(listOf("/b.png?x=1&y=2", "/a.ico"), iconLinks("""<LINK rel="shortcut icon" href=/a.ico><link href='/b.png?x=1&amp;y=2' rel="icon" sizes="192x192"><link rel="icon" href="c.svg"><link rel="mask-icon" href="c.png">"""))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35])
class ToggleTest {
    private val app get() = RuntimeEnvironment.getApplication() as App

    @Before fun work() = WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().build())

    private fun install(withActivity: Boolean) = installTailscale(app, withActivity)

    private fun tap() = Robolectric.buildActivity(ToggleActivity::class.java).create().get()

    @Test fun startsCurrentTailscale() {
        install(true)
        val a = tap()
        val i = shadowOf(a).nextStartedActivity
        assertEquals("com.tailscale.ipn.CONNECT_VPN", i.action)
        assertEquals("com.tailscale.ipn.AutomationActivity", i.component!!.className)
        assertTrue(a.isFinishing)
    }

    @Test fun olderTailscaleGetsBroadcast() {
        install(false)
        tap()
        val i = shadowOf(app as Application).broadcastIntents.single { it.component?.packageName == Vpn.PKG }
        assertEquals("com.tailscale.ipn.CONNECT_VPN", i.action)
        assertEquals("com.tailscale.ipn.IPNReceiver", i.component!!.className)
    }

    @Test fun withoutTailscale() {
        val a = tap()
        assertNull(shadowOf(a).nextStartedActivity); assertNull(app.pending.value); assertTrue(a.isFinishing)
    }
}

/** Stellt die offizielle App nach, neuere Versionen haben eine eigene Activity für Befehle. */
fun installTailscale(app: Application, withActivity: Boolean) {
    val pm = shadowOf(app.packageManager)
    pm.installPackage(PackageInfo().apply {
        packageName = Vpn.PKG
        applicationInfo = ApplicationInfo().apply { packageName = Vpn.PKG }
    })
    pm.addActivityIfNotPresent(ComponentName(Vpn.PKG, "${Vpn.PKG}.MainActivity"))
    if (withActivity) pm.addActivityIfNotPresent(ComponentName(Vpn.PKG, "${Vpn.PKG}.AutomationActivity"))
    pm.addIntentFilterForActivity(
        ComponentName(Vpn.PKG, "${Vpn.PKG}.MainActivity"),
        IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
    )
}
