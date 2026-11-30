package com.haishinkit.rtmp

import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.PriorityQueue

/** Bounded, publication-owned lookahead. Callers serialize access on this instance. */
internal class AvcEncodeBuffer(
    private val maxBFrames: Int,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    val presentationDelayMillis: Long? get() = timeline?.presentationDelayMillis
    var failure: String? = if (maxBFrames in 1..16) null else "AVC B-frame limit must be between 1 and 16"
        private set
    var retired = false
        private set
    var failureReported = false
    private var timeline: AvcEncodeTimeline? = null
    private var queuedBytes = 0L
    private val startedAt = nanoTime()
    private val video = ArrayDeque<AvcEncodedFrame>()
    private val timestamps = PriorityQueue<Long>()
    private val audio = ArrayDeque<AvcBufferedAudio>()

    fun appendVideo(timeUs: Long, flags: Int, data: ByteBuffer): List<AvcEncodedFrame> {
        if (!reserve(data.remaining())) return emptyList()
        video.addLast(AvcEncodedFrame(timeUs, flags, copy(data)))
        timestamps.add(timeUs)
        if (timeline == null && video.size >= maxBFrames + 2) {
            timeline = AvcEncodeTimeline.create(video.map { it.presentationTimeUs }, maxBFrames)
            if (timeline == null) {
                fail("AVC startup timestamps do not provide a supported presentation cadence")
                return emptyList()
            }
        }
        val clock = timeline ?: return emptyList()
        val ready = ArrayList<AvcEncodedFrame>()
        while (video.size > maxBFrames) {
            val frame = video.removeFirst()
            queuedBytes -= frame.data.remaining()
            val timing = clock.next(frame.presentationTimeUs, timestamps.remove())
            if (timing == null) {
                fail("AVC timing exceeds the initialized reordering window or RTMP timestamp range")
                return emptyList()
            }
            ready.add(frame.copy(timing = timing))
        }
        return ready
    }

    fun appendAudio(mime: String, timeUs: Long, data: ByteBuffer) {
        if (!reserve(data.remaining())) return
        audio.addLast(AvcBufferedAudio(mime, timeUs, copy(data)))
    }

    fun takeAudio(): List<AvcBufferedAudio> {
        if (retired || failure != null || timeline == null) return emptyList()
        val result = audio.toList()
        result.forEach { queuedBytes -= it.data.remaining() }
        audio.clear()
        return result
    }

    fun expireStartup() {
        if (!retired && timeline == null && failure == null) fail("AVC startup timing was not available within two seconds")
    }

    fun clear() {
        retired = true
        video.clear()
        timestamps.clear()
        audio.clear()
        queuedBytes = 0
    }

    private fun reserve(size: Int): Boolean {
        if (retired || failure != null) return false
        if (timeline == null && nanoTime() - startedAt >= STARTUP_TIMEOUT_NANOS) {
            expireStartup()
            return false
        }
        if (size.toLong() + queuedBytes > MAX_QUEUED_BYTES) {
            fail("AVC timing buffer exceeded eight MiB")
            return false
        }
        queuedBytes += size
        return true
    }

    private fun fail(reason: String) {
        failure = reason
        video.clear()
        timestamps.clear()
        audio.clear()
        queuedBytes = 0
    }

    private fun copy(data: ByteBuffer): ByteBuffer = ByteBuffer.allocate(data.remaining()).apply { put(data.duplicate()); flip() }

    companion object {
        const val STARTUP_TIMEOUT_NANOS = 2_000_000_000L
        private const val MAX_QUEUED_BYTES = 8L * 1024 * 1024
    }
}
