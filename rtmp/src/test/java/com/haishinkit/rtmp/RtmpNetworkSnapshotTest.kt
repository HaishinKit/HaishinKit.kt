package com.haishinkit.rtmp

import com.haishinkit.net.NetSocket
import com.haishinkit.net.NetSocketImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class RtmpNetworkSnapshotTest {
    @Test
    fun callerControlsIntervalsAndReconnectStartsWithFreshCounters() {
        var now = 0L
        val socket = RtmpSocket(RtmpConnection()) { now }
        val transport = TestTransport()
        socket.connect("localhost", 1935, false, transport)
        assertNull(socket.getNetworkReport(false))
        transport.listener!!.onConnect()
        transport.listener!!.onInput(ByteBuffer.allocate(1 + 2 * RtmpHandshake.SIGNAL_SIZE))
        now = 2_000_000_000
        transport.totalBytesIn.set(400)
        transport.totalBytesOut.set(200)
        transport.queueBytesOut.set(80)
        assertEquals(NetworkMonitorReport(400, 200, 80, 200, 100), socket.getNetworkReport(false))
        now = 4_000_000_000
        transport.totalBytesIn.set(800)
        transport.totalBytesOut.set(400)
        assertEquals(NetworkMonitorReport(800, 400, 80, 200, 100), socket.getNetworkReport(true))
        now = 5_000_000_000
        transport.totalBytesIn.set(900)
        transport.queueBytesOut.set(0)
        assertEquals(NetworkMonitorReport(900, 400, 0, 100, 0), socket.getNetworkReport(false))
        socket.close(false)
        assertNull(socket.getNetworkReport(false))
        val replacement = TestTransport()
        socket.connect("localhost", 1935, false, replacement)
        assertNull(socket.getNetworkReport(false))
        replacement.listener!!.onConnect()
        replacement.listener!!.onInput(ByteBuffer.allocate(1 + 2 * RtmpHandshake.SIGNAL_SIZE))
        now = 6_000_000_000
        assertEquals(NetworkMonitorReport(0, 0, 0, 0, 0), socket.getNetworkReport(false))
        socket.clearNetworkReport()
        assertNull(socket.getNetworkReport(false))
        socket.close(false)
    }

    private class TestTransport : NetSocket by NetSocketImpl() {
        override fun connect(
            dstName: String,
            dstPort: Int,
            isSecure: Boolean,
        ) = Unit

        override fun doOutput(buffer: ByteBuffer) = Unit
    }
}
