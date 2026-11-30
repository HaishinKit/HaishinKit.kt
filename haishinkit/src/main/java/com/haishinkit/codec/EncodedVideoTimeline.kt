package com.haishinkit.codec

internal class EncodedVideoTimeline private constructor(val originUs: Long, val delayUs: Long) {
    private var previousDecodeUs: Long? = null

    fun next(
        frame: EncodedTimingInput,
        decodeUs: Long,
    ): EncodedMediaSample? {
        val previous = previousDecodeUs
        if (decodeUs < originUs || (previous != null && decodeUs <= previous)) return null
        val pts = frame.timeUs + delayUs
        if (pts < frame.timeUs || pts < decodeUs) return null
        previousDecodeUs = decodeUs
        return EncodedMediaSample(frame.mime, frame.data, pts, decodeUs, frame.flags, frame.timeUs)
    }

    companion object {
        fun create(
            times: List<Long>,
            maxBFrames: Int,
            audioStartUs: Long?,
        ): EncodedVideoTimeline? {
            if (maxBFrames !in 1..16 || times.size < maxBFrames + 2) return null
            val sorted = times.sorted()
            val gaps = sorted.zipWithNext { a, b -> b - a }
            if (gaps.any { it < 1000 }) return null
            val gap = gaps.maxOrNull() ?: return null
            if (gap > 2_000_000L) return null
            val delay = ((gap * maxBFrames + 999) / 1000) * 1000
            return EncodedVideoTimeline(minOf(sorted.first(), audioStartUs ?: sorted.first()), delay)
        }
    }
}
