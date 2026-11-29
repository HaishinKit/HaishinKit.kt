package com.haishinkit.screen

import android.graphics.Rect
import com.haishinkit.screen.scene.SceneFile
import com.haishinkit.screen.scene.ScreenObjectSnapshotFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WebViewScreenObjectTest {
    @Test fun sceneRoundTripAndOpaqueFallback() {
        val context = RuntimeEnvironment.getApplication()
        val web =
            WebViewScreenObject(context, "web").apply {
                frame = Rect(0, 0, 640, 360)
                layoutMargin.left = 24
                elements = mapOf("url" to "https://example.com/overlay", "html" to "<b>配信</b>", "frameRate" to "12", "future" to "retained")
            }
        val file = SceneFile.read(SceneFile(ScreenObjectSnapshotFactory().create(web)).write())
        val restored = ScreenObjectFactory(context).create(file.snapshot) as WebViewScreenObject
        assertEquals(web.elements, restored.elements)
        assertEquals(web.frame, restored.frame)
        assertEquals(24, restored.layoutMargin.left)
        assertTrue(file.resources.isEmpty())
        assertTrue(restored.isRunning)
        val opaque = ScreenObjectFactory().create(file.snapshot)
        assertTrue(opaque is NullScreenObject)
        assertFalse(opaque.isVisible)
        assertEquals(file.snapshot, ScreenObjectSnapshotFactory().create(opaque))
        restored.stop()
        assertFalse(restored.isRunning)
        assertEquals(web.elements, restored.elements)
    }

    @Test fun sharedSceneAndLimits() {
        val context = RuntimeEnvironment.getApplication()
        val bytes = javaClass.classLoader!!.getResourceAsStream("web_view.scene")!!.use { it.readBytes() }
        val file = SceneFile.read(bytes)
        val web = ScreenObjectFactory(context).create(file.snapshot).findById("web") as WebViewScreenObject
        assertTrue(web.html.contains("#ff0000"))
        assertEquals(10, web.frameRate)
        assertEquals(Rect(0, 0, 320, 180), web.frame)
        assertEquals("Web overlay", web.elements["name"])
        web.frameRate = 100
        assertEquals(30, web.frameRate)
        web.elements = mapOf("frameRate" to "-12")
        assertEquals(1, web.frameRate)
        web.elements = mapOf("frameRate" to "invalid")
        assertEquals(15, web.frameRate)
        web.parent?.removeChild(web)
        val parent = ScreenObjectContainer().apply { addChild(web) }
        parent.isVisible = false
        assertFalse(web.shouldInvalidateLayout)
        parent.isVisible = true
        assertTrue(web.shouldInvalidateLayout)
        web.stop()
        parent.layout(
            object : Renderer {
                override fun layout(screenObject: ScreenObject) {}

                override fun draw(screenObject: ScreenObject) {}
            },
        )
        assertFalse(web.shouldInvalidateLayout)
        web.start()
        assertTrue(web.shouldInvalidateLayout)
        web.stop()
    }
}
