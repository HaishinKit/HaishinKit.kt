package com.haishinkit.screen.scene

import com.haishinkit.screen.EdgeInsets
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SceneCollectionTest {
    private fun scene(
        id: String,
        bytes: ByteArray = byteArrayOf(1, 2),
        title: String = "作者 🕒",
        permission: String = "unknown",
    ): SceneFile =
        SceneFile(
            ScreenObjectSnapshot(
                "future.timer", id, ScreenObjectSnapshot.Size(40, 30), true, EdgeInsets(0, 0, 0, 0), 0, 0,
                mapOf("clockImage" to "media/背景.png", "opaque" to "unchanged"), emptyList(),
            ),
            mapOf("背景.png" to bytes, "alias.PNG" to bytes, "same.bin" to bytes),
            SceneRights(
                listOf(
                    SceneAssetRights(
                        "clock",
                        "media/背景.png",
                        title,
                        license = SceneAssetLicense(url = "https://example.org/terms", terms = "Keep per-scene terms"),
                        modifications = id,
                        permissions = mapOf("templateRedistribution" to permission),
                    ),
                ),
                SceneAttribution(creators = listOf(id)),
            ),
        )

    private fun content(files: Map<String, ByteArray>): JsonObject = Json.parseToJsonElement(files.getValue("scene.json").decodeToString()).jsonObject

    private fun modified(
        files: Map<String, ByteArray>,
        root: JsonObject,
    ): ByteArray =
        SceneFile.writeArchive(files + ("scene.json" to root.toString().encodeToByteArray()))

    @Test fun sharedMediaRetainsDistinctSceneRightsAndOpaqueReferences() {
        val a = scene("a", permission = "denied")
        val b = scene("b", byteArrayOf(3, 4), "別の作者", "conditional")
        val bytes = SceneCollection(listOf(a, b), 1).write(true)
        val files = SceneFile.readArchive(bytes)
        val root = content(files)
        val entries = root.getValue("scenes").jsonArray
        assertEquals(JsonPrimitive(1), root["selectedIndex"])
        assertEquals(2, entries.size)
        assertFalse(entries[0].jsonObject.containsKey("snapshot"))
        assertFalse(files.containsKey("rights.json"))
        val mapA = entries[0].jsonObject.getValue("resources").jsonObject
        val mapB = entries[1].jsonObject.getValue("resources").jsonObject
        assertEquals(mapA["背景.png"], mapA["alias.PNG"])
        assertNotEquals(mapA["背景.png"], mapA["same.bin"])
        assertNotEquals(mapA["背景.png"], mapB["背景.png"])
        assertEquals(4, files.keys.count { it.startsWith("media/") })
        val restored = SceneCollection.read(bytes)
        assertEquals(1, restored.selectedIndex)
        assertEquals(listOf("a", "b"), restored.scenes.map { it.snapshot.id })
        assertEquals(a.snapshot, restored.scenes[0].snapshot)
        assertEquals(b.rights, restored.scenes[1].rights)
        assertArrayEquals(b.resources["背景.png"], restored.scenes[1].resources["背景.png"])
        val credits = files.getValue("CREDITS.txt").decodeToString()
        assertTrue(credits.contains("Scene 1 [a]") && credits.contains("Scene 2 [b]") && credits.contains("別の作者"))
    }

    @Test fun duplicateKeysExcessiveDepthAndNonIntegerSelectionAreRejected() {
        val original = SceneFile.readArchive(SceneCollection(listOf(scene("a"), scene("b")), 1).write())
        val text = original.getValue("scene.json").decodeToString()
        val invalid =
            listOf(
                text.replace("\"selectedIndex\":1", "\"selectedIndex\":1,\"selectedIndex\":1"),
                text.replace("\"templateRedistribution\":\"unknown\"", "\"templateRedistribution\":\"denied\",\"templateRedistribution\":\"allowed\""),
                text.replace("\"selectedIndex\":1", "\"selectedIndex\":" + "[".repeat(10_000) + "0" + "]".repeat(10_000)),
                text.replace("\"selectedIndex\":1", "\"selectedIndex\":1e0"),
                text.replace("\"selectedIndex\":1", "\"selectedIndex\":01"),
            )
        invalid.forEach { value ->
            val bytes = SceneFile.writeArchive(original + ("scene.json" to value.encodeToByteArray()))
            assertThrows(IllegalArgumentException::class.java) { SceneCollection.read(bytes) }
            assertThrows(IllegalArgumentException::class.java) { SceneFile.read(bytes) }
        }
        val escaped = "[{}]\\\"".repeat(300)
        val file = scene("escaped").let { SceneFile(it.snapshot.copy(elements = mapOf("opaque" to escaped)), it.resources, it.rights) }
        assertEquals(escaped, SceneCollection.read(file.write()).scenes[0].snapshot.elements["opaque"])
    }

    @Test fun canonicallyEquivalentResourceKeysAreRejected() {
        val file = scene("unicode").let { SceneFile(it.snapshot, mapOf("e\u0301\u0327.png" to byteArrayOf(1))) }
        val files = SceneFile.readArchive(file.write())
        val path = content(files).getValue("scenes").jsonArray[0].jsonObject.getValue("resources").jsonObject.values.first()
        val text = files.getValue("scene.json").decodeToString()
        val duplicate = "\"resources\":{\"e\\u0327\\u0301.png\":$path,"
        val bytes = SceneFile.writeArchive(files + ("scene.json" to text.replace("\"resources\":{", duplicate).encodeToByteArray()))
        assertThrows(IllegalArgumentException::class.java) { SceneCollection.read(bytes) }
    }

    @Test fun legacyAndStandaloneInputsUseTheSameJSONChecks() {
        val legacy =
            mapOf(
                "scene.json" to Json.encodeToString(scene("legacy").snapshot).encodeToByteArray(),
                "manifest.json" to """{"format":"haishinkit.scene","version":"0.2.0"}""".encodeToByteArray(),
                "rights.json" to """{"assets":[]}""".encodeToByteArray(),
            )
        val deep = ("[".repeat(10_000) + "0" + "]".repeat(10_000)).encodeToByteArray()
        listOf("manifest.json", "rights.json", "scene.json").forEach { name ->
            val bytes = SceneFile.writeArchive(legacy + (name to deep))
            assertThrows(IllegalArgumentException::class.java) { SceneCollection.read(bytes) }
            assertThrows(IllegalArgumentException::class.java) { SceneFile.read(bytes) }
        }
        assertThrows(IllegalArgumentException::class.java) { SceneFile.read(deep) }
        assertThrows(IllegalArgumentException::class.java) { SceneCollection.read(deep) }
        val duplicate = """{"assets":[{"id":"a","permissions":{"templateRedistribution":"denied","templateRedistribution":"allowed"}}]}""".encodeToByteArray()
        assertThrows(IllegalArgumentException::class.java) { SceneRights.read(duplicate) }
        val bytes = SceneFile.writeArchive(legacy + ("rights.json" to duplicate))
        assertThrows(IllegalArgumentException::class.java) { SceneCollection.read(bytes) }
        assertThrows(IllegalArgumentException::class.java) { SceneFile.read(bytes) }
    }

    @Test fun callerBudgetCountsAliasesBeforeDetachedCopies() {
        val bytes = ByteArray(1024)
        val entry = scene("budget").let { SceneFile(it.snapshot, (0..39).associate { "alias$it.bin" to bytes }) }
        val archive = SceneCollection(listOf(entry)).write()
        assertThrows(IllegalArgumentException::class.java) { SceneCollection.read(archive, 32 * 1024) }
        assertThrows(IllegalArgumentException::class.java) { SceneFile.read(archive, 32 * 1024) }
        assertEquals(40, SceneCollection.read(archive, 40 * 1024).scenes[0].resources.size)
        assertThrows(IllegalArgumentException::class.java) { SceneCollection.read(archive, -1) }
        assertThrows(IllegalArgumentException::class.java) { SceneFile.read(archive, SceneFile.MAXIMUM_RESOURCE_BYTES + 1) }
        val legacy = SceneFile.writeArchive(mapOf("scene.json" to Json.encodeToString(entry.snapshot).encodeToByteArray(), "media/a.bin" to bytes))
        assertThrows(IllegalArgumentException::class.java) { SceneFile.read(legacy, 100) }
    }

    @Test fun callerBudgetIsAppliedBeforeZIPAllocations() {
        val original = SceneFile.readArchive(SceneCollection(listOf(scene("allocation"))).write())
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            original.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        val bytes = output.toByteArray()
        val buffer = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var found = false
        for (index in 0..bytes.size - 46) {
            if (buffer.getInt(index) != 0x02014b50) continue
            val length = buffer.getShort(index + 28).toInt() and 0xffff
            val name = bytes.copyOfRange(index + 46, index + 46 + length).decodeToString()
            if (name.startsWith("media/")) {
                buffer.putInt(index + 24, 64 * 1024 * 1024)
                found = true
                break
            }
        }
        assertTrue(found)
        val collectionError = assertThrows(IllegalArgumentException::class.java) { SceneCollection.read(bytes, 32 * 1024 * 1024) }
        val sceneError = assertThrows(IllegalArgumentException::class.java) { SceneFile.read(bytes, 32 * 1024 * 1024) }
        assertEquals("Scene entry exceeds its size limit.", collectionError.message)
        assertEquals("Scene entry exceeds its size limit.", sceneError.message)
    }

    @Test fun selectionSceneCountAndIDsAreValidated() {
        val a = scene("a")
        assertThrows(IllegalArgumentException::class.java) { SceneCollection(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { SceneCollection(listOf(a), -1) }
        assertThrows(IllegalArgumentException::class.java) { SceneCollection(listOf(a), 1) }
        assertThrows(IllegalArgumentException::class.java) { SceneCollection(listOf(a, a)) }
        val entries = (0..255).map { SceneFile(a.snapshot.copy(id = "s$it"), a.resources, a.rights) }
        assertEquals(256, SceneCollection.read(SceneCollection(entries, 255).write()).scenes.size)
        assertThrows(IllegalArgumentException::class.java) { SceneCollection(entries + a) }
        assertEquals(2, SceneCollection(listOf(scene("é"), scene("e\u0301"))).scenes.size)
    }

    @Test fun singleSceneAPIsNeverDiscardOtherScenes() {
        val a = scene("one")
        val bytes = a.write()
        assertEquals(1, SceneCollection.read(bytes).scenes.size)
        assertEquals(a.snapshot, SceneFile.read(bytes).snapshot)
        assertThrows(IllegalArgumentException::class.java) { SceneFile.read(SceneCollection(listOf(a, scene("two"))).write()) }
        val old = javaClass.getResourceAsStream("/swift-rights.scene")!!.readBytes()
        assertEquals(1, SceneCollection.read(old).scenes.size)
        assertEquals("one", SceneCollection.read(Json.encodeToString(a.snapshot).encodeToByteArray()).scenes[0].snapshot.id)
    }

    @Test fun unicodeAndFallbackExtensionsArePreserved() {
        val name = "\u0301時計.PNG"
        val entry =
            SceneFile(
                scene("unicode").snapshot.copy(elements = mapOf("ref" to "media/$name")),
                mapOf(name to byteArrayOf(1), "no-extension" to byteArrayOf(1), "odd.a-b" to byteArrayOf(1)),
                SceneRights(listOf(SceneAssetRights("asset", "media/$name"))),
            )
        val bytes = SceneCollection(listOf(entry)).write()
        assertEquals(2, SceneFile.readArchive(bytes).keys.count { it.startsWith("media/") })
        val restored = SceneCollection.read(bytes).scenes[0]
        assertEquals(entry.resources.keys, restored.resources.keys)
        assertEquals(entry.rights, restored.rights)
    }

    @Test fun malformedCollectionsFailInsteadOfLosingData() {
        val original = SceneFile.readArchive(SceneCollection(listOf(scene("a"))).write())
        val root = content(original)
        val entry = root.getValue("scenes").jsonArray[0].jsonObject
        for (field in listOf("resources", "rights")) {
            val invalid = JsonObject(root + ("scenes" to JsonArray(listOf(JsonObject(entry - field)))))
            assertThrows(Exception::class.java) { SceneCollection.read(modified(original, invalid)) }
        }
        for (selected in listOf(JsonPrimitive("0"), JsonPrimitive(true), JsonPrimitive(0.5), JsonPrimitive(-1), JsonPrimitive(9))) {
            assertThrows(Exception::class.java) { SceneCollection.read(modified(original, JsonObject(root + ("selectedIndex" to selected)))) }
        }
        assertThrows(Exception::class.java) { SceneCollection.read(modified(original, JsonObject(root + ("future" to JsonPrimitive(true))))) }
        val wrongMap = JsonObject(entry.getValue("resources").jsonObject + ("alias.PNG" to entry.getValue("resources").jsonObject.getValue("same.bin")))
        val wrongEntry = JsonObject(entry + ("resources" to wrongMap))
        assertThrows(Exception::class.java) { SceneCollection.read(modified(original, JsonObject(root + ("scenes" to JsonArray(listOf(wrongEntry)))))) }
        val futureRights = JsonObject(entry.getValue("rights").jsonObject + ("future" to JsonPrimitive(true)))
        val futureEntry = JsonObject(entry + ("rights" to futureRights))
        assertThrows(Exception::class.java) { SceneCollection.read(modified(original, JsonObject(root + ("scenes" to JsonArray(listOf(futureEntry)))))) }
        assertThrows(Exception::class.java) {
            SceneCollection.read(SceneFile.writeArchive(original + ("manifest.json" to """{"format":"haishinstudio.scenes","version":1}""".encodeToByteArray())))
        }
    }

    @Test fun missingChangedOrUnmappedPhysicalMediaFail() {
        val original = SceneFile.readArchive(SceneCollection(listOf(scene("a"))).write())
        val path = original.keys.first { it.startsWith("media/") }
        assertThrows(Exception::class.java) { SceneCollection.read(SceneFile.writeArchive(original - path)) }
        assertThrows(Exception::class.java) { SceneCollection.read(SceneFile.writeArchive(original + (path to byteArrayOf(-1)))) }
        assertThrows(Exception::class.java) { SceneCollection.read(SceneFile.writeArchive(original + ("media/${"0".repeat(64)}.bin" to byteArrayOf(1)))) }
    }

    @Test fun deduplicationDoesNotBypassLogicalMediaBudget() {
        val bytes = ByteArray(65 * 1024 * 1024)
        val a = SceneFile(scene("a").snapshot, mapOf("large.bin" to bytes))
        val b = SceneFile(scene("b").snapshot, mapOf("large.bin" to bytes))
        assertThrows(IllegalArgumentException::class.java) { SceneCollection(listOf(a, b)) }
    }

    @Test fun inputMediaAndRightsAreDetached() {
        val bytes = byteArrayOf(1, 2)
        val names = mutableListOf("Author")
        val a = SceneFile(scene("a").snapshot, mapOf("clock.png" to bytes), SceneRights(listOf(SceneAssetRights("a", creators = names))))
        val collection = SceneCollection(listOf(a))
        bytes[0] = 9
        names[0] = "Changed"
        assertArrayEquals(byteArrayOf(1, 2), collection.scenes[0].resources["clock.png"])
        assertEquals(listOf("Author"), collection.scenes[0].rights.assets[0].creators)
    }

    @Test fun readsSwiftCollectionFixture() {
        val collection = SceneCollection.read(javaClass.getResourceAsStream("/swift-collection.scene")!!.readBytes())
        assertEquals(2, collection.scenes.size)
        assertEquals(1, collection.selectedIndex)
        assertArrayEquals(javaClass.getResourceAsStream("/scene-rights.png")!!.readBytes(), collection.scenes[0].resources["背景.png"])
        assertEquals(collection.scenes[0].rights.assets[0].id, collection.scenes[1].rights.assets[0].id)
    }

    @Test fun symbolicLinkZIPEntriesAreRejected() {
        val bytes = SceneCollection(listOf(scene("a"))).write()
        val start = (0..bytes.size - 4).first { bytes[it] == 0x50.toByte() && bytes[it + 1] == 0x4b.toByte() && bytes[it + 2] == 1.toByte() && bytes[it + 3] == 2.toByte() }
        bytes[start + 40] = 0xff.toByte()
        bytes[start + 41] = 0xa1.toByte()
        assertThrows(Exception::class.java) { SceneCollection.read(bytes) }
    }

    @Test fun physicalMediaAndAggregateJSONLimitsAreEnforced() {
        fun entry(
            id: String,
            range: IntRange,
        ): SceneFile =
            SceneFile(
                scene(id).snapshot,
                range.associate { "r-$it.bin" to byteArrayOf((it and 255).toByte(), (it shr 8).toByte()) },
            )
        assertThrows(IllegalArgumentException::class.java) { SceneCollection(listOf(entry("a", 0..128), entry("b", 129..256))) }
        val rights = SceneRights(scene = SceneAttribution(credit = "x".repeat(3 * 1024 * 1024)))
        val entries = (0..2).map { SceneFile(scene("json$it").snapshot, rights = rights) }
        assertThrows(IllegalArgumentException::class.java) { SceneCollection(entries) }
    }

    @Test fun readsDeflateAndStreamDescriptors() {
        val original = SceneCollection(listOf(scene("a"), scene("b")), 1)
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            SceneFile.readArchive(original.write()).forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        val data = output.toByteArray()
        assertEquals(1, SceneCollection.read(data).selectedIndex)
        File("build/scene-collection").mkdirs()
        File("build/scene-collection/kotlin-deflate.scene").writeBytes(data)
    }

    @Test fun writesInteropFixture() {
        val firstPNG = javaClass.getResourceAsStream("/scene-rights.png")!!.readBytes()
        val secondPNG = javaClass.getResourceAsStream("/scene-rights-private.png")!!.readBytes()

        fun container(file: SceneFile): SceneFile {
            val child = file.snapshot.copy(id = file.snapshot.id + "-timer")
            val root = file.snapshot.copy(type = "container", size = ScreenObjectSnapshot.Size(640, 360), elements = emptyMap(), children = listOf(child))
            return SceneFile(root, file.resources, file.rights)
        }
        val collection = SceneCollection(listOf(container(scene("first", firstPNG, permission = "denied")), container(scene("second", secondPNG, "別の作者", "conditional"))), 1)
        File("build/scene-collection").mkdirs()
        File("build/scene-collection/kotlin-collection.scene").writeBytes(collection.write(true))
    }
}
