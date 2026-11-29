package com.haishinkit.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.UUID

/** UI-friendly latest snapshot and bounded live graph; the durable archive is SQLite. */
data class StreamSessionRecorderState(
    val statistics: StreamSessionStatistics? = null,
    val points: List<StreamSessionRatePoint> = emptyList(),
    val recording: Boolean = false,
    val limited: Boolean = false,
    val storageError: Boolean = false,
)

/**
 * Opt-in recorder. Only [start] starts a polling coroutine; ordinary sessions have no timer.
 * The caller owns [scope] and chooses [intervalMillis]. Recording resets shared statistics
 * intervals, but never cumulative counters. Use one recorder per session and call [stop]
 * before disposing it. No automatic reconnect, bitrate adjustment or external upload is performed.
 */
class StreamSessionRecorder(directory: File, private val scope: CoroutineScope, val intervalMillis: Long = 1000) {
    val state get() = mutableState.asStateFlow()
    val history get() = mutableHistory.asStateFlow()
    private val store = StreamSessionRecordingStore(directory)
    private val mutableState = MutableStateFlow(StreamSessionRecorderState())
    private val mutableHistory = MutableStateFlow<List<StreamSessionRecordingSummary>>(emptyList())
    private var job: Job? = null

    @Volatile private var activeId: String? = null

    @Volatile private var requestedStop = false

