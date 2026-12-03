package com.haishinkit.vulkan

import com.haishinkit.graphics.effect.VideoEffect
import java.util.concurrent.atomic.AtomicBoolean

/** Display-only Snapdragon GSR v1 spatial upscaler for SDR Vulkan outputs. */
class SgsrVideoEffect(internal val onFailure: () -> Unit = {}) : VideoEffect {
    override val name: String = "sgsr"
    internal val failed = AtomicBoolean(false)

    internal fun fallBack(): Boolean {
        if (!failed.compareAndSet(false, true)) return false
        onFailure()
        return true
    }
}
