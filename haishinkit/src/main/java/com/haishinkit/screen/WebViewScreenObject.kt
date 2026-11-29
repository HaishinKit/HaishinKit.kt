package com.haishinkit.screen

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Video-only web overlay. Web page audio is not captured by MediaMixer.
 * Configure on the composition thread. Browser work runs on the main thread with one request
 * in flight. Call [stop] before discarding this object to release page scripts and resources.
 * Only load trusted scene files: inline HTML can run scripts and make network requests.
 */
class WebViewScreenObject(context: Context, id: String? = null) : ImageScreenObject(id) {
    override val type: String = TYPE

    override var textureId: Int
        get() = super.textureId
        internal set(value) {
            super.textureId = value
            uploadedTexture = -1
        }

    /** HTTP(S) URL. Also serves as the base URL for inline [html]. */
    var url: String = ""
        set(value) {
            if (field == value) return
            field = value
            resetPage()
        }

    /** Inline HTML takes precedence over [url] when nonempty. */
    var html: String = ""
        set(value) {
            if (field == value) return
            field = value
            resetPage()
        }

    /** Maximum snapshots per second, clamped to 1..30. */
    var frameRate: Int = 15
        set(value) {
            field = value.coerceIn(1, 30)
        }

    /** Transient playback state; not serialized in scene files. */
    @Volatile
    var isRunning: Boolean = true
        private set

    override var elements: Map<String, String>
        get() = extra + mapOf("url" to url, "html" to html, "frameRate" to frameRate.toString())
        set(value) {
            extra = value.toMap()
            url = value["url"] ?: ""
            html = value["html"] ?: ""
            frameRate = value["frameRate"]?.takeIf { DECIMAL.matches(it) }?.toLongOrNull()?.coerceIn(1L, 30L)?.toInt() ?: 15
        }

    override var shouldInvalidateLayout: Boolean
        get() {
            if (failedRevision.get() == revision) return true
            if (needsClear) return true
            if (!isRunning) return false
            return effectivelyVisible
        }
        protected set(value) {}

    private val applicationContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val inFlight = AtomicBoolean(false)
    private val result = AtomicReference<Frame?>(null)
    private val failedRevision = AtomicInteger(-1)
    private var extra: Map<String, String> = emptyMap()

    @Volatile
    private var revision = 0
    private var lastRequestNanos: Long? = null
    private var imageWidth = 0
    private var imageHeight = 0
    private var imageRevision = -1

    @Volatile
    private var needsClear = false
    private var uploadedTexture = -1
    private var uploadedRenderer: WeakReference<Renderer>? = null
    private val effectivelyVisible: Boolean
        get() {
            var node: ScreenObject? = this
            while (node != null) {
                if (!node.isVisible) return false
                node = node.parent
            }
            return true
        }

    // Accessed only on the main thread.
    private var page: Page? = null
    private var pageRevision = -1

    /** Resumes rendering, recreating the browser on the next visible frame. */
    @Synchronized
    fun start() {
        isRunning = true
        invalidateLayout()
    }

    /** Stops and releases the page on the main thread and clears its image. */
    @Synchronized
    fun stop() {
        isRunning = false
        needsClear = true
        // Do not recycle a GPU input from a lifecycle thread while it may still be in use.
        revision++
        lastRequestNanos = null
        result.getAndSet(null)?.bitmap?.recycle()
        handler.post {
            page?.close()
            page = null
            pageRevision = -1
            result.getAndSet(null)?.bitmap?.recycle()
        }
    }

    override fun getBounds(rect: Rect) {
        if (frame.width() == 0 && frame.height() == 0) getBounds(rect, 1280, 720) else super.getBounds(rect)
    }

