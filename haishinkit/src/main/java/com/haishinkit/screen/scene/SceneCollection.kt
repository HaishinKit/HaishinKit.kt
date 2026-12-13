package com.haishinkit.screen.scene

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest

/** An ordered multi-scene `.scene` archive with per-scene logical resources and rights.
 * @param scenes 1..256 entries with nonempty, UTF-8-distinct scene IDs. Input data is detached.
 * @property selectedIndex Zero-based selected scene index, always within the scene list.
 * @throws IllegalArgumentException For selection, ID, resource, metadata or size errors.
 * Logical media bytes are counted per scene/name, including physically shared resources.
 * Do not mutate returned scene arrays/maps concurrently with write.
 */
class SceneCollection(scenes: List<SceneFile>, val selectedIndex: Int = 0) {
    /** Ordered entries. Asset IDs remain scoped to each entry's ledger. */
    val scenes: List<SceneFile>

    init {
        require(scenes.size in 1..256 && selectedIndex in scenes.indices)
        require(scenes.all { it.snapshot.id.isNotEmpty() } && scenes.map { it.snapshot.id }.toSet().size == scenes.size)
        var total = 0L
        scenes.forEach { scene ->
            total += scene.resources.values.sumOf { it.size.toLong() }
            require(total <= SceneFile.MAXIMUM_RESOURCE_BYTES)
        }
        var metadataBytes = 0
        this.scenes =
            scenes.map { scene ->
                val rightsBytes = rightsJSON.encodeToString(scene.rights).encodeToByteArray(throwOnInvalidSequence = true)
                val snapshotBytes = Json.encodeToString(scene.snapshot).encodeToByteArray(throwOnInvalidSequence = true)
                require(rightsBytes.size <= 4 * 1024 * 1024 && snapshotBytes.size <= 4 * 1024 * 1024)
                metadataBytes += rightsBytes.size + snapshotBytes.size
                require(metadataBytes <= 8 * 1024 * 1024)
                SceneFile(scene.snapshot.detachedCopy(), scene.resources.mapValues { it.value.copyOf() }, SceneRights.read(rightsBytes))
            }
        archiveFiles(false)
    }

    /** Saves ordered scenes and shared media as format haishinkit.scene 0.2.0.
     * @param includeCredits Generate optional UTF-8 attribution grouped by scene order.
     * @return ZIP bytes containing a real scenes array, logical maps and per-scene rights.
     * @throws IllegalArgumentException For invalid data, conflicts or exceeded limits.
     * Hashes address bytes for deduplication, not author authentication, signatures or DRM.
     */
    fun write(includeCredits: Boolean = false): ByteArray = SceneFile.writeArchive(archiveFiles(includeCredits))

    private fun archiveFiles(includeCredits: Boolean): Map<String, ByteArray> {
        require(scenes.size in 1..256 && selectedIndex in scenes.indices)
        require(scenes.all { it.snapshot.id.isNotEmpty() } && scenes.map { it.snapshot.id }.toSet().size == scenes.size)
        val files = mutableMapOf<String, ByteArray>()
        val entries = mutableListOf<JsonObject>()
        var logicalBytes = 0L
        var metadataBytes = 0
        scenes.forEach { scene ->
            val validated = SceneFile(scene.snapshot, scene.resources, scene.rights)
            val snapshot = Json.encodeToJsonElement(validated.snapshot).jsonObject
            val rightsBytes = rightsJSON.encodeToString(validated.rights).encodeToByteArray(throwOnInvalidSequence = true)
            require(jsonBytes(snapshot).size <= 4 * 1024 * 1024 && rightsBytes.size <= 4 * 1024 * 1024)
            val map = mutableMapOf<String, String>()
            validated.resources.forEach { (name, bytes) ->
                logicalBytes += bytes.size
                require(logicalBytes <= SceneFile.MAXIMUM_RESOURCE_BYTES)
                val path = mediaPath(name, bytes)
                files[path]?.let { require(it.contentEquals(bytes)) { "Conflicting shared media." } }
                files[path] = bytes
                require(files.size <= 256)
                map[name] = path
            }
            val entry = JsonObject(snapshot + mapOf("resources" to Json.encodeToJsonElement(map), "rights" to Json.parseToJsonElement(rightsBytes.decodeToString())))
            metadataBytes += jsonBytes(entry).size + 1
            require(metadataBytes <= 8 * 1024 * 1024)
            entries.add(entry)
        }
        val content = jsonBytes(JsonObject(mapOf("selectedIndex" to JsonPrimitive(selectedIndex), "scenes" to JsonArray(entries))))
        require(content.size <= 8 * 1024 * 1024)
        checkedJson(content)
        files["scene.json"] = content
        files["manifest.json"] = """{"format":"haishinkit.scene","version":"0.2.0"}""".encodeToByteArray()
        if (includeCredits) {
            val credits = scenes.mapIndexed { index, scene -> "Scene ${index + 1} [${scene.snapshot.id}]\n${scene.rights.credits}" }.joinToString("\n\n").encodeToByteArray(throwOnInvalidSequence = true)
            require(credits.size <= 4 * 1024 * 1024)
            files["CREDITS.txt"] = credits
        }
        SceneFile.validateArchiveForWriting(files)
        return files
    }

