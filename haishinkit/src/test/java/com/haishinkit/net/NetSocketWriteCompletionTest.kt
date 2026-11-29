package com.haishinkit.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.net.ServerSocket
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class NetSocketWriteCompletionTest {
    @Test fun reportsCompletedLocalWritesAfterUpdatingTransportCounters() =
        runBlocking {
            val socket = NetSocketImpl()
            val written = CompletableDeferred<Pair<Long, Long>>()
            val expected = byteArrayOf(1, 2, 3, 4)
            ServerSocket(0).use { server ->
                server.soTimeout = 5000
                socket.listener =
                    object : NetSocket.Listener {
                        override fun onConnect() {
                            socket.doOutput(ByteBuffer.allocate(1).put(9.toByte())) { throw IllegalStateException("Callback failure") }
                            socket.doOutput(ByteBuffer.allocate(4).put(expected)) { written.complete(socket.totalBytesOut.get() to socket.queueBytesOut.get()) }
                        }

                        override fun onInput(buffer: ByteBuffer) {}

                        override fun onClose(disconnected: Boolean) {}

                        override fun onSocketError() {
                            written.completeExceptionally(IllegalStateException("Socket failed"))
                        }
                    }
                try {
                    socket.connect("127.0.0.1", server.localPort, false)
                    server.accept().use { peer ->
                        peer.soTimeout = 5000
                        val bytes = ByteArray(4)
                        val input = DataInputStream(peer.getInputStream())
                        assertEquals(9, input.readUnsignedByte())
                        input.readFully(bytes)
                        assertArrayEquals(expected, bytes)
                        assertEquals(5L to 0L, withTimeout(5000) { written.await() })
                    }
                } finally {
                    socket.close(false)
                    socket.awaitClosed()
                }
            }
        }
}
