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
