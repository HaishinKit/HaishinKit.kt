package com.haishinkit.app

import com.haishinkit.media.MediaMixer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class SampleTestSignalAudioSourceTest {
    @Test
    fun stereoSignalIsContinuousHasExpectedFrequenciesAndStopsWhenClosed() =
        runBlocking {
            val mixer = MediaMixer(RuntimeEnvironment.getApplication())
            val source = com.haishinkit.screen.TestSignalScreenObject().audioSource
            try {
                assertTrue(source.open(mixer).isSuccess)
                val energy = DoubleArray(2)
                val crossings = IntArray(2)
                val previous = DoubleArray(2)
                repeat(100) { packet ->
                    val buffer = source.read(7)
                    assertEquals(7, buffer.index)
                    assertEquals(packet * 10_000L, buffer.timestamp)
                    val pcm = buffer.payload!!.duplicate().order(ByteOrder.nativeOrder())
                    assertEquals(1920, pcm.remaining())
                    repeat(480) {
                        for (channel in 0..1) {
                            val value = pcm.short / 32768.0
                            energy[channel] += value * value
                            if (previous[channel] < 0 && value >= 0) crossings[channel]++
                            previous[channel] = value
                        }
                    }
                }
                assertTrue(abs(crossings[0] - 440) <= 1)
                assertTrue(abs(crossings[1] - 880) <= 1)
                for (channel in 0..1) assertEquals(0.2 / sqrt(2.0), sqrt(energy[channel] / 48_000), 0.001)
                source.isMuted = true
                assertTrue(source.read(7).payload!!.let { data -> (0 until data.remaining()).all { data.get(it) == 0.toByte() } })
                source.close().getOrThrow()
                assertEquals(0, source.read(7).payload!!.remaining())
                source.open(mixer).getOrThrow()
                assertEquals(0L, source.read(7).timestamp)
            } finally {
                source.close()
                mixer.dispose()
            }
        }
}
