package com.haishinkit.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LicenseCatalogTest {
    @Test fun pagNoticesFollowTheOptionalModuleAndAreReadableOffline() {
        val assets = RuntimeEnvironment.getApplication().assets
        val entries = loadLicenseCatalog(assets).filter { it.path.startsWith("licenses/libpag") || it.path == "licenses/haishinkit-pag.txt" }
        if (!BuildConfig.PAG_AVAILABLE) {
            assertTrue(entries.isEmpty())
            return
        }
        val required =
            listOf(
                "haishinkit-pag.txt", "libpag.txt", "libpag-tgfx.txt", "libpag-ReLinker.txt", "libpag-ExifInterface.txt", "libpag-build-scope.txt",
                "libpag-freetype-pcfutil.txt", "libpag-freetype-BDF.txt", "libpag-freetype-PCF.txt", "libpag-freetype-fthash.txt", "libpag-freetype-FTL.txt", "libpag-libpng.txt", "libpag-zlib.txt",
                "libpag-concurrentqueue.txt", "libpag-libyuv-PATENTS.txt",
            )
        required.forEach { name ->
            val entry = entries.single { it.path == "licenses/$name" }
            assertTrue(assets.open(entry.path).bufferedReader().use { it.readText() }.isNotBlank())
        }
        assertTrue(assets.open("licenses/libpag.txt").bufferedReader().use { it.readText() }.contains("Copyright (C) 2025 Tencent"))
        assertTrue(assets.open("licenses/libpag-ReLinker.txt").bufferedReader().use { it.readText() }.contains("Keepsafe Software Inc."))
        assertTrue(assets.open("licenses/libpag-tgfx.txt").bufferedReader().use { it.readText() }.contains("Copyright 2018 Google Inc."))
        assertTrue(assets.open("licenses/haishinkit-pag.txt").bufferedReader().use { it.readText() }.contains("shogo4405"))
        val hashNotice = assets.open("licenses/libpag-freetype-fthash.txt").bufferedReader().use { it.readText() }
        assertTrue(hashNotice.contains("Computing Research Labs, New Mexico State University"))
        assertTrue(hashNotice.contains("Francesco Zappa Nardelli"))
        assertTrue(hashNotice.contains("Permission is hereby granted"))
        assertFalse(hashNotice.contains("#include"))
        val pcfNotice = assets.open("licenses/libpag-freetype-pcfutil.txt").bufferedReader().use { it.readText() }
        assertTrue(pcfNotice.contains("The Open Group"))
        assertTrue(pcfNotice.contains("Permission to use, copy, modify"))
        assertFalse(pcfNotice.contains("#include"))
        assertTrue(assets.open("licenses/libpag-build-scope.txt").bufferedReader().use { it.readText() }.contains("This software is based in part on the work of the FreeType Team."))
    }

    @Test
    fun binaryDistributionIncludesOfflineGsrNoticeInLicenseCatalog() {
        val assets = RuntimeEnvironment.getApplication().assets
        val entry = loadLicenseCatalog(assets).single { it.path == "licenses/Snapdragon-GSR-v1.txt" }
        val notice = assets.open(entry.path).bufferedReader().use { it.readText() }
        assertTrue(notice.contains("Copyright (c) 2025, Qualcomm Innovation Center"))
        assertTrue(notice.contains("Copyright (c) 2023, Qualcomm Innovation Center"))
        assertTrue(notice.contains("Redistributions in binary form must reproduce"))
        assertTrue(notice.contains("SPDX-License-Identifier: BSD-3-Clause"))
        assertTrue(notice.contains("POSSIBILITY OF SUCH DAMAGE"))
    }

    @Test fun catCreditAndFullTermsAreAvailableOffline() {
        val assets = RuntimeEnvironment.getApplication().assets
        val entries = loadLicenseCatalog(assets)
        assertEquals(entries.size, entries.map { it.path }.distinct().size)
        val cat = entries.single { it.path == "licenses/8-bit-cat.txt" }
        val text = assets.open(cat.path).bufferedReader().use { it.readText() }
        assertTrue(text.contains("Yaamin Mohamed"))
        assertTrue(text.contains("https://lottiefiles.com/free-animation/8-bit-cat-BSlQH8qg6q"))
        assertTrue(text.contains("Permission is hereby granted"))
        assertTrue(text.contains("FILES ARE PROVIDED"))
        assertTrue(entries.any { it.title == "Lottie for Android" })
        assertTrue(entries.any { it.title == "HaishinKit" })
    }

    @Test fun catResourceDecodesAndChangesPose() {
        val context = RuntimeEnvironment.getApplication()
        val result = context.resources.openRawResource(R.raw.eight_bit_cat).use { LottieCompositionFactory.fromJsonInputStreamSync(it, null) }
        assertNotNull(result.value)
        val drawable = LottieDrawable()
        drawable.composition = result.value
        drawable.setBounds(0, 0, 200, 200)

        fun render(progress: Float): IntArray {
            drawable.progress = progress
            val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            drawable.draw(Canvas(bitmap))
            return IntArray(200 * 200).also { bitmap.getPixels(it, 0, 200, 0, 0, 200, 200) }
        }
        val first = render(0f)
        val next = render(0.15f)
        assertTrue(first.any { it ushr 24 != 0 })
        assertFalse(first.contentEquals(next))
    }
}
