package com.haishinkit.screen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface

/**
 * Moving video-only 720p color bars. Add to a Screen without a capture or audio source.
 * Animation uses monotonic elapsed time; restoring a scene starts a new timeline.
 * Configure and attach on the composition thread, as with other ScreenObjects.
 */
class TestSignalScreenObject(id: String? = null) : ImageScreenObject(id) {
    override val type: String = TYPE

    /** Pattern rate in frames per second, clamped to 1..240. Defaults to 30. */
    var frameRate: Int = 30
        set(value) {
            field = value.coerceIn(1, 240)
            cachedFrame = null
            invalidateLayout()
        }

    override var elements: Map<String, String>
        get() = mapOf("frameRate" to frameRate.toString())
        set(value) { frameRate = value["frameRate"]?.toIntOrNull() ?: 30 }

    override var shouldInvalidateLayout: Boolean
        get() {
            var node: ScreenObject? = this
            while (node != null) {
                if (!node.isVisible) return false
                node = node.parent
            }
            return true
        }
        protected set(value) {}

    private var startTimeNanos: Long? = null
    private var cachedFrame: Long? = null
    private val canvas = Canvas()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 30f
    }
    private val colors = intArrayOf(Color.WHITE, Color.YELLOW, Color.CYAN, Color.GREEN, Color.MAGENTA, Color.RED, Color.BLUE, Color.BLACK)

    override fun getBounds(rect: Rect) {
        if (frame.width() == 0 && frame.height() == 0) {
            getBounds(rect, WIDTH, HEIGHT)
        } else {
            super.getBounds(rect)
        }
    }

    override fun layout(renderer: Renderer) {
        updateImage(System.nanoTime())
        super.layout(renderer)
    }

    internal fun updateImage(timeNanos: Long) {
        val start = startTimeNanos
        if (start == null || timeNanos < start) startTimeNanos = timeNanos
        // Bound elapsed time before conversion to avoid overflow after very long runtimes.
        val elapsed = ((timeNanos.toDouble() - startTimeNanos!!.toDouble()) / 1_000_000_000.0).coerceIn(0.0, Int.MAX_VALUE.toDouble())
        val index = (elapsed * frameRate).toLong()
        if (cachedFrame == index) return
        if (bitmap == null) bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        canvas.setBitmap(bitmap)
        for (i in colors.indices) {
            paint.color = colors[i]
            canvas.drawRect((i * WIDTH / 8).toFloat(), 0f, ((i + 1) * WIDTH / 8).toFloat(), HEIGHT.toFloat(), paint)
        }
        paint.color = Color.argb(217, 0, 0, 0)
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), 140f, paint)
        paint.color = Color.WHITE
        val position = (index % (WIDTH - 24) * 9 % (WIDTH - 24)).toFloat()
        canvas.drawRect(position, 150f, position + 24, (HEIGHT - 10).toFloat(), paint)
        canvas.drawText("HaishinKit  •  $WIDTH × $HEIGHT  •  $frameRate fps  •  #$index", 30f, 55f, paint)
        cachedFrame = index
    }

    companion object {
        const val TYPE: String = "testSignal"
        private const val WIDTH = 1280
        private const val HEIGHT = 720
    }
}
