package com.haishinkit.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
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
    private var messages: Channel<Message>? = null
    private var eventCheckpoint: () -> StreamSessionEvent? = { null }

    @Volatile private var activeId: String? = null

    private val requestedStops = java.util.concurrent.ConcurrentLinkedQueue<Long>()

    /** Call before connecting. A client-requested stop ends the broadcast ID; reconnects preserve it. */
    suspend fun start(
        session: StreamSession,
        capture: () -> com.haishinkit.media.source.CameraCaptureStatistics? = { null },
        settings: () -> StreamSessionRecordingMetadata,
    ) {
        require(intervalMillis >= 100) { "Recording interval must be at least 100 ms" }
        stop()
        mutableState.value = StreamSessionRecorderState()
        requestedStops.clear()
        val attachedAt = System.nanoTime()
        eventCheckpoint = { session.events.replayCache.lastOrNull()?.takeIf { it.timestampNanos >= attachedAt } }
        val inbox = Channel<Message>(Channel.BUFFERED)
        messages = inbox
        job =
            scope.launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                var recording: StreamSessionRecordingStore.Recording? = null
                var broadcastId: String? = null
                var epoch = 0L
                var attemptRunning = false
                var opened = false
                var mediaObserved = false
                var mediaSubmissionObserved = false
                var attemptStartedAt = 0L
                var storageFailed = false
                var points = emptyList<StreamSessionRatePoint>()
                var previousCapture: com.haishinkit.media.source.CameraCaptureStatistics? = null
                var previousCaptureTime = 0L
                var ready = StreamSession.ReadyState.CLOSED
                val observedAttempt = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE)

                fun begin(timestamp: Long = System.nanoTime()) {
                    if (attemptRunning) return
                    if (broadcastId == null) {
                        broadcastId = UUID.randomUUID().toString()
                        epoch = timestamp
                        mediaObserved = false
                    }
                    attemptRunning = true
                    attemptStartedAt = timestamp
                    while ((requestedStops.peek() ?: Long.MAX_VALUE) < timestamp) requestedStops.poll()
                    mediaSubmissionObserved = false
                    previousCapture = null
                    previousCaptureTime = 0
                    opened = false

                    storageFailed = false
                    recording =
                        runCatching { store.begin(settings(), timeMillis = System.currentTimeMillis() - (System.nanoTime() - timestamp) / 1_000_000, recordingId = broadcastId!!, elapsedNanos = timestamp - epoch) }.getOrElse {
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

                    fun currentAttempt(): Boolean {
                        if (!session.hasLifecycleEvents) return true
                        val sourceAttempt = session.events.replayCache.lastOrNull { it.name == "connection_attempt" }?.timestampNanos ?: observedAttempt.get()
                        return sourceAttempt == attemptStartedAt
                    }
                    if (!currentAttempt() || session.readyState.value != StreamSession.ReadyState.OPEN) return
                    var statistics = runCatching { session.getStatistics(resetInterval = true) }.getOrNull() ?: return
                    if (!currentAttempt() || session.readyState.value != StreamSession.ReadyState.OPEN || statistics.timestampNanos < attemptStartedAt) return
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
                    val elapsed = (statistics.timestampNanos - epoch) / 1_000_000
                    points = (points + StreamSessionRatePoint(elapsed, statistics.sendBitrate, recording?.attemptId)).takeLast(60)
                    if (!storageFailed) {
                        recording?.let { current ->
                            runCatching { store.append(current, statistics, settings().targetVideoBitrate, elapsed, elapsedNanos = statistics.timestampNanos - epoch) }.onFailure { storageFailed = true }
                        }
                    }
                    mutableState.value = StreamSessionRecorderState(statistics, points, recording != null && !storageFailed, recording?.limited == true, storageFailed)
                }
                try {
                    coroutineScope {
                        val messages = inbox
                        var polling: Job? = null
                        val states = if (!session.hasLifecycleEvents) launch(start = CoroutineStart.UNDISPATCHED) { session.readyState.collect { messages.send(Message.State(it)) } } else null
                        val events =
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                session.events.collect {
                                    if (it.timestampNanos >= attachedAt) {
                                        if (it.name == "connection_attempt") observedAttempt.set(it.timestampNanos)
                                        messages.send(Message.Event(it))
                                    }
                                }
                            }

                        val pendingStates = java.util.ArrayDeque<Message>()
                        val processed = java.util.ArrayDeque<StreamSessionEvent>()
                        var stopping = false
                        var stopTarget: StreamSessionEvent? = null

                        fun schedulePoll() {
                            polling =
                                launch {
                                    val attempt = attemptStartedAt
                                    delay(intervalMillis)
                                    messages.send(Message.Tick(attempt))
                                }
                        }
                        try {
                            while (true) {
                                if (stopping && pendingStates.isEmpty() && (stopTarget == null || processed.any { it === stopTarget })) break
                                val message = if (pendingStates.isEmpty()) messages.receive() else pendingStates.removeFirst()
                                when (message) {
                                    is Message.State -> {
                                        ready = message.value
                                        when (ready) {
                                            StreamSession.ReadyState.CONNECTING -> begin(message.timestamp)
                                            StreamSession.ReadyState.OPEN -> {
                                                begin(message.timestamp)
                                                opened = true
                                                event("session_open", message.timestamp)
                                                polling?.cancel()
                                                schedulePoll()
                                                if (!session.hasLifecycleEvents) sample()
                                            }
                                            StreamSession.ReadyState.CLOSED -> {
                                                polling?.cancel()
                                                polling = null
                                                if (attemptRunning) {
                                                    val requestedStop = (requestedStops.peek() ?: Long.MAX_VALUE) <= message.timestamp
                                                    while ((requestedStops.peek() ?: Long.MAX_VALUE) <= message.timestamp) requestedStops.poll()
                                                    event(
                                                        "disconnected",
                                                        timestamp = message.timestamp,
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
                                                                (message.timestamp - epoch) / 1_000_000,
                                                                elapsedNanos = message.timestamp - epoch,
                                                            )
                                                        }.onFailure { storageFailed = true }
                                                    }
                                                    attemptRunning = false

                                                    activeId = null
                                                    if (requestedStop) {
                                                        broadcastId = null
                                                        mediaObserved = false
                                                    }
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
                                        processed.addLast(message.value)
                                        if (processed.size > 128) processed.removeFirst()
                                        if (session.hasLifecycleEvents) {
                                            val next =
                                                when (message.value.name) {
                                                    "connection_attempt" -> StreamSession.ReadyState.CONNECTING
                                                    "publish_started", "playback_started" -> StreamSession.ReadyState.OPEN
                                                    "session_closed" -> StreamSession.ReadyState.CLOSED
                                                    else -> null
                                                }
                                            if (next != null) {
                                                // Consume on this actor in source order, without StateFlow conflation.
                                                pendingStates.addLast(Message.State(next, message.value.timestampNanos))
                                                if (next != StreamSession.ReadyState.OPEN) continue
                                            }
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
                                    is Message.Tick ->
                                        if (message.attempt == attemptStartedAt && ready == StreamSession.ReadyState.OPEN) {
                                            sample()
                                            schedulePoll()
                                        }
                                    is Message.Stop -> {
                                        stopping = true
                                        stopTarget = message.target
                                    }
                                }
                            }
                        } finally {
                            polling?.cancel()
                            states?.cancel()
                            events.cancel()
                        }
                    }
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (attemptRunning) {
                            val stoppedAt = System.nanoTime()
                            val closed = session.readyState.value == StreamSession.ReadyState.CLOSED
                            val requestedStop = (requestedStops.peek() ?: Long.MAX_VALUE) <= System.nanoTime()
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
                            event(if (closed) "disconnected" else "recording_stopped", timestamp = stoppedAt, reason = if (closed && requestedStop) "client_closed" else null)
                            recording?.let { runCatching { store.finish(it, outcome, (stoppedAt - epoch) / 1_000_000, elapsedNanos = stoppedAt - epoch) }.onFailure { storageFailed = true } }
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
        requestedStops.add(System.nanoTime())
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
        job?.let { current ->
            messages?.let { inbox ->
                if (current.isActive) {
                    select<Unit> {
                        inbox.onSend(Message.Stop(eventCheckpoint())) {}
                        current.onJoin {}
                    }
                }
            }
            current.join()
        }
        job = null
        messages = null
        eventCheckpoint = { null }
    }

    private sealed interface Message {
        data class State(val value: StreamSession.ReadyState, val timestamp: Long = System.nanoTime()) : Message

        data class Event(val value: StreamSessionEvent) : Message

        data class Tick(val attempt: Long) : Message

        data class Stop(val target: StreamSessionEvent?) : Message
    }
}
