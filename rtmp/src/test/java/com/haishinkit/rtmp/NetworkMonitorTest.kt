package com.haishinkit.rtmp

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkMonitorTest {
    @Test
    fun readsPreserveTheIntervalUntilExplicitReset() {
        val monitor = NetworkMonitor(0, 100, 200)
        assertEquals(NetworkMonitorReport(300, 400, 50, 100, 100), monitor.sample(2_000_000_000, 300, 400, 50, false))
        assertEquals(NetworkMonitorReport(500, 600, 30, 100, 100), monitor.sample(4_000_000_000, 500, 600, 30, true))
        assertEquals(NetworkMonitorReport(600, 700, 0, 200, 200), monitor.sample(4_500_000_000, 600, 700, 0, false))
        assertEquals(NetworkMonitorReport(500, 600, 0, 0, 0), monitor.sample(5_000_000_000, 500, 600, 0, true))
    }

    @Test
    fun immediateSnapshotHasZeroRates() {
        val monitor = NetworkMonitor(10, 100, 200)
        assertEquals(NetworkMonitorReport(100, 200, 7, 0, 0), monitor.sample(10, 100, 200, 7, false))
    }

    @Test
    fun calculatesRatesAcrossUnequalIntervalsAndReportsQueuedBytes() {
        val monitor = NetworkMonitor(previousTimeNanos = 0, previousBytesIn = 100, previousBytesOut = 200)

        assertEquals(
            NetworkMonitorReport(500, 500, 80, 200, 150),
            monitor.sample(timeNanos = 2_000_000_000, bytesIn = 500, bytesOut = 500, queueBytesOut = 80, resetInterval = true),
        )
        assertEquals(
            NetworkMonitorReport(650, 520, 30, 300, 40),
            monitor.sample(timeNanos = 2_500_000_000, bytesIn = 650, bytesOut = 520, queueBytesOut = 30, resetInterval = true),
        )
        assertEquals(
            NetworkMonitorReport(650, 520, 0, 0, 0),
            monitor.sample(timeNanos = 3_500_000_000, bytesIn = 650, bytesOut = 520, queueBytesOut = 0, resetInterval = true),
        )
    }
}
