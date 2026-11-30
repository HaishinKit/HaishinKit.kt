package com.haishinkit.rtmp

import java.nio.ByteBuffer

/** Owned encoded audio held only until AVC startup timing is known. */
internal data class AvcBufferedAudio(
    val mime: String,
    val presentationTimeUs: Long,
    val data: ByteBuffer,
)
