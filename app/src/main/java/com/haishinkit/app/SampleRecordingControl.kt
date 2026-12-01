package com.haishinkit.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** Main-thread ownership of the sample recorder and its temporary generated clips. */
internal class SampleRecordingControl(
    private val recording: () -> Boolean,
    private val start: (File) -> Unit,
    private val stop: () -> Unit,
) {
    var isRecording by mutableStateOf(false)
        private set
    var completedSignalFile: File? = null
        private set
    val currentSignalFile: File? get() = pendingSignalFile ?: completedSignalFile
    val isSignalRecording: Boolean get() = recording() && activeFile != null && activeFile == pendingSignalFile

    private var pendingSignalFile: File? = null
    private var activeFile: File? = null

    fun startUser(file: File): Result<Unit> = startFile(file, false)

    fun startSignal(file: File): Result<Unit> = startFile(file, true)

    fun stopSignal(): Result<Unit> =
        if (isSignalRecording) stopAny() else Result.failure(IllegalStateException("No generated recording is active."))

    fun stopAny(): Result<Unit> =
        runCatching {
            check(recording()) { "No recording is active." }
            val signal = isSignalRecording
            try {
                stop()
            } finally {
                isRecording = recording()
            }
            if (signal) {
                completedSignalFile?.delete()
                completedSignalFile = pendingSignalFile
                pendingSignalFile = null
            }
            activeFile = null
        }

    fun dispose(): Result<Unit> =
        runCatching {
            if (recording()) stopAny().getOrThrow()
            pendingSignalFile?.delete()
            completedSignalFile?.delete()
            pendingSignalFile = null
            completedSignalFile = null
            activeFile = null
        }

    private fun startFile(
        file: File,
        signal: Boolean,
    ): Result<Unit> =
        runCatching {
            check(!recording()) { "A recording is already active." }
            activeFile = file
            if (signal) {
                pendingSignalFile?.delete()
                pendingSignalFile = file
            }
            try {
                start(file)
            } catch (cause: Exception) {
                if (!recording()) {
                    if (signal) {
                        file.delete()
                        pendingSignalFile = null
                    }
                    activeFile = null
                }
                throw cause
            } finally {
                isRecording = recording()
            }
        }

    companion object {
        private val initializedDirectories = mutableSetOf<File>()

        /** Reclaim only this feature's abandoned clips once per process, before creating any new clip. */
        @Synchronized
        fun createSignalFile(cacheDir: File): File {
            val directory = File(cacheDir, "interop-signals")
            check(directory.isDirectory || directory.mkdirs()) { "Could not prepare the signal recording cache." }
            if (initializedDirectories.add(directory)) {
                directory.listFiles()?.filter { it.name.startsWith("test-signal-") && it.extension == "mp4" }?.forEach { it.delete() }
            }
            return File.createTempFile("test-signal-", ".mp4", directory)
        }
    }
}
