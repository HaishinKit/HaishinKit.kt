package com.haishinkit.app

import com.haishinkit.stream.Stream
import com.haishinkit.stream.StreamSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleStreamControlTest {
    @Test
    fun rejectedDuplicateStartDoesNotEndTheActiveMeasurement() =
        runBlocking {
            var completions = 0
            var connects = 0
            val session =
                object : StreamSession {
                    override val stream: Stream get() = error("No media allocation")
                    override val readyState = MutableStateFlow(StreamSession.ReadyState.CLOSED)
                    override val isConnected: Boolean get() = readyState.value == StreamSession.ReadyState.OPEN

                    override suspend fun connect(): Result<Unit> {
                        connects++
                        readyState.value = StreamSession.ReadyState.OPEN
                        return Result.success(Unit)
                    }

                    override suspend fun close(): Result<Unit> = Result.success(Unit)
                }
            val control = SampleStreamControl(StreamSession.Mode.PLAYBACK, { session }, { Result.success(Unit) })
            control.connectionAttemptFinished = { completions++ }
            control.connect().getOrThrow()
            assertTrue(control.connect().isFailure)
            assertEquals(1, connects)
            assertEquals(1, completions)
            assertEquals(StreamSession.ReadyState.OPEN, session.readyState.value)
        }

    @Test
    fun stopInvalidatesAStartWaitingForSessionReplacement() =
        runBlocking {
            val refreshing = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            var connects = 0
            val session =
                object : StreamSession {
                    override val stream: Stream get() = error("No media allocation")
                    override val readyState = MutableStateFlow(StreamSession.ReadyState.CLOSED)
                    override val isConnected = false

                    override suspend fun connect(): Result<Unit> {
                        connects++
                        return Result.success(Unit)
                    }

                    override suspend fun close(): Result<Unit> = Result.success(Unit)
                }
            val control =
                SampleStreamControl(StreamSession.Mode.PUBLISH, { session }, {
                    refreshing.complete(Unit)
                    resume.await()
                    Result.success(Unit)
                })
            val pending = async { control.connect() }
            refreshing.await()
            control.close().getOrThrow()
            resume.complete(Unit)
            assertTrue(pending.await().isFailure)
            assertEquals(0, connects)
            assertFalse(control.busy)
        }

    @Test
    fun controlsUseTheProvidedSessionAndPermitStopWhileConnectIsPending() =
        runBlocking {
            val connecting = CompletableDeferred<Unit>()
            val closed = CompletableDeferred<Unit>()
            val session =
                object : StreamSession {
                    override val stream: Stream get() = error("No media allocation needed")
                    override val isConnected: Boolean get() = readyState.value == StreamSession.ReadyState.OPEN
                    override val readyState = MutableStateFlow(StreamSession.ReadyState.CLOSED)

                    override suspend fun connect(): Result<Unit> {
                        readyState.value = StreamSession.ReadyState.CONNECTING
                        connecting.complete(Unit)
                        closed.await()
                        return Result.success(Unit)
                    }

                    override suspend fun close(): Result<Unit> {
                        readyState.value = StreamSession.ReadyState.CLOSED
                        closed.complete(Unit)
                        return Result.success(Unit)
                    }
                }
            var preparations = 0
            val control =
                SampleStreamControl(StreamSession.Mode.PUBLISH, { session }, { Result.success(Unit) }, {
                    preparations++
                    Result.success(Unit)
                })
            val start = async { control.connect() }
            connecting.await()
            assertTrue(control.busy)
            assertTrue(control.connect().isFailure)
            assertTrue(control.close().isSuccess)
            assertTrue(start.await().isSuccess)
            assertFalse(control.busy)
            assertEquals(1, preparations)
        }

    @Test
    fun preparationFailureNeverConnectsAndReleasesTheOperationGate() =
        runBlocking {
            var refreshes = 0
            val control =
                SampleStreamControl(StreamSession.Mode.PLAYBACK, { null }, {
                    refreshes++
                    Result.failure(IllegalStateException("invalid destination"))
                })
            assertTrue(control.connect().isFailure)
            assertTrue(control.failed)
            assertFalse(control.busy)
            assertTrue(control.connect().isFailure)
            assertEquals(2, refreshes)
        }
}
