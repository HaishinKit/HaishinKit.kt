package com.haishinkit.gles

import android.opengl.GLES20
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.haishinkit.screen.ImageScreenObject
import com.haishinkit.screen.ScreenObjectContainer
import com.haishinkit.screen.TestSignalScreenObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TestSignalSceneBindingTest {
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
