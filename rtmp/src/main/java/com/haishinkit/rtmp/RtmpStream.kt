package com.haishinkit.rtmp

import android.content.Context
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log
import android.util.Size
import com.haishinkit.codec.Codec
import com.haishinkit.codec.CodecCapabilities
import com.haishinkit.codec.CodecOption
import com.haishinkit.graphics.DynamicRangeMode
import com.haishinkit.media.MediaType
import com.haishinkit.media.source.VideoCodecSource
import com.haishinkit.rtmp.amf.AmfEcmaArray
import com.haishinkit.rtmp.event.Event
import com.haishinkit.rtmp.event.EventDispatcher
import com.haishinkit.rtmp.event.EventUtils
import com.haishinkit.rtmp.event.IEventDispatcher
import com.haishinkit.rtmp.event.IEventListener
import com.haishinkit.rtmp.iso.AudioSpecificConfig
import com.haishinkit.rtmp.iso.Av1DecoderConfigurationRecord
import com.haishinkit.rtmp.iso.DecoderConfigurationRecord
import com.haishinkit.rtmp.iso.OpusConfiguration
import com.haishinkit.rtmp.iso.VpDecoderConfigurationRecord
import com.haishinkit.rtmp.message.RtmpCommandMessage
import com.haishinkit.rtmp.message.RtmpDataMessage
import com.haishinkit.rtmp.message.RtmpMessage
import com.haishinkit.rtmp.message.RtmpMessageFactory
import com.haishinkit.stream.Stream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/**
 * Publishes or plays a one-way media stream over an [RtmpConnection].
 *
 * For publishing, register this stream as an output of a media mixer. For playback, register
 * an output view on this stream. Listen for `Event.RTMP_STATUS` to observe stream status changes.
 *
 * @param context The Android context used for codecs and rendering.
 * @param connection The connection that owns this stream.
 */