    companion object {
        private val rightsJSON =
            Json {
                encodeDefaults = true
                explicitNulls = false
            }
        private val snapshotKeys = setOf("type", "id", "size", "isVisible", "layoutMargin", "horizontalAlignment", "verticalAlignment", "elements", "children", "cornerRadius")

        /** Reads a collection or wraps a supported legacy single-scene input.
         * @param bytes ZIP bytes, or a legacy standalone snapshot JSON.
         * @return An ordered collection retaining logical names, bytes and per-scene rights.
         * @throws IllegalArgumentException For unsupported formats/metadata, corruption or limits.
         * Studio's unreleased app-specific collection manifest is not the SDK format.
         */
        fun read(bytes: ByteArray): SceneCollection = read(bytes, SceneFile.MAXIMUM_RESOURCE_BYTES)

        /** Reads with a caller-selected logical media budget, checked before resource copies.
         * @param bytes ZIP bytes, or legacy standalone snapshot JSON.
         * @param maximumResourceBytes Total logical media bytes, from 0 through 128 MiB.
         * @return All ordered scenes, without discarding entries or declarations.
         * @throws IllegalArgumentException For invalid input or an exceeded budget.
         */
        fun read(
            bytes: ByteArray,
            maximumResourceBytes: Int,
        ): SceneCollection {
            require(maximumResourceBytes in 0..SceneFile.MAXIMUM_RESOURCE_BYTES)

            if (bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()) {
                val files = SceneFile.readArchive(bytes, maximumResourceBytes)
                if (isCollection(files)) return fromFiles(files, maximumResourceBytes)
            }
            return SceneCollection(listOf(SceneFile.read(bytes, maximumResourceBytes)))
        }

        internal fun isCollection(files: Map<String, ByteArray>): Boolean {
            val data = requireNotNull(files["scene.json"])
            require(data.size <= 8 * 1024 * 1024)
            val root = checkedJson(data).jsonObject
            return root.containsKey("scenes") || root.containsKey("selectedIndex")
        }

        internal fun fromFiles(
            files: Map<String, ByteArray>,
            maximumResourceBytes: Int = SceneFile.MAXIMUM_RESOURCE_BYTES,
            singleScene: Boolean = false,
        ): SceneCollection {
            val manifestData = requireNotNull(files["manifest.json"])
            require(manifestData.size <= 65536)
            val manifest = checkedJson(manifestData).jsonObject
            require(manifest.keys == setOf("format", "version") && manifest["format"] == JsonPrimitive("haishinkit.scene") && manifest["version"] == JsonPrimitive("0.2.0"))
            files["CREDITS.txt"]?.let {
                require(it.size <= 4 * 1024 * 1024)
                it.decodeToString(throwOnInvalidSequence = true)
            }
            val content = checkedJson(requireNotNull(files["scene.json"])).jsonObject
            require(content.keys == setOf("selectedIndex", "scenes"))
            val selected = content["selectedIndex"] as? JsonPrimitive
            require(selected != null && !selected.isString)
            require(Regex("-?(0|[1-9][0-9]*)").matches(selected.content))
            val selectedIndex = requireNotNull(selected.content.toIntOrNull())
            val entries = content["scenes"] as? JsonArray ?: throw IllegalArgumentException("Missing scenes array.")
            require(entries.size in 1..256)
            require(!singleScene || entries.size == 1) { "Use SceneCollection.read for multiple scenes." }
            val used = mutableSetOf("manifest.json", "scene.json")
            if (files.containsKey("CREDITS.txt")) used.add("CREDITS.txt")
            val physical = mutableSetOf<String>()
            var logicalBytes = 0L
            val scenes =
                entries.map { value ->
                    val entry = value.jsonObject
                    require(entry.keys.all { it in snapshotKeys || it == "resources" || it == "rights" })
                    val map = requireNotNull(entry["resources"]).jsonObject
                    val resources =
                        map.mapValues { (name, target) ->
                            require(target is JsonPrimitive && target.isString)
                            val path = target.content
                            val bytes = requireNotNull(files[path])
                            require(path == mediaPath(name, bytes)) { "Invalid shared media digest or path." }
                            logicalBytes += bytes.size
                            require(logicalBytes <= maximumResourceBytes) { "Scene logical resources exceed the caller budget." }
                            used.add(path)
                            physical.add(path)
                            bytes
                        }
                    val rights = SceneRights.read(jsonBytes(requireNotNull(entry["rights"])))
                    val snapshot = Json.decodeFromJsonElement<ScreenObjectSnapshot>(JsonObject(entry.filterKeys { it in snapshotKeys }))
                    SceneFile(snapshot, resources, rights)
                }
            require(physical.size <= 256 && used == files.keys)
            return SceneCollection(scenes, selectedIndex)
        }

        // Check before the tree parser can collapse duplicate keys or overflow its stack.
        // NFC is used only for collision detection; logical names are never rewritten.
        internal fun checkedJson(data: ByteArray): kotlinx.serialization.json.JsonElement {
            val text = data.decodeToString(throwOnInvalidSequence = true)
            val stack = mutableListOf<Pair<Char, MutableSet<String>>>()
            var cursor = 0
            while (cursor < text.length) {
                val char = text[cursor]
                if (char == '"') {
                    val start = cursor++
                    var closed = false
                    while (cursor < text.length) {
                        if (text[cursor] == '\\') {
                            cursor += 2
                            continue
                        }
                        if (text[cursor++] == '"') {
                            closed = true
                            break
                        }
                    }
                    require(closed)
                    var next = cursor
                    while (next < text.length && text[next] in " \t\r\n") next++
                    if (next < text.length && text[next] == ':') {
                        require(stack.lastOrNull()?.first == '{')
                        val key = Json.decodeFromString<String>(text.substring(start, cursor))
                        require(stack.last().second.add(java.text.Normalizer.normalize(key, java.text.Normalizer.Form.NFC))) { "Duplicate JSON key." }
                    }
                    continue
                }
                if (char == '{' || char == '[') {
                    require(stack.size < 256) { "JSON nesting exceeds 256." }
                    stack.add(char to mutableSetOf())
                } else if (char == '}' || char == ']') {
                    require(stack.isNotEmpty() && stack.removeAt(stack.lastIndex).first == if (char == '}') '{' else '[')
                }
                cursor++
            }
            require(stack.isEmpty())
            return Json.parseToJsonElement(text)
        }

        private fun jsonBytes(value: kotlinx.serialization.json.JsonElement): ByteArray = value.toString().encodeToByteArray(throwOnInvalidSequence = true)

        private fun mediaPath(
            name: String,
            bytes: ByteArray,
        ): String {
            val suffix = name.substringAfterLast('.', "")
            val lowered = suffix.map { if (it in 'A'..'Z') it + 32 else it }.joinToString("")
            val ext = if (lowered.length in 1..16 && lowered.all { it in 'a'..'z' || it in '0'..'9' }) lowered else "bin"
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return "media/$digest.$ext"
        }
    }
}
