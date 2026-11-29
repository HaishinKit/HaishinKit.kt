package com.haishinkit.media.source

import android.annotation.SuppressLint
import android.content.Context
import android.util.Range
import android.util.Size
import android.view.Surface
import com.haishinkit.graphics.DynamicRangeMode
import com.haishinkit.graphics.ImageOrientation
import com.haishinkit.media.MediaMixer

/**
 * Captures video from an Android Camera2 device.
 *
 * Grant camera permission before opening the source. Attach it with `MediaMixer.attachVideo`.
 *
 * @property cameraId The Camera2 device identifier; defaults to `"0"`.
 */
@Suppress("UNUSED")
class Camera2Source(
    private val context: Context,
    val cameraId: String = DEFAULT_CAMERA_ID,
) : VideoSource {
    /**
     * Whether to enable the camera torch when supported by the device.
     */
    var isTorchEnabled: Boolean = false
        set(value) {
            field = value
            output?.updateControls()
        }

    /** Whether the opened camera supports a torch. False before opening. */
    val isTorchSupported: Boolean
        get() = output?.isTorchSupported == true

    /** Supported zoom ratios of the opened camera; 1x before opening. */
    val zoomRatioRange: Range<Float>
        get() = output?.zoomRatioRange ?: Range(1f, 1f)

    /** Requested zoom ratio. Clamped to the camera range when applied. */
    var zoomRatio: Float = 1f
        set(value) {
            require(value.isFinite() && value > 0f) { "Zoom ratio must be finite and positive." }
            field = value
            output?.updateControls()
        }

    /** Maximum capture dimensions in sensor coordinates, or null for the default selection. */
    var maximumSize: Size? = null

    override var surface: Surface? = null
        set(value) {
            if (field == value) return
            field = value
            value?.let {
                output?.createCaptureSession(it)
            }
        }

    override var videoSize: Size = Size(0, 0)
        private set

    override val imageOrientation: ImageOrientation
        get() = output?.imageOrientation ?: ImageOrientation.UP

    internal val isBackFacing: Boolean
        get() = output?.isBackFacing == true

    override val dynamicRangeMode: DynamicRangeMode get() = selectedDynamicRangeMode

    /** Counts camera request completions separately from encoder output. Null without an active capture session. */
    val captureStatistics: CameraCaptureStatistics? get() = output?.captureStatistics

    private var selectedDynamicRangeMode = DynamicRangeMode.SDR

    @Volatile
    private var output: Camera2Output? = null
        set(value) {
            if (field == value) return
            field?.close()
            field = value
        }

    /** Selects SDR or HLG10 before opening the camera. */
    constructor(context: Context, cameraId: String = DEFAULT_CAMERA_ID, dynamicRangeMode: DynamicRangeMode) : this(context, cameraId) {
        selectedDynamicRangeMode = dynamicRangeMode
    }

    /**
     * Opens the camera and selects a capture size using the mixer screen dimensions.
     *
     * The caller must already have camera permission.
     *
     * @return The result of opening the camera.
     */
    @SuppressLint("MissingPermission")
    override suspend fun open(mixer: MediaMixer): Result<Unit> {
        if (dynamicRangeMode == DynamicRangeMode.HLG && mixer.dynamicRangeMode != dynamicRangeMode) return Result.failure(IllegalArgumentException("HLG camera requires an HLG mixer"))
        val output = Camera2Output(context, this, cameraId)
        this.output = output
        return output.open().mapCatching {
            videoSize =
                checkNotNull(output.getCameraSize(mixer.screen.frame, maximumSize)) {
                    "No compatible capture size for camera $cameraId."
                }
            output.updateControls()
        }
    }

    override suspend fun close(): Result<Unit> = output?.close() ?: Result.success(Unit)

    private companion object {
        private const val DEFAULT_CAMERA_ID = "0"
        private val TAG = Camera2Source::class.java.simpleName
    }
}
