package com.haishinkit.app

import com.haishinkit.screen.ScreenObjectContainer
import com.haishinkit.screen.WebViewScreenObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SampleWebOverlaysTest {
    @Test fun pauseAndResumeBeforeQueuedTransitionUseTheIncomingObjects() {
        val lifecycle = SampleWebOverlays()
        lifecycle.start()
        val web = WebViewScreenObject(RuntimeEnvironment.getApplication())
        val incoming = ScreenObjectContainer().apply { addChild(web) }
        lifecycle.install(incoming)
        // The renderer has not applied the transition yet.
        lifecycle.stop()
        assertFalse(web.isRunning)
        lifecycle.start()
        assertTrue(web.isRunning)
        lifecycle.stop()
    }

    @Test fun restoreWhileBackgroundedThenResumeBeforeTransition() {
        val lifecycle = SampleWebOverlays()
        val web = WebViewScreenObject(RuntimeEnvironment.getApplication())
        lifecycle.install(ScreenObjectContainer().apply { addChild(web) })
        assertFalse(web.isRunning)
        lifecycle.start()
        assertTrue(web.isRunning)
        lifecycle.stop()
    }

    @Test fun sceneReplacementAndDeletingGroupsDoNotRestartRetiredPages() {
        val lifecycle = SampleWebOverlays()
        lifecycle.start()
        val old = WebViewScreenObject(RuntimeEnvironment.getApplication())
        lifecycle.install(ScreenObjectContainer().apply { addChild(old) })
        val current = WebViewScreenObject(RuntimeEnvironment.getApplication())
        val group = ScreenObjectContainer("group").apply { addChild(current) }
        lifecycle.install(ScreenObjectContainer().apply { addChild(group) })
        assertFalse(old.isRunning)
        lifecycle.remove(group.id)
        lifecycle.stop()
        lifecycle.start()
        assertFalse(old.isRunning)
        assertFalse(current.isRunning)
    }
}
