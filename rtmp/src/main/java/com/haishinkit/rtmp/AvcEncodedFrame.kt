package com.haishinkit.rtmp

import java.nio.ByteBuffer

/** Owned encoded AVC storage, independent of the MediaCodec output slot. */
internal data class AvcEncodedFrame(
    val presentationTimeUs: Long,
    val flags: Int,
    val data: ByteBuffer,
    val timing: AvcEncodeTimestamp? = null,
)
