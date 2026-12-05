package com.haishinkit.sample.pag

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PagInputTest {
    @Test
    fun readsTheEntireFileAtTheLimit() {
        val data = ByteArray(12_000) { (it % 251).toByte() }
        assertArrayEquals(data, readPagBytes(data.inputStream(), data.size))
    }

    @Test
    fun rejectsAnEmptyFile() {
        assertThrows(IllegalArgumentException::class.java) {
            readPagBytes(ByteArray(0).inputStream())
        }
    }

    @Test
    fun rejectsOneByteOverTheLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            readPagBytes(ByteArray(8193).inputStream(), 8192)
        }
    }
}

class PagInputCancellationTest {
    @Test
    fun closeUnblocksAnActiveRead() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val closed = java.util.concurrent.CountDownLatch(1)
        val stream =
            object : java.io.InputStream() {
                override fun read(): Int {
                    entered.countDown()
                    check(closed.await(3, java.util.concurrent.TimeUnit.SECONDS))
                    throw java.io.IOException("closed")
                }

                override fun close() {
                    closed.countDown()
                }
            }
        val source = PagInput({ stream })
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val result = worker.submit<Throwable?> { runCatching { source.readBytes() }.exceptionOrNull() }
            org.junit.Assert.assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS))
            source.close()
            org.junit.Assert.assertTrue(result.get(3, java.util.concurrent.TimeUnit.SECONDS) is java.io.InterruptedIOException)
        } finally {
            source.close()
            worker.shutdownNow()
        }
    }

    @Test
    fun closeWhileOpeningClosesTheReturnedStreamWithoutReadingIt() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val finishOpen = java.util.concurrent.CountDownLatch(1)
        val streamClosed = java.util.concurrent.atomic.AtomicBoolean(false)
        val stream =
            object : java.io.InputStream() {
                override fun read(): Int = error("Cancelled input must not be read")

                override fun close() {
                    streamClosed.set(true)
                }
            }
        val source =
            PagInput({
                entered.countDown()
                check(finishOpen.await(3, java.util.concurrent.TimeUnit.SECONDS))
                stream
            })
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val result = worker.submit<Throwable?> { runCatching { source.readBytes() }.exceptionOrNull() }
            org.junit.Assert.assertTrue(entered.await(3, java.util.concurrent.TimeUnit.SECONDS))
            source.close()
            finishOpen.countDown()
            org.junit.Assert.assertTrue(result.get(3, java.util.concurrent.TimeUnit.SECONDS) is java.io.InterruptedIOException)
            org.junit.Assert.assertTrue(streamClosed.get())
        } finally {
            finishOpen.countDown()
            source.close()
            worker.shutdownNow()
        }
    }
}
