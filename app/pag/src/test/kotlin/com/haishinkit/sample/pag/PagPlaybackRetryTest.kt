package com.haishinkit.sample.pag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PagPlaybackRetryTest {
    @Test
    fun playbackRecoversAfterTheNativeCooldownInsteadOfStoppingOnTheFirstMiss() {
        val retry = PagPlaybackRetry()
        var attempts = 0
        assertFalse(
            retry.decode(0) {
                attempts++
                false
            },
        )
        assertFalse(
            retry.decode(84) {
                attempts++
                false
            },
        )
        assertTrue(
            retry.decode(168) {
                attempts++
                true
            },
        )
        assertEquals(3, attempts)
        // A later failure gets a fresh window after recovery.
        assertFalse(retry.decode(10_000) { false })
    }

    @Test
    fun sustainedFailureEventuallyStopsPlayback() {
        val retry = PagPlaybackRetry()
        assertFalse(retry.decode(0) { false })
        assertFalse(retry.decode(4_999) { false })
        assertThrows(IllegalStateException::class.java) { retry.decode(5_000) { false } }
    }

    @Test
    fun pausingDoesNotConsumeTheFailureWindow() {
        val retry = PagPlaybackRetry()
        assertFalse(retry.decode(0) { false })
        retry.reset()
        assertFalse(retry.decode(60_000) { false })
        assertTrue(retry.decode(60_168) { true })
    }
}
