package com.haishinkit.rtmp

import android.util.Log
import com.haishinkit.net.NetSocket
import com.haishinkit.net.NetSocketImpl
import com.haishinkit.rtmp.event.Event
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

internal class RtmpSocket(
    val connection: RtmpConnection,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    enum class ReadyState {
        Uninitialized,
        VersionSent,
        AckSent,
        HandshakeDone,
        Closing,
        Closed,
    }

    var bandWidth = 0
        internal set
    var chunkSizeC = RtmpChunk.DEFAULT_SIZE
    var chunkSizeS = RtmpChunk.DEFAULT_SIZE
    var isConnected = false
        private set
    var timeout: Int
        get() = socket?.timeout ?: 0
        set(value) {
            socket?.timeout = value
        }
    val totalBytesIn: Long
        get() = socket?.totalBytesIn?.get() ?: 0
    val totalBytesOut: Long
        get() = socket?.totalBytesOut?.get() ?: 0

    @Volatile
    var handshakeDurationMillis: Long? = null
        private set

    private var handshakeStartedAtNanos = 0L
    private val mediaWritten = java.util.concurrent.atomic.AtomicBoolean(false)
    private var networkMonitor: NetworkMonitor? = null

    @Volatile
    private var socket: NetSocket? = null
    private var handshake = RtmpHandshake()

    @Volatile
    private var readyState = ReadyState.Uninitialized
        set(value) {
            field = value
            connection.onSocketReadyStateChange(this, value)
        }

    @Synchronized
    fun connect(
        dstName: String,
        dstPort: Int,
        isSecure: Boolean,
        transport: NetSocket = NetSocketImpl(),
    ) {
        val previousTransport = socket
        socket = transport
        handshakeDurationMillis = null
        networkMonitor = null
        mediaWritten.set(false)
        isConnected = false
        readyState = ReadyState.Uninitialized
        previousTransport?.listener = null
        previousTransport?.close(false)
        transport.listener =
            object : NetSocket.Listener {
                override fun onConnect() = this@RtmpSocket.onConnect(transport)

                override fun onInput(buffer: ByteBuffer) = this@RtmpSocket.onInput(transport, buffer)

                override fun onClose(disconnected: Boolean) {
                    closeTransport(transport, disconnected)
                }

                override fun onSocketError() {
                    if (closeTransport(transport, false)) {
                        connection.dispatchEventWith(Event.IO_ERROR, false)
                        Log.w(TAG, "RTMP transport connection failed; dispatched IO_ERROR")
                    }
                }
            }
        transport.connect(dstName, dstPort, isSecure)
    }

    @Synchronized
    fun getNetworkReport(resetInterval: Boolean): NetworkMonitorReport? {
        if (readyState != ReadyState.HandshakeDone) return null
        val transport = socket ?: return null
        return networkMonitor?.sample(
            nanoTime(),
            transport.totalBytesIn.get(),
            transport.totalBytesOut.get(),
            transport.queueBytesOut.get(),
            resetInterval,
        )
    }

    @Synchronized
    fun clearNetworkReport() {
        networkMonitor = null
    }

    fun doOutput(
        buffer: ByteBuffer,
        media: Boolean = false,
    ) {
        val transport = socket ?: return
        if (transport !is NetSocketImpl || !media) {
            transport.doOutput(buffer)
            return
        }
        transport.doOutput(
            buffer,
            if (media) {
                (
                    {
                        val time =
                            synchronized(this@RtmpSocket) {
                                if (socket === transport && mediaWritten.compareAndSet(false, true)) nanoTime() else null
                            }
                        time?.let { connection.mediaWriteListener?.invoke(it) }
                    }
                )
            } else {
                null
            },
        )
    }

    fun createByteBuffer(capacity: Int): ByteBuffer = socket?.createByteBuffer(capacity) ?: ByteBuffer.allocate(capacity)

    fun close(disconnected: Boolean) {
        closeTransport(socket, disconnected)
    }

    suspend fun closeAndJoin() {
        val transport = socket
        closeTransport(transport, false)
        (transport as? NetSocketImpl)?.awaitClosed()
    }

    private fun closeTransport(
        transport: NetSocket?,
        disconnected: Boolean,
    ): Boolean {
        val code =
            synchronized(this) {
                if (socket !== transport || readyState == ReadyState.Closing || readyState == ReadyState.Closed) return false
                val handshakeDone = readyState == ReadyState.HandshakeDone
                readyState = ReadyState.Closing
                transport?.listener = null
                if (handshakeDone) RtmpConnection.Code.CONNECT_CLOSED else RtmpConnection.Code.CONNECT_FAILED
            }
        transport?.close(disconnected)
        if (disconnected) {
            connection.dispatchEventWith(Event.RTMP_STATUS, false, code.data(""))
        }
        synchronized(this) {
            if (socket === transport) {
                readyState = ReadyState.Closed
                isConnected = false
            }
        }
        return true
    }

    @Synchronized
    private fun onConnect(transport: NetSocket) {
        if (socket !== transport || readyState != ReadyState.Uninitialized) return
        chunkSizeC = RtmpChunk.DEFAULT_SIZE
        chunkSizeS = RtmpChunk.DEFAULT_SIZE
        handshake = RtmpHandshake()
        readyState = ReadyState.VersionSent
        val c0C1Packet = handshake.c0C1Packet
        handshakeStartedAtNanos = nanoTime()
        transport.doOutput(c0C1Packet)
    }

    private fun onInput(
        transport: NetSocket,
        buffer: ByteBuffer,
    ) {
        synchronized(this) {
            if (socket !== transport) return
            readHandshake(transport, buffer)
        }
        // Normal RTMP processing can synchronously call application listeners.
        // Keep it outside the handshake lock, as before duration measurement.
        if (!canReadChunks(transport) || !buffer.hasRemaining()) return
        try {
            connection.listen(buffer)
        } catch (e: IndexOutOfBoundsException) {
            if (VERBOSE) Log.d(TAG, "RTMP input is incomplete; waiting for more data", e)
        } catch (e: BufferUnderflowException) {
            if (VERBOSE) Log.d(TAG, "RTMP input is incomplete; waiting for more data", e)
        } catch (e: IllegalArgumentException) {
            if (VERBOSE) Log.w(TAG, "Invalid RTMP input; propagating the parsing error", e)
            throw e
        }
    }

    private fun canReadChunks(transport: NetSocket): Boolean = socket === transport && readyState == ReadyState.HandshakeDone

    private fun readHandshake(
        transport: NetSocket,
        buffer: ByteBuffer,
    ) {
        if (readyState == ReadyState.VersionSent) {
            if (buffer.remaining() < RtmpHandshake.SIGNAL_SIZE + 1) return
            handshake.s0S1Packet = buffer
            transport.doOutput(handshake.c2Packet)
            buffer.position(RtmpHandshake.SIGNAL_SIZE + 1)
            readyState = ReadyState.AckSent
        }

        if (readyState == ReadyState.AckSent) {
            if (buffer.remaining() < RtmpHandshake.SIGNAL_SIZE) return
            handshake.s2Packet = buffer
            buffer.position(buffer.position() + RtmpHandshake.SIGNAL_SIZE)
            handshakeDurationMillis = TimeUnit.NANOSECONDS.toMillis(nanoTime() - handshakeStartedAtNanos)
            networkMonitor = NetworkMonitor(nanoTime(), transport.totalBytesIn.get(), transport.totalBytesOut.get())
            readyState = ReadyState.HandshakeDone
            isConnected = true
            connection.uri?.let {
                connection.doOutput(RtmpChunk.ZERO, connection.createConnectionMessage(it))
            }
        }
    }

    companion object {
        private const val VERBOSE = false
        private var TAG = RtmpSocket::class.java.simpleName
    }
}
