package com.haishinkit.app

import android.graphics.Rect
import com.haishinkit.lottie.LottieScreen
import com.haishinkit.screen.ScreenObjectContainer
import com.haishinkit.screen.TestSignalScreenObject
import com.haishinkit.screen.TextScreenObject
import com.haishinkit.screen.WebViewScreenObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [29])
class SampleBitmapLayersTest {
    @Test fun signalLayersCountAgainstTheSameBudgetAsWebPages() {
        val root = ScreenObjectContainer().apply { frame = Rect(0, 0, 1280, 720) }
        repeat(9) { root.addChild(TestSignalScreenObject().apply { frame = Rect(0, 0, 64, 36) }) }
        assertEquals(8_294_400L, SampleBitmapLayers.livePixels(root))
        assertTrue(SampleBitmapLayers.livePixels(root) + 640L * 360 > SampleBitmapLayers.MAXIMUM_PIXELS)
    }

    @Test fun nestedTextAnimationAndIntrinsicWebPagesUseTheirBackingSizes() {
        val context = RuntimeEnvironment.getApplication()
        val root = ScreenObjectContainer().apply { frame = Rect(0, 0, 1280, 720) }
        val group = ScreenObjectContainer().apply { frame = Rect(0, 0, 640, 360) }
        root.addChild(group)
        group.addChild(WebViewScreenObject(context))
        group.addChild(LottieScreen(context).apply { frame = Rect(0, 0, 100, 50) })
        val text =
            TextScreenObject().apply {
                value = "Hello"
                size = 32f
                frame = Rect(0, 0, 200, 100)
            }
        group.addChild(text)
        val textPixels = SampleBitmapLayers.pixels("text", 200, 100, false, false, "Hello", 32f)
        assertEquals(1280L * 720 + 5000 + textPixels, SampleBitmapLayers.livePixels(root))
    }
}
