package app.meintailnet

import android.app.Activity
import android.appwidget.AppWidgetHostView
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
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
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class WidgetTest {
    private val app get() = RuntimeEnvironment.getApplication() as App

    private fun render(widget: GlanceAppWidget, name: String, w: Int, h: Int): View {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val views = runBlocking { widget.compose(app, size = DpSize(w.dp, h.dp)) }
        val frame = AppWidgetHostView(activity) // Listen füllt Android nur in diesem Rahmen
        val density = activity.resources.displayMetrics.density
        activity.setContentView(frame, FrameLayout.LayoutParams((w * density).toInt(), (h * density).toInt()))
        frame.addView(views.apply(activity, frame))
        // Die Liste erhält ihre Zeilen erst nach dem Einfügen, danach braucht es ein neues Layout.
        repeat(3) {
            shadowOf(Looper.getMainLooper()).idle()
            frame.measure(
                View.MeasureSpec.makeMeasureSpec((w * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((h * density).toInt(), View.MeasureSpec.EXACTLY),
            )
            frame.layout(0, 0, frame.measuredWidth, frame.measuredHeight)
        }
        val bmp = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(bmp))
        File("build/shots").mkdirs()
        File("build/shots/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return frame
    }

    private fun texts(v: View): List<String> = when (v) {
        is android.widget.TextView -> listOf(v.text.toString())
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun toggle() {
        app.vpn.value = VpnState()
        assertTrue("Getrennt" in texts(render(ToggleWidget(), "widget_schalter", 150, 64)))
    }

    @Test fun devices() {
        app.repo.hasToken.value = true
        app.repo.devices.value = listOf(
            Device(nodeId = "n1", name = "nas.x", addresses = listOf("100.101.10.1"), connectedToControl = true),
            Device(nodeId = "n2", name = "laptop.x", addresses = listOf("100.127.210.113"), connectedToControl = false),
        )
        val t = texts(render(DevicesWidget(), "widget_geraete", 330, 190))
        assertTrue(t.toString(), "1" in t && "100.101.10.1" in t)
    }
}
