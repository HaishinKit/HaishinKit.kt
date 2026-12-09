package com.haishinkit.screen.scene

import com.haishinkit.screen.EdgeInsets
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SceneRightsTest {
    @Test fun retainsOriginalJvmEntryPointsAndExactIDs() {
        val snapshot = sample().snapshot.copy(children = emptyList())
        val constructor = SceneFile::class.java.getConstructor(ScreenObjectSnapshot::class.java, Map::class.java)
        val file = constructor.newInstance(snapshot, emptyMap<String, ByteArray>())
        val bytes = SceneFile::class.java.getMethod("write").invoke(file) as ByteArray
        assertEquals(snapshot, SceneFile.read(bytes).snapshot)
        SceneFile::class.java.getConstructor(
            ScreenObjectSnapshot::class.java,
            Map::class.java,
            Int::class.javaPrimitiveType,
            Class.forName("kotlin.jvm.internal.DefaultConstructorMarker"),
        )
        val rights = SceneRights(listOf(SceneAssetRights("é"), SceneAssetRights("e\u0301")))
        val restored = SceneFile.read(SceneFile(snapshot, rights = rights).write())
        assertEquals(rights, restored.rights)
    }

    @Test fun rejectsUnpairedSurrogatesAndPreservesLargeSlashTerms() {
        for (json in listOf(
            """{"assets":[{"id":"\uD800"},{"id":"?"}]}""",
            """{"assets":[],"scene":{"credit":"\uDFFF"}}""",
        )) {
            assertThrows(Exception::class.java) { SceneRights.read(json.toByteArray()) }
        }
        assertThrows(Exception::class.java) {
            SceneFile(sample().snapshot, sample().resources, SceneRights(listOf(SceneAssetRights("a", title = "\uD800"))))
        }
        val rights = SceneRights(listOf(SceneAssetRights("slash", license = SceneAssetLicense(terms = "/".repeat(2_100_000)))))
        val file = SceneFile(sample().snapshot.copy(children = emptyList()), rights = rights)
        val bytes = file.write()
        assertEquals(rights, SceneFile.read(bytes).rights)
        File("build/scene-interop").mkdirs()
        File("build/scene-interop/slash-heavy-kotlin.scene").writeBytes(bytes)
    }

    private fun sample(permission: String? = null): SceneFile {
        val png = javaClass.getResourceAsStream("/scene-rights.png")!!.readBytes()
        val unknownPNG = javaClass.getResourceAsStream("/scene-rights-private.png")!!.readBytes()
        val known =
            ScreenObjectSnapshot(
                "image", "background", ScreenObjectSnapshot.Size(640, 360), true,
                EdgeInsets(4, 8, 0, 0), 0, 0, mapOf("source" to "media/background.png"), emptyList(),
            )
        val unknown = known.copy(id = "unknown", size = ScreenObjectSnapshot.Size(80, 80), layoutMargin = EdgeInsets(0, 0, 0, 0), elements = mapOf("source" to "media/unknown.png"))
        val pag = known.copy(type = "pag", id = "pag-node", size = ScreenObjectSnapshot.Size(100, 100), layoutMargin = EdgeInsets(0, 0, 0, 0), elements = mapOf("source" to "media/overlay.pag"))
        val lottie = pag.copy(type = "asset", id = "lottie-node", elements = mapOf("source" to "media/animation.json", "format" to "lottie"))
        // Opaque PAG transport bytes, not a claim of PAG decoding support.
        val pagBytes = byteArrayOf(80, 65, 71, 0, 1, 2, 255.toByte())
        val lottieBytes = """{"v":"5.7.4","fr":30,"ip":0,"op":1,"w":1,"h":1,"layers":[]}""".toByteArray()
        val rights =
            SceneRights(
                listOf(
                    SceneAssetRights(
                        "background-license",
                        "media/background.png",
                        "背景 🎥",
                        listOf("HaishinKit"),
                        sourceUrl = "https://example.org/background",
                        license = SceneAssetLicense(url = "https://example.org/terms", terms = "Original test image"),
                        modifications = "1×1 test pattern",
                        permissions = permission?.let { mapOf("templateRedistribution" to it) },
                    ),
                    SceneAssetRights("pag-license", "media/overlay.pag", "PAG", permissions = mapOf("templateRedistribution" to "denied")),
                    SceneAssetRights("lottie-license", "media/animation.json", "Lottie", license = SceneAssetLicense(terms = "Unresolved condition"), permissions = mapOf("templateRedistribution" to "conditional")),
                    SceneAssetRights("unused-license", "media/unused.bin", permissions = mapOf("templateRedistribution" to "unknown")),
                ),
                scene =
                    SceneAttribution(
                        "Portable scene / 配置",
                        listOf("Scene Author"),
                        listOf("Scene Owner"),
                        "https://example.org/scene",
                        SceneAssetLicense("CC-BY-4.0", "https://creativecommons.org/licenses/by/4.0/", "Composition only"),
                        "Scene by Scene Author",
                        "Rearranged layers",
                    ),
            )
        return SceneFile(
            known.copy(type = "container", id = "scene", layoutMargin = EdgeInsets(0, 0, 0, 0), elements = emptyMap(), children = listOf(known, unknown, pag, lottie)),
            mapOf("background.png" to png, "unknown.png" to unknownPNG, "overlay.pag" to pagBytes, "animation.json" to lottieBytes, "unused.bin" to byteArrayOf(0, 7, 255.toByte())),
            rights,
        )
    }

    private fun assertPreserved(
        original: SceneFile,
        restored: SceneFile,
    ) {
        assertEquals(original.snapshot, restored.snapshot)
        assertEquals(original.rights, restored.rights)
        assertEquals(original.resources.keys, restored.resources.keys)
        original.resources.forEach { (name, bytes) -> assertArrayEquals(bytes, restored.resources[name]) }
    }

    @Test fun preservesAllMediaNodesAndRights() {
        val original = sample()
        val restored = SceneFile.read(original.write(includeCredits = true))
        assertPreserved(original, restored)
        assertEquals(listOf("Scene Author"), restored.rights.scene?.creators)
        assertTrue(restored.rights.credits.contains("Scene by Scene Author"))
        assertTrue(restored.rights.credits.contains("Composition only"))
        assertEquals(5, restored.resources.size)
        assertEquals(4, restored.rights.assets.size)
        assertEquals("pag", restored.snapshot.children[2].type)
        assertEquals("lottie", restored.snapshot.children[3].elements["format"])
        assertTrue(restored.rights.credits.contains("https://example.org/terms"))
        assertTrue(restored.rights.credits.contains("1×1 test pattern"))
    }

    @Test fun permissionsNeverFilterSavedMedia() {
        listOf(null, "allowed", "unknown", "denied", "conditional").forEach {
            val original = sample(it)
            assertPreserved(original, SceneFile.read(original.write()))
        }
    }

    @Test fun strictRights() {
        listOf(
            """{"assets":[],"scene":{"future":true}}""",
            """{"assets":[],"scene":{"license":{"future":true}}}""",
            "{}",
            """{"assets":[],"future":true}""",
            """{"assets":[{"id":"a","privateEvidence":"secret"}]}""",
            """{"assets":[{"id":"a","permissions":{"templateRedistribution":"future"}}]}""",
            """{"assets":[{"id":"a","license":{"future":true}}]}""",
        ).forEach {
            assertThrows(Exception::class.java) { SceneRights.read(it.toByteArray()) }
        }
        assertThrows(Exception::class.java) { SceneRights.read(byteArrayOf(0xff.toByte())) }
        assertThrows(Exception::class.java) { SceneFile(sample().snapshot, rights = SceneRights(listOf(SceneAssetRights("a"), SceneAssetRights("a")))) }
    }

    @Test fun preservesInlineAndUnknownNodes() {
        val inline = sample().snapshot.children[0].copy(id = "inline", elements = mapOf("source" to "data:image/png;base64,c2VjcmV0"))
        val opaque = inline.copy(type = "future", id = "opaque", elements = mapOf("custom" to "retained"), children = listOf(inline))
        val file = SceneFile(opaque)
        assertPreserved(file, SceneFile.read(file.write()))
    }

    @Test fun metadataIsPreservedWithoutFiltering() {
        val original = sample()
        val rights = SceneRights(listOf(SceneAssetRights("metadata", sourceUrl = "https://example.org/source?edition=1", credit = "User-supplied attribution", permissions = mapOf("archive" to "denied"))))
        val file = SceneFile(original.snapshot, original.resources, rights)
        assertPreserved(file, SceneFile.read(file.write()))
    }

    @Test fun archiveVersionAndRequiredRights() {
        fun archive(
            manifest: String,
            rights: String?,
        ): ByteArray {
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { zip ->
                val scene = kotlinx.serialization.json.Json.encodeToString(sample().snapshot.copy(children = emptyList()))
                val files = mutableMapOf("scene.json" to scene, "manifest.json" to manifest)
                rights?.let { files["rights.json"] = it }
                files.forEach { (name, contents) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(contents.toByteArray())
                    zip.closeEntry()
                }
            }
            return bytes.toByteArray()
        }
        assertEquals(0, SceneFile.read(archive("""{"format":"haishinkit.scene","version":1}""", null)).rights.assets.size)
        assertThrows(Exception::class.java) { SceneFile.read(archive("""{"format":"haishinkit.scene","version":"0.2.0"}""", null)) }
        assertThrows(Exception::class.java) { SceneFile.read(archive("""{"format":"haishinkit.scene","version":"0.3.0"}""", """{"assets":[]}""")) }
    }

    @Test fun readsSwiftAndReturnsArchive() {
        val restored = SceneFile.read(javaClass.getResourceAsStream("/swift-rights.scene")!!.readBytes())
        assertPreserved(sample(), restored)
        val returned = restored.write(includeCredits = true)
        File("build/scene-interop").apply { mkdirs() }.resolve("swift-via-kotlin.scene").writeBytes(returned)
        assertPreserved(restored, SceneFile.read(returned))
    }

    @Test fun readsKotlinSwiftKotlinRoundTrip() {
        val restored = SceneFile.read(javaClass.getResourceAsStream("/kotlin-via-swift.scene")!!.readBytes())
        assertPreserved(sample(), restored)
    }

    @Test fun sceneOnlyAttributionRoundTrips() {
        val node = sample().snapshot.copy(children = emptyList())
        val file = SceneFile(node, rights = SceneRights(scene = SceneAttribution(creators = listOf("Author"), license = SceneAssetLicense(spdxId = "CC0-1.0"))))
        assertPreserved(file, SceneFile.read(file.write(includeCredits = true)))
        assertTrue(file.rights.credits.contains("Author"))
        assertTrue(file.rights.credits.contains("CC0-1.0"))
    }

    @Test fun customTimersRetainImageAndSettings() {
        val original = SceneFile.read(javaClass.getResourceAsStream("/custom-timers.scene")!!.readBytes())
        assertEquals(listOf("example.timer", "example.timer"), original.snapshot.children.map { it.type })
        assertEquals(listOf("countdown", "countup"), original.snapshot.children.map { it.elements["mode"] })
        assertTrue(original.snapshot.children.all { it.elements["clockImage"] == "media/clock.png" })
        assertEquals("media/clock.png", original.rights.assets[0].mediaPath)
        val png = javaClass.getResourceAsStream("/clock.png")!!.readBytes()
        assertEquals(setOf("clock.png"), original.resources.keys)
        assertArrayEquals(png, original.resources["clock.png"])
        val returned = original.write(includeCredits = true)
        assertPreserved(original, SceneFile.read(returned))
        File("build/scene-interop").apply { mkdirs() }.resolve("custom-timers-via-kotlin.scene").writeBytes(returned)
    }

    @Test fun writesInteropFixture() {
        File("build/scene-interop").apply { mkdirs() }.resolve("kotlin-rights.scene").writeBytes(sample().write(includeCredits = true))
    }
}