    @Synchronized
    override fun layout(renderer: Renderer) {
        if (failedRevision.getAndSet(-1) == revision) stop()
        val oldLeft = bounds.left
        val oldTop = bounds.top
        val oldRight = bounds.right
        val oldBottom = bounds.bottom
        getBounds(bounds)
        val geometryChanged = oldLeft != bounds.left || oldTop != bounds.top || oldRight != bounds.right || oldBottom != bounds.bottom
        val width = bounds.width()
        val height = bounds.height()
        if (!shouldInvalidateLayout || (html.isEmpty() && !allowed(url)) || width !in 1..4096 || height !in 1..4096 || width.toLong() * height > 8_388_608) {
            bitmap = null
            needsClear = false
            return
        }
        if (!isRunning || needsClear) {
            bitmap = null
            needsClear = false
            if (!isRunning) return
        }
        if (!effectivelyVisible) return
        if (imageRevision != revision || imageWidth != width || imageHeight != height) bitmap = null
        var updated = false
        result.getAndSet(null)?.let { frame ->
            if (frame.revision == revision && frame.bitmap.width == width && frame.bitmap.height == height) {
                bitmap = frame.bitmap
                imageWidth = width
                imageHeight = height
                imageRevision = revision
                updated = true
            } else {
                frame.bitmap.recycle()
            }
        }
        // Upload only on the composition thread. The browser never mutates an uploaded bitmap.
        if (updated || geometryChanged || textureId != uploadedTexture || uploadedRenderer?.get() !== renderer) {
            renderer.layout(this)
            uploadedTexture = textureId
            uploadedRenderer = WeakReference(renderer)
        }
        val now = System.nanoTime()
        val previous = lastRequestNanos
        if (previous != null && now >= previous && now - previous < 1_000_000_000L / frameRate) return
        if (!inFlight.compareAndSet(false, true)) return
        lastRequestNanos = now
        val version = revision
        val requestedUrl = url
        val requestedHtml = html
        handler.post {
            try {
                if (!isRunning || revision != version) return@post
                if (pageRevision != version) {
                    page?.close()
                    page = Page(applicationContext, requestedUrl, requestedHtml) { failedRevision.set(version) }
                    pageRevision = version
                }
                if (!isRunning || revision != version) return@post
                val image = page?.snapshot(width, height)
                if (image != null) {
                    if (isRunning && revision == version) {
                        result.getAndSet(Frame(version, image))?.bitmap?.recycle()
                    } else {
                        image.recycle()
                    }
                }
            } catch (_: RuntimeException) {
                // A missing/failed browser provider must not terminate the application.
                page?.close()
                page = null
                pageRevision = version
                failedRevision.set(version)
                Log.w("WebViewScreenObject", "Unable to capture the web overlay")
            } finally {
                inFlight.set(false)
            }
        }
    }

    @Synchronized
    override fun draw(renderer: Renderer) {
        if (bitmap != null && isRunning) super.draw(renderer)
    }

    private fun resetPage() {
        revision++
        lastRequestNanos = null
        bitmap = null
        result.getAndSet(null)?.bitmap?.recycle()
        handler.post {
            page?.close()
            page = null
            pageRevision = -1
        }
        invalidateLayout()
    }

    private data class Frame(val revision: Int, val bitmap: Bitmap)

    @SuppressLint("SetJavaScriptEnabled")
    private class Page(context: Context, url: String, html: String, onGone: () -> Unit) {
        private val view = WebView(context)
        private var closed = false

        init {
            view.setBackgroundColor(Color.TRANSPARENT)
            view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            view.settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }
            view.webViewClient =
                object : WebViewClient() {
                    override fun onRenderProcessGone(
                        view: WebView,
                        detail: RenderProcessGoneDetail,
                    ): Boolean {
                        close()
                        onGone()
                        return true
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean = !allowed(request.url.toString())

                    @Deprecated("Legacy navigation callback")
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        url: String,
                    ): Boolean = !allowed(url)
                }
            if (html.isNotEmpty()) {
                view.loadDataWithBaseURL(url.takeIf { allowed(it) }, html, "text/html", "UTF-8", null)
            } else if (allowed(url)) {
                view.loadUrl(url)
            }
        }

        fun snapshot(
            width: Int,
            height: Int,
        ): Bitmap? {
            if (closed) return null
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }

        fun close() {
            if (closed) return
            closed = true
            view.destroy()
        }
    }

    companion object {
        const val TYPE: String = "webView"
        private val DECIMAL = Regex("[+-]?[0-9]+")

        private fun allowed(url: String): Boolean = url.startsWith("https://", true) || url.startsWith("http://", true) || url == "about:blank"
    }
}
