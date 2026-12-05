package com.haishinkit.pag

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.opengl.GLES20
import android.os.SystemClock
import com.haishinkit.screen.ImageScreenObject
import com.haishinkit.screen.Renderer
import org.libpag.PAGDecoder
import org.libpag.PAGFile
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Renders a PAG document in an SDR OpenGL ES offscreen composition.
 *
 * Construct and control this object from one owner thread. The source is opened once on a
 * private worker; the object owns and closes the returned stream. Call [close] when removed.
 * Cancellation and closing an active stream run synchronously on the thread calling [close].
 * For UI-thread use, both [cancelOpen] and the returned stream's `close()` must return promptly.
 * Loading is limited to 16 MiB, source dimensions to 4096 px, and output to 320 px / 12 updates
 * per second. Playback loops using elapsed time, including time spent paused. No audio is played.
 * Vulkan and HDR renderers are unsupported.
 *
 * @param openDocument Opens a fresh source stream on the decode worker.
 * @param cancelOpen Cancels a pending source open; called by [close] on the calling thread.
 * @param onReady Called on the decode worker after the first frame, with decoded width and height
 * in pixels. Dispatch screen insertion and UI updates to their owning threads.
 * @param onError Called on the decode worker when loading or playback fails, before closure.
 * Callbacks must not throw. Cancellation suppresses subsequent callbacks where possible;
 * callbacks already in flight may complete.
 * @param id Optional screen object identifier.
 */
class PagScreenObject(
    openDocument: () -> InputStream,
    cancelOpen: () -> Unit = {},
    private val onReady: (Int, Int) -> Unit,
    private val onError: (Exception) -> Unit,
    id: String? = null,
) : ImageScreenObject(id), AutoCloseable {
    override val type = "pag"

    override var shouldInvalidateLayout: Boolean
        get() = super.shouldInvalidateLayout || pending.get() != null
        protected set(value) {
            super.shouldInvalidateLayout = value
        }

    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val resetPlaybackRetry = AtomicBoolean(false)
    private val pending = AtomicReference<Bitmap?>()
    private val spare = AtomicReference<Bitmap?>()
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val input = PagInput(openDocument, cancelOpen)
    private val loadingTask = AtomicReference<Future<*>?>()
    private val canvas = Canvas()
    private var displayBitmap: Bitmap? = null
    private val copyPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }

    // Accessed and released only on the decode worker.
    private var decoder: PAGDecoder? = null

    /** Starts one-time asynchronous loading and looping playback. Repeated calls do nothing. */
    fun playAnimation() {
        if (closed.get() || !started.compareAndSet(false, true)) return
        val task =
            worker.submit {
                try {
                    if (closed.get()) return@submit
                    val decoder = createDecoder().also { this.decoder = it }
                    input.checkOpen()
                    check(renderFrame(decoder, 0)) { "Cannot decode the first PAG frame on this device." }
                    if (!closed.get()) onReady(decoder.width(), decoder.height())
                    if (!closed.get()) scheduleFrames(decoder)
                } catch (error: Exception) {
                    if (!closed.get()) onError(error)
                    close()
                }
            }
        loadingTask.set(task)
        if (closed.get()) task.cancel(true)
    }

    /** Suspends frame decoding while true; resuming follows the elapsed playback clock. */
    fun setPaused(value: Boolean) {
        paused.set(value)
        if (value) resetPlaybackRetry.set(true)
    }

    override fun layout(renderer: Renderer) {
        pending.getAndSet(null)?.let { frame ->
            if (bitmap !== displayBitmap || displayBitmap == null || bitmap?.width != frame.width || bitmap?.height != frame.height) {
                bitmap = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
                displayBitmap = bitmap
                canvas.setBitmap(displayBitmap)
            }
            canvas.drawBitmap(frame, 0f, 0f, copyPaint)
            spare.compareAndSet(null, frame)
        }
        super.layout(renderer)
    }

    override fun draw(renderer: Renderer) {
        if (bitmap == null) return
        // This SDR example uses the default GLES backend. Canvas pixels are premultiplied.
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        try {
            super.draw(renderer)
        } finally {
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }
    }

    /**
     * Cancels loading and schedules native release without joining the decode worker.
     *
     * The cancellation callback and active input stream's `close()` execute synchronously on
     * the calling thread and may block if their implementations block. They must return promptly
     * when this method is called from the UI thread. Idempotent; the object cannot be reused.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        loadingTask.getAndSet(null)?.cancel(true)
        runCatching { input.close() }
        worker.execute {
            decoder?.release()
            decoder = null
        }
        worker.shutdown()
        pending.set(null)
        spare.set(null)
    }

    private fun createDecoder(): PAGDecoder {
        val file =
            checkNotNull(PAGFile.Load(input.readBytes())) {
                "This file is not a supported PAG animation."
            }
        input.checkOpen()
        return createPagDecoder(file)
    }

    private fun scheduleFrames(decoder: PAGDecoder) {
        val start = SystemClock.elapsedRealtime()
        val count = decoder.numFrames()
        val fps = decoder.frameRate()
        var last = 0
        val retry = PagPlaybackRetry()
        worker.scheduleWithFixedDelay({
            if (resetPlaybackRetry.getAndSet(false)) retry.reset()
            if (!closed.get() && !paused.get()) {
                try {
                    val index = (((SystemClock.elapsedRealtime() - start).toDouble() * fps / 1000).toLong() % count).toInt()
                    val needsDecode = index != last && decoder.checkFrameChanged(index)
                    if (retry.decode(SystemClock.elapsedRealtime(), needsDecode) { renderFrame(decoder, index) }) {
                        last = index
                    }
                } catch (error: Exception) {
                    if (!closed.get()) onError(error)
                    close()
                }
            }
            if (paused.get()) retry.reset()
        }, 84, 84, TimeUnit.MILLISECONDS)
    }

    private fun renderFrame(
        decoder: PAGDecoder,
        index: Int,
    ): Boolean {
        val frame =
            spare.getAndSet(null)
                ?: Bitmap.createBitmap(decoder.width(), decoder.height(), Bitmap.Config.ARGB_8888)
        if (!decoder.copyFrameTo(frame, index)) {
            spare.compareAndSet(null, frame)
            return false
        }
        if (!closed.get()) pending.getAndSet(frame)?.let { spare.compareAndSet(null, it) }
        return true
    }
}

/** Keeps one-frame documents drawable even when rounding at 12 fps would produce zero frames. */
internal fun createPagDecoder(file: PAGFile): PAGDecoder {
    val largestDimension = maxOf(file.width(), file.height())
    require(file.width() > 0 && file.height() > 0 && largestDimension <= 4096) { "PAG composition size is outside the sample limit." }
    require(file.frameRate().isFinite() && file.frameRate() > 0) { "The PAG has no valid frame rate." }
    val scale = (320f / largestDimension).coerceAtMost(1f)
    var decoder = checkNotNull(PAGDecoder.Make(file, 12f, scale)) { "Cannot create a PAG decoder." }
    if (decoder.numFrames() == 0) {
        decoder.release()
        decoder = checkNotNull(PAGDecoder.Make(file, file.frameRate(), scale)) { "Cannot create a PAG decoder." }
    }
    if (decoder.width() <= 0 || decoder.height() <= 0 || decoder.numFrames() <= 0 || !decoder.frameRate().isFinite() || decoder.frameRate() <= 0) {
        decoder.release()
        error("The PAG has no drawable frames.")
    }
    // Decoding is still scheduled at most once per 84 ms; frame selection uses the decoder clock.
    return decoder
}
