package com.haishinkit.net

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.Socket
import java.net.SocketException
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class NetSocketOutputFailureTest {
    @Test fun identicalQueuedBuffersAreAllWrittenAndAccounted() {
        val socket = NetSocketImpl()
        val bytes = ByteArrayOutputStream()
        val output =
            object : OutputStream() {
                override fun write(value: Int) {
                    bytes.write(value)
                    if (value == 9) ReflectionHelpers.setField(socket, "keepAlive", false)
                }
            }
        ReflectionHelpers.setField(socket, "outputStream", output)
        ReflectionHelpers.setField(socket, "keepAlive", true)
        listOf(7, 7, 9).forEach { socket.doOutput(ByteBuffer.allocate(1).put(it.toByte())) }
        Socket().use { peer -> ReflectionHelpers.callInstanceMethod<Unit>(socket, "doOutput", ReflectionHelpers.ClassParameter.from(Socket::class.java, peer)) }
        assertEquals(listOf<Byte>(7, 7, 9), bytes.toByteArray().toList())
        assertEquals(3L, socket.totalBytesOut.get())
        assertEquals(0L, socket.queueBytesOut.get())
        socket.close(false)
    }

    @Test fun writeFailuresNotifyAnUnexpectedDisconnectExactlyOnce() {
        for (failure in listOf(IOException("write failed"), SocketException("socket failed"))) {
            val socket = NetSocketImpl()
            val closes = mutableListOf<Boolean>()
            socket.listener =
                object : NetSocket.Listener {
                    override fun onConnect() {}

                    override fun onInput(buffer: ByteBuffer) {}

                    override fun onSocketError() {}

                    override fun onClose(disconnected: Boolean) {
                        closes += disconnected
                    }
                }
            ReflectionHelpers.setField(
                socket,
                "outputStream",
                object : OutputStream() {
                    override fun write(value: Int) {
                        throw failure
                    }
                },
            )
            ReflectionHelpers.setField(socket, "keepAlive", true)
            socket.doOutput(ByteBuffer.allocate(1).put(7.toByte()))
            Socket().use { peer -> ReflectionHelpers.callInstanceMethod<Unit>(socket, "doOutput", ReflectionHelpers.ClassParameter.from(Socket::class.java, peer)) }
            socket.close(true)
            assertEquals(listOf(true), closes)
            assertEquals(0L, socket.totalBytesOut.get())
        }
    }
}
