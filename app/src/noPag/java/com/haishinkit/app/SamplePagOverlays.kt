package com.haishinkit.app

import android.content.Context
import android.net.Uri
import com.haishinkit.screen.ScreenObject
import kotlinx.coroutines.CoroutineScope

/** Default builds have no PAG binary or module dependency. */
@Suppress("UNUSED_PARAMETER")
internal class SamplePagOverlays(context: Context, scope: CoroutineScope) {
    val isLoading: Boolean get() = false
    val hasObjects: Boolean get() = false

    fun load(
        uri: Uri,
        onReady: (ScreenObject) -> Unit,
        onError: (String) -> Unit,
    ) {
        onError("PAG is not enabled in this build.")
    }

    fun cancelImport() = Unit

    fun setPaused(value: Boolean) = Unit

    fun remove(target: ScreenObject) = Unit

    fun clear() = Unit
}
