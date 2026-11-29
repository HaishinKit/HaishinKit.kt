package com.haishinkit.rtc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RtcStatisticsMonitorTest {
    @Test fun zeroLengthIntervalIsUnmeasured() {
        assertNull(RtcStatisticsMonitor(0).sample(LongArray(20), 0, true, 0))
    }

    @Test fun callerControlsRateIntervalsAndFeedbackIsOptional() {
        val monitor = RtcStatisticsMonitor(0)
        val counters = LongArray(20) { -1 }
        for (i in listOf(0, 1, 2, 3, 9, 10, 11, 12)) counters[i] = 0
        counters[9] = 1000
        counters[10] = 500
        counters[11] = 10
        val first = monitor.sample(counters, 200, false, 2_000_000_000)!!
        assertEquals(4000.0, first.sendBitrate, 0.001)
        assertEquals(200L, first.queuedSendBytes)
        assertNull(first.roundTripTimeMillis)
        assertNull(first.videoPacketLossFraction)
        assertNull(first.estimatedAvailableBitrate)
        counters[9] = 2000
        assertEquals(4000.0, monitor.sample(counters, 0, true, 4_000_000_000)!!.sendBitrate, 0.001)
        counters[9] = 2250
        val next = monitor.sample(counters, 0, false, 4_500_000_000)!!
        assertEquals(4000.0, next.sendBitrate, 0.001)
        assertEquals(2250L, next.totalBytesSent)
        assertEquals(10L, next.totalPacketsSent)
        assertEquals(0.0, next.receiveBitrate, 0.001)
    }

    @Test fun mapsVideoFeedbackUnitsAndPreservesSignedLossAndAges() {
        val counters = LongArray(20) { -1 }
        counters[13] = 64
        counters[14] = -2 // Duplicates can make cumulative RTCP loss negative.
        counters[15] = 900
        counters[16] = 25_000
        counters[17] = 100
        counters[18] = 1_500_000
        counters[19] = 120
        val result = RtcStatisticsMonitor(0).sample(counters, 0, true, 1_000_000_000)!!
        assertEquals(0.25, result.videoPacketLossFraction!!, 0.0001)
        assertEquals(-2L, result.videoPacketsLost)
        assertEquals(10.0, result.videoJitterMillis!!, 0.001)
        assertEquals(25.0, result.roundTripTimeMillis!!, 0.001)
        assertEquals(100L, result.receiverReportAgeMillis)
        assertEquals(1_500_000L, result.estimatedAvailableBitrate)
        assertEquals(120L, result.estimatedAvailableBitrateAgeMillis)
        assertEquals(100L, result.roundTripTimeAgeMillis)
        counters[16] = -1
        counters[7] = 30_000
        counters[8] = 300
        val audioRtt = RtcStatisticsMonitor(0).sample(counters, 0, false, 2_000_000_000)!!
        assertEquals(30.0, audioRtt.roundTripTimeMillis!!, 0.001)
        assertEquals(300L, audioRtt.roundTripTimeAgeMillis)
        assertEquals(100L, audioRtt.receiverReportAgeMillis)
    }
}
