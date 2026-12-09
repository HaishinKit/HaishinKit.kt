package com.haishinkit.screen.scene

import com.haishinkit.screen.EdgeInsets
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.ZipInputStream

class SceneRightsTest {
    private fun sample(permission: String = "allowed"): SceneFile {
        val png = javaClass.getResourceAsStream("/scene-rights.png")!!.readBytes()
        val unknownPNG = javaClass.getResourceAsStream("/scene-rights-private.png")!!.readBytes()
        val known = ScreenObjectSnapshot("image", "background", ScreenObjectSnapshot.Size(640, 360), true,
            EdgeInsets(4, 8, 0, 0), 0, 0, mapOf("source" to "media/background.png"), emptyList())
        val unknown = known.copy(id = "unknown", size = ScreenObjectSnapshot.Size(80, 80), layoutMargin = EdgeInsets(0, 0, 0, 0),
            elements = mapOf("source" to "media/unknown.png"))
        return SceneFile(known.copy(type = "container", id = "scene", layoutMargin = EdgeInsets(0, 0, 0, 0), elements = emptyMap(), children = listOf(known, unknown)),
            mapOf("background.png" to png, "unknown.png" to unknownPNG), SceneRights(listOf(SceneAssetRights("background", "media/background.png",
                "背景 🎥", listOf("HaishinKit"), sourceUrl = "https://example.org/background",
                license = SceneAssetLicense(url = "https://example.org/terms", terms = "Original test image"), modifications = "1×1 test pattern",
                permissions = mapOf("templateRedistribution" to permission)))))
    }

    @Test fun workingAndSharedRoundTrips() {
        val original = sample()
        val working = SceneFile.read(original.write())
        assertEquals(2, working.resources.size)
        assertEquals("背景 🎥", working.rights.assets[0].title)
        val shared = SceneFile.read(original.writeShared())
        assertEquals(setOf("background.png"), shared.resources.keys)
        assertTrue(shared.resources.values.none { it.contentEquals(original.resources.getValue("unknown.png")) })
        assertEquals("haishinkit.asset-placeholder", shared.snapshot.children[1].type)
        assertEquals(mapOf("assetId" to "unknown"), shared.snapshot.children[1].elements)
        assertEquals(null, shared.rights.assets.first { it.id == "unknown" }.mediaPath)
        assertTrue(shared.rights.credits.contains("https://example.org/terms"))
        assertTrue(shared.rights.credits.contains("1×1 test pattern"))
        assertEquals(1, SceneFile.read(shared.writeShared()).resources.size)
    }

    @Test fun unconfirmedDeclarationsNeverIncludeBytes() {
        listOf("unknown", "denied", "conditional").forEach {
            val shared = SceneFile.read(sample(it).writeShared())
            assertTrue(shared.resources.isEmpty())
            assertTrue(shared.snapshot.children.all { it.type == "haishinkit.asset-placeholder" })
            assertTrue(shared.rights.assets.all { it.mediaPath == null })
        }
    }

    @Test fun strictRights() {
        listOf("{}", """{"assets":[],"future":true}""", """{"assets":[{"id":"a","privateEvidence":"secret"}]}""",
            """{"assets":[{"id":"a","permissions":{"templateRedistribution":"future"}}]}""",
            """{"assets":[{"id":"a","license":{"future":true}}]}""").forEach {
            assertThrows(Exception::class.java) { SceneRights.read(it.toByteArray()) }
        }
        assertThrows(Exception::class.java) { SceneRights.read(byteArrayOf(0xff.toByte())) }
        assertThrows(Exception::class.java) { SceneFile(sample().snapshot, rights = SceneRights(listOf(SceneAssetRights("a"), SceneAssetRights("a")))) }
    }

