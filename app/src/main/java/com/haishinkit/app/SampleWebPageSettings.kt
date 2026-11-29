package com.haishinkit.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.haishinkit.screen.WebViewScreenObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class SampleWebPageSettings(val url: String = "", val html: String = "", val frameRate: Int = 15) {
    val error: Int?
        get() {
            if (frameRate !in 1..30) return R.string.web_page_invalid_rate
            if (url.isNotBlank()) {
                val address = url.trim()
                if ((!address.startsWith("https://", true) && !address.startsWith("http://", true)) || address.toHttpUrlOrNull() == null) return R.string.web_page_invalid_url
            } else if (html.isBlank()) {
                return R.string.web_page_required
            }
            return null
        }

    // Call on the composition thread. Assigning unchanged content must not reload the page.
    fun applyTo(target: WebViewScreenObject) {
        require(error == null)
        val address = url.trim()
        if (target.url != address) target.url = address
        if (target.html != html) target.html = html
        target.frameRate = frameRate
    }

    companion object {
        val example =
            SampleWebPageSettings(
                html =
                    """
                    <html><meta name="viewport" content="width=device-width,initial-scale=1"><body style="margin:0;background:#182632;color:white;font-family:system-ui;display:grid;place-items:center;height:100vh"><div style="text-align:center"><h1>HaishinKit</h1><p id="clock"></p></div><script>function tick(){document.getElementById('clock').textContent=new Date().toLocaleTimeString()}tick();setInterval(tick,1000)</script></body></html>
                    """.trimIndent(),
            )
    }
}

internal data class WebPageEditRequest(
    val target: WebViewScreenObject?,
    val position: androidx.compose.ui.geometry.Offset?,
    val initial: SampleWebPageSettings,
    val generation: Int,
    val draft: WebPageEditorDraft = WebPageEditorDraft(initial),
)

// Kept in the edit request, never in an Activity saved-state Bundle.
internal class WebPageEditorDraft(initial: SampleWebPageSettings) {
    var url by mutableStateOf(initial.url)
    var html by mutableStateOf(initial.html)
    var rate by mutableStateOf(initial.frameRate.toString())
    var usesHTML by mutableStateOf(initial.html.isNotEmpty())
}
