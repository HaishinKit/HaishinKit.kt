package com.haishinkit.codec

internal class EncodedTimingInput(
    val mime: String,
    val timeUs: Long,
    val flags: Int,
    val data: ByteArray,
)
