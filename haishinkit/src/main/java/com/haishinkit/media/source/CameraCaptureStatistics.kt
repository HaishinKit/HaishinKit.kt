package com.haishinkit.media.source

/** Camera2 request completions, not compositor frames or proof that a frame reached an encoder. */
data class CameraCaptureStatistics(val generation: Long, val completedRequests: Long, val failedRequests: Long)
