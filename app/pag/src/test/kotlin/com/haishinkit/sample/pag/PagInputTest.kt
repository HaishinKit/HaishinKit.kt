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
