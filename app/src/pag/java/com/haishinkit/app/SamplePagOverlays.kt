package com.haishinkit.app

import android.content.Context
import android.graphics.Rect
import android.net.Uri
import android.os.CancellationSignal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.haishinkit.pag.PagScreenObject
import com.haishinkit.screen.ScreenObject
import com.haishinkit.screen.ScreenObjectContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Main-thread owner of PAG objects; callbacks are dispatched from the decoder worker. */
internal class SamplePagOverlays(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    val isLoading: Boolean get() = pending != null
    val hasObjects: Boolean get() = objects.isNotEmpty()

    private val objects = mutableStateListOf<PagScreenObject>()
    private var pending by mutableStateOf<PagScreenObject?>(null)
    private var paused = true

    fun load(
        uri: Uri,
        onReady: (ScreenObject) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (pending != null) {
            onError(context.getString(R.string.pag_loading))
            return
        }
        val cancellation = CancellationSignal()
        lateinit var candidate: PagScreenObject
        candidate =
            PagScreenObject(
                openDocument = {
                    val descriptor = checkNotNull(context.contentResolver.openAssetFileDescriptor(uri, "r", cancellation)) { "Cannot open the selected PAG file." }
                    try {
                        descriptor.createInputStream()
                    } catch (error: Exception) {
                        descriptor.close()
                        throw error
                    }
                },
                cancelOpen = cancellation::cancel,
                onReady = { width, height ->
                    scope.launch {
                        if (candidate in objects && pending === candidate) {
                            pending = null
                            candidate.frame = Rect(0, 0, width, height)
                            candidate.setPaused(paused)
                            onReady(candidate)
                        }
                    }
                },
                onError = { error ->
                    scope.launch {
                        if (candidate in objects) {
                            if (pending === candidate) {
                                pending = null
                                objects.remove(candidate)
                            }
                            android.util.Log.w("SamplePAG", "PAG import or playback failed", error)
                            onError(context.getString(R.string.pag_load_failed))
                        }
                    }
                },
            )
        objects.add(candidate)
        pending = candidate
        candidate.setPaused(paused)
        candidate.playAnimation()
    }

    fun cancelImport() {
        pending?.let(::remove)
    }

    fun setPaused(value: Boolean) {
        paused = value
        objects.forEach { it.setPaused(value) }
    }

    fun remove(target: ScreenObject) {
        if (target is ScreenObjectContainer) target.getChildren().forEach(::remove)
        if (target is PagScreenObject && objects.remove(target)) {
            if (pending === target) pending = null
            target.close()
        }
    }

    fun clear() {
        objects.forEach { it.close() }
        objects.clear()
        pending = null
    }
}
