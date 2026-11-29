package com.haishinkit.screen

import android.graphics.Color
import android.graphics.Rect
import android.opengl.GLES20
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.haishinkit.gles.Framebuffer
import com.haishinkit.gles.GraphicsContext
import com.haishinkit.screen.scene.SceneFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class WebViewRenderingTest {
    @Test fun stopBeforeQueuedCaptureRunsDoesNotCreateTheRetiredPage() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val web =
            WebViewScreenObject(instrumentation.targetContext).apply {
                html = "<html><body>retired page</body></html>"
                frame = Rect(0, 0, 64, 64)
            }
        val renderer =
            object : Renderer {
                override fun layout(screenObject: ScreenObject) {}

                override fun draw(screenObject: ScreenObject) {}
            }
        val observed = CountDownLatch(1)
        val createdPage = AtomicBoolean(true)
        instrumentation.runOnMainSync {
            // Hold the main looper while the compositor queues its first capture.
            val composition = Thread { web.layout(renderer) }
            composition.start()
            composition.join(3000)
            assertFalse(composition.isAlive)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                val pageField = WebViewScreenObject::class.java.getDeclaredField("page").apply { isAccessible = true }
                createdPage.set(pageField.get(web) != null)
                observed.countDown()
            }
            // This cancellation occurs before both the capture and the observation above run.
            web.stop()
        }
        assertTrue(observed.await(5, TimeUnit.SECONDS))
        assertFalse(createdPage.get())
        instrumentation.waitForIdleSync()
    }

    @Test fun hiddenStopStartDoesNotCreateAPageDuringCleanup() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val web = WebViewScreenObject(instrumentation.targetContext).apply { html = "<b>hidden</b>" }
        val parent =
            ScreenObjectContainer().apply {
                addChild(web)
                isVisible = false
            }
        web.stop()
        web.start()
        parent.layout(
            object : Renderer {
                override fun layout(screenObject: ScreenObject) {}

                override fun draw(screenObject: ScreenObject) {}
            },
        )
        instrumentation.waitForIdleSync()
        val pageField = WebViewScreenObject::class.java.getDeclaredField("page").apply { isAccessible = true }
        assertNull(pageField.get(web))
        web.stop()
    }

    @Test fun snapshotFailureClearsTheFrameAndAllowsRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val web =
            WebViewScreenObject(instrumentation.targetContext).apply {
                html = "<html><body style='background:#ff0000'></body></html>"
                frame = Rect(0, 0, 64, 64)
            }
        val renderer =
            object : Renderer {
                override fun layout(screenObject: ScreenObject) {}

                override fun draw(screenObject: ScreenObject) {}
            }
        try {
            for (i in 0 until 100) {
                web.layout(renderer)
                if (web.bitmap?.getPixel(32, 32) == Color.RED) break
                Thread.sleep(100)
            }
            assertEquals(Color.RED, web.bitmap?.getPixel(32, 32))
            instrumentation.runOnMainSync {
                val pageField = WebViewScreenObject::class.java.getDeclaredField("page").apply { isAccessible = true }
                val page = pageField.get(web)!!
                val viewField = page.javaClass.getDeclaredField("view").apply { isAccessible = true }
                (viewField.get(page) as android.webkit.WebView).destroy()
                viewField.set(
                    page,
                    object : android.webkit.WebView(instrumentation.targetContext) {
                        override fun draw(canvas: android.graphics.Canvas) {
                            throw IllegalStateException("Simulated draw failure")
                        }
                    },
                )
            }
            for (i in 0 until 100) {
                web.layout(renderer)
                if (!web.isRunning) break
                Thread.sleep(100)
            }
            assertFalse(web.isRunning)
            assertNull(web.bitmap)
            web.start()
            for (i in 0 until 100) {
                web.layout(renderer)
                if (web.bitmap?.getPixel(32, 32) == Color.RED) break
                Thread.sleep(100)
            }
            assertEquals(Color.RED, web.bitmap?.getPixel(32, 32))
        } finally {
            web.stop()
            web.layout(renderer)
            instrumentation.waitForIdleSync()
        }
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test
    fun rendererTerminationStopsOnlyTheOverlayAndCanRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val web =
            WebViewScreenObject(instrumentation.targetContext).apply {
                html = "<html><body style='background:#ff0000'></body></html>"
                frame = Rect(0, 0, 64, 64)
            }
        val parent =
            ScreenObjectContainer().apply {
                frame = Rect(0, 0, 64, 64)
                addChild(web)
            }
        val renderer =
            object : Renderer {
                override fun layout(screenObject: ScreenObject) {}

                override fun draw(screenObject: ScreenObject) {}
            }
        try {
            for (i in 0 until 100) {
                parent.layout(renderer)
                if (web.bitmap?.getPixel(32, 32) == Color.RED) break
                Thread.sleep(100)
            }
            assertEquals(Color.RED, web.bitmap?.getPixel(32, 32))
            var terminated = false
            instrumentation.runOnMainSync {
                val pageField = WebViewScreenObject::class.java.getDeclaredField("page").apply { isAccessible = true }
                val page = pageField.get(web)!!
                val viewField = page.javaClass.getDeclaredField("view").apply { isAccessible = true }
                terminated = (viewField.get(page) as android.webkit.WebView).webViewRenderProcess?.terminate() == true
            }
            assertTrue(terminated)
            for (i in 0 until 100) {
                parent.layout(renderer)
                if (!web.isRunning) break
                Thread.sleep(100)
            }
            assertFalse(web.isRunning)
            assertNull(web.bitmap)
            web.start()
            for (i in 0 until 100) {
                parent.layout(renderer)
                if (web.bitmap?.getPixel(32, 32) == Color.RED) break
                Thread.sleep(100)
            }
            assertEquals(Color.RED, web.bitmap?.getPixel(32, 32))
        } finally {
            web.stop()
            parent.layout(renderer)
            instrumentation.waitForIdleSync()
        }
    }

    @Test fun transparentScriptedPageCompositesWithoutDoublePremultiplication() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val graphics = GraphicsContext()
        graphics.open(null)
        graphics.makeCurrent(null)
        val screen = com.haishinkit.gles.screen.Screen(context)
        val renderer = com.haishinkit.gles.screen.Renderer(context)
        val framebuffer = Framebuffer().apply { bounds = Rect(0, 0, 64, 64) }
        val web =
            WebViewScreenObject(context).apply {
                frame = Rect(0, 0, 64, 64)
                html = "<html><body style='margin:0;background:transparent'><script>setTimeout(()=>document.body.style.background='rgba(255,0,0,0.5)',100)</script></body></html>"
            }
        try {
            screen.addChild(web)
            var ready = false
            for (i in 0 until 100) {
                web.layout(renderer)
                if (web.bitmap?.getPixel(32, 32)?.let { Color.alpha(it) in 125..130 && Color.red(it) > 240 } == true) {
                    ready = true
                    break
                }
                Thread.sleep(100)
            }
            assertTrue("Scripted translucent page did not render", ready)
            framebuffer.render {
                GLES20.glClearColor(0f, 0f, 1f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                web.draw(renderer)
                val pixel = ByteBuffer.allocateDirect(4)
                GLES20.glReadPixels(32, 32, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixel)
                assertTrue((pixel[0].toInt() and 255) in 125..130)
                assertTrue((pixel[2].toInt() and 255) in 125..130)
            }
            assertEquals(GLES20.GL_NO_ERROR, GLES20.glGetError())
        } finally {
            web.stop()
            screen.removeChild(web)
            renderer.release()
            framebuffer.release()
            web.bitmap?.recycle()
            graphics.close()
        }
    }

    @Test fun rendersRestoredHTMLAndReplacesPage() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val file = instrumentation.context.assets.open("web_view.scene").use { SceneFile.read(it.readBytes()) }
        val web = ScreenObjectFactory(instrumentation.targetContext).create(file.snapshot).findById("web") as WebViewScreenObject
        val renderer =
            object : Renderer {
                override fun layout(screenObject: ScreenObject) {}

                override fun draw(screenObject: ScreenObject) {}
            }

        fun awaitColor(color: Int) {
            var actual = 0
            repeat(100) {
                web.layout(renderer)
                val bitmap = web.bitmap
                if (bitmap != null) {
                    actual = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                    if (actual == color) return
                }
                Thread.sleep(100)
            }
            assertEquals(color, actual)
        }
        try {
            awaitColor(Color.RED)
            web.html = "<html><body style='margin:0;background:#0000ff;width:100vw;height:100vh'></body></html>"
            web.frame = Rect(0, 0, 80, 40)
            awaitColor(Color.BLUE)
            assertEquals(80, web.bitmap!!.width)
            assertEquals(40, web.bitmap!!.height)
            web.stop()
            assertFalse(web.isRunning)
            val parent = web.parent!!
            parent.isVisible = false
            parent.layout(renderer)
            assertNull(web.bitmap)
            parent.isVisible = true
            web.start()
            awaitColor(Color.BLUE)
        } finally {
            web.stop()
            instrumentation.waitForIdleSync()
        }
    }
}
