package com.haishinkit.app

import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.haishinkit.lottie.LottieScreen
import com.haishinkit.screen.ScreenObject
import com.haishinkit.screen.ScreenObjectContainer
import com.haishinkit.screen.TextScreenObject

/** One backing-bitmap budget for portable scenes and newly inserted web pages. */
internal object SampleBitmapLayers {
    const val MAXIMUM_PIXELS = 8_388_608L

    fun pixels(
        type: String,
        width: Long,
        height: Long,
        intrinsicWeb: Boolean,
        lottie: Boolean,
        text: String,
        font: Float,
    ): Long {
        if (type == "testSignal") return 1280L * 720
        if (type != "text" && type != "webView" && !lottie) return 0
        var bitmapWidth = if (type == "webView" && intrinsicWeb) 1280L else width
        var bitmapHeight = if (type == "webView" && intrinsicWeb) 720L else height
        if (type == "text") {
            require(font.isFinite() && font in 0f..4096f) { "Unsupported text size." }
            val paint =
                TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.DEFAULT_BOLD
                    textSize = font
                }
            val availableWidth = width.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()

            @Suppress("DEPRECATION")
            val layout = StaticLayout(text, paint, availableWidth, Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false)
            val measuredWidth = (0 until layout.lineCount).maxOfOrNull { kotlin.math.ceil(layout.getLineWidth(it)).toLong() } ?: 0L
            bitmapWidth = minOf(measuredWidth, availableWidth.toLong()).coerceAtLeast(1)
            bitmapHeight = minOf(layout.height.toLong(), height).coerceAtLeast(1)
        }
        require(bitmapWidth in 1..4096 && bitmapHeight in 1..4096) { "Scene has unsupported bitmap layer dimensions." }
        return bitmapWidth * bitmapHeight
    }

    // Read only geometry/text, never serialize image pixels on the composition thread.
    fun livePixels(root: ScreenObject): Long {
        fun visit(
            node: ScreenObject,
            parentWidth: Long,
            parentHeight: Long,
        ): Long {
            val margin = node.layoutMargin
            val width = if (node.frame.width() > 0) node.frame.width().toLong() else (parentWidth - margin.left - margin.right + node.frame.width()).coerceAtLeast(0)
            val height = if (node.frame.height() > 0) node.frame.height().toLong() else (parentHeight - margin.top - margin.bottom + node.frame.height()).coerceAtLeast(0)
            val text = node as? TextScreenObject
            return pixels(node.type, width, height, node.frame.width() == 0 && node.frame.height() == 0, node is LottieScreen, text?.value.orEmpty(), text?.size ?: 32f) +
                if (node is ScreenObjectContainer) node.getChildren().sumOf { visit(it, width, height) } else 0L
        }
        return visit(root, root.frame.width().toLong(), root.frame.height().toLong())
    }
}
