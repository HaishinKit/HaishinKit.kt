package com.haishinkit.rtmp

import android.content.Context
import android.util.Size
import android.view.Surface
import com.haishinkit.graphics.PixelTransform
import com.haishinkit.graphics.VideoGravity
import com.haishinkit.graphics.effect.DefaultVideoEffect
import com.haishinkit.graphics.effect.VideoEffect
import com.haishinkit.screen.Screen

internal class AvcTimingTestPixelTransform(override val context: Context) : PixelTransform {
    override var screen: Screen? = null
    override var surface: Surface? = null
    override var imageExtent = Size(0, 0)
    override var videoEffect: VideoEffect = DefaultVideoEffect.shared
    override var videoGravity = VideoGravity.RESIZE_ASPECT
    override var frameRate = 30
    override var backgroundColor = 0
}
