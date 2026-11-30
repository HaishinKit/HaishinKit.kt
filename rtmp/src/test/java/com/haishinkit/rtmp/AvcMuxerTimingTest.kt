package com.haishinkit.rtmp

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Looper
import com.haishinkit.codec.CodecOption
import com.haishinkit.codec.EncodedMediaTimingBuffer
import com.haishinkit.graphics.PixelTransform
import com.haishinkit.rtmp.event.Event
import com.haishinkit.rtmp.event.EventUtils
import com.haishinkit.rtmp.event.IEventListener
import com.haishinkit.screen.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [29])
class AvcMuxerTimingTest {
    @Test
    fun retainedVideoOptionsDoNotShiftAnAudioOnlyPublication() =
        withStream { stream ->
            stream.hasVideo = false
            stream.muxer.configureVideoEncoding()
            assertNull(buffer(stream))
            stream.hasVideo = true
            stream.muxer.configureVideoEncoding()
            assertTrue(buffer(stream) != null)
            stream.muxer.clear()
            stream.hasVideo = false
            stream.muxer.configureVideoEncoding()
            assertNull(buffer(stream))
        }

    @Test
    fun duplicatePublishStartKeepsTheActiveEncoderClock() =
        withStream { stream ->
            stream.hasVideo = true
            stream.muxer.configureVideoEncoding()
            val clock = buffer(stream)
            RtmpStream::class.java.getDeclaredField("readyState").apply { isAccessible = true }.set(stream, RtmpStream.ReadyState.PUBLISHING)
            stream.readyState = RtmpStream.ReadyState.PUBLISHING
            assertSame(clock, buffer(stream))
        }

    @Test
    fun rejectedTimestampReturnsTheEncoderBufferForRelease() =
        withStream { stream ->
            stream.hasVideo = true
            stream.muxer.configureVideoEncoding()
            val clock = requireNotNull(buffer(stream))
            for (pts in listOf(0L, 100_000, 33_333, 66_666)) clock.appendVideo(MediaFormat.MIMETYPE_VIDEO_AVC, pts, 0, ByteBuffer.wrap(byteArrayOf(1)))
            val info = MediaCodec.BufferInfo().apply { set(0, 1, -10_000_000_000, 0) }
            assertTrue(stream.muxer.onSampleOutput(MediaFormat.MIMETYPE_VIDEO_AVC, 0, info, ByteBuffer.allocate(1)))
            assertTrue(clock.failure != null)
        }

    @Test
    fun anOldFailureCannotCloseTheNextPublication() =
        withStream { stream ->
            val failures = observeFailures(stream)
            stream.hasVideo = true
            stream.muxer.configureVideoEncoding()
            requireNotNull(buffer(stream)).expireStartup()
            assertTrue(
                stream.muxer.onSampleOutput(
                    MediaFormat.MIMETYPE_VIDEO_AVC,
                    0,
                    MediaCodec.BufferInfo().apply { set(0, 1, 0, 0) },
                    ByteBuffer.allocate(1),
                ),
            )
            stream.muxer.clear()
            stream.muxer.configureVideoEncoding()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(failures.isEmpty())
            assertNull(requireNotNull(buffer(stream)).failure)
        }

    @Test
    fun unavailableStartupTimingReportsOneErrorWithoutHoldingCodecSlots() =
        withStream { stream ->
            val failures = observeFailures(stream)
            stream.hasVideo = true
            stream.muxer.configureVideoEncoding()
            shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
            assertEquals(listOf(RtmpStream.Code.FAILED.rawValue), failures)
            assertTrue(
                stream.muxer.onSampleOutput(
                    MediaFormat.MIMETYPE_VIDEO_AVC,
                    0,
                    MediaCodec.BufferInfo().apply { set(0, 1, 0, 0) },
                    ByteBuffer.allocate(1),
                ),
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, failures.size)
        }

    @Test
    fun disposalCancelsStartupAndDropsOwnedPayloads() =
        withStream { stream ->
            val failures = observeFailures(stream)
            stream.hasVideo = true
            stream.muxer.configureVideoEncoding()
            val state = requireNotNull(buffer(stream))
            state.appendAudio("audio/aac", 0, 0, ByteBuffer.wrap(byteArrayOf(1)))
            state.appendVideo(MediaFormat.MIMETYPE_VIDEO_AVC, 0, 1, ByteBuffer.wrap(byteArrayOf(1)))
            stream.dispose()
            shadowOf(Looper.getMainLooper()).idleFor(3, TimeUnit.SECONDS)
            assertTrue(failures.isEmpty())
            assertTrue(state.retired)
            assertTrue(state.appendVideo(MediaFormat.MIMETYPE_VIDEO_AVC, 0, 1, ByteBuffer.wrap(byteArrayOf(1))).isEmpty())
        }

    @Test
    fun oldEncoderOutputCannotFallBackToZeroCtsAfterRetirement() =
        withStream { stream ->
            stream.hasVideo = true
            stream.muxer.configureVideoEncoding()
            val state = requireNotNull(buffer(stream))
            stream.muxer.clear()
            assertSame(state, buffer(stream))
            assertTrue(state.retired)
            val frame = byteArrayOf(0, 0, 0, 1, 0x65, 1)
            val info = MediaCodec.BufferInfo().apply { set(0, frame.size, 100_000, MediaCodec.BUFFER_FLAG_KEY_FRAME) }
            assertTrue(stream.muxer.onSampleOutput(MediaFormat.MIMETYPE_VIDEO_AVC, 0, info, ByteBuffer.wrap(frame)))
            assertEquals(0, stream.frameCount.get())
        }

    private fun observeFailures(stream: RtmpStream): MutableList<String> =
        mutableListOf<String>().also { failures ->
            stream.addEventListener(
                Event.RTMP_STATUS,
                object : IEventListener {
                    override fun handleEvent(event: Event) {
                        val code = EventUtils.toMap(event)["code"] as? String
                        if (code == RtmpStream.Code.FAILED.rawValue) failures.add(code)
                    }
                },
                false,
            )
        }

    private fun buffer(stream: RtmpStream): EncodedMediaTimingBuffer? =
        RtmpMuxer::class.java.getDeclaredField("videoTimingBuffer").apply { isAccessible = true }.get(stream.muxer) as EncodedMediaTimingBuffer?

    private fun withStream(action: (RtmpStream) -> Unit) {
        val original = Screen.factory
        val pixelFactory = PixelTransform.factory
        try {
            Screen.factory = { AvcTimingTestScreen(it) }
            PixelTransform.factory = { AvcTimingTestPixelTransform(it) }
            val stream = RtmpStream(RuntimeEnvironment.getApplication(), RtmpConnection())
            stream.videoSetting.options = listOf(CodecOption(MediaFormat.KEY_MAX_B_FRAMES, 2))
            try {
                action(stream)
            } finally {
                stream.muxer.clear()
            }
        } finally {
            Screen.factory = original
            PixelTransform.factory = pixelFactory
        }
    }
}
