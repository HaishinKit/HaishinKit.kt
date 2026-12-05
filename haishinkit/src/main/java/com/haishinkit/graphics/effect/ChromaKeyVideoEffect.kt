package com.haishinkit.graphics.effect

import com.haishinkit.graphics.glsl.ShaderStage
import com.haishinkit.graphics.glsl.Uniform

/**
 * Keys out a backdrop color on an SDR video layer in the screen compositor.
 *
 * Assign this to the foreground [com.haishinkit.screen.VideoScreenObject.videoEffect].
 * Add the replacement background before the foreground in the same screen or container.
 * The compositor applies this effect in the foreground layer's existing draw pass.
 * To disable keying, assign [DefaultVideoEffect.shared]. Layers using the default effect
 * draw with the default shader, even when another layer using the same video track is keyed.
 *
 * @param keyColor RGB backdrop color in `0xRRGGBB` format. Alpha bits are ignored.
 * @param threshold Chroma distance at or below which the pixel is transparent, in `0..1`.
 * @param softness Width of the transition to full opacity, in `0..1`. Zero gives a hard edge. Positive widths below 0.001 are rounded up.
 */
class ChromaKeyVideoEffect(
    keyColor: Int = 0x00FF00,
    threshold: Float = 0.20f,
    softness: Float = 0.12f,
) : VideoEffect {
    override val name = "chroma-key"

    /** Red component of the backdrop color, normalized to `0..1`. */
    @get:Uniform(binding = 0, shaderStage = ShaderStage.FRAGMENT)
    val keyRed = (keyColor shr 16 and 0xFF) / 255f

    /** Green component of the backdrop color, normalized to `0..1`. */
    @get:Uniform(binding = 1, shaderStage = ShaderStage.FRAGMENT)
    val keyGreen = (keyColor shr 8 and 0xFF) / 255f

    /** Blue component of the backdrop color, normalized to `0..1`. */
    @get:Uniform(binding = 2, shaderStage = ShaderStage.FRAGMENT)
    val keyBlue = (keyColor and 0xFF) / 255f

    /** Chroma distance at or below which the pixel is transparent, in `0..1`. */
    @get:Uniform(binding = 3, shaderStage = ShaderStage.FRAGMENT)
    @Volatile
    var threshold = checkedRange(threshold, "threshold")
        set(value) {
            field = checkedRange(value, "threshold")
        }

    /** Width of the transition to full opacity, in `0..1`. Zero gives a hard edge. */
    @get:Uniform(binding = 4, shaderStage = ShaderStage.FRAGMENT)
    @Volatile
    var softness = checkedRange(softness, "softness")
        set(value) {
            field = checkedRange(value, "softness")
        }

    private fun checkedRange(value: Float, name: String): Float {
        require(value in 0f..1f) { "$name must be in 0..1" }
        return value
    }
}