    /** Call before connecting. A client-requested stop ends the broadcast ID; reconnects preserve it. */
    suspend fun start(
        session: StreamSession,
        capture: () -> com.haishinkit.media.source.CameraCaptureStatistics? = { null },
        settings: () -> StreamSessionRecordingMetadata,
    ) {
        require(intervalMillis >= 100) { "Recording interval must be at least 100 ms" }
        job?.cancelAndJoin()
        mutableState.value = StreamSessionRecorderState()
        requestedStop = false
        val attachedAt = System.nanoTime()
        job =
            scope.launch(Dispatchers.IO) {
                var recording: StreamSessionRecordingStore.Recording? = null
                var broadcastId: String? = null
                var epoch = 0L
                var attemptRunning = false
                var opened = false
                var mediaObserved = false
                var mediaSubmissionObserved = false
                var latestClosedAt = Long.MIN_VALUE
                var attemptStartedAt = 0L
                var storageFailed = false
                var points = emptyList<StreamSessionRatePoint>()
                var previousCapture: com.haishinkit.media.source.CameraCaptureStatistics? = null
                var previousCaptureTime = 0L
                var ready = StreamSession.ReadyState.CLOSED

                fun begin() {
                    if (attemptRunning) return
                    if (broadcastId == null) {
                        broadcastId = UUID.randomUUID().toString()
                        epoch = System.nanoTime()
                        mediaObserved = false
                    }
                    attemptRunning = true
                    attemptStartedAt = System.nanoTime()
                    mediaSubmissionObserved = false
                    previousCapture = null
                    previousCaptureTime = 0
                    opened = false

                    storageFailed = false
                    recording =
                        runCatching { store.begin(settings(), recordingId = broadcastId!!, elapsedNanos = System.nanoTime() - epoch) }.getOrElse {
                            storageFailed = true
                            null
                        }
                    activeId = recording?.id
                    mutableState.value = StreamSessionRecorderState(recording = recording != null, storageError = storageFailed)
                }

                fun event(
                    name: String,
                    timestamp: Long = System.nanoTime(),
                    reason: String? = null,
                ) {
                    if (!storageFailed) {
                        recording?.let { current ->
                            runCatching { store.event(current, name, timestamp - epoch, reason) }.onFailure { storageFailed = true }
                        }
                    }
                }

                fun sample() {
                    if (!opened || ready != StreamSession.ReadyState.OPEN) return
                    var statistics = runCatching { session.getStatistics(resetInterval = true) }.getOrNull() ?: return
                    val now = System.nanoTime()
                    val currentCapture = runCatching { capture() }.getOrNull()
                    val prior = previousCapture
                    val seconds = (now - previousCaptureTime) / 1_000_000_000.0
                    val captureRate = if (currentCapture != null && prior != null && currentCapture.generation == prior.generation && currentCapture.completedRequests >= prior.completedRequests && seconds > 0) (currentCapture.completedRequests - prior.completedRequests) / seconds else null
                    statistics = statistics.copy(capture = currentCapture?.let { StreamCaptureStatistics(it.generation, it.completedRequests, it.failedRequests, captureRate) })
                    previousCapture = currentCapture
                    previousCaptureTime = now
                    if (!mediaSubmissionObserved && statistics.transportLayer == "rtp_pre_srtp" && (statistics.totalPacketsSent ?: 0) > 0) {
                        event("rtp_media_submitted")
                        mediaSubmissionObserved = true
                    }
                    val elapsed = (System.nanoTime() - epoch) / 1_000_000
                    points = (points + StreamSessionRatePoint(elapsed, statistics.sendBitrate, recording?.attemptId)).takeLast(60)
                    if (!storageFailed) {
                        recording?.let { current ->
                            runCatching { store.append(current, statistics, settings().targetVideoBitrate, elapsed) }.onFailure { storageFailed = true }
                        }
                    }
                    mutableState.value = StreamSessionRecorderState(statistics, points, recording != null && !storageFailed, recording?.limited == true, storageFailed)
                }
                try {
                    coroutineScope {
                        val messages = Channel<Message>(Channel.BUFFERED)
                        var polling: Job? = null
                        launch { session.readyState.collect { messages.send(Message.State(it)) } }
                        launch { session.events.collect { if (it.timestampNanos >= attachedAt) messages.send(Message.Event(it)) } }

                        for (message in messages) {
                            when (message) {
                                is Message.State -> {
                                    ready = message.value
                                    when (ready) {
                                        StreamSession.ReadyState.CONNECTING -> begin()
                                        StreamSession.ReadyState.OPEN -> {
                                            begin()
                                            opened = true
                                            event("session_open")
                                            if (polling?.isActive != true) {
                                                polling =
                                                    launch {
                                                        while (true) {
                                                            delay(intervalMillis)
                                                            messages.send(Message.Tick)
                                                        }
                                                    }
                                            }
                                            sample()
                                        }
                                        StreamSession.ReadyState.CLOSED -> {
                                            polling?.cancel()
                                            polling = null
                                            if (attemptRunning) {
                                                event(
                                                    "disconnected",
                                                    reason =
                                                        if (requestedStop) {
                                                            "client_closed"
                                                        } else if (opened) {
                                                            "transport_closed"
                                                        } else {
                                                            "connection_failed"
                                                        },
                                                )
                                                recording?.let { current ->
                                                    runCatching {
                                                        store.finish(
                                                            current,
                                                            if (requestedStop) {
                                                                "stopped"
                                                            } else if (!opened) {
                                                                "failed"
                                                            } else {
                                                                "disconnected"
                                                            },
                                                            (System.nanoTime() - epoch) / 1_000_000,
                                                        )
                                                    }.onFailure { storageFailed = true }
                                                }
                                                attemptRunning = false
                                                latestClosedAt = System.nanoTime()
                                                activeId = null
                                                if (requestedStop) {
                                                    broadcastId = null
                                                    mediaObserved = false
                                                }
                                                requestedStop = false
                                                opened = false
                                                points = emptyList()
                                                mutableState.value = StreamSessionRecorderState(storageError = storageFailed)
                                                refreshHistory()
                                            }
                                        }
                                        else -> {
                                            polling?.cancel()
                                            polling = null
                                            mutableState.value = mutableState.value.copy(statistics = null)
                                        }
                                    }
                                }
                                is Message.Event -> {
                                    if (message.value.name == "connection_attempt") {
                                        if (message.value.timestampNanos <= latestClosedAt) continue
                                        begin()
                                        attemptStartedAt = minOf(attemptStartedAt, message.value.timestampNanos)
                                        if (session.readyState.value == StreamSession.ReadyState.CLOSED) messages.trySend(Message.State(StreamSession.ReadyState.CLOSED))
                                        continue
                                    }
                                    if (message.value.timestampNanos < attemptStartedAt) continue
                                    val name =
                                        if (message.value.name == "media_written") {
                                            val next = if (mediaObserved) "media_send_resumed" else "media_send_started"
                                            mediaObserved = true
                                            next
                                        } else {
                                            message.value.name
                                        }
                                    event(name, message.value.timestampNanos, message.value.reason)
                                }
                                Message.Tick -> sample()
                            }
                        }
                    }
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (attemptRunning) {
                            val closed = session.readyState.value == StreamSession.ReadyState.CLOSED
                            val outcome =
                                if (closed && requestedStop) {
                                    "stopped"
                                } else if (closed && !opened) {
                                    "failed"
                                } else if (closed) {
                                    "disconnected"
                                } else {
                                    "interrupted"
                                }
                            event(if (closed) "disconnected" else "recording_stopped", reason = if (closed && requestedStop) "client_closed" else null)
                            recording?.let { runCatching { store.finish(it, outcome, (System.nanoTime() - epoch) / 1_000_000) }.onFailure { storageFailed = true } }
                        }
                        activeId = null
                        runCatching { refreshHistory() }.onFailure { storageFailed = true }
                        runCatching { store.close() }.onFailure { storageFailed = true }
                        mutableState.value = StreamSessionRecorderState(storageError = storageFailed)
                    }
                }
            }
    }

    fun markStopRequested() {
        requestedStop = true
    }

    suspend fun refreshHistory() = withContext(Dispatchers.IO) { mutableHistory.value = store.list(activeId) }

    suspend fun points(id: String): List<StreamSessionRatePoint> = withContext(Dispatchers.IO) { store.points(id) }

    suspend fun sampleAt(
        id: String,
        elapsedNanos: Long,
    ): StreamSessionRecordedSample? = withContext(Dispatchers.IO) { store.sampleAt(id, elapsedNanos) }

    suspend fun latestSample(id: String): StreamSessionRecordedSample? = withContext(Dispatchers.IO) { store.latestSample(id) }

    suspend fun events(id: String): List<StreamSessionRecordedEvent> = withContext(Dispatchers.IO) { store.events(id) }

    suspend fun exportJsonLines(
        id: String,
        destination: OutputStream,
    ) = withContext(Dispatchers.IO) { store.exportJsonLines(id, destination) }

    suspend fun export(
        id: String,
        destination: OutputStream,
    ) = withContext(Dispatchers.IO) { store.export(id, destination) }

    suspend fun delete(id: String) =
        withContext(Dispatchers.IO) {
            check(id != activeId) { "Recording is active" }
            store.delete(id)
            refreshHistory()
        }

    suspend fun stop() {
        job?.cancelAndJoin()
        job = null
    }

    private sealed interface Message {
        data class State(val value: StreamSession.ReadyState) : Message

        data class Event(val value: StreamSessionEvent) : Message

        data object Tick : Message
    }
}
