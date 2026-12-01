package com.haishinkit.app

import android.media.AudioFormat
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/** Streaming one-second PCM content checks; caller holds the playback metrics lock. No PCM is retained. */
internal class SampleStereoTones {
    private var rate = 0
    private var frames = 0
    private var windows = 0L
    private var unsupportedBuffers = 0L
    private var allPassed = true
    private val coefficients = DoubleArray(10)
    private val first = DoubleArray(10)
    private val second = DoubleArray(10)
    private val energy = DoubleArray(2)
    private val minimumRms = doubleArrayOf(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)
    private val minimumFraction = doubleArrayOf(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)

    fun append(
        pcm: ByteBuffer,
        sampleRate: Int?,
        channels: Int?,
        encoding: Int?,
    ) {
        val bytes =
            when (encoding) {
                AudioFormat.ENCODING_PCM_16BIT -> 2
                AudioFormat.ENCODING_PCM_FLOAT -> 4
                else -> 0
            }
        if (channels != 2 || sampleRate == null || sampleRate !in 8000..192000 || bytes == 0 || pcm.remaining() % (bytes * 2) != 0) {
            unsupportedBuffers++
            resetWindow()
            return
        }
        if (rate != sampleRate) {
            rate = sampleRate
            resetWindow()
            for (index in coefficients.indices) {
                val hz = (if (index < 5) 440 else 880) + index % 5 - 2
                coefficients[index] = 2 * cos(2 * PI * hz / rate)
            }
        }
        val data = pcm.duplicate().order(ByteOrder.nativeOrder())
        while (data.hasRemaining()) {
            repeat(2) { channel ->
                val value = if (bytes == 2) data.short / 32768.0 else data.float.toDouble()
                if (!value.isFinite()) {
                    unsupportedBuffers++
                    resetWindow()
                    return
                }
                energy[channel] += value * value
                for (index in channel * 5 until (channel + 1) * 5) {
                    val next = value + coefficients[index] * first[index] - second[index]
                    second[index] = first[index]
                    first[index] = next
                }
            }
            frames++
            if (frames == rate) finishWindow()
        }
    }

    fun snapshot() =
        buildJsonObject {
            val verified =
                when {
                    windows == 0L -> null
                    !allPassed -> false
                    unsupportedBuffers != 0L -> null
                    else -> true
                }
            put("verified", verified?.let(::JsonPrimitive) ?: JsonNull)
            put("boundary", "Complete one-second stereo PCM content windows; not PTS continuity, speaker output or A/V sync")
            put("completeWindows", windows)
            put("partialWindowFrames", frames)
            put("unsupportedBuffers", unsupportedBuffers)
            put("expectedLeftHz", 440)
            put("expectedRightHz", 880)
            put("minimumRmsThreshold", 0.005)
            put("minimumToneFractionThreshold", 0.25)
            put("frequencyToleranceHz", 2)
            put("minimumLeftRms", minimumRms[0].takeIf { it.isFinite() }?.let(::JsonPrimitive) ?: JsonNull)
            put("minimumRightRms", minimumRms[1].takeIf { it.isFinite() }?.let(::JsonPrimitive) ?: JsonNull)
            put("minimumLeftToneFraction", minimumFraction[0].takeIf { it.isFinite() }?.let(::JsonPrimitive) ?: JsonNull)
            put("minimumRightToneFraction", minimumFraction[1].takeIf { it.isFinite() }?.let(::JsonPrimitive) ?: JsonNull)
        }

    private fun finishWindow() {
        repeat(2) { channel ->
            val rms = sqrt(energy[channel] / rate)
            val fraction =
                if (energy[channel] == 0.0) {
                    0.0
                } else {
                    (channel * 5 until (channel + 1) * 5).maxOf { index ->
                        val power = first[index] * first[index] + second[index] * second[index] - coefficients[index] * first[index] * second[index]
                        (2 * power / (rate * energy[channel])).coerceIn(0.0, 1.0)
                    }
                }
            minimumRms[channel] = minOf(minimumRms[channel], rms)
            minimumFraction[channel] = minOf(minimumFraction[channel], fraction)
            allPassed = allPassed && rms >= 0.005 && fraction >= 0.25
        }
        windows++
        resetWindow()
    }

    private fun resetWindow() {
        frames = 0
        first.fill(0.0)
        second.fill(0.0)
        energy.fill(0.0)
    }
}
