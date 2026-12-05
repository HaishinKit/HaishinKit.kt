package com.haishinkit.pag

/** Worker-only failure window; native PAG decoding already supplies its own retry backoff. */
internal class PagPlaybackRetry {
    private var failedSince: Long? = null

    fun decode(
        nowMillis: Long,
        needsDecode: Boolean = true,
        read: () -> Boolean,
    ): Boolean {
        // A no-op tick does not demonstrate recovery from a failed decode.
        if (!needsDecode) return true
        if (read()) {
            reset()
            return true
        }
        val since = failedSince ?: nowMillis.also { failedSince = it }
        check(nowMillis - since < 5_000) { "PAG decoding failed for 5 seconds. Try reopening the file." }
        return false
    }

    fun reset() {
        failedSince = null
    }
}
