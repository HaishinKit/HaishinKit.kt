package com.haishinkit.sample.pag

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.libpag.PAGFile
import java.io.File
import kotlin.math.roundToLong

@RunWith(AndroidJUnit4::class)
class PagDecoderTest {
    @Test
    fun oneSourceFrameRemainsDrawableWithThePreviewRateLimit() {
        // Opt-in external fixture: do not redistribute third-party PAG assets in this repository.
        val name = InstrumentationRegistry.getArguments().getString("pagFixture")
        assumeTrue("Supply pagFixture in the target app's files directory", name != null)
        val bytes = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, name!!).readBytes()
        val file = checkNotNull(PAGFile.Load(bytes))
        file.setDuration((1_000_000.0 / file.frameRate()).roundToLong())
        val decoder = createPagDecoder(file)
        try {
            assertEquals(1, decoder.numFrames())
            val bitmap = Bitmap.createBitmap(decoder.width(), decoder.height(), Bitmap.Config.ARGB_8888)
            try {
                assertTrue(decoder.copyFrameTo(bitmap, 0))
            } finally {
                bitmap.recycle()
            }
        } finally {
            decoder.release()
        }
    }
}
