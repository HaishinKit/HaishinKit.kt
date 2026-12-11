package com.haishinkit.app

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.haishinkit.lottie.LottieScreen
import com.haishinkit.screen.AssetScreenObject
import com.haishinkit.screen.EdgeInsets
import com.haishinkit.screen.ImageScreenObject
import com.haishinkit.screen.ScreenObjectContainer
import com.haishinkit.screen.TextScreenObject
import com.haishinkit.screen.VideoScreenObject
import com.haishinkit.screen.scene.SceneFile
import com.haishinkit.screen.scene.ScreenObjectSnapshot
import com.haishinkit.screen.scene.ScreenObjectSnapshotFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [29])
class SampleSceneFilesTest {
    @Test fun sharedMediaCannotBypassTheSampleLogicalBudget() {
        val context = RuntimeEnvironment.getApplication()
        val shared = ByteArray(1024 * 1024)
        val scene = SceneFile(root(emptyList()), (0..32).associate { "alias$it.bin" to shared })
        val file = java.io.File(context.cacheDir, "shared-budget.scene")
        file.writeBytes(scene.write())
        try {
            val error = assertThrows(IllegalArgumentException::class.java) { SampleSceneFiles(context).read(Uri.fromFile(file)) }
            org.junit.Assert.assertTrue(error.message.orEmpty().contains("caller budget"))
        } finally {
            file.delete()
        }
    }

    @Test fun pagDocumentsAreNotSilentlySavedAsUnrestorableObjects() {
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val nested =
            ScreenObjectContainer().apply {
                addChild(
                    object : ImageScreenObject() {
                        override val type = "pag"
                    },
                )
            }
        val root = ScreenObjectContainer().apply { addChild(nested) }
        try {
            val error = assertThrows(PagScenePersistenceException::class.java) { store.capture(root) }
            org.junit.Assert.assertTrue(error.message.orEmpty().contains("PAG"))
        } finally {
            store.close()
        }
    }

