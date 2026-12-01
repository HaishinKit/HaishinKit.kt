package com.haishinkit.codec

internal class EncodedVideoTimeline private constructor(val originUs: Long, val delayUs: Long) {
    private var previousDecodeUs: Long? = null

    fun next(
        frame: EncodedTimingInput,
        decodeUs: Long,
    ): EncodedMediaSample? {
        val pts = frame.timeUs + delayUs
        if (pts < frame.timeUs) return null
        // Surface timestamps have normal sub-frame jitter. The observed decode slot may
        // slightly exceed this picture's shifted PTS; use an earlier representable DTS
        // without moving PTS, changing the common A/V headroom, or losing coded order.
        val actualDecodeUs = minOf(decodeUs, pts)
        val previous = previousDecodeUs
        if (actualDecodeUs < originUs || (previous != null && actualDecodeUs <= previous)) return null
        previousDecodeUs = actualDecodeUs
        return EncodedMediaSample(frame.mime, frame.data, pts, actualDecodeUs, frame.flags, frame.timeUs)
    }

    companion object {
        fun create(
            times: List<Long>,
            maxBFrames: Int,
            audioStartUs: Long?,
        ): EncodedVideoTimeline? {
            if (maxBFrames !in 1..16 || times.size < maxBFrames + 2) return null
            val sorted = times.sorted()
            // The greatest N timestamps can still have B pictures before them in flight.
            // Calibrate only the resolved prefix, even if startup waits for delayed audio.
            val resolved = sorted.dropLast(maxBFrames)
            val gaps = resolved.zipWithNext { a, b -> b - a }
            if (gaps.any { it < 1000 }) return null
            val gap = gaps.maxOrNull() ?: return null
            if (gap > 2_000_000L) return null
            val delay = ((gap * maxBFrames + 999) / 1000) * 1000
            return EncodedVideoTimeline(minOf(sorted.first(), audioStartUs ?: sorted.first()), delay)
        }
    }
}
