package com.haishinkit.metrics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class FrameTrackerTest {
    @Test(timeout = 10_000)
    fun clearWaitsForAnActiveStatisticsIteration() {
        val tracker = FrameTracker()
        tracker.track(FrameTracker.TYPE_AUDIO, 0)
        val iterating = CountDownLatch(1)
        val release = CountDownLatch(1)
        val clearingThread = AtomicReference<Thread>()
        // Pause a real average() iterator so reset deterministically overlaps the same read.
        val timestamps =
            object : ArrayList<Long>() {
                override fun iterator(): MutableIterator<Long> {
                    val iterator = super.iterator()
                    iterating.countDown()
                    check(release.await(3, TimeUnit.SECONDS))
                    return iterator
                }
            }.apply { add(0) }
        val frame = FrameTracker::class.java.getDeclaredField("audio").apply { isAccessible = true }.get(tracker)
        frame.javaClass.getDeclaredField("timestamps").apply { isAccessible = true }.set(frame, timestamps)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val tracking = executor.submit { tracker.track(FrameTracker.TYPE_AUDIO, 1001) }
            assertTrue(iterating.await(3, TimeUnit.SECONDS))
            val clearing =
                executor.submit {
                    clearingThread.set(Thread.currentThread())
                    tracker.clear()
                }
            try {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                var blockedInReset = false
                while (!clearing.isDone && System.nanoTime() < deadline) {
                    val thread = clearingThread.get()
                    blockedInReset = thread?.state == Thread.State.BLOCKED &&
                        thread.stackTrace.any {
                            it.className == "com.haishinkit.metrics.FrameTracker\$Frame" && it.methodName == "clear"
                        }
                    if (blockedInReset) break
                    Thread.sleep(1)
                }
                assertFalse("Reset must not finish during statistics calculation", clearing.isDone)
                assertTrue("Reset worker must reach the guarded Frame.clear before release", blockedInReset)
            } finally {
                release.countDown()
            }
            tracking.get(3, TimeUnit.SECONDS)
            clearing.get(3, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }
}
