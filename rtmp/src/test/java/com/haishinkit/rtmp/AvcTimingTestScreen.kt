package com.haishinkit.rtmp

import android.content.Context
import android.graphics.Bitmap
import com.haishinkit.media.source.VideoSource
import com.haishinkit.screen.Screen
import com.haishinkit.screen.ScreenObject

internal class AvcTimingTestScreen(context: Context) : Screen(context) {
    override fun readPixels(lambda: (Bitmap?) -> Unit) {}

    override fun bind(screenObject: ScreenObject) {}

    override fun unbind(screenObject: ScreenObject) {}

    override fun attachVideo(
        track: Int,
        video: VideoSource?,
    ) {}
}
