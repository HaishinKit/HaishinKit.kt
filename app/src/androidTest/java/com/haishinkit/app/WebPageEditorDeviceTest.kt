package com.haishinkit.app

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.haishinkit.screen.Screen
import com.haishinkit.screen.WebViewScreenObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebPageEditorDeviceTest {
    @Test fun addsAndEditsOnTheCompositorAndTracksPauseResume() =
        runBlocking {
            val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
            val previous = Preference.shared
            val previousHdr = HdrPreference.selected(application)
            val previousFactory = Screen.factory
            val store = ViewModelStore()
            withContext(Dispatchers.Main) {
                Preference.shared = Preference("rtmp://127.0.0.1/live", "test")
                HdrPreference.save(application, HdrSettings())
                Screen.factory = { Screen.createOpenGL(it) }
                try {
                    val model = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(application))[CameraViewModel::class.java]
                    val request = model.newWebPage(Offset(200f, 200f))
                    model.applyWebPage(request, request.initial).getOrThrow()
                    val web = model.screenObjectDragController.focusedObject as WebViewScreenObject
                    val editing = model.editWebPage(web).getOrThrow()
                    assertEquals(SampleWebPageSettings.example.html, editing.initial.html)
                    assertFalse(web.isRunning) // Added before the activity starts its media lifecycle.
                    val previousFrame = web.frame
                    model.applyWebPage(editing, SampleWebPageSettings(url = "https://example.com/overlay", frameRate = 10)).getOrThrow()
                    val edited = model.editWebPage(web).getOrThrow()
                    assertSame(web, edited.target)
                    assertEquals("", edited.initial.html)
                    assertEquals("https://example.com/overlay", edited.initial.url)
                    assertEquals(10, edited.initial.frameRate)
                    assertEquals(previousFrame, web.frame)
                    val rejected = model.applyWebPage(edited, SampleWebPageSettings(html = "x".repeat(4 * 1024 * 1024)))
                    assertTrue(rejected.isFailure)
                    assertEquals(edited.initial, model.editWebPage(web).getOrThrow().initial)
                    model.removeFocusedScreenObject()
                    assertFalse(web.isRunning)
                } finally {
                    store.clear()
                    Screen.factory = previousFactory
                    Preference.shared = previous
                    HdrPreference.save(application, previousHdr)
                }
            }
        }
}
