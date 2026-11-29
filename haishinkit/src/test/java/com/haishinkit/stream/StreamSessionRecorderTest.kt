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

    private class FakeSession : StreamSession {
        override val readyState = MutableStateFlow(StreamSession.ReadyState.CLOSED)
        override val events = MutableSharedFlow<StreamSessionEvent>(extraBufferCapacity = 16)
        override val stream =
            object : Stream(RuntimeEnvironment.getApplication()) {
                override fun close() {}
            }
        override val isConnected get() = readyState.value == StreamSession.ReadyState.OPEN
        val resets = java.util.concurrent.CopyOnWriteArrayList<Boolean>()

        override fun getStatistics(resetInterval: Boolean): StreamSessionStatistics {
            resets += resetInterval
            return StreamSessionStatistics(System.nanoTime(), 100, 10, 8000.0, 800.0, 0)
        }

        override suspend fun connect() = Result.success(Unit)

        override suspend fun close() = Result.success(Unit)
    }
}
