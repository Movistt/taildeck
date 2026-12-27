package app.meintailnet

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [31, 35])
class IconTest {
    @Test fun ownIcon() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals(R.mipmap.ic_launcher, app.applicationInfo.icon)
        val icon = app.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        val b = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 432, 432)
        icon.draw(Canvas(b))
        File("build/shots").mkdirs()
        File("build/shots/symbol.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val colors = (0 until 432 step 4).flatMap { x -> (0 until 432 step 4).map { y -> b.getPixel(x, y) } }
        assertTrue("Orange und Weiss fehlen", 0xFFFF8157.toInt() in colors && 0xFFFFFFFF.toInt() in colors)
    }
}
