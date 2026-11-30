package com.haishinkit.rtmp

/**
 * Reconstructs an AVC decoding clock because MediaCodec exposes PTS, but no DTS.
 *
 * Encoded callback order is decoding order. Cadence comes from the configured frame rate;
 * the requested maximum B-frame count reserves presentation headroom. The same headroom
 * must be added to audio. Original presentation intervals are preserved in CTS, including
 * capture gaps. This does not infer arbitrary encoder frame drops or a new reordering depth.
 */
internal class AvcEncodeTimeline(
    private val frameRate: Int,
    maxBFrames: Int,
) {
    val presentationDelayMillis: Long
    private var originUs: Long? = null
    private var decodeTimeUs = 0L
    private var cadenceRemainder = 0L
    private var previousDecodeMillis = 0L
    private var maximumPresentationUs = 0L

    init {
        require(frameRate > 0)
        require(maxBFrames > 0)
        presentationDelayMillis = (maxBFrames.toLong() * 1000 + frameRate - 1) / frameRate
        require(presentationDelayMillis <= 0x7fffff)
    }

    fun next(presentationTimeUs: Long): AvcEncodeTimestamp? {
        val origin = originUs ?: presentationTimeUs
        val relativeUs = presentationTimeUs - origin
        // Keep the decode clock close to the source after a capture gap, without following
        // backwards B-frame PTS. An integer remainder avoids 30/60 fps rounding drift.
        val maximumPresentation = maxOf(maximumPresentationUs, relativeUs)
        val candidate = minOf(maxOf(decodeTimeUs, relativeUs - presentationDelayMillis * 1000), maximumPresentation)
        val decodeMillis = candidate / 1000
        val presentationMillis = relativeUs / 1000 + presentationDelayMillis
        val composition = presentationMillis - decodeMillis
        if (composition !in -0x800000L..0x7fffffL) return null
        val delta = decodeMillis - previousDecodeMillis
        // The current chunk serializer does not emit extended timestamps.
        if (delta !in 0..0xfffffeL) return null
        originUs = origin
        maximumPresentationUs = maximumPresentation
        decodeTimeUs = candidate
        previousDecodeMillis = decodeMillis
        decodeTimeUs += 1_000_000L / frameRate
        cadenceRemainder += 1_000_000L % frameRate
        if (cadenceRemainder >= frameRate) {
            decodeTimeUs++
            cadenceRemainder -= frameRate
        }
        return AvcEncodeTimestamp(delta.toInt(), composition.toInt())
    }
}
