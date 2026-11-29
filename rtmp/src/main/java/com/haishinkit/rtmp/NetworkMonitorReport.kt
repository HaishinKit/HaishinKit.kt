package com.haishinkit.rtmp

/**
 * Transport statistics for a single RTMP or RTMPS connection.
 * Byte totals include the handshake and protocol overhead; rates start at handshake completion.
 * A snapshot does not reset the underlying cumulative transport counters.
 *
 * @property totalBytesIn Cumulative bytes read from the transport.
 * @property totalBytesOut Cumulative bytes written to the transport.
 * @property currentQueueBytesOut Bytes awaiting write completion, including any write in progress.
 * @property currentBytesInPerSecond Average receive rate over the caller-controlled interval.
 * @property currentBytesOutPerSecond Average send rate over the caller-controlled interval.
 */
data class NetworkMonitorReport(
    val totalBytesIn: Long,
    val totalBytesOut: Long,
    val currentQueueBytesOut: Long,
    val currentBytesInPerSecond: Long,
    val currentBytesOutPerSecond: Long,
)
