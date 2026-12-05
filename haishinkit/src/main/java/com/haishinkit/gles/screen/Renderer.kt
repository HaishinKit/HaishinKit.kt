package com.haishinkit.gles.screen

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLUtils
import com.haishinkit.gles.ShaderLoader
import com.haishinkit.gles.Utils
import com.haishinkit.graphics.DynamicRangeMode
import com.haishinkit.graphics.effect.ChromaKeyVideoEffect
import com.haishinkit.screen.AssetScreenObject
import com.haishinkit.screen.ImageScreenObject
import com.haishinkit.screen.Renderer
import com.haishinkit.screen.ScreenObject
import com.haishinkit.screen.VideoScreenObject
import com.haishinkit.screen.WebViewScreenObject
import javax.microedition.khronos.opengles.GL10

internal class Renderer(
    context: Context,
    private val dynamicRangeMode: DynamicRangeMode = DynamicRangeMode.SDR,
    private val sourceRange: (Int) -> DynamicRangeMode? = { null },
    private val sourceTextureTransform: (Int) -> FloatArray? = { null },
    private val assetTextureTransform: (AssetScreenObject) -> FloatArray? = { null },
) : Renderer {
    private val warnedVideoEffects = mutableSetOf<String>()
    private val shaderLoader by lazy {
        ShaderLoader(context)
    }

    override fun layout(screenObject: ScreenObject) {
        when (screenObject) {
            is VideoScreenObject -> {
                if (screenObject.textureId <= 0) return
                GLES20.glBindTexture(screenObject.target, screenObject.textureId)
                GLES20.glTexParameteri(
                    screenObject.target,
                    GL10.GL_TEXTURE_MIN_FILTER,
                    GLES20.GL_LINEAR,
                )
                GLES20.glTexParameteri(
                    screenObject.target,
                    GL10.GL_TEXTURE_MAG_FILTER,
                    GLES20.GL_LINEAR,
                )
                GLES20.glTexParameteri(
                    screenObject.target,
                    GL10.GL_TEXTURE_WRAP_S,
                    GL10.GL_CLAMP_TO_EDGE,
                )
                GLES20.glTexParameteri(
                    screenObject.target,
                    GL10.GL_TEXTURE_WRAP_T,
                    GL10.GL_CLAMP_TO_EDGE,
                )
            }

            is ImageScreenObject -> {
                val bitmap = screenObject.bitmap ?: return
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, screenObject.textureId)
                Utils.checkGlError("glBindTexture")
                GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                Utils.checkGlError("glPixelStorei")
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
                GLES20.glTexParameteri(
                    screenObject.target,
                    GLES20.GL_TEXTURE_MIN_FILTER,
                    GLES20.GL_LINEAR,
                )
                GLES20.glTexParameteri(
                    screenObject.target,
                    GLES20.GL_TEXTURE_MAG_FILTER,
                    GLES20.GL_LINEAR,
                )
                GLES20.glTexParameteri(
                    screenObject.target,
                    GLES20.GL_TEXTURE_WRAP_S,
                    GLES20.GL_CLAMP_TO_EDGE,
                )
                GLES20.glTexParameteri(
                    screenObject.target,
                    GLES20.GL_TEXTURE_WRAP_T,
                    GLES20.GL_CLAMP_TO_EDGE,
                )
            }
        }
    }

    override fun draw(screenObject: ScreenObject) {
        if (screenObject is VideoScreenObject && screenObject.textureId <= 0) return
        val effect =
            if (dynamicRangeMode == DynamicRangeMode.HLG && screenObject is VideoScreenObject) {
                if (screenObject.videoEffect !is com.haishinkit.graphics.effect.DefaultVideoEffect && warnedVideoEffects.add(screenObject.videoEffect.javaClass.name)) {
                    android.util.Log.w(TAG, "Using the default source-video effect for HLG composition")
                }
                com.haishinkit.graphics.effect.DefaultVideoEffect.shared
            } else {
                screenObject.videoEffect
            }
        val program =
            shaderLoader.getProgram(
                screenObject.target, effect,
                if (dynamicRangeMode == DynamicRangeMode.HLG) {
                    if (screenObject is VideoScreenObject) {
                        if ((if (screenObject is AssetScreenObject) DynamicRangeMode.SDR else sourceRange(screenObject.track)) == DynamicRangeMode.HLG) 2 else 4
                    } else {
                        if (screenObject is ImageScreenObject && screenObject.bitmap?.isPremultiplied == true) 5 else 1
                    }
                } else {
                    0
                },
            ) ?: return
        GLES20.glViewport(
            screenObject.bounds.left,
            screenObject.bounds.top,
            screenObject.bounds.width(),
            screenObject.bounds.height(),
        )
        program.use()
        program.bind(effect)
        val transform =
            if (screenObject is AssetScreenObject) {
                assetTextureTransform(screenObject)
            } else if (dynamicRangeMode == DynamicRangeMode.HLG && screenObject is VideoScreenObject &&
                screenObject.target == android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES && sourceRange(screenObject.track) == DynamicRangeMode.HLG
            ) {
                sourceTextureTransform(screenObject.track)
            } else {
                null
            }
        val webAlpha = dynamicRangeMode == DynamicRangeMode.SDR && screenObject is WebViewScreenObject
        val keyedAlpha = effect is ChromaKeyVideoEffect
        if (webAlpha) {
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        } else if (keyedAlpha) {
            GLES20.glBlendFuncSeparate(
                GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA,
            )
        }
        try {
            program.draw(screenObject, screenObject.getCornerClip(), transform)
        } finally {
            if (webAlpha || keyedAlpha) GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }
    }

    fun release() {
        shaderLoader.release()
        warnedVideoEffects.clear()
    }

    companion object {
        @Suppress("unused")
        private val TAG = Renderer::class.java.simpleName
    }
}