    @Test fun inlineAndUnknownNodesFailSafely() {
        val inline = sample().snapshot.children[0].copy(id = "private", elements = mapOf("source" to "data:image/png;base64,c2VjcmV0", "private" to "file:///Users/private"))
        assertEquals(mapOf("assetId" to "private"), SceneFile.read(SceneFile(inline).writeShared()).snapshot.elements)
        val opaque = inline.copy(type = "future", elements = mapOf("payload" to "secret"))
        assertEquals(opaque, SceneFile.read(SceneFile(opaque).write()).snapshot)
        assertThrows(Exception::class.java) { SceneFile(opaque).writeShared() }
    }

    @Test fun archiveVersionAndRequiredRights() {
        fun archive(manifest: String, rights: String?): ByteArray {
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { zip ->
                val scene = kotlinx.serialization.json.Json.encodeToString(sample().snapshot.copy(children = emptyList()))
                val files = mutableMapOf("scene.json" to scene, "manifest.json" to manifest)
                rights?.let { files["rights.json"] = it }
                files.forEach { (name, contents) -> zip.putNextEntry(ZipEntry(name)); zip.write(contents.toByteArray()); zip.closeEntry() }
            }
            return bytes.toByteArray()
        }
        assertEquals(0, SceneFile.read(archive("""{"format":"haishinkit.scene","version":1}""", null)).rights.assets.size)
        assertThrows(Exception::class.java) { SceneFile.read(archive("""{"format":"haishinkit.scene","version":"0.2.0"}""", null)) }
        assertThrows(Exception::class.java) { SceneFile.read(archive("""{"format":"haishinkit.scene","version":"0.3.0"}""", """{"assets":[]}""")) }
    }

    @Test fun readsSwiftAndReturnsArchives() {
        val dir = File("build/scene-interop").apply { mkdirs() }
        listOf("working", "shared").forEach { kind ->
            val restored = SceneFile.read(javaClass.getResourceAsStream("/swift-rights-$kind.scene")!!.readBytes())
            assertEquals("背景 🎥", restored.rights.assets.first().title)
            assertEquals(if (kind == "working") 2 else 1, restored.resources.size)
            assertEquals(8, restored.snapshot.children[0].layoutMargin.left)
            val returned = restored.write(includeCredits = true)
            File(dir, "swift-via-kotlin-$kind.scene").writeBytes(returned)
            assertEquals(restored.snapshot, SceneFile.read(returned).snapshot)
        }
    }

    @Test fun readsKotlinSwiftKotlinRoundTrip() {
        listOf("working", "shared").forEach { kind ->
            val returned = SceneFile.read(javaClass.getResourceAsStream("/kotlin-via-swift-$kind.scene")!!.readBytes())
            val original = if (kind == "working") sample() else SceneFile.read(sample().writeShared())
            assertEquals(original.snapshot, returned.snapshot)
            assertEquals(original.rights, returned.rights)
            assertEquals(original.resources.keys, returned.resources.keys)
            original.resources.forEach { (name, bytes) -> assertArrayEquals(bytes, returned.resources[name]) }
        }
    }

    @Test fun rejectsPrivatePublicDeclarations() {
        val original = sample()
        listOf("file:///private/evidence", "https://example.org/image?token=secret", "https://user:secret@example.org/image").forEach { url ->
            val file = SceneFile(original.snapshot, original.resources, SceneRights(listOf(SceneAssetRights("background", sourceUrl = url))))
            assertThrows(Exception::class.java) { file.writeShared() }
        }
        listOf("/private/evidence", "C:\\private\\evidence", "https://example.org/?token=secret").forEach { text ->
            val file = SceneFile(original.snapshot, original.resources, SceneRights(listOf(SceneAssetRights("background", credit = text))))
            assertThrows(Exception::class.java) { file.writeShared() }
        }
    }

    @Test fun writesInteropFixture() {
        val dir = File("build/scene-interop").apply { mkdirs() }
        File(dir, "kotlin-rights-working.scene").writeBytes(sample().write(includeCredits = true))
        File(dir, "kotlin-rights-shared.scene").writeBytes(sample().writeShared())
    }
}
