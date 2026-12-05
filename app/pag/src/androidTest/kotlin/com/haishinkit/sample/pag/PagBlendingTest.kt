package com.haishinkit.sample.pag

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.haishinkit.screen.ImageScreenObject
import com.haishinkit.screen.Screen
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class PagBlendingTest {
    @Test
    fun halfTransparentWhiteOverBlackIsHalfIntensity() {
        val screen = Screen.createOpenGL(InstrumentationRegistry.getInstrumentation().targetContext)
        val overlay = PagScreenObject(openDocument = { error("No decoder needed") }, onReady = { _, _ -> }, onError = { throw it })
        try {
            screen.frame = Rect(0, 0, 32, 32)
            screen.addChild(
                ImageScreenObject().apply {
                    frame = Rect(0, 0, 32, 32)
                    bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
                },
            )
            overlay.frame = Rect(0, 0, 32, 32)
            overlay.bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.argb(128, 255, 255, 255)) }
            screen.addChild(overlay)
            val intensity = AtomicInteger(-1)
            val deadline = SystemClock.uptimeMillis() + 10_000
            while (SystemClock.uptimeMillis() < deadline) {
                val ready = CountDownLatch(1)
                screen.readPixels { image ->
                    image?.let {
                        intensity.set(Color.red(it.getPixel(16, 16)))
                        it.recycle()
                    }
                    ready.countDown()
                }
                assertTrue("Timed out reading mixer pixels", ready.await(3, TimeUnit.SECONDS))
                if (intensity.get() in 126..130) break
                Thread.sleep(50)
            }
            assertTrue("Expected about 128, got ${intensity.get()}", intensity.get() in 126..130)
        } finally {
            overlay.close()
            screen.dispose()
        }
    }
}
