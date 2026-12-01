package com.haishinkit.media.source

import com.haishinkit.media.MediaBuffer
import com.haishinkit.media.MediaMixer
import com.haishinkit.media.MediaType
import com.haishinkit.media.audio.PcmAudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.locks.LockSupport
import kotlin.math.PI
import kotlin.math.sin

/** Passive PCM input, paced only when the normal mixer's input worker reads it. */
internal class TestSignalAudioSource : PcmAudioSource {
    @Volatile override var isMuted = false
    override val audioFormat = PcmAudioFormat(48_000, 2)

    private var opened = false
    private var frames = 0L
    private var nextReadNanos = 0L
    private val pcm = ByteBuffer.allocateDirect(480 * 2 * 2).order(ByteOrder.nativeOrder())
    private val empty = ByteBuffer.allocate(0)

    override suspend fun open(mixer: MediaMixer): Result<Unit> =
        synchronized(this) {
            frames = 0
            nextReadNanos = System.nanoTime()
            opened = true
            return Result.success(Unit)
        }

    override suspend fun close(): Result<Unit> =
        synchronized(this) {
            opened = false
            return Result.success(Unit)
        }

    @Synchronized
    override fun read(track: Int): MediaBuffer {
        if (!opened) return MediaBuffer(MediaType.AUDIO, track, empty)
        while (System.nanoTime() < nextReadNanos) {
            LockSupport.parkNanos(nextReadNanos - System.nanoTime())
            if (Thread.currentThread().isInterrupted) return MediaBuffer(MediaType.AUDIO, track, empty)
        }
        val now = System.nanoTime()
        nextReadNanos = if (now - nextReadNanos > 100_000_000) now + 10_000_000 else nextReadNanos + 10_000_000
        val timestamp = frames * 1_000_000 / 48_000
        val muted = isMuted
        pcm.clear()
        repeat(480) {
            val time = (frames % 48_000) / 48_000.0
            pcm.putShort(if (muted) 0 else (sin(2 * PI * 440 * time) * 0.2 * Short.MAX_VALUE).toInt().toShort())
            pcm.putShort(if (muted) 0 else (sin(2 * PI * 880 * time) * 0.2 * Short.MAX_VALUE).toInt().toShort())
            frames++
        }
        pcm.flip()
        return MediaBuffer(MediaType.AUDIO, track, pcm, timestamp)
    }
}
