package app.meintailnet

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Duration
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

private val NAS = Device(nodeId = "n1", name = "nas.x", os = "linux", addresses = listOf("100.101.10.1"), connectedToControl = true)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class EditorTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as App

    /** Die Vorschau entsteht in einem anderen Thread. */
    private fun settle() = repeat(40) { Thread.sleep(100); shadowOf(Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }

    @Test fun device() {
        app.repo.devices.value = listOf(NAS)
        var saved: WidgetConfig? = null
        val links = mapOf("n1" to listOf(Link("NAS-Oberfläche", "http://100.101.10.1:5000")))
        rule.setContent {
            AppTheme(true) { WidgetEditor(WidgetKind.DEVICE, WidgetConfig(), listOf(NAS), links, true, null, {}) { saved = it } }
        }
        rule.onNodeWithText("Auf den Startbildschirm").assertIsNotEnabled()
        rule.onNodeWithText("nas").performClick()
        settle()
        rule.onRoot().captureRoboImage("build/shots/editor_geraet.png")
        rule.onNodeWithText("Nur Tailscale einschalten").performScrollTo().performClick()
        rule.onNodeWithText("NAS-Oberfläche öffnen").performScrollTo().performClick()
        rule.onNodeWithText("Durchsichtig").performScrollTo().performClick()
        settle()
        rule.onRoot().captureRoboImage("build/shots/editor_design.png")
        rule.onNodeWithText("Auf den Startbildschirm").performClick()
        assertEquals(WidgetConfig(Base.BLACK, 40, false, device = "n1", tap = "http://100.101.10.1:5000"), saved)
    }

    @Test fun services() {
        val links = mapOf("n1" to listOf(Link("Home Assistant", "http://100.101.10.1:8123"), Link("Pi-hole", "http://100.101.10.1:80")))
        app.repo.devices.value = listOf(NAS); app.repo.links.value = links
        var saved: WidgetConfig? = null
        rule.setContent { AppTheme(true) { WidgetEditor(WidgetKind.SERVICES, WidgetConfig(), listOf(NAS), links, true, null, {}) { saved = it } } }
        settle(); rule.onRoot().captureRoboImage("build/shots/editor_dienste.png")
        rule.onNodeWithText("Pi-hole").performClick()
        rule.onNodeWithText("Home Assistant").performClick()
        rule.onNodeWithText("Auf den Startbildschirm").assertIsNotEnabled()
        rule.onNodeWithText("Home Assistant").performClick()
        rule.onNodeWithText("Auf den Startbildschirm").performClick()
        assertEquals(WidgetConfig(hidden = setOf("http://100.101.10.1:80")), saved)
    }

    @Test fun list() {
        app.repo.hasToken.value = true; app.repo.devices.value = listOf(NAS)
        rule.setContent { AppTheme(true) { WidgetEditor(WidgetKind.LIST, WidgetConfig(), listOf(NAS), emptyMap(), false, null, {}) {} } }
        rule.onNodeWithText("Nur Liste").performClick()
        settle()
        rule.onRoot().captureRoboImage("build/shots/editor_liste.png")
    }
}

internal fun vpnUp(app: App) {
    val cm = shadowOf(app.getSystemService(ConnectivityManager::class.java))
    val net = ShadowNetwork.newInstance(77)
    cm.addNetwork(net, null)
    cm.setNetworkCapabilities(net, ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addTransportType(NetworkCapabilities.TRANSPORT_VPN) })
    val address = LinkAddress::class.java.getConstructor(String::class.java).newInstance("100.101.10.2/32")
    cm.setLinkProperties(net, LinkProperties().apply { setLinkAddresses(listOf(address)) })
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35])
class OpenDeviceTest {
    private val app get() = RuntimeEnvironment.getApplication() as App
    private val url = "http://127.0.0.1:1/"

