package com.haishinkit.gles

import android.graphics.Bitmap
import android.graphics.Rect
import android.opengl.GLES20
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.haishinkit.screen.ImageScreenObject
import com.haishinkit.screen.Screen
import com.haishinkit.screen.ScreenObjectContainer
import com.haishinkit.screen.ScreenObjectFactory
import com.haishinkit.screen.TestSignalScreenObject
import com.haishinkit.screen.scene.SceneFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class TestSignalSceneBindingTest {
    @Test fun threadedBindingsUseOwnershipAtTheTimeOfEachMutation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val screen = Screen.createOpenGL(context)
        val signal = TestSignalScreenObject()
        val inner = ScreenObjectContainer().apply { addChild(signal) }
        val outer = ScreenObjectContainer().apply { addChild(inner) }
        val host = ScreenObjectContainer().apply { addChild(outer) }
        var assignments = 0
        val laterImage =
            object : ImageScreenObject() {
                override var textureId: Int
                    get() = super.textureId
                    internal set(value) {
                        super.textureId = value
                        if (value > 0) assignments++
                    }
            }.apply {
                bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            }
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        var phase = 0
        var oldTexture = 0
        val callback =
            object : Screen.Callback() {
                override fun onEnterFrame() {
                    try {
                        when (phase) {
                            0 ->
                                if (signal.textureId > 0 && GLES20.glIsTexture(signal.textureId)) {
                                    oldTexture = signal.textureId
                                    // Both mutations run inside the same compositor callback.
                                    host.removeChild(outer)
                                    inner.removeChild(signal)
                                    phase = 1
                                }
                            1 -> {
                                assertEquals(0, signal.textureId)
                                assertTrue(!GLES20.glIsTexture(oldTexture))
                                host.addChild(outer)
                                inner.addChild(laterImage)
                                phase = 2
                            }
                            2 ->
                                if (assignments > 0) {
                                    assertEquals(1, assignments)
                                    assertEquals(GLES20.GL_NO_ERROR, GLES20.glGetError())
                                    screen.unregisterCallback(this)
                                    done.countDown()
                                    phase = 3
                                }
                        }
                    } catch (error: Throwable) {
                        failure.set(error)
                        screen.unregisterCallback(this)
                        done.countDown()
                    }
                }
            }
        try {
            screen.addChild(host)
            screen.registerCallback(callback)
            assertTrue("Timed out waiting for compositor callbacks", done.await(15, TimeUnit.SECONDS))
            failure.get()?.let { throw it }
        } finally {
            screen.unregisterCallback(callback)
            screen.dispose() // Queued cleanup; do not recycle bitmaps concurrently with its last frame.
        }
    }

    @Test fun rendersTheSharedSceneWithoutACaptureDevice() {
        val graphics = GraphicsContext()
        graphics.open(null)
        graphics.makeCurrent(null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = SceneFile.read(instrumentation.context.assets.open("test_signal.scene").use { it.readBytes() })
        val scene = ScreenObjectFactory().create(file.snapshot)
        val screen = com.haishinkit.gles.screen.Screen(context)
        val renderer = com.haishinkit.gles.screen.Renderer(context)
        val framebuffer = Framebuffer().apply { bounds = Rect(0, 0, 1280, 720) }
        try {
            screen.addChild(scene)
            scene.layout(renderer)
            framebuffer.render {
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                scene.draw(renderer)
                val pixel = ByteBuffer.allocateDirect(4)
                GLES20.glReadPixels(116, 174, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixel)
                assertTrue("Expected the yellow color bar", (pixel[0].toInt() and 255) > 240 && (pixel[1].toInt() and 255) > 240 && (pixel[2].toInt() and 255) < 10)
            }
            assertEquals(GLES20.GL_NO_ERROR, GLES20.glGetError())
        } finally {
            screen.removeChild(scene)
            renderer.release()
            framebuffer.release()
            (scene.findById("signal") as TestSignalScreenObject).bitmap?.recycle()
            graphics.close()
        }
    }

    @Test fun deeplyNestedSignalAndImageBindDetachAndRebindIndependently() {
        val graphics = GraphicsContext()
        graphics.open(null)
        graphics.makeCurrent(null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val screen = com.haishinkit.gles.screen.Screen(context)
        val signal = TestSignalScreenObject()
        val image = ImageScreenObject()
        val inner =
            ScreenObjectContainer().apply {
                addChild(signal)
                addChild(image)
            }
        val outer = ScreenObjectContainer().apply { addChild(inner) }
        try {
            screen.addChild(outer)
            assertTrue(signal.textureId > 0)
            assertTrue(image.textureId > 0)
            assertNotEquals(signal.textureId, image.textureId)
            screen.removeChild(outer)
            assertEquals(0, signal.textureId)
            assertEquals(0, image.textureId)
            screen.addChild(outer)
            assertTrue(signal.textureId > 0)
            assertTrue(image.textureId > 0)
            assertNotEquals(signal.textureId, image.textureId)
            assertEquals(GLES20.GL_NO_ERROR, GLES20.glGetError())
        } finally {
            screen.removeChild(outer)
            graphics.close()
        }
    }
}
