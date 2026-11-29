package com.haishinkit.rtmp

internal class NetworkMonitor(
    private var previousTimeNanos: Long,
    private var previousBytesIn: Long,
    private var previousBytesOut: Long,
) {
    fun sample(
        timeNanos: Long,
        bytesIn: Long,
        bytesOut: Long,
        queueBytesOut: Long,
        resetInterval: Boolean,
    ): NetworkMonitorReport? {
        val elapsedSeconds = (timeNanos - previousTimeNanos) / 1_000_000_000.0
        if (elapsedSeconds <= 0) return null

        val report =
            NetworkMonitorReport(
                totalBytesIn = bytesIn,
                totalBytesOut = bytesOut,
                currentQueueBytesOut = queueBytesOut,
                currentBytesInPerSecond = if (elapsedSeconds > 0) ((bytesIn - previousBytesIn) / elapsedSeconds).toLong() else 0,
                currentBytesOutPerSecond = if (elapsedSeconds > 0) ((bytesOut - previousBytesOut) / elapsedSeconds).toLong() else 0,
            )
        if (resetInterval) {
            previousTimeNanos = timeNanos
            previousBytesIn = bytesIn
            previousBytesOut = bytesOut
        }
        return report
    }
}
