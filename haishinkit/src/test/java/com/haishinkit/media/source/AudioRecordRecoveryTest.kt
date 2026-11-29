package com.haishinkit.media.source

import android.Manifest
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.os.SystemClock
import com.haishinkit.media.MediaMixer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Resetter
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28], shadows = [AudioRecordRecoveryTest.StartFailureRecord::class, LegacyScoAudioManager::class])
class AudioRecordRecoveryTest {
    @Before fun resetNativeSequence() {
        StartFailureRecord.reset()
    }

    @Test fun failedFirstStartReleasesBluetoothAndCanBeOpenedAgain() =
        runBlocking<Unit> {
            val context = RuntimeEnvironment.getApplication()
            shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
            val manager = context.getSystemService(AudioManager::class.java)
            shadowOf(manager).setInputDevices(listOf(AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()))
            val owner = MediaMixer(context)
            val source = AudioRecordSource(context).apply { preferBluetoothMicrophone = true }
            StartFailureRecord.failedStarts = setOf(1)
            try {
                assertTrue(source.open(owner).isFailure)
                assertNull(source.audioSessionId)
                assertEquals(AudioManager.MODE_NORMAL, manager.mode)
                assertEquals(0, (shadowOf(manager) as LegacyScoAudioManager).activeRequests)
                assertTrue(source.open(owner).isSuccess)
                assertEquals(1, (shadowOf(manager) as LegacyScoAudioManager).activeRequests)
            } finally {
                source.close()
                owner.dispose()
            }
            assertEquals(AudioManager.MODE_NORMAL, manager.mode)
        }

    @Test fun nonThrowingReplacementStartFailureRetriesAndInspectionCannotInterruptBackoff() =
        runBlocking<Unit> {
            val context = RuntimeEnvironment.getApplication()
            shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
            val owner = MediaMixer(context)
            val source =
                AudioRecordSource(context).apply {
                    sampleRate = 48000
                    minBufferSize = 8192
                }
            try {
                source.open(owner).getOrThrow()
                assertEquals(0, source.read(0).payload!!.remaining())
                assertNull(source.audioRecord)
                assertEquals(2, StartFailureRecord.created)
                source.sampleRate = 44100
                assertNull(source.audioRecord)
                assertEquals(2, StartFailureRecord.created)
                SystemClock.sleep(600)
                source.read(0)
                assertEquals(AudioRecord.RECORDSTATE_RECORDING, source.audioRecord!!.recordingState)
                assertEquals(48000, source.audioRecord!!.sampleRate)
                assertEquals(8192, ReflectionHelpers.getField<Int>(source.audioRecord, "mNativeBufferSizeInBytes"))
                assertEquals(128, source.read(0).payload!!.remaining())
            } finally {
                source.close()
                owner.dispose()
            }
        }

    @Test fun explicitOpenCanReplaceAPendingRecovery() =
        runBlocking<Unit> {
            val context = RuntimeEnvironment.getApplication()
            shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
            val owner = MediaMixer(context)
            val source = AudioRecordSource(context)
            try {
                source.open(owner).getOrThrow()
                source.read(0)
                assertNull(source.audioRecord)
                assertTrue(source.open(owner).isSuccess)
                assertEquals(AudioRecord.RECORDSTATE_RECORDING, source.audioRecord!!.recordingState)
                assertEquals(128, source.read(0).payload!!.remaining())
            } finally {
                source.close()
                owner.dispose()
            }
        }

    @Implements(AudioRecord::class)
    class StartFailureRecord {
        private val number = ++created

        @Implementation fun native_start(
            syncEvent: Int,
            session: Int,
        ): Int = if (number in failedStarts) AudioRecord.ERROR else AudioRecord.SUCCESS

        @Implementation fun native_read_in_direct_buffer(
            buffer: Any,
            bytes: Int,
            blocking: Boolean,
        ): Int = if (number == 1) AudioRecord.ERROR_DEAD_OBJECT else 128

        companion object {
            var created = 0
            var failedStarts = setOf(2)

            @JvmStatic @Implementation
            fun native_get_min_buff_size(
                rate: Int,
                channels: Int,
                format: Int,
            ) = 4096

            @JvmStatic @Resetter
            fun reset() {
                created = 0
                failedStarts = setOf(2)
            }
        }
    }
}
