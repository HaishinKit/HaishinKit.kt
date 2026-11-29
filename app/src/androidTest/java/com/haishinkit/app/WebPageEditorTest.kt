package com.haishinkit.app

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

@RunWith(androidx.test.ext.junit.runners.AndroidJUnit4::class)
class WebPageEditorTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun urlValidationAndApplyingClearsInactiveHtml() = verify(false)

    @Test
    fun japaneseDarkLandscapeSupportsHtmlAndScrolling() = verify(true)

    @Test fun draftRemainsWhenEditorLeavesCompositionForPictureInPicture() {
        val draft = WebPageEditorDraft(SampleWebPageSettings.example)
        val visible = mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                if (visible.value) ScreenObjectWebPageEditor(draft, false, null, {}, {})
            }
        }
        val html = "<html><body>Unsaved draft</body></html>"
        compose.onNode(hasSetTextAction() and hasText("HTML")).performScrollTo().performTextReplacement(html)
        compose.runOnIdle { visible.value = false }
        compose.waitForIdle()
        compose.runOnIdle { visible.value = true }
        compose.onNode(hasSetTextAction() and hasText("HTML")).assertExists()
        assertEquals(html, draft.html)
    }

    @Suppress("DEPRECATION")
    private fun verify(dark: Boolean) {
        var applied: SampleWebPageSettings? = null
        val draft = WebPageEditorDraft(SampleWebPageSettings.example)
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        }
        compose.activityRule.scenario.onActivity { it.requestedOrientation = if (dark) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        compose.waitUntil(5000) { compose.activity.resources.configuration.orientation == if (dark) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT }
        val configuration = Configuration(compose.activity.resources.configuration).apply { setLocale(if (dark) Locale.JAPAN else Locale.ENGLISH) }
        val previous = Configuration(compose.activity.resources.configuration)
        // Dialogs create their own window context; change resources only inside this test process.
        compose.activity.resources.updateConfiguration(configuration, compose.activity.resources.displayMetrics)
        try {
            val context = compose.activity.createConfigurationContext(configuration)
            compose.setContent {
                CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides configuration) {
                    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                        ScreenObjectWebPageEditor(draft, false, null, { applied = it }, {})
                    }
                }
            }
            val apply = context.getString(R.string.web_page_apply)
            compose.onNodeWithText(apply).assertIsEnabled()
            if (!dark) {
                compose.onNodeWithText("URL", useUnmergedTree = true).performClick()
                compose.onNodeWithText(apply).assertIsNotEnabled()
                compose.onNodeWithText(context.getString(R.string.web_page_url)).performScrollTo().performTextReplacement("file:///bad")
                compose.onNodeWithText(apply).assertIsNotEnabled()
                compose.onNodeWithText(context.getString(R.string.web_page_url)).performTextReplacement("https://example.com/overlay")
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.isRoot()).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(androidx.test.espresso.action.ViewActions.closeSoftKeyboard())
                compose.onNodeWithText(apply).assertIsEnabled().performClick()
                assertEquals("", applied?.html)
            } else {
                compose.onNodeWithText(context.getString(R.string.web_page_edit)).assertExists()
                val html = "<html><body>配信テスト</body></html>"
                compose.onNode(hasSetTextAction() and hasText("HTML")).performScrollTo().performTextReplacement(html)
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.isRoot()).inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).perform(androidx.test.espresso.action.ViewActions.closeSoftKeyboard())
                compose.onNodeWithText(apply).performClick()
                assertEquals(html, applied?.html)
            }
            assertNotNull(applied)
            val preview = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, if (dark) "web-page-ja-dark-landscape.png" else "web-page-en-light-portrait.png")
            preview.parentFile?.mkdirs()
            val image = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            preview.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            compose.activity.resources.updateConfiguration(previous, compose.activity.resources.displayMetrics)
        }
    }
}
