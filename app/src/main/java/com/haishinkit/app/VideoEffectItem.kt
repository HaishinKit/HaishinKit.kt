package com.haishinkit.app

import androidx.annotation.StringRes
import com.haishinkit.graphics.effect.VideoEffect

data class VideoEffectItem(
    @StringRes val nameRes: Int,
    val videoEffect: VideoEffect?,
)
