package com.haishinkit.sample.pag

import java.io.ByteArrayOutputStream
import java.io.InputStream

internal const val MAX_PAG_BYTES = 16 * 1024 * 1024

/** Bounds reads even when a document provider does not advertise its size. */
internal fun readPagBytes(
    input: InputStream,
    limit: Int = MAX_PAG_BYTES,
): ByteArray {
    require(limit > 0)
    val output = ByteArrayOutputStream(minOf(limit, 8192))
    val buffer = ByteArray(8192)
    while (true) {
        if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
        val count = input.read(buffer)
        if (count < 0) break
        require(count <= limit - output.size()) { "PAG file exceeds the 16 MiB sample limit." }
        output.write(buffer, 0, count)
    }
    require(output.size() > 0) { "The selected file is empty." }
    return output.toByteArray()
}
