package com.haishinkit.rtmp

/** Uses observed presentation instants as a decoding clock, preserving coded output order. */
internal class AvcEncodeTimeline private constructor(
    private val originUs: Long,
    val presentationDelayMillis: Long,
) {
    private var previousDecodeMillis: Long? = null

    /** Rejects unrepresentable samples without changing the last valid clock state. */
    fun next(presentationTimeUs: Long, decodingTimeUs: Long): AvcEncodeTimestamp? {
        val relativeDecodeUs = decodingTimeUs - originUs
        if (relativeDecodeUs < 0) return null
        val decodeMillis = relativeDecodeUs / 1000
        val composition = (presentationTimeUs - originUs) / 1000 + presentationDelayMillis - decodeMillis
        val previous = previousDecodeMillis
        val delta = previous?.let { decodeMillis - it } ?: decodeMillis
        if (composition !in 0..0x7fffffL || delta !in 0..0xfffffeL || (previous != null && delta == 0L)) return null
        previousDecodeMillis = decodeMillis
        return AvcEncodeTimestamp(delta.toInt(), composition.toInt())
    }

    companion object {
        fun create(presentationTimesUs: List<Long>, maxBFrames: Int): AvcEncodeTimeline? {
            if (maxBFrames !in 1..16 || presentationTimesUs.size < maxBFrames + 2) return null
            val sorted = presentationTimesUs.sorted()
            val gaps = sorted.zipWithNext { a, b -> b - a }
            if (gaps.any { it < 1000 }) return null
            val largestGap = gaps.maxOrNull() ?: return null
            if (largestGap > 0x7fffffL * 1000 / maxBFrames) return null
            val delay = (largestGap * maxBFrames + 999) / 1000
            return AvcEncodeTimeline(sorted.first(), delay)
        }
    }
}
