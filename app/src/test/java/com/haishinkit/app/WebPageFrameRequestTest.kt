package com.haishinkit.app

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.CountDownLatch

class WebPageFrameRequestTest {
    @Test fun timedOutPendingRequestCannotCommitOnALaterFrame() =
        runBlocking {
            var ran = false
            val request =
                WebPageFrameRequest {
                    ran = true
                    1
                }
            assertNull(request.await(1))
            request.run()
            assertFalse(ran)
        }

    @Test fun alreadyStartedEditReportsItsOutcomeAfterTheDeadline() =
        runBlocking {
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val request =
                WebPageFrameRequest {
                    started.countDown()
                    release.await()
                    42
                }
            val worker = Thread { request.run() }.apply { start() }
            started.await()
            val outcome = async { request.await(10) }
            delay(50)
            assertFalse(outcome.isCompleted)
            release.countDown()
            assertEquals(42, outcome.await())
            worker.join()
        }
}
