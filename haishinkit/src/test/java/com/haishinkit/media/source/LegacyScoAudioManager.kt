package com.haishinkit.media.source

import android.media.AudioManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioManager

/** Client-scoped requests are distinct from the shared, app-visible SCO state flag. */
@Implements(AudioManager::class)
class LegacyScoAudioManager : ShadowAudioManager() {
    var starts = 0
    var stops = 0
    var activeRequests = 0

    @Implementation fun startBluetoothSco() {
        starts++
        activeRequests++
    }

    @Implementation fun stopBluetoothSco() {
        stops++
        activeRequests--
    }
}
