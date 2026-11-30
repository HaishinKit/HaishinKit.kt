package com.haishinkit.rtmp

import android.media.MediaCodec
import android.media.MediaFormat
import com.haishinkit.codec.CodecOption
import com.haishinkit.screen.Screen
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [29])
class AvcMuxerTimingTest {
    @Test
    fun retainedVideoOptionsDoNotShiftAnAudioOnlyPublication() = withStream { stream ->
        stream.hasVideo = false
        stream.muxer.configureVideoEncoding()
        assertNull(timeline(stream))
        stream.hasVideo = true
        stream.muxer.configureVideoEncoding()
        assertTrue(timeline(stream) != null)
        stream.muxer.clear()
        stream.hasVideo = false
        stream.muxer.configureVideoEncoding()
        assertNull(timeline(stream))
    }

    @Test
    fun duplicatePublishStartKeepsTheActiveEncoderClock() = withStream { stream ->
        stream.hasVideo = true
        stream.muxer.configureVideoEncoding()
        val clock = timeline(stream)
        RtmpStream::class.java.getDeclaredField("readyState").apply { isAccessible = true }.set(stream, RtmpStream.ReadyState.PUBLISHING)
        stream.readyState = RtmpStream.ReadyState.PUBLISHING
        assertSame(clock, timeline(stream))
    }

    @Test
    fun rejectedTimestampReturnsTheEncoderBufferForRelease() = withStream { stream ->
        stream.hasVideo = true
        stream.muxer.configureVideoEncoding()
        val clock = requireNotNull(timeline(stream))
        clock.next(10_000_000_000)
        val info = MediaCodec.BufferInfo().apply { set(0, 1, 0, 0) }
        assertTrue(stream.muxer.onSampleOutput(MediaFormat.MIMETYPE_VIDEO_AVC, 0, info, ByteBuffer.allocate(1)))
        assertTrue(clock.next(10_000_033_333) != null)
    }

    private fun timeline(stream: RtmpStream): AvcEncodeTimeline? =
        RtmpMuxer::class.java.getDeclaredField("avcEncodeTimeline").apply { isAccessible = true }.get(stream.muxer) as AvcEncodeTimeline?

    private fun withStream(action: (RtmpStream) -> Unit) {
        val original = Screen.factory
        try {
            Screen.factory = { AvcTimingTestScreen(it) }
            val stream = RtmpStream(RuntimeEnvironment.getApplication(), RtmpConnection())
            stream.videoSetting.options = listOf(CodecOption(MediaFormat.KEY_MAX_B_FRAMES, 2))
            action(stream)
        } finally {
            Screen.factory = original
        }
    }
}
