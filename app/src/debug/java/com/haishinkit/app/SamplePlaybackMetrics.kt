package com.haishinkit.app

import android.media.AudioFormat
import com.haishinkit.stream.Stream
import com.haishinkit.stream.StreamPlaybackObserver
import com.haishinkit.stream.StreamSession
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Bounded, opt-in decoder observations. Stores numbers only, never PCM or camera images. */
internal class SamplePlaybackMetrics : StreamPlaybackObserver {
    private var endObserver: kotlinx.coroutines.Job? = null
    private val startedNanos = System.nanoTime()
    private var active = true
    private var stoppedNanos: Long? = null
    private var videoFrames = 0L
    private var audioBuffers = 0L
    private var pcmBytes = 0L
    private var measuredSamples = 0L
    private var sumSquares = 0.0
    private var lastVideoPts: Long? = null
    private var videoPtsBacksteps = 0L
    private var firstVideoMillis: Double? = null
    private var lastVideoMillis: Double? = null
    private var maximumVideoCallbackGapMillis: Double? = null
    private var firstAudioMillis: Double? = null
    private var sampleRate: Int? = null
    private var channels: Int? = null
    private var pcmEncoding: Int? = null
    private var unsupportedPcmBuffers = 0L
    private var observedStream: Stream? = null
    private val stereoTones = SampleStereoTones()

    @Synchronized
    fun attach(stream: Stream) {
        observedStream = stream
        stream.playbackObserver = this
    }

    @Synchronized
    fun observeEnd(
        states: kotlinx.coroutines.flow.StateFlow<StreamSession.ReadyState>,
        scope: kotlinx.coroutines.CoroutineScope,
    ) {
        endObserver?.cancel()
        endObserver =
            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                states.drop(1).collect { if (it == StreamSession.ReadyState.CLOSED) stop() }
            }
    }

    @Synchronized
    fun stop() {
        if (active) stoppedNanos = System.nanoTime()
        active = false
        endObserver?.cancel()
        endObserver = null
        observedStream?.let { if (it.playbackObserver === this) it.playbackObserver = null }
        observedStream = null
    }

    @Synchronized
    override fun onVideoFrame(presentationTimeUs: Long) {
        if (!active) return
        val now = elapsedMillis()
        if (firstVideoMillis == null) firstVideoMillis = now
        lastVideoMillis?.let { previous -> maximumVideoCallbackGapMillis = maxOf(maximumVideoCallbackGapMillis ?: 0.0, now - previous) }
        lastVideoMillis = now
        if (lastVideoPts?.let { presentationTimeUs < it } == true) videoPtsBacksteps++
        lastVideoPts = presentationTimeUs
        videoFrames++
    }

    @Synchronized
    override fun onAudioBuffer(
        pcm: ByteBuffer,
        presentationTimeUs: Long,
        sampleRate: Int?,
        channelCount: Int?,
        encoding: Int?,
    ) {
        if (!active || !pcm.hasRemaining()) return
        if (firstAudioMillis == null) firstAudioMillis = elapsedMillis()
        this.sampleRate = sampleRate
        channels = channelCount
        pcmEncoding = encoding
        audioBuffers++
        pcmBytes += pcm.remaining()
        stereoTones.append(pcm, sampleRate, channelCount, encoding)
        val data = pcm.duplicate().order(ByteOrder.nativeOrder())
        val bytesPerSample =
            when (encoding) {
                AudioFormat.ENCODING_PCM_16BIT -> 2
                AudioFormat.ENCODING_PCM_FLOAT -> 4
                else -> {
                    unsupportedPcmBuffers++
                    return
                }
            }
        if (data.remaining() % bytesPerSample != 0) {
            unsupportedPcmBuffers++
            return
        }
        var invalidSample = false
        while (data.remaining() >= bytesPerSample) {
            val value = if (bytesPerSample == 2) data.short / 32768.0 else data.float.toDouble()
            if (!value.isFinite()) {
                invalidSample = true
                continue
            }
            sumSquares += value * value
            measuredSamples++
        }
        if (invalidSample) unsupportedPcmBuffers++
    }

    @Synchronized
    fun snapshot() =
        buildJsonObject {
            put("active", active)
            put("elapsedMillis", elapsedMillis())
            put("boundary", "Decoder callbacks before MediaLink scheduling; not physical display or speaker output")
            put("decodedVideoBuffers", videoFrames)
            val span = lastVideoMillis?.let { last -> firstVideoMillis?.let { first -> last - first } }?.takeIf { it > 0 }
            put("observedVideoSpanMillis", span?.let(::JsonPrimitive) ?: JsonNull)
            put("decoderCallbackFps", span?.let { JsonPrimitive((videoFrames - 1) * 1000.0 / it) } ?: JsonNull)
            put("maximumVideoCallbackGapMillis", maximumVideoCallbackGapMillis?.let(::JsonPrimitive) ?: JsonNull)
            put("decoderVideoPtsBacksteps", videoPtsBacksteps)
            put("firstDecodedVideoMillis", firstVideoMillis?.let(::JsonPrimitive) ?: JsonNull)
            put("firstDecodedAudioMillis", firstAudioMillis?.let(::JsonPrimitive) ?: JsonNull)
            put("decodedAudioBuffers", audioBuffers)
            put("decodedPcmBytes", pcmBytes)
            put("measuredSamplesAcrossChannels", measuredSamples)
            put("pcmRmsAcrossChannels", if (measuredSamples == 0L) JsonNull else JsonPrimitive(sqrt(sumSquares / measuredSamples)))
            put("lastAudioSampleRate", sampleRate?.let(::JsonPrimitive) ?: JsonNull)
            put("lastAudioChannels", channels?.let(::JsonPrimitive) ?: JsonNull)
            put("lastPcmEncoding", pcmEncoding?.let(::JsonPrimitive) ?: JsonNull)
            put("unsupportedPcmBuffers", unsupportedPcmBuffers)
            val tones = stereoTones.snapshot()
            put("toneVerified", tones.getValue("verified"))
            put("stereoTones", tones)
            put("physicalOutputVerified", JsonNull)
        }

    private fun elapsedMillis() = ((stoppedNanos ?: System.nanoTime()) - startedNanos) / 1_000_000.0
}
