package com.haishinkit.codec

import androidx.annotation.RestrictTo
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.PriorityQueue
import java.util.TreeMap

/**
 * Bounded startup/lookahead and audio/video interleaving for reordered video encoders.
 *
 * MediaCodec supplies PTS but no DTS. This helper preserves coded video order and assigns DTS
 * from observed presentation instants. Both tracks retain their initial phase in one monotonic
 * microsecond clock. Output is interleaved by DTS and never invents cadence from configured FPS.
 * Ordinary timestamp jitter can move a synthesized DTS earlier to that picture's shifted PTS,
 * provided DTS still increases. Source PTS and the common audio/video headroom are preserved.
 *
 * The owning transport must serialize calls and delivery of returned samples, for example by
 * synchronizing on this instance. Inputs are copied before return, so native slots can be released.
 * The transport owns timeout scheduling, failure reporting and retirement. Stop discards lookahead;
 * this object cannot be reused after [clear]. A fresh object is required for every publication.
 *
 * @param maxBFrames Encoder's positive maximum B-frame count, from 1 through 16. Invalid limits
 * put the object in a failed state; they do not allocate unbounded storage.
 * @param expectAudio Whether one encoded audio track must participate in startup and interleaving.
 * Sources must use the same monotonic microsecond clock, as MediaMixer does.
 * @param nanoTime Monotonic nanosecond clock used to bound startup; defaults to [System.nanoTime].
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
class EncodedMediaTimingBuffer(
    private val maxBFrames: Int,
    private val expectAudio: Boolean,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    /** Common input-clock origin in microseconds, or null before startup has been calibrated. */
    val originUs: Long? get() = timeline?.originUs

    /** Shared presentation headroom in microseconds, or null while startup is pending. */
    val presentationDelayUs: Long? get() = timeline?.delayUs

    /** Safe diagnostic reason for failure, or null. Failed objects accept no further media. */
    var failure: String? = if (maxBFrames in 1..16) null else "Video B-frame limit must be between 1 and 16"
        private set

    /** Whether the publication has retired this buffer. Retired callbacks produce no output. */
    var retired = false
        private set

    private var failureReported = false
    private var timeline: EncodedVideoTimeline? = null
    private var queuedBytes = 0L
    private var videoWatermarkUs: Long? = null
    private var audioWatermarkUs: Long? = null
    private var lastAudioSourceUs: Long? = null
    private var lastOutputUs: Long? = null
    private val startedAt = nanoTime()
    private val video = ArrayDeque<EncodedTimingInput>()
    private val timestamps = PriorityQueue<Long>()
    private val readyVideo = ArrayDeque<EncodedMediaSample>()
    private val audio = ArrayDeque<EncodedTimingInput>()
    private val pendingTimes = TreeMap<Long, Int>()

    /**
     * Copies a video access unit and returns newly schedulable audio/video samples in DTS order.
     *
     * @param mime Encoded video MIME type, stable for the publication.
     * @param timeUs Original presentation timestamp in the common monotonic clock, in microseconds.
     * @param flags Original MediaCodec flags; codec-configuration buffers must be handled separately.
     * @param data Access-unit bytes between the current position and limit. Its position is unchanged.
     * @return Owned timed samples, or an empty list while waiting, after retirement, or on failure.
     */
    fun appendVideo(
        mime: String,
        timeUs: Long,
        flags: Int,
        data: ByteBuffer,
    ): List<EncodedMediaSample> {
        if (!reserve(timeUs, data.remaining())) return emptyList()
        video.addLast(EncodedTimingInput(mime, timeUs, flags, copy(data)))
        timestamps.add(timeUs)
        return drain()
    }

    /**
     * Copies an audio access unit and returns newly schedulable audio/video samples in DTS order.
     *
     * @param mime Encoded audio MIME type, stable for the publication.
     * @param timeUs Original monotonic presentation timestamp, in microseconds, increasing per unit.
     * @param flags Original MediaCodec flags; configuration buffers must be handled separately.
     * @param data Access-unit bytes between position and limit. Its position is unchanged.
     * @return Owned timed samples. Audio is held until video timing and interleaving permit delivery.
     */
    fun appendAudio(
        mime: String,
        timeUs: Long,
        flags: Int,
        data: ByteBuffer,
    ): List<EncodedMediaSample> {
        if (retired || failure != null) return emptyList()
        if (!expectAudio) {
            fail("Unexpected audio in video-only timing")
            return emptyList()
        }
        if (lastAudioSourceUs?.let { timeUs <= it } == true) {
            fail("Audio presentation timestamps are not increasing")
            return emptyList()
        }
        if (!reserve(timeUs, data.remaining())) return emptyList()
        lastAudioSourceUs = timeUs
        audio.addLast(EncodedTimingInput(mime, timeUs, flags, copy(data)))
        return drain()
    }

    /** Marks an uncalibrated startup as failed. Call once the transport's startup timeout elapses. */
    fun expireStartup() {
        if (!retired && timeline == null && failure == null) fail("Video startup timing was not available within two seconds")
    }

    /** Returns a failure reason once for transport reporting, or null if absent/already reported. */
    fun takeFailure(): String? {
        if (retired || failureReported) return null
        val reason = failure ?: return null
        failureReported = true
        return reason
    }

    /**
     * Rejects media that cannot be represented by the owning transport and discards pending data.
     * @param reason Safe diagnostic text without credentials, endpoint URLs or authentication data.
     */
    fun reject(reason: String) {
        if (!retired && failure == null) fail(reason)
    }

    /** Retires this publication, discarding all copied data and preventing future output. */
    fun clear() {
        retired = true
        discard()
    }

    private fun drain(): List<EncodedMediaSample> {
        if (retired || failure != null) return emptyList()
        if (timeline == null && video.size >= maxBFrames + 2 && (!expectAudio || audio.isNotEmpty())) {
            timeline = EncodedVideoTimeline.create(video.map { it.timeUs }, maxBFrames, audio.peekFirst()?.timeUs)
            if (timeline == null) {
                fail("Startup timestamps do not provide a supported presentation cadence")
                return emptyList()
            }
        }
        val clock = timeline ?: return emptyList()
        audioWatermarkUs = lastAudioSourceUs?.plus(clock.delayUs)
        while (video.size > maxBFrames) {
            val frame = video.removeFirst()
            val timed = clock.next(frame, timestamps.remove())
            if (timed == null) {
                fail("Video timing exceeds the initialized reordering window")
                return emptyList()
            }
            readyVideo.addLast(timed)
            videoWatermarkUs = timed.decodeTimeUs
        }
        val videoLimit = videoWatermarkUs ?: return emptyList()
        val limit = if (expectAudio) minOf(videoLimit, audioWatermarkUs ?: return emptyList()) else videoLimit
        val output = ArrayList<EncodedMediaSample>()
        while (true) {
            val v = readyVideo.peekFirst()
            val a = audio.peekFirst()
            val audioTime = a?.timeUs?.plus(clock.delayUs)
            val timed =
                if (a != null && audioTime != null && (v == null || audioTime <= v.decodeTimeUs)) {
                    if (audioTime > limit) break
                    audio.removeFirst()
                    EncodedMediaSample(a.mime, a.data, audioTime, audioTime, a.flags, a.timeUs)
                } else if (v != null) {
                    if (v.decodeTimeUs > limit) break
                    readyVideo.removeFirst()
                } else {
                    break
                }
            if (lastOutputUs?.let { timed.decodeTimeUs < it } == true) {
                fail("Media arrived behind the interleaving clock")
                return emptyList()
            }
            lastOutputUs = timed.decodeTimeUs
            queuedBytes -= timed.data.size
            val count = requireNotNull(pendingTimes[timed.sourceTimeUs])
            if (count == 1) pendingTimes.remove(timed.sourceTimeUs) else pendingTimes[timed.sourceTimeUs] = count - 1
            output.add(timed)
        }
        return output
    }

    private fun reserve(
        timeUs: Long,
        size: Int,
    ): Boolean {
        if (retired || failure != null) return false
        if (timeline == null && nanoTime() - startedAt >= STARTUP_TIMEOUT_NANOS) {
            expireStartup()
            return false
        }
        if (size.toLong() + queuedBytes > MAX_QUEUED_BYTES) {
            fail("Media timing buffer exceeded eight MiB")
            return false
        }
        val earliest = minOf(timeUs, pendingTimes.firstEntry()?.key ?: timeUs)
        val latest = maxOf(timeUs, pendingTimes.lastEntry()?.key ?: timeUs)
        if (latest - earliest > MAX_PENDING_SPAN_US) {
            fail("Media timing buffer exceeded two seconds of media")
            return false
        }
        queuedBytes += size
        pendingTimes[timeUs] = (pendingTimes[timeUs] ?: 0) + 1
        return true
    }

    private fun fail(reason: String) {
        failure = reason
        discard()
    }

    private fun discard() {
        video.clear()
        timestamps.clear()
        readyVideo.clear()
        audio.clear()
        pendingTimes.clear()
        queuedBytes = 0
    }

    private fun copy(data: ByteBuffer): ByteArray = ByteArray(data.remaining()).also { data.duplicate().get(it) }

    /** Timing limits shared by the owning transport modules. */
    companion object {
        /** Maximum wall-clock startup wait, in nanoseconds. The owning transport schedules it. */
        const val STARTUP_TIMEOUT_NANOS = 2_000_000_000L
        private const val MAX_QUEUED_BYTES = 8L * 1024 * 1024
        private const val MAX_PENDING_SPAN_US = 2_000_000L
    }
}