    @Before fun prepare() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().build())
        app.repo.devices.value = listOf(NAS)
    }

    private fun vpnUp() = vpnUp(app)

    private fun open(id: Int) = Robolectric.buildActivity(OpenDeviceActivity::class.java, OpenDeviceActivity.intent(app, id))

    @Test fun connectedOpensAtOnce() {
        vpnUp(); app.setWidget(5, WidgetConfig(device = "n1", tap = url))
        val a = open(5).create().get()
        assertEquals(url, shadowOf(a).nextStartedActivity.dataString); assertTrue(a.isFinishing)
    }

    private fun service() = Robolectric.buildActivity(OpenDeviceActivity::class.java, OpenDeviceActivity.service(app, Link("Fotos", url)))

    @Test fun serviceOpensAtOnce() {
        vpnUp()
        val a = service().create().get()
        assertEquals(url, shadowOf(a).nextStartedActivity.dataString); assertTrue(a.isFinishing)
    }

    @Test fun serviceTurnsVpnOnFirst() {
        installTailscale(app, true)
        val c = service().create(); val a = c.get()
        assertEquals("com.tailscale.ipn.CONNECT_VPN", shadowOf(a).nextStartedActivity.action)
        assertFalse(a.isFinishing); assertNull(shadowOf(a).nextStartedActivity)
    }

    @Test fun iconsComeBackWithoutNetwork() = kotlinx.coroutines.runBlocking {
        val l = Link("Fotos", "http://x.y")
        val name = java.security.MessageDigest.getInstance("SHA-256").digest(l.url.toByteArray()).joinToString("") { "%02x".format(it) } + ".png"
        val dir = java.io.File(app.filesDir, "icons").apply { mkdirs() }
        java.io.File(dir, name).outputStream().use { android.graphics.Bitmap.createBitmap(600, 300, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        app.services.loadIcons(listOf(l))
        val b = app.services.icons.value[l.url]!!
        assertEquals(144, b.width); assertEquals(72, b.height)
        app.logout()
        assertTrue(app.services.icons.value.isEmpty()); assertFalse(java.io.File(dir, name).exists())
    }

    @Test fun showsDeviceInApp() {
        vpnUp(); app.setWidget(5, WidgetConfig(device = "n1"))
        val i = shadowOf(open(5).create().get()).nextStartedActivity
        assertEquals("n1", i.getStringExtra(EXTRA_DEVICE)); assertEquals(MainActivity::class.java.name, i.component!!.className)
    }

    @Test fun turnsVpnOnFirst() {
        installTailscale(app, true)
        app.setWidget(5, WidgetConfig(device = "n1", tap = TAP_SHOW))
        val c = open(5).create(); val a = c.get() // setup() liesse die Uhr schon weiterlaufen
        assertEquals("com.tailscale.ipn.CONNECT_VPN", shadowOf(a).nextStartedActivity.action)
        assertFalse(a.isFinishing); assertNull(shadowOf(a).nextStartedActivity)
        vpnUp(); c.start().resume()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals("n1", shadowOf(a).nextStartedActivity.getStringExtra(EXTRA_DEVICE)); assertTrue(a.isFinishing)
    }

    @Test fun reportsWhenVpnStaysOff() {
        installTailscale(app, true)
        app.setWidget(5, WidgetConfig(device = "n1", tap = url))
        val a = open(5).setup().get()
        shadowOf(a).nextStartedActivity
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30))
        assertNull(shadowOf(a).nextStartedActivity); assertFalse(a.isFinishing)
    }

    @Test fun unsetOpensEditor() {
        val i = shadowOf(open(9).create().get()).nextStartedActivity
        assertEquals(9, i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)); assertEquals(WidgetConfigActivity::class.java.name, i.component!!.className)
    }

    @Test fun pinnedWidgetKeepsItsSettings() {
        val c = WidgetConfig(Base.LIGHT, 55, device = "n1", label = "NAS")
        PinReceiver().onReceive(app, Intent().putExtra("config", AppJson.encodeToString(c)).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 12))
        assertEquals(c, app.widgets.value[12])
        app.removeWidgets(setOf(12)); assertNull(Store(app).widgets[12])
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35])
class NasMonitorTest {
    private val app get() = RuntimeEnvironment.getApplication() as App

    @Test fun nothingLeavesWithoutTunnel() = kotlinx.coroutines.runBlocking {
        assertFalse(app.nas.connect(NAS, 5000, "admin", "x", null))
        assertEquals("Schalte Tailscale zuerst ein", app.nas.state.value.problem)
        assertNull(app.nas.poll())
    }

