package com.haishinkit.srt.ts

import com.haishinkit.codec.EncodedMediaSample
import com.haishinkit.codec.EncodedMediaTimingBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class ReorderedTimingTest {
    @Test
    fun fractionalJitterWithOneBFrameRemainsRepresentableInPes() {
        for (codec in listOf(TSCodec.AVC, TSCodec.HEVC)) {
            val timing = EncodedMediaTimingBuffer(1, false)
            val times = listOf(0L, 66_667, 33_333, 133_500, 99_200, 200_000, 166_667, 266_667, 233_333)
            val output =
                times.flatMap { time ->
                    val unit = if (codec == TSCodec.AVC) byteArrayOf(0x41, 1) else byteArrayOf(0x26, 1, 1)
                    timing.appendVideo(codec.mime, time, 0, ByteBuffer.wrap(TSVideo.annexB(listOf(unit))))
                }
            assertNull(timing.failure)
            val writer = TSWriter(setOf(codec))
            val reader = TSReader()
            val decoded = output.flatMap { reader.read(writer.write(TSSample(codec, it.data, it.presentationTimeUs, it.decodeTimeUs))) } + reader.flush()
            assertEquals(output.size, decoded.size)
            assertTrue(decoded.zipWithNext().all { (a, b) -> b.decodeTimeUs > a.decodeTimeUs })
            assertTrue(decoded.all { it.presentationTimeUs >= it.decodeTimeUs })
            output.zip(decoded).forEach { (before, after) ->
                assertTrue(kotlin.math.abs(before.presentationTimeUs + 100_000 - after.presentationTimeUs) <= 12)
                assertTrue(kotlin.math.abs(before.decodeTimeUs + 100_000 - after.decodeTimeUs) <= 12)
            }
        }
    }

    @Test
    fun reorderedAvcAndHevcCarryDistinctDtsAndSharedAudioPhaseThroughPesAndPcr() {
        for (codec in listOf(TSCodec.AVC, TSCodec.HEVC)) {
            val timing = EncodedMediaTimingBuffer(2, true)
            val media = ArrayList<EncodedMediaSample>()

            fun picture(index: Int) {
                val unit = if (codec == TSCodec.AVC) byteArrayOf(if (index == 0) 0x65 else 0x41, index.toByte()) else byteArrayOf(0x26, 1, index.toByte())
                media +=
                    timing.appendVideo(
                        codec.mime, 200_000 + index * 100_000L / 3, if (index == 0) 1 else 0,
                        ByteBuffer.wrap(TSVideo.annexB(listOf(unit))),
                    )
            }
            listOf(0, 3, 1, 2).forEach(::picture)
            repeat(20) { i ->
                repeat(5) { j -> media += timing.appendAudio(TSCodec.AAC.mime, (i * 5 + j) * 20_000L, 0, ByteBuffer.wrap(byteArrayOf(1, 2))) }
                val group = i + 2
                listOf(group * 3, group * 3 - 2, group * 3 - 1).forEach(::picture)
            }
            assertNull(timing.failure)
            val writer = TSWriter(setOf(codec, TSCodec.AAC))
            val reader = TSReader()
            val decoded = ArrayList<TSSample>()
            val clocks = ArrayList<Long>()
            for (sample in media) {
                val type = if (sample.isAudio) TSCodec.AAC else codec
                val wire =
                    writer.write(
                        TSSample(
                            type,
                            sample.data,
                            sample.presentationTimeUs,
                            sample.decodeTimeUs,
                            keyframe = sample.flags and 1 != 0,
                            audio = if (sample.isAudio) TSAudioConfig(48000, 2) else null,
                        ),
                    )
                decoded += reader.read(wire)
                for (packet in wire.toList().chunked(188).map { it.toByteArray() }) {
                    val adaptation = (packet[3].toInt() ushr 4) and 3
                    if ((adaptation == 2 || adaptation == 3) && TSBinary.u8(packet, 4) >= 7 && TSBinary.u8(packet, 5) and 0x10 != 0) {
                        clocks += (TSBinary.u8(packet, 6).toLong() shl 25) or (TSBinary.u8(packet, 7).toLong() shl 17) or
                            (TSBinary.u8(packet, 8).toLong() shl 9) or (TSBinary.u8(packet, 9).toLong() shl 1) or (TSBinary.u8(packet, 10).toLong() shr 7)
                    }
                }
            }
            decoded += reader.flush()
            val video = decoded.filter { it.codec == codec }
            val audio = decoded.filter { it.codec == TSCodec.AAC }
            assertTrue(video.size > 30 && audio.size > 30)
            assertTrue(video.zipWithNext().all { (a, b) -> b.decodeTimeUs > a.decodeTimeUs })
            assertTrue(video.all { it.presentationTimeUs >= it.decodeTimeUs })
            assertTrue(video.zipWithNext().any { (a, b) -> b.presentationTimeUs < a.presentationTimeUs })
            assertEquals(200_000L, video.first().presentationTimeUs - audio.first().presentationTimeUs)
            assertTrue(clocks.size > 5)
            assertTrue(clocks.zipWithNext().all { (a, b) -> b >= a })
        }
    }
}
