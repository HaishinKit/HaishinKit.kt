package com.haishinkit.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class LicenseScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun opensCreditAndReturnsToListAndSettings() = verify(false)

    @Test
    @Config(qualifiers = "ja-rJP-w800dp-h360dp-land")
    fun japaneseLandscapeUsesReadableDarkTheme() = verify(true)

    private fun verify(dark: Boolean) {
        var closed = false
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Surface { LicenseScreen(onBack = { closed = true }) }
            }
        }
        val cat = "8-bit Cat — Yaamin Mohamed"
        compose.waitUntil(5_000) { compose.onAllNodesWithText(cat).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(cat).performClick()
        val credit = "Creator: Yaamin Mohamed"
        compose.waitUntil(5_000) { compose.onAllNodesWithText(credit, substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(credit, substring = true).assertIsDisplayed()
        val preview = File("build/license-previews", if (dark) "licenses-ja-dark-landscape.png" else "licenses-en-light-portrait.png")
        preview.parentFile?.mkdirs()
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            preview.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val back = compose.activity.getString(R.string.licenses_back)
        compose.onNodeWithContentDescription(back).performClick()
        compose.onNodeWithText(cat).assertIsDisplayed()
        compose.onNodeWithContentDescription(back).performClick()
        assertTrue(closed)
    }
}