    @Test fun warnsOnce() {
        app.store.nasRan = setOf("pihole")
        val s = NasStatus(containers = listOf(NasContainer("pihole", false)))
        assertEquals(1, app.nas.newProblems(s).size); assertEquals(0, app.nas.newProblems(s).size)
        app.nas.newProblems(NasStatus(containers = listOf(NasContainer("pihole", true))))
        assertEquals(1, app.nas.newProblems(s).size)
        app.nas.setWarn(false, 80)
        assertEquals(0, app.nas.newProblems(s.copy(cpu = 99)).size); assertEquals(80, Store(app).nasLimit)
    }

    @Test fun liveWidget() {
        val dsm = FakeDsm(); dsm.server.start()
        fun idle(ms: Long) = repeat(20) { Thread.sleep(25); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms / 20)) }
        app.nas.route = { it.openConnection(java.net.Proxy.NO_PROXY) }
        val login = NasLogin("n1", "nas", "http://${dsm.server.hostName}:${dsm.server.port}", "admin", "geh&eim ", "g1")
        app.nas.use(login)
        assertFalse("ohne Widget kein Dienst", LiveService.wanted(app))
        shadowOf(AppWidgetManager.getInstance(app)).createWidget(NasWidgetReceiver::class.java, android.R.layout.simple_list_item_1)
        assertTrue(LiveService.wanted(app))
        LiveService.sync(app)
        assertEquals(LiveService::class.java.name, shadowOf(app).nextStartedService.component!!.className)

        val c = Robolectric.buildService(LiveService::class.java).create()
        idle(1_000)
        assertEquals(9, app.nas.state.value.status?.cpu)
        val texts = shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).allNotifications.map { it.extras.getCharSequence("android.text").toString() }
        assertEquals(listOf("CPU 9%   RAM 24%   61 °C"), texts)
        // use() leert den Verlauf, sonst gälte die Messung in der Testzeit noch als frisch.
        val before = dsm.paths.size
        app.nas.use(login); idle(12_000)
        assertTrue("misst weiter", dsm.paths.size > before)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF)); idle(12_000)
        app.nas.use(login)
        val off = dsm.paths.size
        idle(60_000)
        assertEquals("Bildschirm aus: keine Abfragen", off, dsm.paths.size)
        app.nas.setLive(false)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON)); idle(12_000)
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        c.destroy(); assertFalse(LiveService.running)
        dsm.server.shutdown()
    }

    @Test fun liveWarnings() {
        val busy = NasStatus(cpu = 95)
        assertEquals("kurze Spitze", 0, app.nas.newProblems(busy, true, 1_000_000).size)
        assertEquals(0, app.nas.newProblems(busy, true, 1_060_000).size)
        assertEquals(1, app.nas.newProblems(busy, true, 1_125_000).size); assertEquals(0, app.nas.newProblems(busy, true, 1_130_000).size)
        // Kurz darunter und wieder darüber meldet nicht erneut
        app.nas.newProblems(NasStatus(), true, 1_135_000); assertEquals(0, app.nas.newProblems(busy, true, 1_300_000).size)
        val sick = NasStatus(disks = listOf(NasDisk("Laufwerk 1", trouble = "DSM meldet «crashed»")))
        assertEquals("sofort", 1, app.nas.newProblems(sick, true, 1_310_000).size)
    }

    @Test fun controlFromApp() = kotlinx.coroutines.runBlocking {
        val dsm = FakeDsm(); dsm.server.start()
        app.nas.route = { it.openConnection(java.net.Proxy.NO_PROXY) }
        app.nas.use(NasLogin("n1", "nas", "http://${dsm.server.hostName}:${dsm.server.port}", "admin", "geh&eim ", "g1"))
        app.nas.newProblems(app.nas.poll()!!)
        assertNull(app.nas.container("pihole", ContainerCommand.STOP))
        assertEquals("selbst gestoppt meldet nicht", 0, app.nas.newProblems(app.nas.state.value.status!!).size)
        assertTrue(app.nas.state.value.working.isEmpty())
        assertNull(app.nas.power(restart = true)); assertEquals("reboot", dsm.power)
        dsm.server.shutdown(); app.nas.poll()
        assertNull(app.nas.state.value.error); assertTrue("startet neu" in app.nas.state.value.power!!)
    }
}
