package com.haishinkit.rtmp

/** RTMP millisecond delta for decoding, and signed PTS-minus-DTS composition offset. */
internal data class AvcEncodeTimestamp(
    val deltaMillis: Int,
    val compositionMillis: Int,
)
