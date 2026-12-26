package app.meintailnet

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StoreTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun tokenIsEncryptedAndSurvives() {
        Store(ctx).token = "tskey-api-kABC-geheim"
        assertEquals("tskey-api-kABC-geheim", Store(ctx).token)
        val raw = ctx.getSharedPreferences("store", Context.MODE_PRIVATE).all.toString()
        assertFalse("geheim" in raw)
        Store(ctx).clear()
        assertNull(Store(ctx).token)
    }
}
