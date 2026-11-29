package com.haishinkit.rtmp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class RtmpStreamStatisticsTest {
    @Test fun explicitSamplingUsesElapsedTimeAndResetsOnlyWhenRequested() {
        val connection = RtmpConnection()
        val stream = RtmpStream(RuntimeEnvironment.getApplication(), connection)
        var calls = 0
        stream.listener =
            object : RtmpStream.Listener {
                override fun onStatics(
                    stream: RtmpStream,
                    connection: RtmpConnection,
                ) {
                    calls++
                }
            }
        try {
            val start = RtmpStream::class.java.getDeclaredField("statisticsStartedAtNanos").apply { isAccessible = true }
            start.setLong(stream, System.nanoTime() - 2_000_000_000)
            stream.frameCount.set(100)
            stream.updateStatistics(false)
            assertTrue(stream.currentFPS in 45..50)
            assertEquals(100, stream.frameCount.get())
            stream.updateStatistics(true)
            assertEquals(0, stream.frameCount.get())
            assertEquals(2, calls)
        } finally {
            stream.dispose()
            connection.dispose()
        }
    }
}
