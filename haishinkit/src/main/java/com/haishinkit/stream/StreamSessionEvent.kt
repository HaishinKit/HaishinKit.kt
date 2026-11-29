package com.haishinkit.stream

/** Protocol lifecycle observations, using the same monotonic clock as statistics. No URL/error text. */
data class StreamSessionEvent(val name: String, val timestampNanos: Long = System.nanoTime(), val reason: String? = null)
