package com.haishinkit.app

import com.haishinkit.stream.StreamSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

/** Shared by the sample's buttons and its debug MCP adapter; owns no separate stream. */
internal class SampleStreamControl(
    val mode: StreamSession.Mode,
    private val session: () -> StreamSession?,
    private val refresh: suspend () -> Result<Unit>,
    private val prepare: () -> Result<Unit> = { Result.success(Unit) },
    private val editable: () -> Boolean = { true },
    private val onStop: () -> Unit = {},
) {
    val currentSession: StreamSession? get() = session()
    val busy: Boolean get() = operations.isLocked
    var failed: Boolean = false
        private set

    var selectTestSignal: (suspend (Boolean) -> Result<Unit>)? = null
    var testSignalSelected: (() -> Boolean)? = null
    var recordingActive: (() -> Boolean)? = null
    var startSignalRecording: (() -> Result<Unit>)? = null
    var stopRecording: (() -> Result<Unit>)? = null
    var signalRecording: (() -> java.io.File?)? = null
    var beforeConnect: ((StreamSession) -> Unit)? = null
    var beforeClose: (() -> Unit)? = null

    private val operations = Mutex()

    suspend fun configure(preference: Preference): Result<Unit> =
        operation {
            check(editable()) { "Finish the current scene operation first." }
            check(currentSession?.readyState?.value?.let { it != StreamSession.ReadyState.CLOSED } != true) { "Stop the stream before changing its settings." }
            preference.sessionSettings(mode) // Validate before changing the sample's shared settings.
            val previous = Preference.shared
            Preference.shared = preference
            try {
                refresh().getOrThrow()
            } catch (cause: Exception) {
                Preference.shared = previous
                throw cause
            }
        }

    suspend fun connect(): Result<Unit> =
        operation {
            check(editable()) { "Finish the current scene operation first." }
            check(currentSession?.readyState?.value?.let { it != StreamSession.ReadyState.CLOSED } != true) { "Stop the stream first." }
            refresh().getOrThrow()
            val current = checkNotNull(currentSession) { "The stream is not ready." }
            check(current.readyState.value == StreamSession.ReadyState.CLOSED) { "The stream is already connecting or connected." }
            prepare().getOrThrow()
            beforeConnect?.invoke(current)
            current.connect().getOrThrow()
        }

    // Close remains callable while connect is suspended (SRT/RTC support cancellation).
    suspend fun close(): Result<Unit> {
        beforeClose?.invoke()
        onStop()
        return try {
            (currentSession?.close() ?: Result.success(Unit)).also { failed = it.isFailure }
        } catch (cause: CancellationException) {
            throw cause
        } catch (cause: Exception) {
            failed = true
            Result.failure(cause)
        }
    }

    private suspend fun operation(block: suspend () -> Unit): Result<Unit> {
        if (!operations.tryLock()) return Result.failure(IllegalStateException("Another stream operation is in progress."))
        try {
            block()
            failed = false
            return Result.success(Unit)
        } catch (cause: CancellationException) {
            throw cause
        } catch (cause: Exception) {
            failed = true
            return Result.failure(cause)
        } finally {
            operations.unlock()
        }
    }
}
