package com.haishinkit.app

import android.media.AudioFormat
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class SampleStereoTonesTest {
    @Test
    fun stereoTonesAreVerifiedAcrossCodecBufferBoundariesWithoutConsumingInput() {
        val tones = SampleStereoTones()
        val pcm = signal(48000, 440, 880, false)
        while (pcm.hasRemaining()) {
            val size = minOf(pcm.remaining(), 1024 * 4)
            val chunk = pcm.slice().apply { limit(size) }.asReadOnlyBuffer()
            tones.append(chunk, 48000, 2, AudioFormat.ENCODING_PCM_16BIT)
            assertEquals(0, chunk.position())
            pcm.position(pcm.position() + size)
        }
        val result = tones.snapshot()
        assertEquals(JsonPrimitive(true), result["verified"])
        assertEquals(JsonPrimitive(1L), result["completeWindows"])
        assertEquals(0.2 / kotlin.math.sqrt(2.0), result.getValue("minimumLeftRms").jsonPrimitive.double, 0.0001)
        assertTrue(result.getValue("minimumRightToneFraction").jsonPrimitive.double > 0.99)
    }

    @Test
    fun swappedChannelsAndSilentWindowFailEvenWithEarlierCorrectAudio() {
        val swapped = SampleStereoTones()
        swapped.append(signal(48000, 880, 440, false), 48000, 2, AudioFormat.ENCODING_PCM_16BIT)
        assertEquals(JsonPrimitive(false), swapped.snapshot()["verified"])
        val silence = SampleStereoTones()
        silence.append(signal(48000, 440, 880, false), 48000, 2, AudioFormat.ENCODING_PCM_16BIT)
        silence.append(ByteBuffer.allocate(48000 * 4), 48000, 2, AudioFormat.ENCODING_PCM_16BIT)
        assertEquals(JsonPrimitive(false), silence.snapshot()["verified"])
    }

    @Test
    fun floatPcmUsesActualOutputSampleRate() {
        val tones = SampleStereoTones()
        tones.append(signal(44100, 440, 880, true), 44100, 2, AudioFormat.ENCODING_PCM_FLOAT)
        assertEquals(JsonPrimitive(true), tones.snapshot()["verified"])
    }

    @Test
    fun partialUnsupportedAndNonFiniteSamplesRemainUnverified() {
        val partial = SampleStereoTones()
        partial.append(ByteBuffer.allocate(100 * 4), 48000, 2, AudioFormat.ENCODING_PCM_16BIT)
        assertEquals(JsonNull, partial.snapshot()["verified"])
        partial.append(ByteBuffer.allocate(20), null, null, null)
        partial.append(signal(48000, 440, 880, false), 48000, 2, AudioFormat.ENCODING_PCM_16BIT)
        assertEquals(JsonNull, partial.snapshot()["verified"])
        val nonFinite = SampleStereoTones()
        val invalid =
            ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).apply {
                putFloat(Float.NaN)
                putFloat(0f)
                flip()
            }
        nonFinite.append(invalid, 48000, 2, AudioFormat.ENCODING_PCM_FLOAT)
        assertEquals(JsonNull, nonFinite.snapshot()["verified"])
    }

    @Test
    fun playbackMetricsExposeTheVerdictAndIgnoreAudioAfterStop() {
        val metrics = SamplePlaybackMetrics()
        metrics.onAudioBuffer(signal(48000, 440, 880, false), 0, 48000, 2, AudioFormat.ENCODING_PCM_16BIT)
        assertEquals(JsonPrimitive(true), metrics.snapshot()["toneVerified"])
        metrics.stop()
        metrics.onAudioBuffer(signal(48000, 880, 440, false), 1000000, 48000, 2, AudioFormat.ENCODING_PCM_16BIT)
        assertEquals(JsonPrimitive(true), metrics.snapshot()["toneVerified"])
    }

    private fun signal(
        rate: Int,
        left: Int,
        right: Int,
        floating: Boolean,
    ): ByteBuffer {
        val result = ByteBuffer.allocate(rate * 2 * if (floating) 4 else 2).order(ByteOrder.nativeOrder())
        repeat(rate) { frame ->
            for (hz in listOf(left, right)) {
                val value = 0.2 * sin(2 * PI * hz * frame / rate)
                if (floating) result.putFloat(value.toFloat()) else result.putShort((value * 32767).toInt().toShort())
            }
        }
        result.flip()
        return result
    }
}
