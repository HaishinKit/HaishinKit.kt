package com.haishinkit.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EncodingStatisticsMonitorTest {
    @Test fun measuresActualIntervalsAndNeverSubtractsAcrossEncoderGenerations() {
        val monitor = EncodingStatisticsMonitor()
        assertNull(monitor.sample("video", EncoderCounters(1, 100, 1), 0, false)!!.bitrate)
        val first = monitor.sample("video", EncoderCounters(1, 1100, 61), 2_000_000_000, false)!!
        assertEquals(4000.0, first.bitrate!!, 0.001)
        assertEquals(30.0, first.outputsPerSecond!!, 0.001)
        assertEquals(2000.0, first.intervalMillis!!, 0.001)
        assertEquals(4000.0, monitor.sample("video", EncoderCounters(1, 2100, 121), 4_000_000_000, true)!!.bitrate!!, 0.001)
        assertEquals(8000.0, monitor.sample("video", EncoderCounters(1, 2600, 136), 4_500_000_000, true)!!.bitrate!!, 0.001)
        assertNull(monitor.sample("video", EncoderCounters(2, 0, 0), 5_000_000_000, false)!!.bitrate)
        assertEquals(0.0, monitor.sample("video", EncoderCounters(2, 0, 0), 6_000_000_000, false)!!.bitrate!!, 0.001)
        assertNull(monitor.sample("audio", null, 6_000_000_000, true))
    }
}
