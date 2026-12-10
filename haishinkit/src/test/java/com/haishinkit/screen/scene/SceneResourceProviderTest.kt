package com.haishinkit.screen.scene

import android.graphics.Rect
import com.haishinkit.screen.MockRenderer
import com.haishinkit.screen.ScreenObject
import com.haishinkit.screen.ScreenObjectContainer
import com.haishinkit.screen.ScreenObjectFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SceneResourceProviderTest {
    private class Timer(id: String, var contribution: SceneResources) : ScreenObject(id), SceneResourceProvider {
        override val type = "example.timer"
        override var elements = mapOf("mode" to "countdown", "clockImage" to "media/clock.png")
        var calls = 0
        var fails = false

        init {
            frame = Rect(0, 0, 100, 80)
        }

        override fun sceneResources(): SceneResources {
            calls++
            check(!fails) { "Missing bytes" }
            return contribution
        }
    }

    private fun clock() = javaClass.getResourceAsStream("/clock.png")!!.readBytes()

    private fun contribution(
        bytes: ByteArray,
        title: String = "Clock",
    ) =
        SceneResources(
            mapOf("clock.png" to bytes),
            listOf(
                SceneAssetRights(
                    "clock-face",
                    "media/clock.png",
                    title,
                    permissions = mapOf("templateRedistribution" to "unknown"),
                ),
            ),
        )

    @Test fun portableCaptureRetainsNestedFramePositionsAndParentFill() {
        val child =
            ScreenObjectContainer("child").apply {
                frame = Rect(40, 30, 140, 110)
                layoutMargin.left = 7
                layoutMargin.top = 9
            }
        val fill =
            ScreenObjectContainer("fill").apply {
                frame = Rect(11, 13, 11, 13)
                layoutMargin.left = 2
                layoutMargin.top = 3
                layoutMargin.right = 5
                layoutMargin.bottom = 7
            }
        child.addChild(fill)
        val root =
            ScreenObjectContainer("root").apply {
                frame = Rect(0, 0, 640, 360)
                addChild(child)
            }

        fun layout(value: ScreenObject) {
            value.layout(MockRenderer())
            if (value is ScreenObjectContainer) value.getChildren().forEach { layout(it) }
        }
        layout(root)
        val expectedChild = Rect(child.bounds)
        val expectedFill = Rect(fill.bounds)
        val restored = ScreenObjectFactory().create(SceneFile.read(SceneFile.capture(root).write()).snapshot) as ScreenObjectContainer
        layout(restored)
        val restoredChild = restored.getChildren()[0] as ScreenObjectContainer
        assertEquals(expectedChild, restoredChild.bounds)
        assertEquals(expectedFill, restoredChild.getChildren()[0].bounds)
    }

    @Test fun capturesMultipleRootsWithoutMergingTheirDeclarations() {
        val first = Timer("first", contribution(clock(), "First"))
        val second = Timer("second", contribution(clock(), "Second"))
        val collection = SceneCollection(listOf(SceneFile.capture(first), SceneFile.capture(second)), 1)
        val bytes = collection.write()
        val restored = SceneCollection.read(bytes)
        assertEquals(listOf("First", "Second"), restored.scenes.map { it.rights.assets[0].title })
        assertEquals(listOf("clock-face", "clock-face"), restored.scenes.map { it.rights.assets[0].id })
        assertEquals(1, SceneFile.readArchive(bytes).keys.count { it.startsWith("media/") })
    }

    @Test fun collectsNestedProvidersAndPreservesBaseContent() {
        val packet = contribution(clock())
        val first = Timer("first", packet)
        val second = Timer("second", packet)
        val group =
            ScreenObjectContainer("group").apply {
                addChild(first)
                addChild(second)
            }
        val root = ScreenObjectContainer("root").apply { addChild(group) }
        val base = SceneRights(listOf(SceneAssetRights("opaque", "media/opaque.bin")), SceneAttribution(creators = listOf("Author")))
        val captured = SceneFile.capture(root, mapOf("opaque.bin" to byteArrayOf(9)), base)
        assertEquals(1, first.calls)
        assertEquals(1, second.calls)
        assertEquals(setOf("opaque.bin", "clock.png"), captured.resources.keys)
        assertArrayEquals(clock(), captured.resources["clock.png"])
        assertEquals(listOf("opaque", "clock-face"), captured.rights.assets.map { it.id })
        assertEquals(listOf("Author"), captured.rights.scene?.creators)
        assertEquals(listOf("example.timer", "example.timer"), captured.snapshot.children[0].children.map { it.type })
        val restored = SceneFile.read(captured.write())
        assertEquals(captured.rights, restored.rights)
        assertArrayEquals(clock(), restored.resources["clock.png"])
    }

    @Test fun rootProviderAndIdenticalBaseDeclarationAreCollected() {
        val packet = contribution(clock())
        val root = Timer("root", packet)
        val captured = SceneFile.capture(root, packet.resources, SceneRights(packet.assets))
        assertEquals(1, root.calls)
        assertEquals(1, captured.resources.size)
        assertEquals(1, captured.rights.assets.size)
    }

    @Test fun rejectsConflictingMediaAndDeclarations() {
        val root =
            ScreenObjectContainer("root").apply {
                addChild(Timer("first", contribution(byteArrayOf(1))))
                addChild(Timer("second", contribution(byteArrayOf(2))))
            }
        assertThrows(IllegalArgumentException::class.java) { SceneFile.capture(root) }
        val timer = Timer("root", contribution(byteArrayOf(1)))
        assertThrows(IllegalArgumentException::class.java) {
            SceneFile.capture(timer, rights = SceneRights(contribution(byteArrayOf(1), "Different terms").assets))
        }
    }

    @Test fun providerErrorsAbortCapture() {
        val timer = Timer("root", SceneResources()).apply { fails = true }
        assertThrows(IllegalStateException::class.java) { SceneFile.capture(timer) }
        assertEquals(1, timer.calls)
    }

    @Test fun validatesMergedPathsAliasesCountsAndRights() {
        val packets =
            listOf(
                SceneResources(mapOf("../escape" to byteArrayOf())),
                SceneResources(mapOf("Clock.png" to byteArrayOf(), "clock.png" to byteArrayOf())),
                SceneResources((0..256).associate { "$it.bin" to byteArrayOf() }),
                SceneResources(assets = listOf(SceneAssetRights("missing", "media/missing.png"))),
                SceneResources(assets = listOf(SceneAssetRights("future", permissions = mapOf("futureUse" to "allowed")))),
            )
        packets.forEach { packet -> assertThrows(Exception::class.java) { SceneFile.capture(Timer("root", packet)) } }
    }

    @Test fun capturedContributionsAreDetachedFromProviderMutation() {
        val bytes = byteArrayOf(1, 2)
        val names = mutableListOf("Author")
        val permissions = mutableMapOf("archive" to "unknown")
        val timer =
            Timer(
                "root",
                SceneResources(
                    mapOf("clock.png" to bytes),
                    listOf(
                        SceneAssetRights("clock", "media/clock.png", creators = names, permissions = permissions),
                    ),
                ),
            )
        val captured = SceneFile.capture(timer)
        bytes[0] = 9
        names[0] = "Changed"
        permissions["archive"] = "allowed"
        assertArrayEquals(byteArrayOf(1, 2), captured.resources["clock.png"])
        assertEquals(listOf("Author"), captured.rights.assets[0].creators)
        assertEquals("unknown", captured.rights.assets[0].permissions?.get("archive"))
    }

    @Test fun importedUnknownTimersRetainLoadedMediaAndRights() {
        val loaded = SceneFile.read(javaClass.getResourceAsStream("/custom-timers.scene")!!.readBytes())
        val root = ScreenObjectFactory().create(loaded.snapshot)
        val captured = SceneFile.capture(root, loaded.resources, loaded.rights)
        assertEquals(loaded.snapshot, captured.snapshot)
        assertEquals(loaded.rights, captured.rights)
        assertArrayEquals(loaded.resources["clock.png"], captured.resources["clock.png"])
    }

    @Test fun writesCustomTimerFixtureFromProviders() {
        val original = SceneFile.read(javaClass.getResourceAsStream("/custom-timers.scene")!!.readBytes())
        val packet = SceneResources(original.resources, original.rights.assets)
        val root =
            ScreenObjectContainer(original.snapshot.id).apply {
                frame = Rect(0, 0, original.snapshot.size.width, original.snapshot.size.height)
            }
        original.snapshot.children.forEach { node ->
            val timer =
                Timer(node.id, packet).apply {
                    elements = node.elements
                    frame = Rect(0, 0, node.size.width, node.size.height)
                    layoutMargin.top = node.layoutMargin.top
                    layoutMargin.left = node.layoutMargin.left
                    layoutMargin.bottom = node.layoutMargin.bottom
                    layoutMargin.right = node.layoutMargin.right
                    horizontalAlignment = node.horizontalAlignment
                    verticalAlignment = node.verticalAlignment
                }
            root.addChild(timer)
        }
        // No resources map or asset array is assembled by the application at capture time.
        val captured = SceneFile.capture(root, rights = SceneRights(scene = original.rights.scene))
        assertEquals(original.snapshot, captured.snapshot)
        assertEquals(original.rights, captured.rights)
        assertArrayEquals(original.resources["clock.png"], captured.resources["clock.png"])
        File("build/scene-interop").apply { mkdirs() }.resolve("custom-timers-from-provider-kotlin.scene")
            .writeBytes(captured.write(includeCredits = true))
    }

    @Test fun rejectsCyclicHierarchyBeforeSnapshotRecursion() {
        val root =
            object : ScreenObjectContainer("root") {
                override fun getChildren(): List<ScreenObject> = listOf(this)
            }
        assertThrows(IllegalArgumentException::class.java) { SceneFile.capture(root) }
    }
}
