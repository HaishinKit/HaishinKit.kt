package com.haishinkit.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import com.haishinkit.screen.ScreenObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [29])
class SamplePagOverlaysTest {
    @Test fun cancelingAProviderOpenFreesThePendingImportWithoutInsertingIt() {
        val context = RuntimeEnvironment.getApplication()
        val provider = WaitingProvider()
        provider.attachInfo(context, ProviderInfo().apply { authority = "pag-review" })
        ShadowContentResolver.registerProviderInternal("pag-review", provider)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val overlays = SamplePagOverlays(context, scope)
        val callback = AtomicBoolean(false)
        try {
            overlays.load(Uri.parse("content://pag-review/slow.pag"), { _: ScreenObject -> callback.set(true) }, { callback.set(true) })
            assertTrue(provider.opened.await(3, TimeUnit.SECONDS))
            assertTrue(overlays.isLoading)
            assertTrue(overlays.hasObjects)
            overlays.cancelImport()
            assertFalse(overlays.isLoading)
            assertFalse(overlays.hasObjects)
            assertTrue(provider.cancelled.await(3, TimeUnit.SECONDS))
            assertTrue(provider.finished.await(3, TimeUnit.SECONDS))
            assertFalse(callback.get())
            overlays.cancelImport() // Repeated cancellation is harmless.
        } finally {
            scope.cancel()
            provider.release.countDown()
            overlays.clear()
        }
    }

    private class WaitingProvider : ContentProvider() {
        val opened = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)

        override fun onCreate() = true

        // Read-mode ContentResolver requests use this entry point, including cancellation.
        override fun openTypedAssetFile(
            uri: Uri,
            mimeTypeFilter: String,
            opts: Bundle?,
            signal: CancellationSignal?,
        ): AssetFileDescriptor? = openAssetFile(uri, "r", signal)

        override fun openAssetFile(
            uri: Uri,
            mode: String,
            signal: CancellationSignal?,
        ): AssetFileDescriptor? {
            checkNotNull(signal).setOnCancelListener {
                cancelled.countDown()
                release.countDown()
            }
            opened.countDown()
            try {
                while (true) {
                    try {
                        release.await()
                        break
                    } catch (_: InterruptedException) {
                        // A remote provider does not share the caller worker's interrupt.
                    }
                }
                throw FileNotFoundException("Canceled test document")
            } finally {
                finished.countDown()
            }
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String = "application/octet-stream"

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }
}
