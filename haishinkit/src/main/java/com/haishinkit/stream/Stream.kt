package com.haishinkit.stream

import android.content.Context
import android.util.Log
import androidx.core.util.Pools
import com.haishinkit.BuildConfig
import com.haishinkit.codec.AudioCodec
import com.haishinkit.codec.Codec
import com.haishinkit.codec.VideoCodec
import com.haishinkit.graphics.DynamicRangeMode
import com.haishinkit.media.AudioMixingDataSource
import com.haishinkit.media.CodecOutputBuffer
import com.haishinkit.media.MediaBuffer
import com.haishinkit.media.MediaLink
import com.haishinkit.media.MediaOutput
import com.haishinkit.media.MediaOutputDataSource
import com.haishinkit.media.MediaOutputRegistry
import com.haishinkit.media.MediaType
import com.haishinkit.screen.Screen
import com.haishinkit.screen.VideoScreenObject
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Base class for streams that encode captured media or decode incoming media.
 */
@Suppress("UNUSED")
abstract class Stream(
    private var context: Context,
    playbackDynamicRangeMode: DynamicRangeMode,
) : MediaOutput,
    AudioMixingDataSource {
    /** The upstream mixed PCM format, or null when this stream is not fed by a mixer. */
    override val audioMixerSettings: com.haishinkit.media.AudioMixerSettings?
        get() = (dataSource?.get() as? AudioMixingDataSource)?.audioMixerSettings

    /**
     * Specifies the video codec settings.
     */
    val videoSetting: VideoCodec.Setting by lazy {
        VideoCodec.Setting(videoCodec)
    }

    /**
     * Specifies the audio codec settings.
     */
    val audioSetting: AudioCodec.Setting by lazy {
        AudioCodec.Setting(audioCodec)
    }

    override var dataSource: WeakReference<MediaOutputDataSource>? = null
        set(value) {
            field = value
            (value?.get() as? AudioMixingDataSource)?.audioMixerSettings?.let {
                audioSetting.sampleRate = it.sampleRate
                audioSetting.channelCount = it.channels
            }
            videoCodec.pixelTransform.screen = value?.get()?.screen
            outputs.forEach {
                it.dataSource = value
            }
        }

    override var hasAudio: Boolean = false
        get() {
            if (dataSource != null) {
                return dataSource?.get()?.hasAudio == true
            }
            return field
        }

    override var hasVideo: Boolean = false
        get() {
            if (dataSource != null) {
                return dataSource?.get()?.hasVideo == true
            }
            return field
        }

    override val screen: Screen = Screen.create(context, playbackDynamicRangeMode)
        get() {
            if (dataSource != null) {
                return dataSource?.get()?.screen ?: field
            }
            return field
        }

    /**
     * Coordinates audio and video playback timing for decoded media.
     */
    val mediaLink: MediaLink by lazy {
        MediaLink(this)
    }

    protected val audioCodec by lazy { AudioCodec() }

    protected val videoCodec by lazy { VideoCodec(context).apply { dynamicRangeMode = playbackDynamicRangeMode } }

    protected var mode = Codec.MODE_ENCODE
        set(value) {
            if (field == value) return
            audioCodec.mode = value
            videoCodec.mode = value
            field = value
        }

    protected var isRunning = AtomicBoolean(false)

    protected val video: VideoScreenObject by lazy {
        VideoScreenObject().apply {
            isRotatesWithContent = false
        }
    }

    /**
     * Optional decoded-media diagnostics, disabled by default. Set to `null` to stop observing.
     *
     * The caller owns the observer's lifetime and synchronization. A callback already in progress
     * may complete after detachment. No timer or payload copy is created while this is `null`.
     * Observer exceptions are logged and do not interrupt playback. See [StreamPlaybackObserver].
     */
    @Volatile
    var playbackObserver: StreamPlaybackObserver? = null

    private val encodingStatisticsMonitor = EncodingStatisticsMonitor()
    private val outputs = MediaOutputRegistry(this)
    private var audioBufferPool = Pools.SynchronizedPool<MediaBuffer>(BUFFER_POOL_COUNTS)
    private var videoBufferPool = Pools.SynchronizedPool<MediaBuffer>(BUFFER_POOL_COUNTS)

    /** Creates the default SDR pipeline. */
    constructor(context: Context) : this(context, DynamicRangeMode.SDR)

    /** Samples real encoder output, starting a new baseline when an encoder restarts. No timer. */
    fun getEncodingStatistics(resetInterval: Boolean): StreamEncodingStatistics {
        val audioCounters = audioCodec.encodingCounters()
        val audioTime = System.nanoTime()
        val videoCounters = videoCodec.encodingCounters()
        val videoTime = System.nanoTime()
        return StreamEncodingStatistics(
            videoSetting.bitRate,
            audioSetting.bitRate,
            videoCodec.bitRate,
            encodingStatisticsMonitor.sample("audio", audioCounters, audioTime, resetInterval),
            encodingStatisticsMonitor.sample("video", videoCounters, videoTime, resetInterval),
        )
    }

    override fun registerOutput(output: MediaOutput) = outputs.register(output)

    override fun unregisterOutput(output: MediaOutput) = outputs.unregister(output)

    /**
     * Closes the stream and stops media processing.
     */
    abstract fun close()

    /**
     * Detaches registered outputs and releases audio and video codec resources.
     */
    open fun dispose() {
        playbackObserver = null
        outputs.clear()
        audioCodec.dispose()
        videoCodec.dispose()
    }

    override fun append(buffer: MediaBuffer) {
        outputs.forEach {
            it.append(buffer)
        }
        if (!isRunning.get()) return
        when (buffer.type) {
            MediaType.AUDIO -> {
                buffer.payload?.let {
                    audioCodec.append(it)
                }
            }

            MediaType.VIDEO -> {
            }
        }
    }

    /**
     * Queues a decoded codec output buffer for playback.
     *
     * @param type Whether the buffer contains audio or video.
     * @param index The codec output buffer index.
     * @param payload The decoded payload, or `null` for surface-backed video.
     * @param timestamp The presentation timestamp, in microseconds.
     * @param sync Whether the buffer is a synchronization frame.
     */
    fun queueOutputBuffer(
        type: MediaType,
        index: Int,
        payload: ByteBuffer?,
        timestamp: Long,
        sync: Boolean,
    ) {
        playbackObserver?.let { observer ->
            try {
                if (type == MediaType.VIDEO) {
                    observer.onVideoFrame(timestamp)
                } else if (payload != null) {
                    val format = audioCodec.codec?.outputFormat

                    fun integer(key: String): Int? = format?.takeIf { it.containsKey(key) }?.getInteger(key)
                    observer.onAudioBuffer(
                        payload.slice().asReadOnlyBuffer().order(java.nio.ByteOrder.nativeOrder()),
                        timestamp,
                        integer(android.media.MediaFormat.KEY_SAMPLE_RATE),
                        integer(android.media.MediaFormat.KEY_CHANNEL_COUNT),
                        format?.let { integer(android.media.MediaFormat.KEY_PCM_ENCODING) ?: android.media.AudioFormat.ENCODING_PCM_16BIT },
                    )
                }
            } catch (cause: Exception) {
                android.util.Log.w("Stream", "Decoded media observer failed", cause)
            }
        }
        val owner = if (type == MediaType.AUDIO) audioCodec else videoCodec
        val decoder = owner.codec
        val output =
            CodecOutputBuffer(owner, { owner.isRunning.get() && owner.codec === decoder }) { render, time ->
                if (render && type == MediaType.VIDEO) {
                    decoder?.releaseOutputBuffer(index, time * 1000)
                } else {
                    decoder?.releaseOutputBuffer(index, false)
                }
            }
        when (type) {
            MediaType.AUDIO -> {
                mediaLink.queueAudio(
                    (audioBufferPool.acquire() ?: MediaBuffer(type, 0, null, 0, false)).apply {
                        this.index = index
                        this.payload = payload
                        this.timestamp = timestamp
                        this.sync = sync
                        this.codecOutput = output
                    },
                )
            }

            MediaType.VIDEO -> {
                mediaLink.queueVideo(
                    (videoBufferPool.acquire() ?: MediaBuffer(type, 0, null, 0, false)).apply {
                        this.index = index
                        this.payload = payload
                        this.timestamp = timestamp
                        this.sync = sync
                        this.codecOutput = output
                    },
                )
            }
        }
    }

    internal fun releaseOutputBuffer(
        buffer: MediaBuffer,
        render: Boolean,
    ) {
        buffer.codecOutput?.release(render, buffer.timestamp)
        buffer.codecOutput = null
        when (buffer.type) {
            MediaType.AUDIO -> {
                buffer.payload = null
                audioBufferPool.release(buffer)
            }

            MediaType.VIDEO -> {
                videoBufferPool.release(buffer)
            }
        }
    }

    @Synchronized
    protected open fun startRunning() {
        if (isRunning.get()) return
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Starting stream: mode=${if (mode == Codec.MODE_ENCODE) "encode" else "decode"}")
        }
        when (mode) {
            Codec.MODE_ENCODE -> {
                if (hasAudio) {
                    audioCodec.startRunning()
                }
                if (hasVideo) {
                    videoCodec.startRunning()
                }
            }

            Codec.MODE_DECODE -> {
                screen.addChild(video)
                mediaLink.startRunning()
            }
        }
        isRunning.set(true)
    }

    @Synchronized
    protected open fun stopRunning() {
        if (!isRunning.get()) return
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Stopping stream codecs: mode=${if (mode == Codec.MODE_ENCODE) "encode" else "decode"}")
        }
        when (mode) {
            Codec.MODE_ENCODE -> {
            }

            Codec.MODE_DECODE -> {
                mediaLink.stopRunning()
                screen.removeChild(video)
                hasAudio = false
                hasVideo = false
            }
        }
        audioCodec.listener = null
        audioCodec.stopRunning()
        videoCodec.listener = null
        videoCodec.stopRunning()
        isRunning.set(false)
    }

    private companion object {
        private const val BUFFER_POOL_COUNTS = 16
        private val TAG = Stream::class.java.simpleName
    }
}
