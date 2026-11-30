package com.haishinkit.rtmp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AvcEncodeTimelineTest {
    @Test
    fun reorderedPresentationTimesProduceMonotonicDecodeTimesAndPreservePresentation() {
        val clock = AvcEncodeTimeline(30, 2)
        val pts = listOf(0L, 100_000, 33_333, 66_666, 200_000, 133_333, 166_666)
        val expectedDts = listOf(0L, 33, 66, 100, 133, 166, 200)
        var dts = 0L
        pts.forEachIndexed { index, time ->
            val sample = requireNotNull(clock.next(time))
            dts += sample.deltaMillis
            assertEquals(expectedDts[index], dts)
            assertEquals(time / 1000 + clock.presentationDelayMillis, dts + sample.compositionMillis)
            assertTrue(sample.compositionMillis >= 0)
        }
        assertEquals(67L, clock.presentationDelayMillis)
    }

    @Test
    fun longAbsoluteTimesAndCaptureGapsDoNotWrapOrCollapsePresentation() {
        val clock = AvcEncodeTimeline(30, 2)
        val origin = 3_000_000_000_000L
        var dts = 0L
        for (offset in listOf(0L, 100_000, 33_333, 66_666, 1_200_000, 1_133_333, 1_166_666)) {
            val sample = requireNotNull(clock.next(origin + offset))
            assertTrue(sample.deltaMillis >= 0)
            dts += sample.deltaMillis
            assertEquals(offset / 1000 + 67, dts + sample.compositionMillis)
        }
        assertTrue(dts >= 1_000)
    }

    @Test
    fun fractionalCadenceDoesNotAccumulateRoundingDrift() {
        val clock = AvcEncodeTimeline(30, 2)
        var dts = 0L
        repeat(30_001) { index ->
            val sample = requireNotNull(clock.next(index * 1_000_000L / 30))
            dts += sample.deltaMillis
            assertEquals(index * 1000L / 30, dts)
        }
    }

    @Test
    fun aNewPublicationStartsAtZeroEvenWhenTheFirstPtsIsZero() {
        repeat(2) {
            val clock = AvcEncodeTimeline(60, 2)
            assertEquals(AvcEncodeTimestamp(0, 34), clock.next(0))
            assertEquals(AvcEncodeTimestamp(16, 68), clock.next(50_000))
        }
    }

    @Test
    fun outOfRangeCompositionIsRejectedRatherThanTruncated() {
        val clock = AvcEncodeTimeline(30, 2)
        clock.next(10_000_000_000)
        assertNull(clock.next(0))
        assertEquals(AvcEncodeTimestamp(33, 67), clock.next(10_000_033_333))
    }
@Test
fun fasterThanConfiguredInputDoesNotMakeDtsRunAheadOfObservedPts() {
    for ((configured, actual) in listOf(30 to 60, 10 to 15)) {
        val clock = AvcEncodeTimeline(configured, 2)
        var dts = 0L
        repeat(actual * 120) { index ->
            val pts = index * 1_000_000L / actual
            val sample = requireNotNull(clock.next(pts))
            dts += sample.deltaMillis
            assertTrue(dts <= pts / 1000)
            assertEquals(pts / 1000 + clock.presentationDelayMillis, dts + sample.compositionMillis)
        }
    }
}

@Test
fun unsupportedExtendedDeltaDoesNotPoisonTheNextSample() {
    val clock = AvcEncodeTimeline(30, 2)
    clock.next(0)
    assertNull(clock.next(20_000_000_000))
    assertEquals(AvcEncodeTimestamp(33, 67), clock.next(33_333))
}

}
