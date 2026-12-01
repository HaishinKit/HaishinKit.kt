package com.haishinkit.screen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import java.lang.ref.WeakReference

/**
 * Moving 720p color bars with optional synthesized stereo audio, requiring no capture device.
 * Animation uses monotonic elapsed time; restoring a scene starts a new timeline.
 * Configure and attach on the composition thread, as with other ScreenObjects.
 */
class TestSignalScreenObject(id: String? = null) : ImageScreenObject(id) {
    override val type: String = TYPE

    /**
     * Optional 48 kHz PCM16 stereo input: left 440 Hz and right 880 Hz, peak amplitude 0.2.
     * Attach to a free track with `MediaMixer.attachAudio(track, audioSource)` to mix the tones.
     * No local speaker is opened. Opening resets the sample clock; detaching closes the source.
     * Audio is paced by the mixer's input worker, not a background timer. Video and audio
     * timelines are not calibrated for measuring absolute A/V synchronization.
     */
    val audioSource: com.haishinkit.media.source.PcmAudioSource by lazy { com.haishinkit.media.source.TestSignalAudioSource() }

    override var textureId: Int
        get() = super.textureId
        internal set(value) {
            super.textureId = value
            uploadedFrame = null
        }

    /** Pattern rate in frames per second, clamped to 1..240. Defaults to 30. */
    var frameRate: Int = 30
        set(value) {
            field = value.coerceIn(1, 240)
            cachedFrame = null
            uploadedFrame = null
            invalidateLayout()
        }

    override var elements: Map<String, String>
        get() = additionalElements + ("frameRate" to frameRate.toString())
        set(value) {
            additionalElements = value.toMap()
            val rate = value["frameRate"]
            frameRate = rate?.takeIf { DECIMAL.matches(it) }?.toLongOrNull()?.coerceIn(1L, 240L)?.toInt() ?: 30
        }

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

    private var needsRendererLayout = true
    private var generatedBitmap: Bitmap? = null
    private var additionalElements: Map<String, String> = emptyMap()
    private var uploadedFrame: Long? = null
    private var uploadedTexture = -1
    private var uploadedRenderer: WeakReference<Renderer>? = null
    private var startTimeNanos: Long? = null
    private var cachedFrame: Long? = null
    private val canvas = Canvas()
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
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

    override fun invalidateLayout() {
        super.invalidateLayout()
        needsRendererLayout = true
    }

    override fun layout(renderer: Renderer) {
        layoutAt(renderer, System.nanoTime())
    }

    internal fun layoutAt(
        renderer: Renderer,
        timeNanos: Long,
    ) {
        val left = bounds.left
        val top = bounds.top
        val right = bounds.right
        val bottom = bounds.bottom
        getBounds(bounds)
        val geometryChanged = left != bounds.left || top != bounds.top || right != bounds.right || bottom != bounds.bottom
        if (!shouldInvalidateLayout || bounds.isEmpty) return
        updateImage(timeNanos)
        if (needsRendererLayout || geometryChanged || uploadedFrame != cachedFrame || uploadedTexture != textureId || uploadedRenderer?.get() !== renderer) {
            renderer.layout(this)
            uploadedFrame = cachedFrame
            uploadedTexture = textureId
            uploadedRenderer = WeakReference(renderer)
            needsRendererLayout = false
        }
    }

    internal fun updateImage(timeNanos: Long) {
        val start = startTimeNanos
        if (start == null || timeNanos < start) startTimeNanos = timeNanos
        // Split seconds/remainder so long uptime does not lose fractional-frame precision.
        val elapsed = (timeNanos - startTimeNanos!!).coerceIn(0, Int.MAX_VALUE.toLong() * 1_000_000_000)
        val index = elapsed / 1_000_000_000 * frameRate + elapsed % 1_000_000_000 * frameRate / 1_000_000_000
        val target = bitmap
        if (target !== generatedBitmap || target == null || target.isRecycled || !target.isMutable ||
            target.width != WIDTH || target.height != HEIGHT || target.config != Bitmap.Config.ARGB_8888
        ) {
            bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
            generatedBitmap = bitmap
            cachedFrame = null
            uploadedFrame = null
        }
        if (cachedFrame == index) return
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

        internal fun hasSignals(container: ScreenObjectContainer): Boolean =
            if (container is com.haishinkit.gles.screen.ThreadScreen) container.hasTestSignals() else container.findByClass(TestSignalScreenObject::class.java).isNotEmpty()

        private const val WIDTH = 1280
        private const val HEIGHT = 720
        private val DECIMAL = Regex("[+-]?[0-9]+")
    }
}
