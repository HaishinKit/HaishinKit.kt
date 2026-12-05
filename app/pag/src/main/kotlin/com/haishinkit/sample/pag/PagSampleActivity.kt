package com.haishinkit.sample.pag

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.haishinkit.graphics.VideoGravity
import com.haishinkit.media.MediaMixer
import com.haishinkit.pag.PagScreen
import com.haishinkit.screen.ImageScreenObject
import com.haishinkit.screen.ScreenObject
import com.haishinkit.view.HkSurfaceView
import java.lang.ref.WeakReference

/** Opens a local document and displays the MediaMixer program output, not a separate PAGView. */
class PagSampleActivity : ComponentActivity() {
    private lateinit var mixer: MediaMixer
    private lateinit var preview: HkSurfaceView
    private lateinit var status: TextView
    private var current: PagScreen? = null
    private var loading: PagScreen? = null
    private var selectedUri: Uri? = null
    private var isStarted = false
    private val picker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) openPag(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mixer = MediaMixer(applicationContext)
        mixer.screen.frame = Rect(0, 0, 640, 360)
        mixer.screen.addChild(createBackdrop())

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left + 16, bars.top + 16, bars.right + 16, bars.bottom + 16)
            insets
        }
        status = TextView(this).apply { text = "Choose a PAG animation to inspect its alpha in MediaMixer." }
        root.addView(status)
        preview = HkSurfaceView(this)
        preview.dataSource = WeakReference(mixer)
        preview.videoGravity = VideoGravity.RESIZE_ASPECT
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(
            Button(this).apply {
                text = "Open .pag"
                setOnClickListener { picker.launch(arrayOf("*/*")) }
            },
        )
        root.addView(
            Button(this).apply {
                text = "Clear"
                setOnClickListener { clearOverlay() }
            },
        )
        setContentView(root)
        savedInstanceState?.getString(SELECTED_URI)?.let {
            selectedUri = Uri.parse(it)
            openPag(selectedUri!!)
        }
    }

    override fun onStart() {
        super.onStart()
        isStarted = true
        mixer.startRunning()
        current?.setPaused(false)
        loading?.setPaused(false)
    }

    override fun onStop() {
        isStarted = false
        current?.setPaused(true)
        loading?.setPaused(true)
        mixer.stopRunning()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(SELECTED_URI, selectedUri?.toString())
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        clearOverlay()
        preview.dataSource = null
        mixer.dispose()
        super.onDestroy()
    }

    private fun openPag(uri: Uri) {
        loading?.close()
        status.text = "Loading PAG…"
        val resolver = applicationContext.contentResolver
        val cancellation = CancellationSignal()
        lateinit var candidate: PagScreen
        candidate =
            PagScreen(
                openDocument = {
                    val descriptor = checkNotNull(resolver.openAssetFileDescriptor(uri, "r", cancellation)) { "Cannot open the selected file." }
                    try {
                        descriptor.createInputStream()
                    } catch (error: Exception) {
                        descriptor.close()
                        throw error
                    }
                },
                cancelOpen = cancellation::cancel,
                onReady = { width, height ->
                    runOnUiThread {
                        if (loading === candidate && !isDestroyed) {
                            current?.let {
                                mixer.screen.removeChild(it)
                                it.close()
                            }
                            candidate.frame = Rect(0, 0, width, height)
                            candidate.horizontalAlignment = ScreenObject.HORIZONTAL_ALIGNMENT_CENTER
                            candidate.verticalAlignment = ScreenObject.VERTICAL_ALIGNMENT_MIDDLE
                            mixer.screen.addChild(candidate)
                            candidate.setPaused(!isStarted)
                            current = candidate
                            selectedUri = uri
                            loading = null
                            status.text = "PAG overlay • $width×$height decoded"
                        }
                    }
                },
                onError = { error ->
                    runOnUiThread {
                        if (!isDestroyed && (loading === candidate || current === candidate)) {
                            if (loading === candidate) loading = null
                            status.text = error.message ?: "Cannot load the selected PAG animation."
                            val accepted = selectedUri
                            if (current == null && accepted != null && accepted != uri) openPag(accepted)
                        }
                    }
                },
            )
        loading = candidate
        candidate.setPaused(!isStarted)
        candidate.playAnimation()
    }

    private fun clearOverlay() {
        loading?.close()
        loading = null
        current?.let {
            mixer.screen.removeChild(it)
            it.close()
        }
        current = null
        selectedUri = null
        status.text = "Choose a PAG animation to inspect its alpha in MediaMixer."
    }

    private fun createBackdrop() =
        ImageScreenObject().apply {
            val width = 640
            val height = 360
            frame = Rect(0, 0, width, height)
            bitmap =
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                    val colors = intArrayOf(Color.rgb(27, 63, 100), Color.rgb(72, 105, 142))
                    val pixels =
                        IntArray(width * height) { index ->
                            colors[(index % width / 40 + index / width / 40) % 2]
                        }
                    setPixels(pixels, 0, width, 0, 0, width, height)
                }
        }

    companion object {
        private const val SELECTED_URI = "selectedPagUri"
    }
}
