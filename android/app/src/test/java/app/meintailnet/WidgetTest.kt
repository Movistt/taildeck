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
import org.junit.Assert.assertEquals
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

    private val list = listOf(
        Device(nodeId = "n1", name = "nas.x", os = "linux", addresses = listOf("100.101.10.1"), connectedToControl = true),
        Device(nodeId = "n2", name = "laptop.x", os = "windows", addresses = listOf("100.127.210.113"), connectedToControl = false),
    )

    @Test fun designs() {
        app.repo.hasToken.value = true; app.repo.devices.value = list
        for (p in Preset.entries) {
            val c = p.on(WidgetConfig(device = "n1", label = "Mein NAS", listOnly = true))
            assertTrue(p.matches(c))
            assertTrue("Mein NAS" in texts(render(DeviceWidget(c), "design_${p.name}_geraet", 92, 108)))
            assertTrue("100.127.210.113" in texts(render(DevicesWidget(c), "design_${p.name}_liste", 330, 130)))
            render(ToggleWidget(c), "design_${p.name}_schalter", 160, 72).let { assertRound(it) }
        }
        // Ohne Fläche bleibt der Hintergrund ganz frei, durchsichtig heisst halb deckend.
        fun corner(name: String) = android.graphics.BitmapFactory.decodeFile("build/shots/$name.png").let { android.graphics.Color.alpha(it.getPixel(it.width / 2, 6)) }
        assertEquals(0, corner("design_BARE_schalter")); assertEquals(255, corner("design_BLACK_schalter"))
        assertEquals(102, corner("design_CLEAR_schalter"))
    }

    /** Das Testbild zeigt runde Ecken nicht, darum wird der Zuschnitt selbst geprüft. */
    private fun assertRound(v: View) {
        fun all(x: View): List<View> = listOf(x) + if (x is android.view.ViewGroup) (0 until x.childCount).flatMap { all(x.getChildAt(it)) } else emptyList()
        val radius = all(v).filter { it.clipToOutline }.map { android.graphics.Outline().also { o -> it.outlineProvider.getOutline(it, o) }.radius }
        assertTrue("$radius", radius.any { kotlin.math.abs(it - 28 * v.resources.displayMetrics.density) < 1 })
    }

    @Test fun ownImage() {
        app.repo.devices.value = list
        val src = File(app.cacheDir, "bild.png")
        val big = Bitmap.createBitmap(1200, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF22AA66.toInt()) }
        src.outputStream().use { big.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val name = runBlocking { WidgetImages.add(app, android.net.Uri.fromFile(src)) }
        val saved = WidgetImages.load(app, name)!!
        assertEquals(384, saved.width); assertEquals(192, saved.height)
        render(DeviceWidget(WidgetConfig(device = "n1", image = name)), "geraet_bild", 92, 108)
        val shot = android.graphics.BitmapFactory.decodeFile("build/shots/geraet_bild.png")
        assertEquals(0xFF22AA66.toInt(), shot.getPixel(shot.width / 2, shot.height / 3))
        app.setWidget(7, WidgetConfig(device = "n1", image = name))
        assertEquals("n1", Store(app).widgets[7]?.device)
        WidgetImages.prune(app, setOf(name), 0); assertTrue(WidgetImages.load(app, name) != null)
        app.logout()
        assertEquals(null, app.widgets.value[7]?.device); assertEquals(null, WidgetImages.load(app, name))
    }

    @Test fun unset() { assertTrue("Gerät wählen" in texts(render(DeviceWidget(), "geraet_leer", 92, 108))) }

    @Test fun services() {
        assertTrue("App öffnen und Dienst hinzufügen" in texts(render(ServicesWidget(), "dienste_leer", 330, 180)))
        val names = listOf("Home Assistant", "Pi-hole", "Fotos", "NAS", "Drucker mit langem Namen", "Jellyfin", "Router")
        val all = names.map { Link(it, "http://100.101.10.1/$it") }
        fun icon(c: Long) = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { Canvas(it).drawCircle(48f, 48f, 46f, android.graphics.Paint().apply { color = c.toInt() }) }
        app.repo.devices.value = list
        app.repo.links.value = mapOf("n2" to all.drop(4), "n1" to all.take(4))
        app.services.icons.value = mapOf(all[0].url to icon(0xFF41BDF5), all[1].url to icon(0xFFE0424E), all[5].url to icon(0xFFAA5CC3))
        app.services.up.value = mapOf(all[0].url to true, all[1].url to true, all[2].url to false)
        for (p in Preset.entries) assertEquals(names, texts(render(ServicesWidget(p.on(WidgetConfig())), "design_${p.name}_dienste", 330, 180)).filter { it.length > 1 })
        // Ohne Verbindung ist nicht bekannt, was erreichbar ist.
        fun said(v: View): List<String> = listOfNotNull(v.contentDescription?.toString()) + if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { said(v.getChildAt(it)) } else emptyList()
        assertTrue("Fotos, öffnen" in said(render(ServicesWidget(), "dienste_getrennt", 330, 180)))
        vpnUp(app)
        val t = said(render(ServicesWidget(), "dienste_verbunden", 330, 180))
        assertTrue("$t", "Fotos, nicht erreichbar, öffnen" in t && "Home Assistant, erreichbar, öffnen" in t && "NAS, öffnen" in t)
        assertTrue(texts(render(ServicesWidget(), "dienste_flach", 330, 66)).none { it.length > 1 })
        render(ServicesWidget(), "dienste_schmal", 160, 180); render(ServicesWidget(), "dienste_klein", 76, 76)
        val two = ServicesWidget(WidgetConfig(hidden = all.drop(2).map { it.url }.toSet()))
        assertEquals(names.take(2), texts(render(two, "dienste_zwei", 330, 100)))
        val none = ServicesWidget(WidgetConfig(showLabel = false))
        assertTrue(texts(render(none, "dienste_ohne_namen", 330, 180)).none { it.length > 1 })
    }

    /** Was ein Eintrag einer Liste beim Antippen auslöst. Android hält das im Zuhörer der Ansicht fest. */
    private fun fillIn(v: View): android.content.Intent? {
        fun dig(o: Any?, depth: Int): android.content.Intent? {
            if (o == null || depth > 4) return null
            if (o is android.content.Intent) return o
            if (o is View || o is android.content.Context) return null
            return o.javaClass.declaredFields.filter { !it.type.isPrimitive && !java.lang.reflect.Modifier.isStatic(it.modifiers) }.firstNotNullOfOrNull { f -> runCatching { f.isAccessible = true; f.get(o) }.getOrNull()?.let { dig(it, depth + 1) } }
        }
        val info = View::class.java.getDeclaredField("mListenerInfo").apply { isAccessible = true }.get(v)
        return dig(info.javaClass.getDeclaredField("mOnClickListener").apply { isAccessible = true }.get(info), 0)
    }

    /** Tippt im gezeichneten Widget, einmal ohne und einmal mit Liste zum Scrollen. */
    @Test fun serviceTapOpensTheRightOne() {
        val all = listOf("Home Assistant", "Pi-hole", "Fotos", "NAS", "Drucker", "Jellyfin").map { Link(it, "http://100.101.10.1/${it.first()}") }
        app.repo.links.value = mapOf("n1" to all)
        fun find(v: View, d: String): View? = if (v.contentDescription == d) v else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it), d) } }
        for ((w, h) in listOf(330 to 180, 160 to 180)) for (l in all.take(4)) {
            val tile = find(render(ServicesWidget(), "dienste_tippen", w, h), "${l.label}, öffnen")!!
            // Den letzten Schritt aus einer Liste führt Robolectric nicht aus, darum zählt dort der hinterlegte Aufruf.
            val i = if (w == 160) fillIn(tile.parent as View) else {
                while (shadowOf(app).nextStartedActivity != null) Unit
                (tile.parent as View).performClick()
                shadowOf(app).nextStartedActivity
            }
            assertEquals(OpenDeviceActivity::class.java.name, i?.component?.className)
            assertEquals(l.url, i?.getStringExtra("url"))
        }
    }

    @Test fun nas() {
        assertTrue("App öffnen und NAS verbinden" in texts(render(NasWidget(), "nas_leer", 330, 120)))
        app.nas.state.value = NasState(true, "n1", "nas", NasStatus(System.currentTimeMillis(), "DS918+", 40, false, 12, 24, 0, 1, 1, listOf(NasSpace("volume1", 70))))
        for (p in Preset.entries) {
            val t = texts(render(NasWidget(p.on(WidgetConfig())), "design_${p.name}_nas", 330, 120))
            assertTrue(t.toString(), t.containsAll(listOf("nas", "12%", "24%", "70%", "40°")))
        }
        assertTrue("70%" in texts(render(NasWidget(), "nas_klein", 160, 160)))
        assertTrue("nas" !in texts(render(NasWidget(), "nas_flach", 330, 75)))
    }
}
