package com.haishinkit.screen

import android.graphics.Color
import android.graphics.Rect
import com.haishinkit.screen.scene.SceneFile
import com.haishinkit.screen.scene.ScreenObjectSnapshotFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TestSignalScreenObjectTest {
    @Test fun drawsBarsAndReusesBitmapWhileAnimating() {
        val signal = TestSignalScreenObject()
        signal.updateImage(0)
        val bitmap = signal.bitmap!!
        assertEquals(Color.YELLOW, bitmap.getPixel(200, 300))
        assertEquals(Color.WHITE, bitmap.getPixel(5, 300))
        signal.updateImage(1_000_000_000)
        assertSame(bitmap, signal.bitmap)
        assertEquals(Color.WHITE, bitmap.getPixel(275, 300))
        assertEquals(Color.YELLOW, bitmap.getPixel(200, 300))
        assertTrue(signal.shouldInvalidateLayout)
        val nested = ScreenObjectContainer().apply { addChild(signal) }
        val root = ScreenObjectContainer().apply { addChild(nested) }
        root.layout(MockRenderer())
        assertTrue(root.shouldInvalidateLayout)
        nested.isVisible = false
        assertFalse(root.shouldInvalidateLayout)
        nested.isVisible = true
        assertTrue(root.shouldInvalidateLayout)
        assertEquals(Rect(0, 0, 1280, 720), signal.bounds)
    }

    @Test fun animatedChildDoesNotRelayoutStaticSiblings() {
        val root = ScreenObjectContainer().apply { frame = Rect(0, 0, 1280, 720) }
        val still = ImageScreenObject().apply { frame = Rect(0, 0, 20, 20) }
        root.addChild(still)
        root.addChild(TestSignalScreenObject())
        root.layout(MockRenderer())
        still.layoutMargin.left = 50
        root.layout(MockRenderer())
        assertEquals(0, still.bounds.left)
        root.frame = Rect(0, 0, 1400, 720)
        root.layout(MockRenderer())
        assertEquals(50, still.bounds.left)
    }

    @Test fun sceneRoundTripWithoutResources() {
        val signal =
            TestSignalScreenObject("signal").apply {
                frameRate = 60
                frame = Rect(0, 0, 640, 360)
                layoutMargin.left = 12
            }
        val root = ScreenObjectContainer("root").apply { addChild(signal) }
        val snapshot = ScreenObjectSnapshotFactory().create(root)
        val file = SceneFile.read(SceneFile(snapshot).write())
        val restored = ScreenObjectFactory().create(file.snapshot).findById("signal") as TestSignalScreenObject
        assertEquals(60, restored.frameRate)
        assertEquals(signal.frame, restored.frame)
        assertEquals(12, restored.layoutMargin.left)
        assertTrue(file.resources.isEmpty())
        assertEquals(mapOf("frameRate" to "60"), restored.elements)
    }

    @Test fun sharedBinarySceneFixture() {
        val bytes = javaClass.classLoader!!.getResourceAsStream("test_signal.scene")!!.use { it.readBytes() }
        val file = SceneFile.read(bytes)
        val signal = ScreenObjectFactory().create(file.snapshot).findById("signal") as TestSignalScreenObject
        assertEquals(60, signal.frameRate)
        assertEquals(Rect(0, 0, 640, 360), signal.frame)
        assertTrue(file.resources.isEmpty())
    }

    @Test fun sharedSceneFixture() {
        val bytes = javaClass.classLoader!!.getResourceAsStream("test_signal_scene.json")!!.use { it.readBytes() }
        val file = SceneFile.read(bytes)
        val signal = ScreenObjectFactory().create(file.snapshot).findById("signal") as TestSignalScreenObject
        assertEquals(60, signal.frameRate)
        assertEquals(24, signal.layoutMargin.top)
        assertEquals(16, signal.layoutMargin.left)
        assertEquals(Rect(0, 0, 640, 360), signal.frame)
    }

    @Test fun cachedFramesDoNotUploadAgainButRebindingDoes() {
        var uploads = 0
        val renderer =
            object : Renderer {
                override fun layout(screenObject: ScreenObject) {
                    uploads++
                }

                override fun draw(screenObject: ScreenObject) {}
            }
        val signal = TestSignalScreenObject().apply { frameRate = 1 }
        signal.layoutAt(renderer, 0)
        // Unchanged frames do not notify again. Geometry and explicit invalidation do.
        signal.layoutAt(renderer, 500_000_000)
        assertEquals(1, uploads)
        signal.textureId = signal.textureId
        signal.layoutAt(renderer, 500_000_000)
        assertEquals(2, uploads)
        signal.layoutAt(renderer, 1_000_000_000)
        assertEquals(3, uploads)
        signal.layoutAt(MockRenderer(), 1_000_000_000)
        signal.layoutAt(renderer, 1_000_000_000)
        assertEquals(4, uploads)
    }

    @Test fun customRendererGetsGeometryChangesBetweenPatternTicks() {
        var updates = 0
        val layouts = mutableListOf<Rect>()
        val renderer =
            object : Renderer {
                override fun layout(screenObject: ScreenObject) {
                    updates++
                    layouts.add(Rect(screenObject.bounds))
                }

                override fun draw(screenObject: ScreenObject) {}
            }
        val root = ScreenObjectContainer().apply { frame = Rect(0, 0, 1280, 720) }
        val signal =
            TestSignalScreenObject().apply {
                frameRate = 1
                frame = Rect(0, 0, 640, 360)
            }
        root.addChild(signal)
        signal.layoutAt(renderer, 0)
        signal.layoutMargin.left = 10
        signal.layoutAt(renderer, 500_000_000)
        assertEquals(Rect(10, 0, 650, 360), layouts.last())
        signal.frame = Rect(0, 0, 320, 180)
        signal.layoutAt(renderer, 500_000_000)
        assertEquals(Rect(10, 0, 330, 180), layouts.last())
        signal.invalidateLayout()
        signal.layoutAt(renderer, 500_000_000)
        assertEquals(4, updates)
    }

    @Test fun preservesMetadataAndUsesTheSwiftIntegerRange() {
        val signal = TestSignalScreenObject()
        signal.elements = mapOf("frameRate" to "2147483648", "name" to "共通の信号")
        assertEquals(240, signal.frameRate)
        assertEquals("共通の信号", signal.elements["name"])
        signal.elements = mapOf("frameRate" to "-2147483649")
        assertEquals(1, signal.frameRate)
    }

    @Test fun hiddenFirstLayoutDoesNotAllocateOrStartTheTimeline() {
        for (hideAncestor in listOf(false, true)) {
            val root = ScreenObjectContainer().apply { frame = Rect(0, 0, 1280, 720) }
            val signal = TestSignalScreenObject()
            root.addChild(signal)
            if (hideAncestor) root.isVisible = false else signal.isVisible = false
            root.layout(MockRenderer())
            assertEquals(null, signal.bitmap)
            root.isVisible = true
            signal.isVisible = true
            signal.layoutAt(MockRenderer(), 1_000_000_000)
            val reference = TestSignalScreenObject().apply { updateImage(0) }
            assertTrue(signal.bitmap!!.sameAs(reference.bitmap))
        }
    }

    @Test fun replacesExternallyAssignedBitmapsBeforeUsingCachedFrames() {
        val signal = TestSignalScreenObject()
        signal.updateImage(0)
        val immutable = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        signal.bitmap = immutable
        signal.updateImage(0)
        assertEquals(1280, signal.bitmap!!.width)
        assertEquals(720, signal.bitmap!!.height)
        assertTrue(signal.bitmap!!.isMutable)
        signal.bitmap = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        signal.updateImage(0)
        assertEquals(1280, signal.bitmap!!.width)
        signal.bitmap!!.recycle()
        signal.updateImage(0)
        assertFalse(signal.bitmap!!.isRecycled)
        signal.elements = mapOf("frameRate" to "６０")
        assertEquals(30, signal.frameRate)
    }

    @Test fun acceptsLegacyDefaultsAndClampsRate() {
        val signal = TestSignalScreenObject()
        signal.elements = emptyMap()
        assertEquals(30, signal.frameRate)
        signal.frameRate = 999
        assertEquals(240, signal.frameRate)
        signal.frameRate = -1
        assertEquals(1, signal.frameRate)
    }
}
