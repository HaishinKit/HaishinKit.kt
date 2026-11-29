package com.haishinkit.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class StreamSessionRecorderTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun aLateStopMarkerDoesNotStopTheNextAttempt() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = FakeSession(ordered = true)
            val recorder = StreamSessionRecorder(temporary.newFolder(), scope)
            try {
                recorder.start(session) { StreamSessionRecordingMetadata("RTMP", "H.264", "AAC", 2_000_000) }
                session.events.emit(StreamSessionEvent("connection_attempt"))
                session.events.emit(StreamSessionEvent("publish_started"))
                session.events.emit(StreamSessionEvent("session_closed"))
                recorder.markStopRequested()
                session.events.emit(StreamSessionEvent("connection_attempt"))
                session.events.emit(StreamSessionEvent("publish_started"))
                session.events.emit(StreamSessionEvent("session_closed"))
                recorder.stop()
                assertEquals("disconnected", recorder.history.value.single().status)
                assertEquals(2, recorder.events(recorder.history.value.single().id).count { it.name == "connection_attempt" })
            } finally {
                recorder.stop()
                scope.cancel()
                session.stream.dispose()
            }
        }

    @Test fun customLiveEventsWithoutReplayStillProduceSamplesAndExactStopOrdering() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = FakeSession(ordered = true, replay = 0)
            val recorder = StreamSessionRecorder(temporary.newFolder(), scope, intervalMillis = 100)
            try {
                recorder.start(session) { StreamSessionRecordingMetadata("RTMP", "H.264", "AAC", 2_000_000) }
                session.readyState.value = StreamSession.ReadyState.OPEN
                session.events.emit(StreamSessionEvent("connection_attempt"))
                session.events.emit(StreamSessionEvent("publish_started"))
                withTimeout(5000) { recorder.state.first { it.statistics != null } }
                recorder.stop()
                val history = recorder.history.value.single()
                assertTrue(history.sampleCount > 0)
                assertEquals("interrupted", history.status)
                val output = java.io.ByteArrayOutputStream()
                recorder.exportJsonLines(history.id, output)
                assertTrue(output.toString("UTF-8").trim().lineSequence().last().contains("\"type\":\"end\""))
            } finally {
                recorder.stop()
                scope.cancel()
                session.stream.dispose()
            }
        }

    @Test fun statisticsFinishingAfterDisconnectionAreNotSaved() =
        runBlocking {
            val entered = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session =
                FakeSession(ordered = true) {
                    entered.countDown()
                    check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                }
            val recorder = StreamSessionRecorder(temporary.newFolder(), scope, intervalMillis = 100)
            try {
                recorder.start(session) { StreamSessionRecordingMetadata("RTMP", "H.264", "AAC", 2_000_000) }
                session.readyState.value = StreamSession.ReadyState.OPEN
                session.events.emit(StreamSessionEvent("connection_attempt"))
                session.events.emit(StreamSessionEvent("publish_started"))
                assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                session.readyState.value = StreamSession.ReadyState.CLOSED
                session.events.emit(StreamSessionEvent("session_closed"))
                release.countDown()
                recorder.stop()
                assertEquals(0L, recorder.history.value.single().sampleCount)
            } finally {
                release.countDown()
                recorder.stop()
                scope.cancel()
                session.stream.dispose()
            }
        }

    @Test fun stalledSamplingDoesNotBurstOrAttributeNewCountersToTheOldAttempt() =
        runBlocking {
            val entered = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val calls = java.util.concurrent.CopyOnWriteArrayList<Long>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session =
                FakeSession(ordered = true) {
                    calls += System.nanoTime()
                    if (calls.size == 1) {
                        entered.countDown()
                        check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    }
                }
            val recorder = StreamSessionRecorder(temporary.newFolder(), scope, intervalMillis = 100)
            try {
                recorder.start(session) { StreamSessionRecordingMetadata("RTMP", "H.264", "AAC", 2_000_000) }
                session.readyState.value = StreamSession.ReadyState.OPEN
                session.events.emit(StreamSessionEvent("connection_attempt"))
                session.events.emit(StreamSessionEvent("publish_started"))
                assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                delay(350)
                // Keep the collector behind the source while the actor is taking a sample.
                repeat(80) { session.events.emit(StreamSessionEvent("buffer_note")) }
                session.events.emit(StreamSessionEvent("session_closed"))
                session.events.emit(StreamSessionEvent("connection_attempt"))
                session.events.emit(StreamSessionEvent("publish_started"))
                val releasedAt = System.nanoTime()
                release.countDown()
                withTimeout(5000) { while (calls.size < 2) delay(10) }
                withTimeout(5000) { recorder.state.first { it.statistics != null } }
                assertTrue(calls[1] - releasedAt >= 80_000_000)
                recorder.markStopRequested()
                session.readyState.value = StreamSession.ReadyState.CLOSED
                session.events.emit(StreamSessionEvent("session_closed"))
                recorder.stop()
                val history = recorder.history.value.single()
                assertEquals(1, recorder.points(history.id).map { it.attemptId }.toSet().size)
                assertEquals(2, recorder.events(history.id).filter { it.name == "connection_attempt" }.map { it.attemptId }.toSet().size)
            } finally {
                release.countDown()
                recorder.stop()
                scope.cancel()
                session.stream.dispose()
            }
        }

    @Test fun immediateStopDrainsEventsAndKeepsRapidDeliberateBroadcastsSeparate() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = FakeSession(ordered = true)
            val recorder = StreamSessionRecorder(temporary.newFolder(), scope)
            try {
                recorder.start(session) { StreamSessionRecordingMetadata("RTMP", "H.264", "AAC", 2_000_000) }
                val expected = mutableListOf<Pair<Long, Long>>()
                repeat(2) {
                    val start = System.nanoTime()
                    session.events.emit(StreamSessionEvent("connection_attempt", start))
                    session.events.emit(StreamSessionEvent("connection_success"))
                    session.events.emit(StreamSessionEvent("publish_started"))
                    session.events.emit(StreamSessionEvent("media_written"))
                    recorder.markStopRequested()
                    val end = System.nanoTime()
                    session.events.emit(StreamSessionEvent("session_closed", end))
                    expected += start to end
                }
                recorder.stop()
                val history = recorder.history.value.sortedBy { it.startedAtMillis }
                assertEquals(2, history.size)
                history.forEach { summary ->
                    assertEquals("stopped", summary.status)
                    val events = recorder.events(summary.id)
                    assertEquals(1, events.count { it.name == "connection_success" })
                    assertEquals(1, events.count { it.name == "publish_started" })
                    assertEquals(1, events.count { it.name == "media_send_started" })
                    val output = java.io.ByteArrayOutputStream()
                    recorder.exportJsonLines(summary.id, output)
                    val rows = output.toString("UTF-8").lineSequence().filter { it.isNotBlank() }.map { kotlinx.serialization.json.Json.parseToJsonElement(it).toString() }.toList()
                    assertTrue(rows.last().contains("\"type\":\"end\""))
                    val endOffset = events.single { it.name == "disconnected" }.elapsedNanos
                    assertTrue(expected.any { it.second - it.first == endOffset })
                }
            } finally {
                recorder.stop()
                scope.cancel()
                session.stream.dispose()
            }
        }

    @Test fun rapidRetriesPreserveOrderedAttemptsAndSourceTimestamps() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = FakeSession(ordered = true)
            val recorder = StreamSessionRecorder(temporary.newFolder(), scope)
            try {
                recorder.start(session) { StreamSessionRecordingMetadata("RTMP", "H.264", "AAC", 2_000_000) }
                val first = System.nanoTime()
                session.events.emit(StreamSessionEvent("connection_attempt", first))
                session.events.emit(StreamSessionEvent("connection_success", first + 1))
                session.events.emit(StreamSessionEvent("publish_started", first + 2))
                session.events.emit(StreamSessionEvent("session_closed", first + 3))
                session.events.emit(StreamSessionEvent("connection_attempt", first + 4))
                session.events.emit(StreamSessionEvent("connection_success", first + 5))
                session.events.emit(StreamSessionEvent("publish_started", first + 6))
                recorder.markStopRequested()
                session.events.emit(StreamSessionEvent("session_closed"))
                val history = withTimeout(5000) { recorder.history.first { it.singleOrNull()?.status == "stopped" }.single() }
                val events = recorder.events(history.id)
                assertEquals(2, events.map { it.attemptId }.toSet().size)
                assertEquals(listOf(0L, 4L), events.filter { it.name == "connection_attempt" }.map { it.elapsedNanos })
                assertEquals(listOf(1L, 5L), events.filter { it.name == "connection_success" }.map { it.elapsedNanos })
                assertEquals(2, events.count { it.name == "disconnected" })
            } finally {
                recorder.stop()
                scope.cancel()
                session.stream.dispose()
            }
        }

    @Test fun reconnectKeepsBroadcastAndSeparatesTransportOpenFromMediaProgress() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = FakeSession()
            val recorder = StreamSessionRecorder(temporary.newFolder(), scope, intervalMillis = 100)
            try {
                recorder.start(session) { StreamSessionRecordingMetadata("RTMP", "H.264", "AAC", 2_000_000) }
                session.readyState.value = StreamSession.ReadyState.CONNECTING
                withTimeout(5000) { recorder.state.first { it.recording } }
                session.events.emit(StreamSessionEvent("connection_success"))
                session.readyState.value = StreamSession.ReadyState.OPEN
                withTimeout(5000) { recorder.state.first { it.statistics != null } }
                session.events.emit(StreamSessionEvent("media_written"))
                delay(100)
                session.readyState.value = StreamSession.ReadyState.CLOSED
                val first = withTimeout(5000) { recorder.history.first { it.isNotEmpty() }.single() }
                assertEquals("disconnected", first.status)
                session.readyState.value = StreamSession.ReadyState.CONNECTING
                withTimeout(5000) { recorder.state.first { it.recording } }
                session.events.emit(StreamSessionEvent("connection_success"))
                session.readyState.value = StreamSession.ReadyState.OPEN
                withTimeout(5000) { recorder.state.first { it.statistics != null } }
                session.events.emit(StreamSessionEvent("media_written"))
                delay(100)
                recorder.markStopRequested()
                session.readyState.value = StreamSession.ReadyState.CLOSED
                val second = withTimeout(5000) { recorder.history.first { it.singleOrNull()?.status == "stopped" }.single() }
                assertEquals(first.id, second.id)
                val events = recorder.events(first.id)
                assertEquals(2, events.map { it.attemptId }.toSet().size)
                assertEquals(2, events.count { it.name == "connection_success" })
                assertEquals(1, events.count { it.name == "media_send_started" })
                assertEquals(1, events.count { it.name == "media_send_resumed" })
                assertTrue(session.resets.all { it })
                assertTrue(second.sampleCount >= 2)
                session.readyState.value = StreamSession.ReadyState.CONNECTING
                withTimeout(5000) { recorder.state.first { it.recording } }
                session.readyState.value = StreamSession.ReadyState.OPEN
                withTimeout(5000) { recorder.state.first { it.statistics != null } }
                recorder.markStopRequested()
                session.readyState.value = StreamSession.ReadyState.CLOSED
                recorder.stop()
                org.junit.Assert.assertFalse(recorder.state.value.recording)
                val broadcasts = withTimeout(5000) { recorder.history.first { it.size == 2 } }
                assertEquals(2, broadcasts.map { it.id }.toSet().size)
            } finally {
                recorder.stop()
                scope.cancel()
                session.stream.dispose()
            }
        }

    private class FakeSession(private val ordered: Boolean = false, replay: Int = 16, private val onStatistics: () -> Unit = {}) : StreamSession {
        override val hasLifecycleEvents get() = ordered
        override val readyState = MutableStateFlow(StreamSession.ReadyState.CLOSED)
        override val events = MutableSharedFlow<StreamSessionEvent>(replay = replay, extraBufferCapacity = 16)
        override val stream =
            object : Stream(RuntimeEnvironment.getApplication()) {
                override fun close() {}
            }
        override val isConnected get() = readyState.value == StreamSession.ReadyState.OPEN
        val resets = java.util.concurrent.CopyOnWriteArrayList<Boolean>()

        override fun getStatistics(resetInterval: Boolean): StreamSessionStatistics {
            onStatistics()
            resets += resetInterval
            return StreamSessionStatistics(System.nanoTime(), 100, 10, 8000.0, 800.0, 0)
        }

        override suspend fun connect() = Result.success(Unit)

        override suspend fun close() = Result.success(Unit)
    }
}