    @Test fun rejectsRightsInsteadOfSilentlyDiscardingThem() {
        val store = SampleSceneFiles(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        val ledgers = listOf(
            com.haishinkit.screen.scene.SceneRights(listOf(com.haishinkit.screen.scene.SceneAssetRights("background"))),
            com.haishinkit.screen.scene.SceneRights(scene = com.haishinkit.screen.scene.SceneAttribution(creators = listOf("Author")))
        )
        ledgers.forEach { rights ->
            val file = SceneFile(root(emptyList()), rights = rights)
            assertThrows(IllegalArgumentException::class.java) { store.prepare(file) }
        }
        store.close()
    }

    @Test fun portableFileRestoresTextImageAndLayoutAndCanBeSavedAgain() {
        val context = RuntimeEnvironment.getApplication()
        val pixels = ByteArrayOutputStream()
        Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.GREEN)
            compress(Bitmap.CompressFormat.PNG, 100, pixels)
            recycle()
        }
        val image = node("image", "image", mapOf("source" to "media/logo.png"))
        val text = node("text", "title", mapOf("value" to "My scene", "fontSize" to "42.0"))
        val original = SceneFile(root(listOf(image, text)), mapOf("logo.png" to pixels.toByteArray()))
        val store = SampleSceneFiles(context)
        val loaded = store.prepare(SceneFile.read(original.write()))
        try {
            val objects = store.create(loaded)
            assertEquals(listOf("image", "title"), objects.getChildren().map { it.id })
            assertEquals("My scene", (objects.getChildren()[1] as TextScreenObject).value)
            assertEquals(42f, (objects.getChildren()[1] as TextScreenObject).size)
            assertEquals(8, (objects.getChildren()[0] as ImageScreenObject).bitmap!!.width)
            store.install(loaded)
            objects.frame = Rect(0, 0, 1280, 720)
            val resaved = SceneFile.read(store.encode(ScreenObjectSnapshotFactory().create(objects)))
            assertEquals("media/logo.png", resaved.snapshot.children[0].elements["source"])
            assertArrayEquals(pixels.toByteArray(), resaved.resources.getValue("logo.png"))
            assertEquals(text.layoutMargin, resaved.snapshot.children[1].layoutMargin)
        } finally {
            store.close()
            loaded.directory.deleteRecursively()
        }
    }

    @Test fun testSignalRestoresWithoutAResourceAndCanBeExportedAgain() {
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val file = SceneFile(root(listOf(node("testSignal", "signal", mapOf("frameRate" to "60", "name" to "共通の信号")))))
        val loaded = store.prepare(file)
        try {
            val objects = store.create(loaded)
            val signal = objects.findById("signal") as com.haishinkit.screen.TestSignalScreenObject
            assertEquals(60, signal.frameRate)
            store.install(loaded)
            val resaved = SceneFile.read(store.encode(ScreenObjectSnapshotFactory().create(objects)))
            assertEquals("testSignal", resaved.snapshot.children.single().type)
            assertEquals("60", resaved.snapshot.children.single().elements["frameRate"])
            assertEquals("共通の信号", resaved.snapshot.children.single().elements["name"])
            assertEquals(0, resaved.resources.size)
        } finally {
            store.close()
            loaded.directory.deleteRecursively()
        }
    }

    @Test fun testSignalAdmissionCountsNativeBuffersEvenForTinyLayers() {
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val layers = (0..9).map { node("testSignal", "signal-$it", mapOf("frameRate" to "30")).copy(size = ScreenObjectSnapshot.Size(1, 1)) }
        try {
            assertThrows(IllegalArgumentException::class.java) { store.prepare(SceneFile(root(layers))) }
        } finally {
            store.close()
        }
    }

    @Test fun unsupportedObjectsAndResourcesSurviveAnEditRoundtrip() {
        val opaque = node("future", "future", mapOf("custom" to "retained"))
        val file = SceneFile(root(listOf(opaque)), mapOf("future.bin" to byteArrayOf(1, 2)))
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val loaded = store.prepare(file)
        try {
            val objects = store.create(loaded).apply { frame = Rect(0, 0, 1280, 720) }
            assertFalse(objects.getChildren().single().isVisible)
            store.install(loaded)
            val saved = SceneFile.read(store.encode(ScreenObjectSnapshotFactory().create(objects)))
            assertEquals(opaque, saved.snapshot.children.single())
            assertArrayEquals(byteArrayOf(1, 2), saved.resources["future.bin"])
        } finally {
            store.close()
        }
    }

    @Test fun animationCanBeRestoredAndSavedWithoutAnAndroidResourceId() {
        val json = """{"v":"5.7.4","fr":30,"ip":0,"op":60,"w":100,"h":100,"nm":"Test","ddd":0,"assets":[],"layers":[]}""".toByteArray()
        val asset = node("asset", "animation", mapOf("format" to "lottie", "source" to "media/animation.json"))
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val loaded = store.prepare(SceneFile(root(listOf(asset)), mapOf("animation.json" to json)))
        val objects = store.create(loaded).apply { frame = Rect(0, 0, 1280, 720) }
        val animation = objects.getChildren().single() as LottieScreen
        try {
            store.install(loaded)
            val saved = SceneFile.read(store.encode(ScreenObjectSnapshotFactory().create(objects)))
            val restored = saved.snapshot.children.single()
            assertEquals("asset", restored.type)
            assertEquals("lottie", restored.elements["format"])
            assertArrayEquals(json, saved.resources.getValue(restored.elements.getValue("source").removePrefix("media/")))
        } finally {
            animation.cancelAnimation()
            store.close()
        }
    }

    @Test fun invalidImportDoesNotReplaceInstalledResources() {
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val good = store.prepare(SceneFile(root(emptyList()), mapOf("keep.bin" to byteArrayOf(3))))
        store.install(good)
        try {
            assertThrows(IllegalArgumentException::class.java) { store.prepare(SceneFile(root(listOf(node("text", "same"), node("text", "same"))))) }
            assertThrows(IllegalArgumentException::class.java) { store.prepare(SceneFile(root(emptyList()).copy(size = ScreenObjectSnapshot.Size(0, 0)))) }
            assertArrayEquals(byteArrayOf(3), SceneFile.read(store.encode(root(listOf(node("future", "opaque"))))).resources["keep.bin"])
        } finally {
            store.close()
        }
    }

    @Test fun draggedPositionSurvivesPortableSaveWithoutMutatingTheLiveObject() {
        val root = ScreenObjectContainer().apply { frame = Rect(0, 0, 1000, 1000) }
        val text =
            TextScreenObject().apply {
                value = "Moved"
                frame = Rect(0, 0, 100, 60)
                bounds.set(10, 20, 110, 80)
            }
        root.addChild(text)
        val editor = ScreenObjectDragController(root, listOf(text))
        editor.begin(Offset(30f, 40f), IntSize(1000, 1000))
        editor.move(Offset(130f, 140f), IntSize(1000, 1000))
        val before = Rect(text.frame)
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val loaded = store.prepare(SceneFile.read(store.encode(store.capture(root))))
        try {
            val restored = store.create(loaded).getChildren().single()
            assertEquals(110, restored.layoutMargin.left)
            assertEquals(120, restored.layoutMargin.top)
            assertEquals(before.width(), restored.frame.width())
            assertEquals(before, text.frame)
        } finally {
            loaded.directory.deleteRecursively()
            store.close()
        }
    }

    @Test fun deletedPackagedImageIsNotIncludedInExport() {
        val pixels = ByteArrayOutputStream()
        Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
            compress(Bitmap.CompressFormat.PNG, 100, pixels)
            recycle()
        }
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val loaded = store.prepare(SceneFile(root(listOf(node("image", "logo", mapOf("source" to "media/private.png")))), mapOf("private.png" to pixels.toByteArray())))
        try {
            val objects = store.create(loaded)
            store.install(loaded)
            objects.removeChild(objects.getChildren().single())
            assertEquals(emptySet<String>(), SceneFile.read(store.encode(store.capture(objects))).resources.keys)
        } finally {
            store.close()
        }
    }

    @Test fun oversizedAnimationAndAggregateBitmapLayersAreRejectedBeforeInstallation() {
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val animation = node("asset", "animation", mapOf("format" to "lottie", "source" to "media/a.json")).copy(size = ScreenObjectSnapshot.Size(8192, 8192))
        assertThrows(IllegalArgumentException::class.java) { store.prepare(SceneFile(root(listOf(animation)), mapOf("a.json" to byteArrayOf()))) }
        val text = node("text", "large", mapOf("value" to "Invalid", "fontSize" to "NaN"))
        assertThrows(IllegalArgumentException::class.java) { store.prepare(SceneFile(root(listOf(text)))) }
        store.close()
    }

    @Test fun compressedOversizedArchiveIsRejectedOnRead() {
        val context = RuntimeEnvironment.getApplication()
        val file = java.io.File(context.cacheDir, "oversized.scene")
        file.writeBytes(SceneFile(root(emptyList()), mapOf("large.bin" to ByteArray(33 * 1024 * 1024))).write())
        try {
            assertThrows(IllegalArgumentException::class.java) { SampleSceneFiles(context).read(Uri.fromFile(file)) }
        } finally {
            file.delete()
        }
    }

    @Test fun defaultCameraWrapperRemainsBackgroundAfterRestore() {
        val video = VideoScreenObject().apply { track = 0 }
        val background = ScreenObjectContainer().apply { addChild(video) }
        val mixedGroup =
            ScreenObjectContainer().apply {
                addChild(VideoScreenObject())
                addChild(TextScreenObject().apply { value = "Group label" })
            }
        val root =
            ScreenObjectContainer().apply {
                frame = Rect(0, 0, 1280, 720)
                addChild(background)
                addChild(mixedGroup)
            }
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val loaded = store.prepare(SceneFile.read(store.encode(store.capture(root))))
        try {
            val restored = store.create(loaded)
            val editable = store.editableObjects(restored)
            assertEquals(listOf(mixedGroup.id), editable.map { it.id })
            restored.getChildren().first().bounds.set(0, 0, 1280, 720)
            val controller = ScreenObjectDragController(restored, editable)
            assertFalse(controller.begin(Offset(1000f, 600f), IntSize(1280, 720)))
        } finally {
            loaded.directory.deleteRecursively()
            store.close()
        }
    }

    @Test fun opaqueImageDescendantsRemainPortableAndUnchanged() {
        val child = node("image", "hidden-image", mapOf("source" to "media/opaque.bin"))
        val opaque = node("future", "future").copy(children = listOf(child))
        val file = SceneFile(root(listOf(opaque)), mapOf("opaque.bin" to byteArrayOf(1, 2, 3)))
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val loaded = store.prepare(SceneFile.read(file.write()))
        try {
            val restored = store.create(loaded)
            store.install(loaded)
            val saved = SceneFile.read(store.encode(store.capture(restored)))
            assertEquals(opaque, saved.snapshot.children.single())
            assertArrayEquals(byteArrayOf(1, 2, 3), saved.resources["opaque.bin"])
        } finally {
            store.close()
        }
    }

    @Test fun multipleShortAutoSizedLabelsCanBeSavedAndOpened() {
        val root = ScreenObjectContainer().apply { frame = Rect(0, 0, 1280, 720) }
        repeat(20) { index ->
            root.addChild(
                TextScreenObject().apply {
                    value = "Label $index"
                    layoutMargin.set(20, 20 + index * 10, 0, 0)
                },
            )
        }
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val loaded = store.prepare(SceneFile.read(store.encode(store.capture(root))))
        try {
            assertEquals(20, store.create(loaded).getChildren().size)
        } finally {
            loaded.directory.deleteRecursively()
            store.close()
        }
    }

    @Test fun exportRejectsScenesThatTheSampleCannotReopen() {
        val snapshot = root(List(256) { node("video", "video-$it") })
        assertThrows(IllegalArgumentException::class.java) { SampleSceneFiles(RuntimeEnvironment.getApplication()).encode(snapshot) }
    }

    @Test fun unknownRawLottieNodeIsNotTreatedAsAnAndroidAnimationResource() {
        val opaque = node("lottie", "foreign-animation", mapOf("custom" to "foreign-data"))
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val loaded = store.prepare(SceneFile(root(listOf(opaque))))
        try {
            val objects = store.create(loaded)
            store.install(loaded)
            val saved = SceneFile.read(store.encode(store.capture(objects)))
            assertEquals(opaque, saved.snapshot.children.single())
        } finally {
            store.close()
        }
    }

    @Test fun positionedPrimaryCameraTileRemainsEditable() {
        val tile =
            VideoScreenObject().apply {
                track = 0
                frame = Rect(100, 100, 340, 280)
            }
        val root =
            ScreenObjectContainer().apply {
                frame = Rect(0, 0, 1280, 720)
                addChild(tile)
            }
        assertEquals(listOf(tile), SampleSceneFiles(RuntimeEnvironment.getApplication()).editableObjects(root))
    }

    @Test fun fileVideoIsPackagedRestoredAndRemovedWithoutDependingOnItsOriginalUri() {
        val context = RuntimeEnvironment.getApplication()
        val source = java.io.File(context.cacheDir, "movie.mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val asset =
            AssetScreenObject(context).apply {
                isLooping = true
                frame = Rect(50, 60, 410, 300)
                startReading(Uri.fromFile(source))
            }
        val objects =
            ScreenObjectContainer().apply {
                frame = Rect(0, 0, 1280, 720)
                addChild(asset)
            }
        val store = SampleSceneFiles(context)
        val archived = SceneFile.read(store.encode(store.capture(objects)))
        source.delete()
        val loaded = store.prepare(archived)
        val restored = store.create(loaded)
        try {
            store.install(loaded)
            val clip = restored.getChildren().single() as AssetScreenObject
            assertEquals(true, clip.isLooping)
            assertEquals(50, clip.layoutMargin.left)
            assertEquals(60, clip.layoutMargin.top)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), java.io.File(checkNotNull(clip.sourceUri).path!!).readBytes())
            assertEquals(listOf(clip), store.editableObjects(restored))
            val savedAgain = SceneFile.read(store.encode(store.capture(restored)))
            assertEquals(1, savedAgain.resources.size)
            clip.close()
            restored.removeChild(clip)
            assertEquals(emptyMap<String, ByteArray>(), SceneFile.read(store.encode(store.capture(restored))).resources)
        } finally {
            restored.findByClass(AssetScreenObject::class.java).forEach { it.close() }
            asset.close()
            store.close()
        }
    }

    @Test fun importedMovieKeepsItsOriginalResourceNameWhenOpaqueObjectsPreserveMedia() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val video = node("asset", "movie", mapOf("source" to "media/original.mp4"))
        val opaque = node("future", "opaque", mapOf("custom" to "media/original.mp4"))
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val loaded = store.prepare(SceneFile(root(listOf(video, opaque)), mapOf("original.mp4" to bytes)))
        val restored = store.create(loaded)
        try {
            store.install(loaded)
            val exported = SceneFile.read(store.encode(store.capture(restored)))
            assertEquals(setOf("original.mp4"), exported.resources.keys)
            assertArrayEquals(bytes, exported.resources.getValue("original.mp4"))
            assertEquals("media/original.mp4", exported.snapshot.children.first().elements["source"])
        } finally {
            AssetScreenObject.findAssets(restored).forEach { it.close() }
            store.close()
        }
    }

    @Test fun tooManyVideoAssetsAreRejectedBeforeInstallation() {
        val video = node("asset", "movie", mapOf("source" to "media/movie.mp4"))
        val file = SceneFile(root((0..4).map { video.copy(id = "movie-$it") }), mapOf("movie.mp4" to byteArrayOf(1)))
        assertThrows(IllegalArgumentException::class.java) { SampleSceneFiles(RuntimeEnvironment.getApplication()).prepare(file) }
    }

    @Test fun webViewRestoresAndReexportsWithoutMediaAndLimitsViewportBudget() {
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        val web = node("webView", "web", mapOf("html" to "<b>配信</b>", "url" to "https://example.com/", "frameRate" to "10"))
        try {
            val loaded = store.prepare(SceneFile(root(listOf(web))))
            val container = store.create(loaded)
            val restored = container.findById("web") as com.haishinkit.screen.WebViewScreenObject
            assertEquals("<b>配信</b>", restored.html)
            store.install(loaded)
            val saved = SceneFile.read(store.encode(store.capture(container)))
            assertEquals("webView", saved.snapshot.children.single().type)
            assertEquals("<b>配信</b>", saved.snapshot.children.single().elements["html"])
            assertEquals(0, saved.resources.size)
            restored.stop()
            val huge = web.copy(size = ScreenObjectSnapshot.Size(4096, 2048))
            assertThrows(IllegalArgumentException::class.java) {
                store.prepare(SceneFile(root(listOf(huge, huge.copy(id = "another")))))
            }
        } finally {
            store.close()
        }
    }

    @Test fun textWithParentOutsideIntegerCoordinatesRemainsRejected() {
        val text = node("text", "text", mapOf("value" to "Hello"))
        val group =
            node("container", "group").copy(
                size = ScreenObjectSnapshot.Size(0, 100),
                layoutMargin = EdgeInsets(0, Int.MIN_VALUE, 0, 0),
                children = listOf(text),
            )
        val store = SampleSceneFiles(RuntimeEnvironment.getApplication())
        try {
            assertThrows(IllegalArgumentException::class.java) { store.prepare(SceneFile(root(listOf(group)))) }
        } finally {
            store.close()
        }
    }

    private fun root(children: List<ScreenObjectSnapshot>) = node("screen", "root").copy(size = ScreenObjectSnapshot.Size(1280, 720), children = children)

    private fun node(
        type: String,
        id: String,
        elements: Map<String, String> = emptyMap(),
    ) = ScreenObjectSnapshot(type, id, ScreenObjectSnapshot.Size(120, 80), true, EdgeInsets(20, 30, 0, 0), 0, 0, elements, emptyList())
}
