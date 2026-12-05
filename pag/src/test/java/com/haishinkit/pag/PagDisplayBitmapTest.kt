package com.haishinkit.pag

import android.graphics.Bitmap
import android.graphics.Color
import com.haishinkit.screen.Renderer
import com.haishinkit.screen.ScreenObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PagDisplayBitmapTest {
    @Test
    fun sameSizeExternalBitmapsCannotReplaceTheDecodeDestination() {
        val overlay = PagScreenObject(openDocument = { error("No decoder needed") }, onReady = { _, _ -> }, onError = { throw it })
        val renderer =
            object : Renderer {
                override fun layout(screenObject: ScreenObject) = Unit

                override fun draw(screenObject: ScreenObject) = Unit
            }

        @Suppress("UNCHECKED_CAST")
        val pending = PagScreenObject::class.java.getDeclaredField("pending").apply { isAccessible = true }.get(overlay) as AtomicReference<Bitmap?>
        try {
            // Exercise both an initial placeholder and replacement of an already bound destination.
            listOf(Color.RED, Color.GREEN).forEach { color ->
                val placeholder = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
                overlay.bitmap = placeholder
                val frame = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                pending.set(frame)
                overlay.layout(renderer)
                assertNotSame(placeholder, overlay.bitmap)
                assertEquals(color, overlay.bitmap!!.getPixel(0, 0))
            }
        } finally {
            overlay.close()
            overlay.bitmap = null
        }
    }
}