@Suppress("UNUSED", "MemberVisibilityCanBePrivate")
class RtmpStream(
    context: Context,
    internal var connection: RtmpConnection,
    playbackDynamicRangeMode: DynamicRangeMode,
) : Stream(context, playbackDynamicRangeMode),
    IEventDispatcher {
    /**
     * Information about the publishing resource.
     *
     * @property resourceName The name most recently passed to [publish], or `null` before publishing.
     */
    data class Info(
        var resourceName: String? = null,
    )

    /**
     * The server-side publishing mode sent with the publish command.
     *
     * Support for recording and append modes depends on the server.
     *
     * @property rawValue The mode string sent to the server.
     */
    enum class HowToPublish(
        val rawValue: String,
    ) {
        RECORD("record"),
        APPEND("append"),
        APPEND_WITH_GAP("appendWithGap"),
        LIVE("live"),
    }

    /**
     * RTMP stream status codes included in status event data.
     *
     * @property rawValue The protocol status code string.
     */
    @Suppress("UNUSED")
    enum class Code(
        val rawValue: String,
        private val level: String,
    ) {
        BUFFER_EMPTY("NetStream.Buffer.Empty", "status"),
        BUFFER_FLUSH("NetStream.Buffer.Flush", "status"),
        BUFFER_FULL("NetStream.Buffer.Full", "status"),
        CONNECT_CLOSED("NetStream.Connect.Closed", "status"),
        CONNECT_FAILED("NetStream.Connect.Failed", "error"),
        CONNECT_REJECTED("NetStream.Connect.Rejected", "error"),
        CONNECT_SUCCESS("NetStream.Connect.Success", "status"),
        DRM_UPDATE_NEEDED("NetStream.DRM.UpdateNeeded", "status"),
        FAILED("NetStream.Failed", "error"),
        MULTI_STREAM_RESET("NetStream.MulticastStream.Reset", "status"),
        PAUSE_NOTIFY("NetStream.Pause.Notify", "status"),
        PLAY_FAILED("NetStream.Play.Failed", "error"),
        PLAY_FILE_STRUCTURE_INVALID("NetStream.Play.FileStructureInvalid", "error"),
        PLAY_INSUFFICIENT_BW("NetStream.Play.InsufficientBW", "status"),
        PLAY_NO_SUPPORTED_TRACK_FOUND("NetStream.Play.NoSupportedTrackFound", "status"),
        PLAY_RESET("NetStream.Play.Reset", "status"),
        PLAY_START("NetStream.Play.Start", "status"),
        PLAY_STOP("NetStream.Play.Stop", "status"),
        PLAY_STREAM_NOT_FOUND("NetStream.Play.StreamNotFound", "error"),
        PLAY_TRANSITION("NetStream.Play.Transition", "status"),
        PLAY_UNPUBLISH_NOTIFY("NetStream.Play.UnpublishNotify", "status"),
        PUBLISH_BAD_NAME("NetStream.Publish.BadName", "status"),
        PUBLISH_IDLE("NetStream.Publish.Idle", "status"),
        PUBLISH_START("NetStream.Publish.Start", "status"),
        RECORD_ALREADY_EXISTS("NetStream.Record.AlreadyExists", "status"),
        RECORD_FAILED("NetStream.Record.Failed", "status"),
        RECORD_NO_ACCESS("NetStream.Record.NoAccess", "error"),
        RECORD_START("NetStream.Record.Start", "status"),
        RECORD_STOP("NetStream.Record.Stop", "status"),
        RECORD_DISK_QUOTA_EXCEEDED("NetStream.Record.DiskQuotaExceeded", "error"),
        SECOND_SCREEN_START("NetStream.SecondScreen.Start", "status"),
        SECOND_SCREEN_STOP("NetStream.SecondScreen.Stop", "status"),
        SEEK_FAILED("NetStream.Seek.Failed", "error"),
        SEEK_INVALID_TIME("NetStream.Seek.InvalidTime", "error"),
        SEEK_NOTIFY("NetStream.Seek.Notify", "status"),
        STEP_NOTIFY("NetStream.Step.Notify", "status"),
        UNPAUSE_NOTIFY("NetStream.Unpause.Notify", "status"),
        UNPUBLISH_SUCCESS("NetStream.Unpublish.Success", "status"),
        VIDEO_DIMENSION_CHANGE("NetStream.Video.DimensionChange", "status"),
        ;

        /**
         * Builds status event data, omitting the description when it is empty.
         */
        fun data(description: String): Map<String, Any> {
            val data = HashMap<String, Any>()
            data["code"] = rawValue
            data["level"] = level
            if (description.isNotEmpty()) {
                data["description"] = description
            }
            return data
        }
    }

    /**
     * Receives explicitly requested stream statistics callbacks.
     */
    interface Listener {
        /**
         * Called when the application invokes [updateStatistics]. No internal timer is started.
         *
         * @param stream The stream whose statistics were updated.
         * @param connection The connection providing byte counters.
         */
        fun onStatics(
            stream: RtmpStream,
            connection: RtmpConnection,
        )
    }

    internal inner class EventListener(
        private val stream: RtmpStream,
    ) : IEventListener {
        override fun handleEvent(event: Event) {
            val data = EventUtils.toMap(event)
            when (data["code"].toString()) {
                RtmpConnection.Code.CONNECT_SUCCESS.rawValue -> {
                    connection.createStream(stream)
                }

                Code.PLAY_START.rawValue -> {
                    stream.readyState = ReadyState.PLAYING
                }

                Code.PLAY_UNPUBLISH_NOTIFY.rawValue -> {
                    stream.readyState = ReadyState.PLAY
                }

                Code.PUBLISH_START.rawValue -> {
                    stream.readyState = ReadyState.PUBLISHING
                }

                else -> {
                }
            }
        }
    }

    internal enum class ReadyState(
        val rawValue: Byte,
    ) {
        INITIALIZED(0x00),
        OPEN(0x01),
        PLAY(0x02),
        PLAYING(0x03),
        PUBLISH(0x04),
        PUBLISHING(0x05),
        CLOSED(0x06),
    }

    /**
     * Information about this stream's publishing resource.
     */
    var info: Info = Info()
        private set

    /**
     * The statistics listener, or `null` to disable callbacks.
     */
    var listener: Listener? = null

    /**
     * Whether to request video during playback. Changes are sent to the server while playing.
     */
    var receiveVideo: Boolean = true
        set(value) {
            field = value
            if (readyState != ReadyState.PLAYING) return
            val message = RtmpCommandMessage(RtmpObjectEncoding.AMF0)
            message.streamID = id
            message.chunkStreamID = RtmpChunk.COMMAND
            message.commandName = "receiveVideo"
            message.arguments = listOf(field)
            connection.doOutput(RtmpChunk.ZERO, message)
        }

    /**
     * Whether to request audio during playback. Changes are sent to the server while playing.
     */
    var receiveAudio: Boolean = true
        set(value) {
            field = value
            if (readyState != ReadyState.PLAYING) return
            val message = RtmpCommandMessage(RtmpObjectEncoding.AMF0)
            message.streamID = id
            message.chunkStreamID = RtmpChunk.COMMAND
            message.commandName = "receiveAudio"
            message.arguments = listOf(field)
            connection.doOutput(RtmpChunk.ZERO, message)
        }

    /**
     * Specifies the stream name used for FMLE-compatible sequences.
     */
    var fcPublishName: String? = null

    /**
     * The average video frames per second at the last [updateStatistics] call.
     */
    @Volatile
    var currentFPS: Int = 0
        private set

    internal var id = 0
    internal var readyState = ReadyState.INITIALIZED
        set(value) {
            if (field == ReadyState.PUBLISHING && value == ReadyState.PUBLISHING) return
            Log.d(TAG, "RTMP stream state change: streamId=$id, previous=$field, requested=$value")
            when (field) {
                ReadyState.PLAYING -> {
                    videoTimestamp = DEFAULT_TIMESTAMP
                    audioTimestamp = null
                    muxer.clear()
                }

                ReadyState.PUBLISHING -> {
                    muxer.clear()
                }

                else -> {
                }
            }
            field = value
            when (value) {
                ReadyState.OPEN -> {
                    synchronized(statisticsGuard) {
                        currentFPS = 0
                        frameCount.set(0)
                        statisticsStartedAtNanos = System.nanoTime()
                    }
                    for (message in messages) {
                        message.streamID = id
                        if (message is RtmpCommandMessage) {
                            message.transactionID = ++connection.transactionID
                            when (message.commandName) {
                                "play" -> readyState = ReadyState.PLAY
                                "publish" -> readyState = ReadyState.PUBLISH
                            }
                        }
                        connection.doOutput(RtmpChunk.ZERO, message)
                    }
                    messages.clear()
                }

                ReadyState.PLAY -> {
                    mode = Codec.MODE_DECODE
                    startRunning()
                }

                ReadyState.PUBLISHING -> {
                    mode = Codec.MODE_ENCODE
                    startRunning()
                    send("@setDataFrame", "onMetaData", toMetaData())
                }

                ReadyState.CLOSED -> {
                    stopRunning()
                }

                else -> {
                }
            }
        }
    internal var muxer = RtmpMuxer(this)
    internal val messages = ArrayList<RtmpMessage>()
    internal var frameCount = AtomicInteger(0)
    internal var messageFactory = RtmpMessageFactory(4)
    internal var videoTimestamp = DEFAULT_TIMESTAMP
    internal var audioTimestamp: Long? = null
    internal val inputVideoMimeType: String
        get() = videoCodec.inputMimeType

    internal val isAacDecoderRunning: Boolean
        get() = mode == Codec.MODE_DECODE && audioCodec.isRunning.get() && audioCodec.inputMimeType == MediaFormat.MIMETYPE_AUDIO_AAC

    internal val canReceiveAv1: Boolean
        get() = canReceiveCodedVideo && inputVideoMimeType == MediaFormat.MIMETYPE_VIDEO_AV1

    internal val canReceiveCodedVideo: Boolean
        get() = videoConfigurationAccepted && !hlgVideoRejected && mode == Codec.MODE_DECODE && videoCodec.isRunning.get()

    internal val isHlgPlayback: Boolean get() = mode == Codec.MODE_DECODE && videoCodec.dynamicRangeMode == DynamicRangeMode.HLG
    internal val canRenderVideo: Boolean get() = !isHlgPlayback || (!hlgVideoRejected && videoConfigurationAccepted)

    private val dispatcher: EventDispatcher by lazy {
        EventDispatcher(this)
    }
    private val statisticsGuard = Any()
    private var statisticsStartedAtNanos = System.nanoTime()
    private var playbackVideoSource: VideoCodecSource? = null
    private var videoConfiguration: ByteBuffer? = null
    private var audioConfiguration: ByteBuffer? = null
    private var audioSequenceEnded = false

    @Volatile
    private var audioConfigurationAccepted = false

    @Volatile
    private var hlgVideoRejected = false
    private var acceptedAv1WireConfiguration: ByteBuffer? = null
    private var pendingAv1Configuration: Av1DecoderConfigurationRecord? = null
    private var pendingVpConfiguration: VpDecoderConfigurationRecord? = null

    @Volatile
    private var videoConfigurationAccepted = false
    private val eventListener = EventListener(this)
    private var howToPublish = HowToPublish.LIVE

    init {
        val count = (connection.streams.count() * -1) - 1
        connection.streams[count] = this
        connection.addEventListener(Event.RTMP_STATUS, eventListener)
        if (connection.isConnected) {
            connection.createStream(this)
        }
        addEventListener(Event.RTMP_STATUS, eventListener)
        audioCodec.listener = muxer
        videoCodec.listener = muxer
    }

    /** Creates the default SDR pipeline. */
    constructor(context: Context, connection: RtmpConnection) : this(context, connection, DynamicRangeMode.SDR)

    /**
     * Requests publishing to the server. The request is queued until the server stream is created.
     *
     * @param name The stream name, or `null` to send a close-stream request while publishing.
     * @param howToPublish The publishing mode; defaults to [HowToPublish.LIVE].
     * @throws IllegalArgumentException If selected Opus settings or the installed encoder are unsupported.
     */
    fun publish(
        name: String?,
        howToPublish: HowToPublish = HowToPublish.LIVE,
    ) {
        val message = RtmpCommandMessage(connection.objectEncoding)
        message.transactionID = 0
        message.commandName = if (name != null) "publish" else "closeStream"
        message.chunkStreamID = RtmpChunk.AUDIO
        message.streamID = id

        if (name == null) {
            when (readyState) {
                ReadyState.PUBLISHING -> connection.doOutput(RtmpChunk.ZERO, message)
                else -> {}
            }
            return
        }

        this.howToPublish = howToPublish
        if (audioSetting.mimeType == MediaFormat.MIMETYPE_AUDIO_OPUS) {
            require(audioSetting.sampleRate in setOf(8000, 12000, 16000, 24000, 48000) && audioSetting.channelCount in 1..2) {
                "Opus publishing requires mono/stereo PCM at 8/12/16/24/48 kHz; set audioSetting before publish"
            }
            require(CodecCapabilities.isCodecSupportedByType(Codec.MODE_ENCODE, MediaFormat.MIMETYPE_AUDIO_OPUS)) {
                "No Opus encoder is available on this device"
            }
        }
        if (hasVideo) videoCodec.validateEncodingSettings()
        info.resourceName = name

        val arguments = mutableListOf<Any?>()
        arguments.add(name)
        arguments.add(howToPublish.rawValue)
        message.arguments = arguments

        when (readyState) {
            ReadyState.INITIALIZED, ReadyState.CLOSED -> {
                messages.add(message)
            }

            ReadyState.OPEN -> {
                connection.doOutput(RtmpChunk.ZERO, message)
                readyState = ReadyState.PUBLISH
            }

            else -> {}
        }
    }

    /**
     * Requests playback of a server stream or recording.
     *
     * The request is queued until the server stream is created. Status events report the outcome.
     *
     * @param arguments The stream name followed by any server-supported play arguments. An empty
     * argument list sends a close-stream request if the stream is currently playing.
     */
    fun play(vararg arguments: Any) {
        val streamName = if (arguments.isEmpty()) null else arguments[0]
        val message = RtmpCommandMessage(connection.objectEncoding)
        message.transactionID = 0
        message.commandName = if (streamName != null) "play" else "closeStream"
        message.arguments = listOf(*arguments)
        message.chunkStreamID = RtmpChunk.CONTROL
        message.streamID = id

        if (streamName == null) {
            when (readyState) {
                ReadyState.PLAYING -> {
                    connection.doOutput(RtmpChunk.ZERO, message)
                }

                else -> {}
            }
            return
        }

        when (readyState) {
            ReadyState.INITIALIZED, ReadyState.CLOSED -> {
                messages.add(message)
            }

            ReadyState.OPEN -> {
                readyState = ReadyState.PLAY
                connection.doOutput(RtmpChunk.ZERO, message)
            }

            ReadyState.PLAYING -> {
                connection.doOutput(RtmpChunk.ZERO, message)
            }

            else -> {
            }
        }
    }

    /**
     * Sends an RTMP data message on this stream.
     *
     * Does nothing while the stream is initialized or closed.
     *
     * @param handlerName The data message handler name, such as `onMetaData`.
     * @param arguments The values to include in the message.
     */
    fun send(
        handlerName: String,
        vararg arguments: Any,
    ) {
        if (readyState == ReadyState.INITIALIZED || readyState == ReadyState.CLOSED) {
            return
        }
        val message = RtmpDataMessage(connection.objectEncoding)
        message.handlerName = handlerName
        arguments.forEach { value ->
            message.arguments.add(value)
        }
        message.streamID = id
        message.chunkStreamID = RtmpChunk.COMMAND
        connection.doOutput(RtmpChunk.ZERO, message)
    }

    /**
     * Updates [currentFPS] and notifies [listener] on the calling thread.
     * The application controls the sampling cadence. If [resetInterval] is true, the next
     * interval begins with this sample. Otherwise the current interval is preserved.
     */
    fun updateStatistics(resetInterval: Boolean) {
        synchronized(statisticsGuard) {
            val now = System.nanoTime()
            val elapsed = now - statisticsStartedAtNanos
            val frames = if (resetInterval) frameCount.getAndSet(0) else frameCount.get()
            currentFPS = if (elapsed > 0) (frames * 1_000_000_000.0 / elapsed).toInt() else 0
            if (resetInterval) statisticsStartedAtNanos = now
        }
        listener?.onStatics(this, connection)
    }

    /**
     * Deletes the server stream and stops local media processing. Leaves the connection open.
     */
    override fun close() {
        if (readyState == ReadyState.CLOSED) {
            return
        }
        val message = RtmpCommandMessage(RtmpObjectEncoding.AMF0)
        message.streamID = 0
        message.chunkStreamID = RtmpChunk.COMMAND
        message.commandName = "deleteStream"
        message.arguments = listOf<Any>(id)
        connection.doOutput(RtmpChunk.ZERO, message)
        readyState = ReadyState.CLOSED
    }

    /**
     * Removes the connection listener, stops media processing, and releases local stream resources.
     */
    override fun dispose() {
        connection.removeEventListener(Event.RTMP_STATUS, eventListener)
        stopRunning()
        super.dispose()
    }

    override fun addEventListener(
        type: String,
        listener: IEventListener,
        useCapture: Boolean,
    ) {
        dispatcher.addEventListener(type, listener, useCapture)
    }

    override fun dispatchEvent(event: Event) {
        dispatcher.dispatchEvent(event)
    }

    override fun dispatchEventWith(
        type: String,
        bubbles: Boolean,
        data: Any?,
    ) {
        dispatcher.dispatchEventWith(type, bubbles, data)
    }

    override fun removeEventListener(
        type: String,
        listener: IEventListener,
        useCapture: Boolean,
    ) {
        dispatcher.removeEventListener(type, listener, useCapture)
    }

    override fun startRunning() {
        if (isRunning.get()) return
        muxer.clear()
        acceptedAv1WireConfiguration = null
        hlgVideoRejected = false
        audioTimestamp = null
        audioConfiguration = null
        audioConfigurationAccepted = false
        audioSequenceEnded = false
        audioCodec.options = audioSetting.options
        if (mode == Codec.MODE_ENCODE) {
            muxer.configureVideoEncoding()
            audioCodec.inputMimeType = MediaFormat.MIMETYPE_AUDIO_RAW
            audioCodec.outputMimeType = audioSetting.mimeType
            audioCodec.sampleRate = audioSetting.sampleRate
            audioCodec.channelCount = audioSetting.channelCount
            audioCodec.bitRate = audioSetting.bitRate
        }
        videoConfiguration = null
        pendingVpConfiguration = null
        pendingAv1Configuration = null
        videoConfigurationAccepted = false
        audioCodec.listener = muxer
        videoCodec.listener = muxer
        super.startRunning()
    }

    @Synchronized
    override fun stopRunning() {
        muxer.retireVideoEncoding()
        super.stopRunning()
        audioConfigurationAccepted = false
        audioCodec.options = audioSetting.options
        pendingVpConfiguration = null
        acceptedAv1WireConfiguration = null
        hlgVideoRejected = false
        pendingAv1Configuration = null
        videoCodec.options = videoSetting.options
    }

    internal fun canReceiveAudio(mime: String): Boolean =
        audioConfigurationAccepted && mode == Codec.MODE_DECODE && audioCodec.isRunning.get() && audioCodec.inputMimeType == mime

    internal fun invalidateAudioConfiguration() {
        audioConfigurationAccepted = false
    }

    internal fun endAudioSequence() {
        audioConfigurationAccepted = false
        audioSequenceEnded = true
    }

    @Synchronized
    internal fun configureAudio(
        mime: String,
        payload: ByteBuffer,
    ): Boolean {
        if (mode != Codec.MODE_DECODE || !isRunning.get()) return false
        if (!CodecCapabilities.isCodecSupportedByType(Codec.MODE_DECODE, mime)) return false
        val data =
            ByteBuffer.allocate(payload.remaining()).apply {
                put(payload.duplicate())
                flip()
            }
        if (mime == MediaFormat.MIMETYPE_AUDIO_AAC && data.remaining() < 2) return false
        if (audioCodec.isRunning.get()) {
            // AAC supports in-band ASC updates; preserve that pre-existing receive path.
            if (!audioSequenceEnded && isAacDecoderRunning && mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                audioConfiguration = data
                audioConfigurationAccepted = true
                return true
            }
            audioConfigurationAccepted = !audioSequenceEnded && audioCodec.inputMimeType == mime && data == audioConfiguration
            if (!audioConfigurationAccepted) Log.w(TAG, "Close playback before changing the audio codec or sequence")
            return audioConfigurationAccepted
        }
        try {
            audioCodec.options = audioSetting.options
            when (mime) {
                MediaFormat.MIMETYPE_AUDIO_OPUS -> {
                    val config = OpusConfiguration.decode(data) ?: return false
                    config.apply(audioCodec)
                }
                MediaFormat.MIMETYPE_AUDIO_AAC -> {
                    if (data.remaining() < 2) return false
                    // This helper only supplies hints; Android remains authoritative for
                    // full ASC variants such as HE-AACv2 and program-config elements.
                    val config =
                        try {
                            AudioSpecificConfig.decode(data.duplicate())
                        } catch (_: NoSuchElementException) {
                            null
                        }
                    if (config != null && config.channel.rawValue.toInt() in 1..7 && config.type != AudioSpecificConfig.AudioObjectType.UNKNOWN) {
                        // Decode hints must not overwrite the encoder-only AAC profile.
                        audioCodec.sampleRate = config.frequency.int
                        audioCodec.channelCount = if (config.channel.rawValue.toInt() == 7) 8 else config.channel.rawValue.toInt()
                    } else {
                        audioCodec.sampleRate = audioSetting.sampleRate
                        audioCodec.channelCount = audioSetting.channelCount
                    }
                    audioCodec.options = audioSetting.options.filterNot { it.key.startsWith("csd-") } + CodecOption("csd-0", data.duplicate())
                }
                else -> return false
            }
            audioCodec.inputMimeType = mime
            audioCodec.outputMimeType = MediaFormat.MIMETYPE_AUDIO_RAW
            audioCodec.startRunning()
            if (!audioCodec.isRunning.get()) {
                runCatching { audioCodec.dispose() }
                return false
            }
            audioConfiguration = data
            audioConfigurationAccepted = true
            hasAudio = true
            return true
        } catch (cause: Exception) {
            if (cause !is IllegalArgumentException && cause !is IllegalStateException && cause !is NoSuchElementException && cause !is IOException) throw cause
            Log.w(TAG, "Audio decoder rejected the RTMP configuration: mime=$mime", cause)
            runCatching { audioCodec.dispose() }
            return false
        }
    }

    internal fun acceptHlgOutputFormat(format: MediaFormat): Boolean {
        if (!isHlgPlayback) return true
        if (hlgVideoRejected) return false
        val expected =
            listOf(
                MediaFormat.KEY_PROFILE to 2,
                MediaFormat.KEY_COLOR_STANDARD to MediaFormat.COLOR_STANDARD_BT2020,
                MediaFormat.KEY_COLOR_TRANSFER to MediaFormat.COLOR_TRANSFER_HLG,
                MediaFormat.KEY_COLOR_RANGE to MediaFormat.COLOR_RANGE_LIMITED,
            )
        for ((key, value) in expected) {
            if (format.containsKey(key) && format.getInteger(key) > 0 && format.getInteger(key) != value) {
                rejectHlgVideo("Unsupported decoded HLG $key=${format.getInteger(key)}")
                return false
            }
        }
        return true
    }

    internal fun requiresSurfaceDecoder(mime: String): Boolean =
        RtmpMuxer.isNonNalVideo(mime) ||
            (videoCodec.dynamicRangeMode == DynamicRangeMode.HLG && mime == MediaFormat.MIMETYPE_VIDEO_HEVC)

    internal fun isVideoCodecSwitch(mime: String): Boolean =
        videoCodec.isRunning.get() && inputVideoMimeType != mime &&
            (requiresSurfaceDecoder(mime) || requiresSurfaceDecoder(inputVideoMimeType))

    internal fun invalidateVideoConfiguration() {
        videoConfigurationAccepted = false
        pendingVpConfiguration = null
        pendingAv1Configuration = null
    }

    internal fun prepareVpFrame(
        mime: String,
        frame: ByteBuffer,
    ): Boolean {
        if (canReceiveCodedVideo) return inputVideoMimeType == mime
        val record = pendingVpConfiguration ?: return false
        if (record.mime != mime) return false
        return try {
            val sizedRecord = record.withKeyFrameSize(frame)
            pendingVpConfiguration = null
            pendingAv1Configuration = null
            configure(sizedRecord)
        } catch (cause: IllegalArgumentException) {
            false // A mid-GOP join waits for a complete keyframe.
        }
    }

    internal fun prepareAv1Frame(
        frame: ByteBuffer,
        keyframe: Boolean,
    ): Boolean {
        if (hlgVideoRejected) return false
        if (canReceiveAv1) {
            if (isHlgPlayback && keyframe) {
                val actual =
                    try {
                        Av1DecoderConfigurationRecord.fromKeyFrame(frame)
                    } catch (cause: IllegalArgumentException) {
                        rejectHlgVideo("Invalid AV1 sync sequence")
                        return false
                    }
                val active = videoConfiguration?.duplicate()?.let(Av1DecoderConfigurationRecord::decode)
                if (actual != null && (active == null || !actual.hasSameSequenceHeader(active))) {
                    rejectHlgVideo("AV1 configuration changed; close playback before restarting")
                    return false
                }
            }
            return true
        }
        val pending = pendingAv1Configuration ?: return false
        if (!keyframe) return false
        return try {
            val actual = pending.withSequenceHeader(frame) ?: pending.takeIf { it.isHlg } ?: return false
            if (!actual.isHlg) return false
            pendingAv1Configuration = null
            configureVideoDecoder(actual).also { if (it) acceptedAv1WireConfiguration = pending.toByteBuffer() }
        } catch (cause: IllegalArgumentException) {
            false
        }
    }

    internal fun configure(decoderConfigurationRecord: DecoderConfigurationRecord): Boolean {
        if (hlgVideoRejected) return false
        if (decoderConfigurationRecord is Av1DecoderConfigurationRecord && videoCodec.dynamicRangeMode == DynamicRangeMode.HLG && videoCodec.isRunning.get() && decoderConfigurationRecord.toByteBuffer() == acceptedAv1WireConfiguration) {
            videoConfigurationAccepted = true
            return true
        }

        if (decoderConfigurationRecord is Av1DecoderConfigurationRecord && videoCodec.dynamicRangeMode == DynamicRangeMode.HLG && !videoCodec.isRunning.get()) {
            if (mode != Codec.MODE_DECODE || !isRunning.get()) return false
            pendingAv1Configuration = decoderConfigurationRecord
            videoConfigurationAccepted = false
            return true
        }
        return configureVideoDecoder(decoderConfigurationRecord)
    }

    private fun rejectHlgVideo(reason: String) {
        hlgVideoRejected = true
        videoConfigurationAccepted = false
        Log.w(TAG, "$reason; ignoring video until playback is closed")
    }

    private fun configureVideoDecoder(decoderConfigurationRecord: DecoderConfigurationRecord): Boolean {
        if (isHlgPlayback && decoderConfigurationRecord is com.haishinkit.rtmp.iso.HevcDecoderConfigurationRecord &&
            (decoderConfigurationRecord.generalProfileIdc != 2.toUByte() || decoderConfigurationRecord.bitDepthLumaMinus8 != 2.toUByte() || decoderConfigurationRecord.bitDepthChromaMinus8 != 2.toUByte() || decoderConfigurationRecord.chromaFormat != 1.toUByte())
        ) {
            rejectHlgVideo("HLG HEVC requires Main10 4:2:0 configuration")
            return false
        }
        val surfaceDecoder = requiresSurfaceDecoder(decoderConfigurationRecord.mime)
        if (isVideoCodecSwitch(decoderConfigurationRecord.mime)) {
            Log.w(TAG, "Close playback before changing to a different video codec")
            return false
        }
        val configuration = if (surfaceDecoder) decoderConfigurationRecord.toByteBuffer() else null
        if (surfaceDecoder && videoCodec.isRunning.get()) {
            videoConfigurationAccepted = configuration == videoConfiguration
            if (!videoConfigurationAccepted) Log.w(TAG, "Close playback before changing the video configuration")
            return videoConfigurationAccepted
        }
        if (surfaceDecoder) {
            videoConfigurationAccepted = false
            if (mode != Codec.MODE_DECODE || !isRunning.get()) return false
        }
        if (decoderConfigurationRecord is VpDecoderConfigurationRecord && decoderConfigurationRecord.videoSize == null) {
            pendingVpConfiguration = decoderConfigurationRecord
            return true
        }
        // Reject an unsupported VP format before changing options or attaching a renderer.
        val vpDecoderName =
            if (decoderConfigurationRecord is VpDecoderConfigurationRecord) {
                val size =
                    decoderConfigurationRecord.videoSize
                        ?: return false
                val format = MediaFormat.createVideoFormat(decoderConfigurationRecord.mime, size.width, size.height)
                format.setInteger(MediaFormat.KEY_PROFILE, 1 shl decoderConfigurationRecord.profile)
                try {
                    MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format) ?: return false
                } catch (cause: IllegalArgumentException) {
                    return false
                }
            } else {
                null
            }
        if (decoderConfigurationRecord.configure(videoCodec)) {
            val size = decoderConfigurationRecord.videoSize
            if (surfaceDecoder && size != null) {
                videoCodec.width = size.width
                videoCodec.height = size.height
            }
            if (size != null || surfaceDecoder) {
                val initialSize = size ?: Size(videoCodec.width, videoCodec.height)
                playbackVideoSource = VideoCodecSource(videoCodec).apply { videoSize = initialSize }
                updateVideoSize(initialSize)
                if (surfaceDecoder) {
                    val source = RtmpPlaybackVideoSource(playbackVideoSource!!)
                    screen.attachVideo(0, source)
                    if (!source.awaitSurface() || !isRunning.get() || mode != Codec.MODE_DECODE) {
                        Log.w(TAG, "Video playback surface was not ready")
                        return false
                    }
                } else {
                    screen.attachVideo(0, playbackVideoSource)
                }
            }
            if (surfaceDecoder) {
                // Serialize startup/publication with Stream.stopRunning, after waiting without its monitor.
                return synchronized(this) {
                    if (!isRunning.get() || mode != Codec.MODE_DECODE) return@synchronized false
                    try {
                        if (vpDecoderName != null) videoCodec.codec = MediaCodec.createByCodecName(vpDecoderName)
                        videoCodec.startRunning()
                    } catch (cause: IOException) {
                        Log.w(TAG, "Unable to create the RTMP video decoder: mime=${decoderConfigurationRecord.mime}", cause)
                        releaseFailedVideoDecoder()
                        return@synchronized false
                    } catch (cause: RuntimeException) {
                        if (cause !is IllegalArgumentException && cause !is IllegalStateException) throw cause
                        Log.w(TAG, "Video decoder rejected the RTMP configuration: mime=${decoderConfigurationRecord.mime}", cause)
                        releaseFailedVideoDecoder()
                        return@synchronized false
                    }
                    if (!videoCodec.isRunning.get()) {
                        releaseFailedVideoDecoder()
                        return@synchronized false
                    }
                    videoConfiguration = configuration
                    videoConfigurationAccepted = true
                    hasVideo = true
                    true
                }
            }
            videoCodec.startRunning()
            hasVideo = true
            return true
        }
        return false
    }

    internal fun updateVideoSize(size: Size) {
        videoCodec.width = size.width
        videoCodec.height = size.height
        screen.frame = Rect(0, 0, size.width, size.height)
        video.videoSize = size
        playbackVideoSource?.videoSize = size
    }

    internal fun doOutput(
        chunk: RtmpChunk,
        message: RtmpMessage,
    ) {
        chunk.encode(connection.socket, message)
    }

    internal fun withInputBuffer(
        type: MediaType,
        instance: MediaCodec,
        index: Int,
        action: (ByteBuffer) -> Unit,
    ) {
        val owner = if (type == MediaType.AUDIO) audioCodec else videoCodec
        owner.withCurrentCodec(instance) {
            instance.getInputBuffer(index)?.let(action)
        }
    }

    private fun toMetaData(): AmfEcmaArray {
        val metadata = AmfEcmaArray()
        if (hasVideo) {
            metadata["width"] = videoCodec.width
            metadata["height"] = videoCodec.height
            metadata["framerate"] = videoCodec.frameRate
            when (videoCodec.profileLevel.mime) {
                MediaFormat.MIMETYPE_VIDEO_HEVC ->
                    metadata["videocodecid"] = RtmpMuxer.FLV_VIDEO_FOUR_CC_HVC1

                MediaFormat.MIMETYPE_VIDEO_VP8, MediaFormat.MIMETYPE_VIDEO_VP9, MediaFormat.MIMETYPE_VIDEO_AV1 ->
                    metadata["videocodecid"] = RtmpMuxer.getVideoFourCCByType(videoCodec.profileLevel.mime)

                MediaFormat.MIMETYPE_VIDEO_AVC -> {
                    metadata["videocodecid"] = RtmpMuxer.FLV_VIDEO_CODEC_AVC.toInt()
                }

                else -> {
                    Log.w(TAG, "Omitting legacy RTMP video codec metadata for MIME type: ${videoCodec.profileLevel.mime}")
                }
            }
            metadata["videodatarate"] = videoCodec.bitRate / 1000
        }
        if (hasAudio) {
            metadata["audiocodecid"] = if (audioCodec.outputMimeType == MediaFormat.MIMETYPE_AUDIO_OPUS) RtmpMuxer.FLV_AUDIO_FOUR_CC_OPUS else RtmpMuxer.FLV_AUDIO_CODEC_AAC.toInt()
            metadata["audiodatarate"] = audioCodec.bitRate / 1000
        }
        return metadata
    }

    private fun releaseFailedVideoDecoder() {
        try {
            videoCodec.dispose()
        } catch (cause: IllegalStateException) {
            Log.w(TAG, "Unable to release the video decoder after startup failed", cause)
        }
    }

    companion object {
        private const val DEFAULT_TIMESTAMP = 0
        private val TAG = RtmpStream::class.java.simpleName
    }
}
