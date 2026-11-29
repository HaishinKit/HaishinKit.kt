package com.haishinkit.app

import com.haishinkit.screen.ScreenObject
import com.haishinkit.screen.ScreenObjectContainer
import com.haishinkit.screen.WebViewScreenObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Reject web content that alone exceeds the scene JSON limit, without encoding bitmaps. */
internal object SampleWebContentBudget {
    const val MAXIMUM_BYTES = 4 * 1024 * 1024L

    fun bytes(settings: SampleWebPageSettings): Long =
        buildJsonObject {
            put("url", settings.url.trim())
            put("html", settings.html)
        }.toString().toByteArray(Charsets.UTF_8).size.toLong()

    fun replacing(
        root: ScreenObject,
        target: WebViewScreenObject?,
        settings: SampleWebPageSettings,
    ): Long {
        fun visit(node: ScreenObject): Long {
            val own = if (node is WebViewScreenObject && node !== target) bytes(SampleWebPageSettings(node.url, node.html, node.frameRate)) else 0L
            return own + if (node is ScreenObjectContainer) node.getChildren().sumOf(::visit) else 0L
        }
        return bytes(settings) + visit(root)
    }
}
