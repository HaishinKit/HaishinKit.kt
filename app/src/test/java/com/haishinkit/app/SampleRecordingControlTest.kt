package com.haishinkit.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SampleRecordingControlTest {
    @Test
    fun reclaimsAbandonedClipsBeforeFirstRecordingWithoutDeletingCurrentProcessFiles() {
        val root = Files.createTempDirectory("signal-cache").toFile()
        try {
            val directory = root.resolve("interop-signals").apply { mkdirs() }
            val abandoned = directory.resolve("test-signal-abandoned.mp4").apply { writeText("old") }
            val other = directory.resolve("other.mp4").apply { writeText("unrelated") }
            val first = SampleRecordingControl.createSignalFile(root)
            assertFalse(abandoned.exists())
            assertTrue(other.exists())
            SampleRecordingControl.createSignalFile(root)
            assertTrue(first.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun signalToolCannotStopOrMislabelAnOrdinaryRecording() {
        var active = false
        var stops = 0
        val control =
            SampleRecordingControl({ active }, { active = true }, {
                active = false
                stops++
            })
        val root = Files.createTempDirectory("sample-recording").toFile()
        try {
            val normal = root.resolve("camera.mp4").apply { writeText("user recording") }
            control.startUser(normal).getOrThrow()
            assertFalse(control.isSignalRecording)
            assertTrue(control.stopSignal().isFailure)
            assertEquals(0, stops)
            assertTrue(control.isRecording)
            control.dispose().getOrThrow()
            assertTrue(normal.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun retainsCompletedClipUntilReplacementFinishesThenCleansOwnedFiles() {
        var active = false
        val control = SampleRecordingControl({ active }, { active = true }, { active = false })
        val root = Files.createTempDirectory("sample-recording").toFile()
        try {
            val first = root.resolve("first.mp4").apply { writeText("first") }
            control.startSignal(first).getOrThrow()
            control.stopSignal().getOrThrow()
            val second = root.resolve("second.mp4").apply { writeText("second") }
            control.startSignal(second).getOrThrow()
            assertTrue(first.exists())
            assertEquals(first, control.completedSignalFile)
            control.stopSignal().getOrThrow()
            assertFalse(first.exists())
            assertEquals(second, control.completedSignalFile)
            control.dispose().getOrThrow()
            assertFalse(second.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun failedReplacementPreservesCompletedFile() {
        var active = false
        var fail = false
        val control =
            SampleRecordingControl({ active }, {
                if (fail) error("failed")
                active = true
            }, { active = false })
        val root = Files.createTempDirectory("sample-recording").toFile()
        try {
            val first = root.resolve("first.mp4").apply { writeText("first") }
            control.startSignal(first).getOrThrow()
            control.stopSignal().getOrThrow()
            val second = root.resolve("second.mp4").apply { writeText("second") }
            fail = true
            assertTrue(control.startSignal(second).isFailure)
            assertFalse(second.exists())
            assertEquals(first, control.completedSignalFile)
            assertTrue(first.exists())
            control.dispose().getOrThrow()
        } finally {
            root.deleteRecursively()
        }
    }
}
