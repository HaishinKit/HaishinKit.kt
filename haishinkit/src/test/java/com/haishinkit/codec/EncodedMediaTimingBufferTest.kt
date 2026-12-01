package com.haishinkit.codec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class EncodedMediaTimingBufferTest {
    @Test
    fun delayedFirstAudioDoesNotTurnAnUnresolvedReferenceGapIntoPresentationHeadroom() {
        for (maxB in listOf(1, 2, 8, 16)) {
            for (delayAudio in listOf(false, true)) {
                val timing = EncodedMediaTimingBuffer(maxB, true) { 0 }
                val output = ArrayList<EncodedMediaSample>()
                var audioIndex = 0L

                fun audioUntil(time: Long) {
                    while (audioIndex * 20_000 <= time) {
                        output += timing.appendAudio("audio/aac", audioIndex++ * 20_000, 0, bytes(1))
                    }
                }
                if (!delayAudio) audioUntil(0)
                output += timing.appendVideo("video/avc", 0, 1, bytes(1))
                for (group in 1..100) {
                    val reference = group * (maxB + 1)
                    val indices = listOf(reference) + ((reference - maxB) until reference)
                    indices.forEach { picture ->
                        val time = picture * 1_000_000L / 30
                        output += timing.appendVideo("video/avc", time, 0, bytes(1))
                        // Start the audio callback immediately after the second reference,
                        // before that reference's B pictures have arrived.
                        if (!delayAudio || group >= 2) audioUntil(time)
                    }
                }
                assertNull("B=$maxB, delayedAudio=$delayAudio: ${timing.failure}", timing.failure)
                val expected = (((1_000_000L + 29) / 30 * maxB + 999) / 1000) * 1000
                assertEquals(expected, timing.presentationDelayUs)
                val video = output.filter { !it.isAudio }
                assertTrue(video.size > 100)
                assertTrue(output.zipWithNext().all { (a, b) -> b.decodeTimeUs >= a.decodeTimeUs })
                assertTrue(video.zipWithNext().all { (a, b) -> b.decodeTimeUs > a.decodeTimeUs })
                assertTrue(video.all { it.presentationTimeUs == it.sourceTimeUs + expected })
                assertEquals(0L, video.first().presentationTimeUs - output.first { it.isAudio }.presentationTimeUs)
            }
        }
    }

    @Test
    fun aSingleBFrameToleratesOrdinaryTimestampJitterWithoutMovingPresentationTime() {
        val times = listOf(0L, 66_667, 33_333, 133_500, 99_200, 200_000, 166_667, 266_667, 233_333, 333_333, 300_000)
        for (mime in listOf("video/avc", "video/hevc")) {
            val timing = EncodedMediaTimingBuffer(1, true)
            val output = ArrayList<EncodedMediaSample>()
            repeat(31) { output += timing.appendAudio("audio/aac", it * 20_000L, 0, bytes(1)) }
            times.forEach { output += timing.appendVideo(mime, 200_000 + it, 0, bytes(1)) }
            assertNull(timing.failure)
            assertEquals(34_000L, timing.presentationDelayUs)
            val video = output.filter { !it.isAudio }
            assertEquals(times.size - 1, video.size)
            video.forEachIndexed { index, sample -> assertEquals(234_000 + times[index], sample.presentationTimeUs) }
            assertTrue(video.zipWithNext().all { (a, b) -> b.decodeTimeUs / 1000 > a.decodeTimeUs / 1000 })
            assertTrue(output.zipWithNext().all { (a, b) -> b.decodeTimeUs >= a.decodeTimeUs })
            val jittered = video.first { it.sourceTimeUs == 299_200L }
            assertEquals(333_200L, jittered.decodeTimeUs)
            assertEquals(jittered.presentationTimeUs, jittered.decodeTimeUs)
            assertEquals(200_000L, video.first().presentationTimeUs - output.first { it.isAudio }.presentationTimeUs)
        }
    }

    @Test
    fun actualReorderedCadenceProducesStrictDtsAndNonnegativeComposition() {
        for (rate in listOf(15, 30, 60)) {
            val buffer = EncodedMediaTimingBuffer(2, false)
            val times =
                buildList {
                    add(0L)
                    for (g in 1..150) {
                        add(g * 3 * 1_000_000L / rate)
                        add((g * 3 - 2) * 1_000_000L / rate)
                        add((g * 3 - 1) * 1_000_000L / rate)
                    }
                }
            val output = times.flatMap { buffer.appendVideo("video/avc", 3_000_000_000_000L + it, 0, bytes(1)) }
            assertNull(buffer.failure)
            assertEquals(times.size - 2, output.size)
            output.forEachIndexed { index, sample ->
                assertEquals(index * 1_000_000L / rate, sample.decodeTimeUs - 3_000_000_000_000L)
                assertTrue(sample.presentationTimeUs >= sample.decodeTimeUs)
                assertEquals(sample.sourceTimeUs + requireNotNull(buffer.presentationDelayUs), sample.presentationTimeUs)
            }
            assertTrue(output.zipWithNext().all { (a, b) -> b.decodeTimeUs > a.decodeTimeUs })
        }
    }

    @Test
    fun sharedOriginPreservesAudioVideoStartPhaseAndGlobalInterleaving() {
        for ((videoStart, audioStart) in listOf(200_000L to 0L, 0L to 200_000L)) {
            val buffer = EncodedMediaTimingBuffer(2, true)
            val output = ArrayList<EncodedMediaSample>()
            for (index in listOf(0, 3, 1, 2)) output += buffer.appendVideo("video/avc", videoStart + index * 100_000L / 3, index, bytes(index))
            assertTrue(output.isEmpty())
            for (i in 0..35) {
                repeat(5) { j -> output += buffer.appendAudio("audio/aac", audioStart + (i * 5 + j) * 20_000L, 0, bytes(i)) }
                val group = i + 2
                for (index in listOf(group * 3, group * 3 - 2, group * 3 - 1)) output += buffer.appendVideo("video/avc", videoStart + index * 100_000L / 3, index, bytes(index))
            }
            assertNull(buffer.failure)
            assertEquals(minOf(videoStart, audioStart), buffer.originUs)
            assertTrue(output.zipWithNext().all { (a, b) -> b.decodeTimeUs >= a.decodeTimeUs })
            val video = output.filter { !it.isAudio }
            val audio = output.filter { it.isAudio }
            assertEquals(videoStart - audioStart, video.first().presentationTimeUs - audio.first().presentationTimeUs)
            assertTrue(video.zipWithNext().all { (a, b) -> b.decodeTimeUs > a.decodeTimeUs })
            assertTrue(output.all { it.presentationTimeUs >= it.decodeTimeUs })
        }
    }

    @Test
    fun nativeStorageCanBeReusedBeforeStartupCompletes() {
        val buffer = EncodedMediaTimingBuffer(2, false)
        val source = bytes(7)
        buffer.appendVideo("video/avc", 0, 1, source)
        source.put(0, 99)
        buffer.appendVideo("video/avc", 100_000, 0, source)
        buffer.appendVideo("video/avc", 33_333, 0, source)
        val output = buffer.appendVideo("video/avc", 66_666, 0, source)
        assertEquals(7, output.first().data[0].toInt())
        assertEquals(67_000L, buffer.presentationDelayUs)
    }

    @Test
    fun wallClockPayloadAndMediaSpanBoundsFailWithoutRetainingData() {
        var now = 0L
        val timeout = EncodedMediaTimingBuffer(2, true) { now }
        timeout.appendAudio("audio/aac", 0, 0, bytes(1))
        now = EncodedMediaTimingBuffer.STARTUP_TIMEOUT_NANOS
        assertTrue(timeout.appendVideo("video/avc", 0, 0, bytes(1)).isEmpty())
        assertNotNull(timeout.takeFailure())
        assertNull(timeout.takeFailure())
        val oversized = EncodedMediaTimingBuffer(2, false)
        oversized.appendVideo("video/avc", 0, 0, ByteBuffer.allocate(8 * 1024 * 1024 + 1))
        assertNotNull(oversized.failure)
        val span = EncodedMediaTimingBuffer(2, true)
        span.appendAudio("audio/aac", 0, 0, bytes(1))
        span.appendVideo("video/avc", 3_000_000, 0, bytes(1))
        assertNotNull(span.failure)
    }

    @Test
    fun retirementDiscardsLookaheadAndCannotAffectAFreshPublication() {
        val old = EncodedMediaTimingBuffer(2, true)
        old.appendAudio("audio/aac", 0, 0, bytes(1))
        old.appendVideo("video/avc", 0, 0, bytes(1))
        old.clear()
        old.expireStartup()
        assertTrue(old.retired)
        assertNull(old.takeFailure())
        assertTrue(old.appendAudio("audio/aac", 0, 0, bytes(1)).isEmpty())
        assertTrue(old.appendVideo("video/avc", 0, 0, bytes(1)).isEmpty())
        val fresh = EncodedMediaTimingBuffer(2, false)
        assertNull(fresh.originUs)
        assertNull(fresh.failure)
    }

    @Test
    fun invalidStartupCadenceIsNotReplacedWithAnInventedRate() {
        val buffer = EncodedMediaTimingBuffer(2, false)
        repeat(4) { buffer.appendVideo("video/avc", 0, 0, bytes(1)) }
        assertNotNull(buffer.failure)
    }

    private fun bytes(value: Int) = ByteBuffer.wrap(byteArrayOf(value.toByte()))
}
