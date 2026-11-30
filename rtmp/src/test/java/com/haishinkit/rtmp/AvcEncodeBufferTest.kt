package com.haishinkit.rtmp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class AvcEncodeBufferTest {
    @Test
    fun reorderedPicturesAtFasterAndSlowerActualRatesHaveStrictDtsAndNonnegativeCts() {
        // The output rate is observed. The caller's configured 30 or 10 fps is irrelevant.
        for (actualRate in listOf(60, 30, 15)) {
            val buffer = AvcEncodeBuffer(2)
            val times = buildList {
                add(0L)
                for (group in 1..150) {
                    add(group * 3 * 1_000_000L / actualRate)
                    add((group * 3 - 2) * 1_000_000L / actualRate)
                    add((group * 3 - 1) * 1_000_000L / actualRate)
                }
            }
            val output = times.flatMap { buffer.appendVideo(3_000_000_000_000L + it, 0, ByteBuffer.wrap(byteArrayOf(1))) }
            assertNull(buffer.failure)
            assertEquals(times.size - 2, output.size)
            var dts = 0L
            output.forEachIndexed { index, frame ->
                val timing = requireNotNull(frame.timing)
                dts += timing.deltaMillis
                assertEquals(index * 1_000_000L / actualRate / 1000, dts)
                assertTrue(index == 0 || timing.deltaMillis > 0)
                assertTrue(timing.compositionMillis >= 0)
                assertEquals((frame.presentationTimeUs - 3_000_000_000_000L) / 1000 + requireNotNull(buffer.presentationDelayMillis), dts + timing.compositionMillis)
            }
        }
    }

    @Test
    fun nativePayloadStorageCanBeReusedImmediatelyAndAudioWaitsForTheSameHeadroom() {
        val buffer = AvcEncodeBuffer(2)
        val source = ByteBuffer.wrap(byteArrayOf(7))
        buffer.appendAudio("audio/aac", 0, source)
        assertTrue(buffer.takeAudio().isEmpty())
        assertTrue(buffer.appendVideo(0, 1, source).isEmpty())
        source.put(0, 99)
        buffer.appendVideo(100_000, 0, source)
        buffer.appendVideo(33_333, 0, source)
        val frames = buffer.appendVideo(66_666, 0, source)
        assertEquals(7, frames.first().data.get(0).toInt())
        assertEquals(7, buffer.takeAudio().single().data.get(0).toInt())
        assertEquals(67L, buffer.presentationDelayMillis)
        assertTrue(buffer.takeAudio().isEmpty())
    }

    @Test
    fun startupTimeoutAndSizeLimitsReleasePendingDataAndFailOnce() {
        var now = 0L
        val buffer = AvcEncodeBuffer(2) { now }
        buffer.appendAudio("audio/aac", 0, ByteBuffer.wrap(byteArrayOf(1)))
        now = AvcEncodeBuffer.STARTUP_TIMEOUT_NANOS
        buffer.appendVideo(0, 0, ByteBuffer.wrap(byteArrayOf(1)))
        assertNotNull(buffer.failure)
        assertTrue(buffer.takeAudio().isEmpty())
        assertTrue(buffer.appendVideo(1, 0, ByteBuffer.wrap(byteArrayOf(1))).isEmpty())
        val oversized = AvcEncodeBuffer(2)
        oversized.appendVideo(0, 0, ByteBuffer.allocate(8 * 1024 * 1024 + 1))
        assertNotNull(oversized.failure)
    }

    @Test
    fun stoppingDiscardsLookaheadAndCannotContaminateAnotherPublication() {
        val old = AvcEncodeBuffer(2)
        old.appendVideo(0, 0, ByteBuffer.wrap(byteArrayOf(1)))
        old.clear()
        old.expireStartup()
        assertTrue(old.retired)
        assertNull(old.failure)
        assertTrue(old.appendVideo(100_000, 0, ByteBuffer.wrap(byteArrayOf(1))).isEmpty())
        val fresh = AvcEncodeBuffer(2)
        assertFalse(fresh.retired)
        assertNull(fresh.presentationDelayMillis)
        assertNull(fresh.failure)
    }
}
