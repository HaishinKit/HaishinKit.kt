package com.haishinkit.rtc

import com.haishinkit.stream.StreamSessionStatistics

internal class RtcStatisticsMonitor(private var intervalStarted: Long) {
    private var previousBytesSent = 0L
    private var previousBytesReceived = 0L

    fun sample(
        counters: LongArray,
        queuedBytes: Long,
        resetInterval: Boolean,
        now: Long,
    ): StreamSessionStatistics? {
        val sent = counters[0] + counters[9]
        val received = counters[1] + counters[10]
        val seconds = (now - intervalStarted) / 1_000_000_000.0
        if (seconds <= 0) return null
        val result =
            StreamSessionStatistics(
                transportLayer = "rtp_pre_srtp",
                timestampNanos = now, totalBytesSent = sent, totalBytesReceived = received,
                sendBitrate = if (seconds > 0) (sent - previousBytesSent) * 8 / seconds else 0.0,
                receiveBitrate = if (seconds > 0) (received - previousBytesReceived) * 8 / seconds else 0.0,
                queuedSendBytes = queuedBytes,
                roundTripTimeMillis = (counters[16].takeIf { it >= 0 } ?: counters[7].takeIf { it >= 0 })?.div(1000.0),
                roundTripTimeAgeMillis =
                    when {
                        counters[16] >= 0 -> counters[17].takeIf { it >= 0 }
                        counters[7] >= 0 -> counters[8].takeIf { it >= 0 }
                        else -> null
                    },
                estimatedAvailableBitrate = counters[18].takeIf { it >= 0 },
                estimatedAvailableBitrateAgeMillis = counters[19].takeIf { it >= 0 },
                totalPacketsSent = counters[2] + counters[11], totalPacketsReceived = counters[3] + counters[12],
                videoPacketsLost = counters[14].takeIf { counters[17] >= 0 },
                videoPacketLossFraction = counters[13].takeIf { it >= 0 }?.div(256.0),
                videoJitterMillis = counters[15].takeIf { it >= 0 }?.div(90.0),
                receiverReportAgeMillis = counters[17].takeIf { it >= 0 } ?: counters[8].takeIf { it >= 0 },
            )
        if (resetInterval) {
            intervalStarted = now
            previousBytesSent = sent
            previousBytesReceived = received
        }
        return result
    }
}
