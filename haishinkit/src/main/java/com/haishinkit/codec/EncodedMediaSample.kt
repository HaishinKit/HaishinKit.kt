package com.haishinkit.codec

import androidx.annotation.RestrictTo

/**
 * Owned compressed media with a shared presentation/decoding clock for library transports.
 *
 * This is an implementation API for transport modules, not a replacement for [Codec.Listener].
 *
 * @property mime Encoded media MIME type.
 * @property data Owned access-unit bytes, independent of the native codec slot. Treat them as
 * immutable while the transport is using them.
 * @property presentationTimeUs Presentation instant in the input monotonic clock, in microseconds,
 * including the shared reordering headroom.
 * @property decodeTimeUs Decoding instant in the same clock, in microseconds. Audio uses its PTS.
 * @property flags Original Android MediaCodec buffer flags.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
class EncodedMediaSample internal constructor(
    val mime: String,
    val data: ByteArray,
    val presentationTimeUs: Long,
    val decodeTimeUs: Long,
    val flags: Int,
    internal val sourceTimeUs: Long,
) {
    /** Whether this is encoded audio rather than video. */
    val isAudio: Boolean get() = mime.startsWith("audio/")
}
