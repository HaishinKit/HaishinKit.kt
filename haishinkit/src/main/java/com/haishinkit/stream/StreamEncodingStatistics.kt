package com.haishinkit.stream

/** Counters for a single encoder generation, excluding codec configuration and empty outputs. */
@kotlinx.serialization.Serializable
data class EncodedMediaStatistics(
    val generation: Long,
    val totalBytes: Long,
    val totalOutputBuffers: Long,
    val bitrate: Double? = null,
    val outputsPerSecond: Double? = null,
    val intervalMillis: Double? = null,
)

/** Audio output buffers are access units, not PCM frames. Video outputs approximate encoded frames. */
@kotlinx.serialization.Serializable
data class StreamEncodingStatistics(
    val configuredVideoBitrate: Int,
    val configuredAudioBitrate: Int,
    val encoderVideoTargetBitrate: Int,
    val audio: EncodedMediaStatistics? = null,
    val video: EncodedMediaStatistics? = null,
)

internal data class EncoderCounters(val generation: Long, val bytes: Long, val outputs: Long)

internal class EncodingStatisticsMonitor {
    private data class Baseline(val counters: EncoderCounters, val time: Long)

    private val baselines = mutableMapOf<String, Baseline>()

    @Synchronized
    fun sample(
        key: String,
        counters: EncoderCounters?,
        time: Long,
        reset: Boolean,
    ): EncodedMediaStatistics? {
        if (counters == null) {
            baselines.remove(key)
            return null
        }
        val previous = baselines[key]
        val valid = previous != null && previous.counters.generation == counters.generation && counters.bytes >= previous.counters.bytes && counters.outputs >= previous.counters.outputs
        val seconds = if (valid) (time - previous!!.time) / 1_000_000_000.0 else 0.0
        val result =
            EncodedMediaStatistics(
                counters.generation,
                counters.bytes,
                counters.outputs,
                if (seconds > 0) (counters.bytes - previous!!.counters.bytes) * 8 / seconds else null,
                if (seconds > 0) (counters.outputs - previous!!.counters.outputs) / seconds else null,
                if (seconds > 0) seconds * 1000 else null,
            )
        if (!valid || reset) baselines[key] = Baseline(counters, time)
        return result
    }
}
