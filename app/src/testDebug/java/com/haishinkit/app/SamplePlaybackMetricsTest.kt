package com.haishinkit.app

import android.media.AudioFormat
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class SamplePlaybackMetricsTest {
    @Test
    fun sessionEndStopsMeasurementWithoutExplicitClose() {
        val states = kotlinx.coroutines.flow.MutableStateFlow(com.haishinkit.stream.StreamSession.ReadyState.CLOSED)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Unconfined)
        val metrics = SamplePlaybackMetrics()
        metrics.observeEnd(states, scope)
        states.value = com.haishinkit.stream.StreamSession.ReadyState.OPEN
        states.value = com.haishinkit.stream.StreamSession.ReadyState.CLOSED
        assertEquals(kotlinx.serialization.json.JsonPrimitive(false), metrics.snapshot()["active"])
        val elapsed = metrics.snapshot()["elapsedMillis"]
        assertEquals(elapsed, metrics.snapshot()["elapsedMillis"])
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test
    fun emptyMeasurementsStayUnmeasuredAndReadOnlyPcmRangeIsRespected() {
        val metrics = SamplePlaybackMetrics()
        assertEquals(JsonNull, metrics.snapshot()["pcmRmsAcrossChannels"])
        val pcm = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder())
        pcm.putShort(Short.MAX_VALUE).putShort(16384).putShort(-16384).putShort(Short.MAX_VALUE)
        pcm.position(2)
        pcm.limit(6)
        metrics.onAudioBuffer(pcm.asReadOnlyBuffer(), 0, 48000, 2, AudioFormat.ENCODING_PCM_16BIT)
        assertEquals(2, pcm.position())
        val result = metrics.snapshot()
        assertEquals(4L, result.getValue("decodedPcmBytes").jsonPrimitive.long)
        assertEquals(2L, result.getValue("measuredSamplesAcrossChannels").jsonPrimitive.long)
        assertEquals(0.5, result.getValue("pcmRmsAcrossChannels").jsonPrimitive.double, 0.00001)
        assertEquals(JsonNull, result["toneVerified"])
    }

    @Test
    fun unsupportedPcmRemainsUnmeasured() {
        val metrics = SamplePlaybackMetrics()
        metrics.onAudioBuffer(ByteBuffer.wrap(byteArrayOf(1, 2)), 0, null, null, null)
        val result = metrics.snapshot()
        assertEquals(2L, result.getValue("decodedPcmBytes").jsonPrimitive.long)
        assertEquals(JsonNull, result["pcmRmsAcrossChannels"])
        assertEquals(1L, result.getValue("unsupportedPcmBuffers").jsonPrimitive.long)
    }

    @Test
    fun stopDiscardsLateCallbacksAndNewTrackerStartsFresh() {
        val metrics = SamplePlaybackMetrics()
        metrics.onVideoFrame(2)
        metrics.onVideoFrame(1)
        metrics.stop()
        val stoppedElapsed = metrics.snapshot().getValue("elapsedMillis")
        assertEquals(stoppedElapsed, metrics.snapshot().getValue("elapsedMillis"))
        metrics.onVideoFrame(0)
        assertEquals(2L, metrics.snapshot().getValue("decodedVideoBuffers").jsonPrimitive.long)
        assertEquals(1L, metrics.snapshot().getValue("decoderVideoPtsBacksteps").jsonPrimitive.long)
        assertEquals(0L, SamplePlaybackMetrics().snapshot().getValue("decodedVideoBuffers").jsonPrimitive.long)
    }

    @Test
    fun callbacksAndSnapshotsCanOverlapWithoutLosingCounts() {
        val metrics = SamplePlaybackMetrics()
        val workers =
            List(4) {
                Thread {
                    repeat(1000) {
                        metrics.onVideoFrame(0)
                        metrics.snapshot()
                    }
                }.apply { start() }
            }
        workers.forEach { it.join() }
        assertEquals(4000L, metrics.snapshot().getValue("decodedVideoBuffers").jsonPrimitive.long)
        assertTrue(metrics.snapshot().getValue("elapsedMillis").jsonPrimitive.double >= 0)
    }
}
