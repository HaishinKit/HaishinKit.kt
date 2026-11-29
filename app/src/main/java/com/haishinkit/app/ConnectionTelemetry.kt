package com.haishinkit.app

import android.content.Context
import android.net.Uri
import com.haishinkit.stream.StreamSession
import com.haishinkit.stream.StreamSessionRecorder
import com.haishinkit.stream.StreamSessionRecordingMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal typealias ConnectionHistory = com.haishinkit.stream.StreamSessionRecordingSummary
internal typealias ConnectionRatePoint = com.haishinkit.stream.StreamSessionRatePoint
internal typealias ConnectionTelemetryState = com.haishinkit.stream.StreamSessionRecorderState

internal class ConnectionTelemetry(private val context: Context, scope: CoroutineScope) {
    private val recorder = StreamSessionRecorder(File(context.filesDir, "connection-history"), scope)
    val state get() = recorder.state
    val history get() = recorder.history

    suspend fun watch(
        session: StreamSession,
        protocol: String,
        capture: () -> com.haishinkit.media.source.CameraCaptureStatistics?,
        settings: () -> PublishEncodingSettings,
    ) =
        recorder.start(session, capture) {
            val current = settings()
            StreamSessionRecordingMetadata(protocol, current.videoCodec.label, current.audioCodec.label, current.videoBitRate)
        }

    fun markStopRequested() = recorder.markStopRequested()

    suspend fun refreshHistory() = recorder.refreshHistory()

    suspend fun points(id: String) = recorder.points(id)

    suspend fun sampleAt(
        id: String,
        elapsedNanos: Long,
    ) = recorder.sampleAt(id, elapsedNanos)

    suspend fun latestSample(id: String) = recorder.latestSample(id)

    suspend fun events(id: String) = recorder.events(id)

    suspend fun delete(id: String) = recorder.delete(id)

    suspend fun exportJsonLines(
        id: String,
        destination: Uri,
    ) =
        withContext(Dispatchers.IO) {
            checkNotNull(context.contentResolver.openOutputStream(destination, "wt")).use { recorder.exportJsonLines(id, it) }
        }

    suspend fun export(
        id: String,
        destination: Uri,
    ) =
        withContext(Dispatchers.IO) {
            checkNotNull(context.contentResolver.openOutputStream(destination, "wt")).use { recorder.export(id, it) }
        }
}
