package com.haishinkit.app

import com.haishinkit.screen.ScreenObjectContainer
import com.haishinkit.screen.WebViewScreenObject

/** Tracks web pages without traversing a renderer-owned tree across a queued transition. */
internal class SampleWebOverlays {
    private var running = false
    private var groups = emptyMap<String, List<WebViewScreenObject>>()

    // The incoming container has not yet been handed to the renderer.
    fun install(container: ScreenObjectContainer) {
        val replacement =
            container.getChildren().associate { child ->
                child.id to
                    when (child) {
                        is WebViewScreenObject -> listOf(child)
                        is ScreenObjectContainer -> child.findByClass(WebViewScreenObject::class.java)
                        else -> emptyList()
                    }
            }
        groups.values.flatten().forEach { it.stop() }
        groups = replacement
        if (!running) groups.values.flatten().forEach { it.stop() }
    }

    fun start() {
        running = true
        groups.values.flatten().forEach { it.start() }
    }

    fun add(page: WebViewScreenObject) {
        groups = groups + (page.id to listOf(page))
        if (!running) page.stop()
    }

    fun stop() {
        running = false
        groups.values.flatten().forEach { it.stop() }
    }

    fun remove(id: String) {
        groups[id]?.forEach { it.stop() }
        groups = groups - id
    }
}
