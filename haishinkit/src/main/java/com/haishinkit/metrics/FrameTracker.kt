package com.haishinkit.metrics

import android.util.Log
import kotlin.math.pow
import kotlin.math.sqrt

/** Debug frame-interval diagnostics. Tracking and reset are serialized independently per media track. */
class FrameTracker {
    private class Frame(
        val type: String,
    ) {
        private var count = 0
        private var rotated = DEFAULT_TIMESTAMP
        private var timestamp = DEFAULT_TIMESTAMP
        private var timestamps = ArrayList<Long>()

        @Synchronized
        fun doFrame(frameTimeNanos: Long) {
            val diff: Long
            count += 1
            if (timestamp == DEFAULT_TIMESTAMP) {
                diff = 0
                timestamp = frameTimeNanos
                rotated = timestamp
            } else {
                diff = frameTimeNanos - timestamp
            }
            if (1000 <= frameTimeNanos - rotated) {
                if (VERBOSE) {
                    Log.d(
                        TAG,
                        "$type stats: frames=$count, average=${average(timestamps)}, sd=${
                            sd(timestamps)
                        }",
                    )
                }
                timestamps.clear()
                rotated += 1000
                count = 0
            }
            timestamps.add(diff)
            timestamp = frameTimeNanos
        }

        @Synchronized
        fun clear() {
            count = 0
            rotated = DEFAULT_TIMESTAMP
            timestamp = DEFAULT_TIMESTAMP
            timestamps.clear()
        }

        private fun average(timestamps: List<Long>): Double = timestamps.average()

        private fun sd(timestamps: List<Long>): Double {
            val mean = average(timestamps)
            return sqrt(
                timestamps.fold(
                    0.0,
                    { accumulator, next -> accumulator + (next - mean).pow(2.0) },
                ) / timestamps.size,
            )
        }
    }

    private var audio = Frame("audio")
    private var video = Frame("video")

    /**
     * Records one frame in the selected track. Concurrent reset cannot invalidate its statistics.
     * @param type [TYPE_AUDIO] or [TYPE_VIDEO]. Other values are ignored.
     * @param timestamp Monotonic timestamp in milliseconds, using one clock per track.
     */
    fun track(
        type: Int,
        timestamp: Long,
    ) {
        when (type) {
            TYPE_AUDIO -> {
                audio.doFrame(timestamp)
            }

            TYPE_VIDEO -> {
                video.doFrame(timestamp)
            }
        }
    }

    /** Resets both tracks, waiting for each track's active statistics calculation to complete. */
    fun clear() {
        audio.clear()
        video.clear()
    }

    /** Track identifiers and diagnostic logging configuration. */
    companion object {
        /** Selects encoded/decoded audio frame intervals. */
        const val TYPE_AUDIO = 0

        /** Selects encoded/decoded video frame intervals. */
        const val TYPE_VIDEO = 1

        /** Whether interval summaries are logged each second of the supplied timestamp clock. */
        const val VERBOSE = true
        private val TAG = FrameTracker::class.java.simpleName
        private const val DEFAULT_TIMESTAMP = -1L
    }
}
