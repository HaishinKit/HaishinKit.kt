package com.haishinkit.app

import android.graphics.Bitmap
import android.graphics.Rect
import com.haishinkit.screen.ScreenObjectContainer
import com.haishinkit.screen.ScreenObjectFactory
import com.haishinkit.screen.WebViewScreenObject
import com.haishinkit.screen.scene.SceneFile
import com.haishinkit.screen.scene.ScreenObjectSnapshotFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SampleWebPageSettingsTest {
    @Test fun validatesSourceAndFrameRate() {
        assertNull(SampleWebPageSettings.example.error)
        assertNull(SampleWebPageSettings(url = " https://example.com/overlay ").error)
        assertEquals(R.string.web_page_required, SampleWebPageSettings().error)
        assertEquals(R.string.web_page_invalid_url, SampleWebPageSettings(url = "file:///tmp/page.html").error)
        assertEquals(R.string.web_page_invalid_url, SampleWebPageSettings(url = "https://").error)
        assertEquals(R.string.web_page_invalid_url, SampleWebPageSettings(url = "https://foo bar/overlay").error)
        assertEquals(R.string.web_page_invalid_url, SampleWebPageSettings(url = "https://example.org:nope/").error)
        assertEquals(R.string.web_page_invalid_url, SampleWebPageSettings(url = "https:example.com").error)
        assertEquals(R.string.web_page_invalid_url, SampleWebPageSettings(url = "https:/example.com").error)
        assertEquals(R.string.web_page_invalid_rate, SampleWebPageSettings(html = "text", frameRate = 31).error)
    }

    @Test fun draftSurvivesEditorRemovalWithoutSavingHtmlInABundle() {
        val request = WebPageEditRequest(null, null, SampleWebPageSettings.example, 0)
        val draft = request.draft
        draft.html = "<html>" + "x".repeat(1024 * 1024) + "</html>"
        draft.url = "https://example.com/"
        draft.rate = "24"
        draft.usesHTML = false
        assertSame(draft, request.draft)
        assertEquals(1024 * 1024 + 13, request.draft.html.length)
        assertEquals("24", request.draft.rate)
        assertFalse(request.draft.usesHTML)
    }

    @Test fun webContentBudgetIncludesOtherPagesAndJsonEscaping() {
        val root = ScreenObjectContainer()
        val context = RuntimeEnvironment.getApplication()
        val first = WebViewScreenObject(context).apply { html = "a".repeat(2 * 1024 * 1024) }
        val second = WebViewScreenObject(context).apply { html = "b".repeat(2 * 1024 * 1024) }
        root.addChild(first)
        root.addChild(second)
        val replacement = SampleWebPageSettings(html = "\"".repeat(1024 * 1024))
        assertTrue(SampleWebContentBudget.replacing(root, first, replacement) > SampleWebContentBudget.MAXIMUM_BYTES)
        assertTrue(SampleWebContentBudget.replacing(root, first, SampleWebPageSettings.example) < SampleWebContentBudget.MAXIMUM_BYTES)
        assertTrue(SampleWebContentBudget.bytes(SampleWebPageSettings(html = "あ".repeat(2 * 1024 * 1024))) > SampleWebContentBudget.MAXIMUM_BYTES)
        first.stop()
        second.stop()
    }

    @Test fun editingPreservesGeometryAndCanSwitchFromHtmlToUrlInSceneFiles() {
        val context = RuntimeEnvironment.getApplication()
        val web =
            WebViewScreenObject(context).apply {
                frame = Rect(0, 0, 640, 360)
                layoutMargin.left = 24
                elements = mapOf("future" to "preserved")
            }
        SampleWebPageSettings.example.applyTo(web)
        val root = ScreenObjectContainer().apply { addChild(web) }
        SampleWebPageSettings(url = "https://example.com/overlay", frameRate = 10).applyTo(web)
        val file = SceneFile.read(SceneFile(ScreenObjectSnapshotFactory().create(root)).write())
        val restored = ScreenObjectFactory(context).create(file.snapshot).findById(web.id) as WebViewScreenObject
        assertEquals("", restored.html)
        assertEquals("https://example.com/overlay", restored.url)
        assertEquals(10, restored.frameRate)
        assertEquals("preserved", restored.elements["future"])
        assertEquals(web.frame, restored.frame)
        assertEquals(24, restored.layoutMargin.left)
        assertTrue(file.resources.isEmpty())
        restored.stop()
        web.stop()
    }

    @Test fun sameContentAndRateChangesDoNotResetThePageAndNewPagesFollowLifecycle() {
        val web = WebViewScreenObject(RuntimeEnvironment.getApplication())
        val settings = SampleWebPageSettings.example
        settings.applyTo(web)
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        web.bitmap = bitmap
        settings.copy(frameRate = 10).applyTo(web)
        assertSame(bitmap, web.bitmap)
        val lifecycle = SampleWebOverlays()
        lifecycle.add(web)
        assertFalse(web.isRunning)
        lifecycle.start()
        assertTrue(web.isRunning)
        lifecycle.remove(web.id)
        lifecycle.start()
        assertFalse(web.isRunning)
        web.bitmap = null
    }
}
