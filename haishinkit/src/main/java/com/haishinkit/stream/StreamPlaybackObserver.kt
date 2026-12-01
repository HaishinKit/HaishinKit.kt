package com.haishinkit.stream

import java.nio.ByteBuffer

/**
 * Optional, synchronous observations of decoded media before playback scheduling.
 *
 * Install through [Stream.playbackObserver]. Callbacks run on codec threads and may overlap.
 * Implementations must be thread-safe, return promptly and never perform blocking I/O.
 * Observations describe decoder output, not rendered frames, audible output or A/V synchronization.
 */
interface StreamPlaybackObserver {
    /**
     * Observes one decoded video buffer before it is queued for playback.
     *
     * @param presentationTimeUs Presentation timestamp in microseconds, in decoder callback order.
     * A decrease can occur with reordered video; this is not a measurement of displayed order.
     */
    fun onVideoFrame(presentationTimeUs: Long)

    /**
     * Observes decoded PCM before it is queued for audio playback.
     *
     * @param pcm Read-only, native-byte-order view containing only the valid buffer range.
     * Its initial position is zero and its capacity is the valid byte count.
     * Consume synchronously; do not retain it. Changing its position does not change
     * the decoder's buffer position.
     * @param presentationTimeUs Presentation timestamp in microseconds.
     * @param sampleRate Actual output sample rate in Hz, or `null` when unavailable.
     * @param channelCount Actual interleaved channel count, or `null` when unavailable.
     * @param encoding Android AudioFormat PCM encoding, or `null` when unavailable.
     */
    fun onAudioBuffer(
        pcm: ByteBuffer,
        presentationTimeUs: Long,
        sampleRate: Int?,
        channelCount: Int?,
        encoding: Int?,
    )
}
