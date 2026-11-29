package com.haishinkit.app

import android.net.Uri
import com.haishinkit.screen.WebViewScreenObject

internal data class SampleWebPageSettings(val url: String = "", val html: String = "", val frameRate: Int = 15) {
    val error: Int?
        get() {
            if (frameRate !in 1..30) return R.string.web_page_invalid_rate
            if (url.isNotBlank()) {
                val parsed = Uri.parse(url.trim())
                if (parsed.scheme?.lowercase() !in setOf("http", "https") || parsed.host.isNullOrBlank()) return R.string.web_page_invalid_url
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
)
