package com.haishinkit.rtmp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AvcEncodeTimelineTest {
    @Test
    fun observedCadenceDeterminesHeadroomRatherThanAConfiguredFps() {
        for ((rate, delay) in listOf(60 to 34L, 30 to 67L, 15 to 134L)) {
            val times = listOf(0, 3, 1, 2).map { it * 1_000_000L / rate }
            val clock = requireNotNull(AvcEncodeTimeline.create(times, 2))
            assertEquals(delay, clock.presentationDelayMillis)
            var dts = 0L
            times.forEachIndexed { index, pts ->
                val timing = requireNotNull(clock.next(pts, index * 1_000_000L / rate))
                assertTrue(index == 0 || timing.deltaMillis > 0)
                dts += timing.deltaMillis
                assertEquals(pts / 1000 + delay, dts + timing.compositionMillis)
                assertTrue(timing.compositionMillis >= 0)
            }
        }
    }

    @Test
    fun aRejectedTimestampDoesNotAdvanceTheLastValidDecodingClock() {
        val clock = requireNotNull(AvcEncodeTimeline.create(listOf(0, 100_000, 33_333, 66_666), 2))
        assertEquals(AvcEncodeTimestamp(0, 67), clock.next(0, 0))
        assertNull(clock.next(-10_000_000_000, 33_333))
        assertEquals(AvcEncodeTimestamp(33, 134), clock.next(100_000, 33_333))
        assertNull(clock.next(66_666, 33_333)) // Duplicate DTS cannot be serialized safely.
        assertEquals(AvcEncodeTimestamp(33, 34), clock.next(33_333, 66_666))
    }

    @Test
    fun invalidStartupCadenceIsNotReplacedWithAnInventedRate() {
        assertNull(AvcEncodeTimeline.create(listOf(0, 0, 0, 0), 2))
        assertNull(AvcEncodeTimeline.create(listOf(0, 100, 200, 300), 2))
        assertNull(AvcEncodeTimeline.create(listOf(0, 33_333), 2))
    }
}
