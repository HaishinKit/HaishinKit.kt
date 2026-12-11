package com.haishinkit.screen.scene

import com.haishinkit.screen.NullScreenObject
import com.haishinkit.screen.ScreenObject
import com.haishinkit.screen.ScreenObjectContainer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.Normalizer
import java.util.IdentityHashMap
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One scene entry, with a single-scene adapter for portable collection archives.
 *
 * The snapshot uses camelCase property names. Media references are scene-local logical names; callers
 * materialize resources into their own app storage before supplying media URLs to screen objects.
 * Unsupported objects are invisible and retain their original snapshot when recaptured.
 */
class SceneFile(
    snapshot: ScreenObjectSnapshot,
    val resources: Map<String, ByteArray> = emptyMap(),
    val rights: SceneRights,
) {
    val snapshot: ScreenObjectSnapshot = portable(snapshot, resources)

    companion object {
        const val MAXIMUM_RESOURCE_BYTES: Int = 128 * 1024 * 1024
        private const val MAXIMUM_JSON_BYTES: Int = 4 * 1024 * 1024
        private const val MAXIMUM_ARCHIVE_BYTES: Int = MAXIMUM_RESOURCE_BYTES + 8 * 1024 * 1024

        /** Captures a live hierarchy and collects each SceneResourceProvider contribution.
         * Equal filenames/bytes and asset IDs/declarations are deduplicated; conflicts fail.
         * Live child frame origins are folded into portable margins without changing parent-fill sizes.
         * @param screenObject Root to capture on its owning thread, serialized with state edits.
         * @param resources Loaded/additional bytes to retain, including unsupported resources.
         * @param rights Composition authorship and loaded/additional declarations to retain.
         * @return A detached scene for write(), without per-type resource collection.
         * @throws IllegalArgumentException For conflicts, cycles, invalid paths/rights or limits.
         * Provider exceptions propagate. Callbacks must not mutate the hierarchy. Capture does
         * not inspect arbitrary fields or fetch URLs. Pass loaded resources/rights for imports.
         */
        fun capture(
            screenObject: ScreenObject,
            resources: Map<String, ByteArray> = emptyMap(),
            rights: SceneRights = SceneRights(),
        ): SceneFile {
            val media = mutableMapOf<String, ByteArray>()
            val assets = mutableListOf<SceneAssetRights>()
            val byID = mutableMapOf<String, SceneAssetRights>()
            val visited = IdentityHashMap<ScreenObject, Boolean>()
            var total = 0

            fun mergeMedia(contribution: Map<String, ByteArray>) {
                contribution.forEach { (name, bytes) ->
                    val existing = media[name]
                    if (existing != null) {
                        require(existing.contentEquals(bytes)) { "Conflicting scene resource: $name" }
                    } else {
                        require(media.size < 256 && bytes.size <= MAXIMUM_RESOURCE_BYTES - total) { "Scene resources exceed limits." }
                        total += bytes.size
                        media[name] = bytes.copyOf()
                    }
                }
            }

            fun detached(asset: SceneAssetRights): SceneAssetRights =
                asset.copy(
                    creators = asset.creators?.toList(),
                    rightsHolders = asset.rightsHolders?.toList(),
                    permissions = asset.permissions?.toMap(),
                )
            rights.assets.forEach { original ->
                val asset = detached(original)
                require(!byID.containsKey(asset.id)) { "Duplicate base asset ID." }
                byID[asset.id] = asset
                assets.add(asset)
            }
            mergeMedia(resources)

            fun visit(objectValue: ScreenObject) {
                require(visited.put(objectValue, true) == null) { "Cyclic or repeated scene object." }
                if (objectValue is SceneResourceProvider) {
                    val contribution = objectValue.sceneResources()
                    mergeMedia(contribution.resources)
                    contribution.assets.forEach { original ->
                        val asset = detached(original)
                        val existing = byID[asset.id]
                        if (existing != null) {
                            require(existing == asset) { "Conflicting scene asset: ${asset.id}" }
                        } else {
                            byID[asset.id] = asset
                            assets.add(asset)
                        }
                    }
                }
                if (objectValue is ScreenObjectContainer) objectValue.getChildren().forEach { visit(it) }
            }
            visit(screenObject)
            val scene = rights.scene?.let { it.copy(creators = it.creators?.toList(), rightsHolders = it.rightsHolders?.toList()) }

            fun positions(
                value: ScreenObject,
                node: ScreenObjectSnapshot,
                isRoot: Boolean,
            ): ScreenObjectSnapshot {
                if (value is NullScreenObject) return node
                val margin = node.layoutMargin.copy()
                if (!isRoot && value.horizontalAlignment == ScreenObject.HORIZONTAL_ALIGNMENT_LEFT) {
                    margin.left += value.frame.left
                    if (value.frame.width() <= 0) margin.right -= value.frame.left
                }
                if (!isRoot && value.verticalAlignment == ScreenObject.VERTICAL_ALIGNMENT_TOP) {
                    margin.top += value.frame.top
                    if (value.frame.height() <= 0) margin.bottom -= value.frame.top
                }
                val children =
                    if (value is ScreenObjectContainer) {
                        value.getChildren().zip(node.children) { child, snapshot -> positions(child, snapshot, false) }
                    } else {
                        node.children
                    }
                return node.copy(layoutMargin = margin, children = children)
            }
            val snapshot = positions(screenObject, ScreenObjectSnapshotFactory().create(screenObject), true)
            return SceneFile(snapshot, media.toMap(), SceneRights(assets.toList(), scene))
        }

        /** Reads a one-entry collection or legacy single scene; use SceneCollection.read for multiple scenes. */
        fun read(bytes: ByteArray): SceneFile = read(bytes, MAXIMUM_RESOURCE_BYTES)

        /** Reads exactly one scene with a caller-selected media budget before resource copies.
         * @param bytes ZIP bytes, or legacy standalone snapshot JSON.
         * @param maximumResourceBytes Logical resource bytes, from 0 through 128 MiB.
         * @return One scene retaining all its resources and declarations.
         * @throws IllegalArgumentException For multiple scenes, invalid input or an exceeded budget.
         */
        fun read(
            bytes: ByteArray,
            maximumResourceBytes: Int,
        ): SceneFile {
            require(maximumResourceBytes in 0..MAXIMUM_RESOURCE_BYTES)

            require(bytes.size <= MAXIMUM_ARCHIVE_BYTES) { "Scene file exceeds its size limit." }
            if (bytes.size < 2 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4b.toByte()) {
                require(bytes.size <= MAXIMUM_JSON_BYTES)
                SceneCollection.checkedJson(bytes)
                return SceneFile(Json.decodeFromString<ScreenObjectSnapshot>(bytes.decodeToString(throwOnInvalidSequence = true)))
            }
            val files = readArchive(bytes, maximumResourceBytes).toMutableMap()
            if (SceneCollection.isCollection(files)) {
                val collection = SceneCollection.fromFiles(files, maximumResourceBytes, singleScene = true)
                require(collection.scenes.size == 1) { "Use SceneCollection.read for multiple scenes." }
                return collection.scenes.single()
            }
            val json = requireNotNull(files.remove("scene.json")) { "Missing scene.json." }
            require(json.size <= MAXIMUM_JSON_BYTES)
            var modern = false
            files.remove("manifest.json")?.let {
                require(it.size <= 65536)
                val manifest = SceneCollection.checkedJson(it).jsonObject
                require(manifest["format"]?.jsonPrimitive?.content == "haishinkit.scene")
                val version = manifest["version"]?.jsonPrimitive
                modern = version?.isString == true && version.content == "0.2.0"
                require(modern || (version?.isString == false && version.content == "1")) { "Unsupported scene version." }
            }
            require(!modern || files.containsKey("rights.json")) { "Missing rights.json." }
            val rights = files.remove("rights.json")?.let { SceneRights.read(it) } ?: SceneRights()
            files.remove("CREDITS.txt")
            require(files.values.sumOf { it.size.toLong() } <= maximumResourceBytes) { "Scene resources exceed the caller budget." }
            return SceneFile(
                Json.decodeFromString<ScreenObjectSnapshot>(json.decodeToString(throwOnInvalidSequence = true)),
                files.mapKeys { it.key.removePrefix("media/") },
                rights,
            )
        }

        internal fun readArchive(
            bytes: ByteArray,
            maximumResourceBytes: Int = MAXIMUM_RESOURCE_BYTES,
        ): Map<String, ByteArray> {
            require(maximumResourceBytes in 0..MAXIMUM_RESOURCE_BYTES)
            require(bytes.size <= MAXIMUM_ARCHIVE_BYTES)
            val directory = directory(bytes)
            val files = mutableMapOf<String, ByteArray>()
            val names = mutableSetOf<String>()
            var total = 0
            var resourceBytes = 0
            ZipInputStream(ByteArrayInputStream(bytes)).use { input ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    require(names.add(entry.name) && names.size <= 260) { "Duplicate or excessive ZIP entries." }
                    val declared = requireNotNull(directory[entry.name]) { "Entry missing from central directory." }
                    if (entry.isDirectory) {
                        require(entry.name == "media/") { "Unexpected scene directory." }
                        require(input.read() == -1 && declared.size == 0L) { "Nonempty directory." }
                        require(entry.crc == declared.crc && entry.compressedSize == declared.packed && entry.method == declared.method)
                        input.closeEntry()
                        continue
                    }
                    require(
                        entry.name == "scene.json" || entry.name == "manifest.json" || entry.name == "rights.json" || entry.name == "CREDITS.txt" ||
                            (entry.name.startsWith("media/") && validName(entry.name.removePrefix("media/"))),
                    ) { "Invalid scene entry." }
                    val limit =
                        when (entry.name) {
                            "scene.json" -> 8 * 1024 * 1024
                            "rights.json", "CREDITS.txt" -> MAXIMUM_JSON_BYTES
                            "manifest.json" -> 65536
                            else -> maximumResourceBytes - resourceBytes
                        }
                    require(declared.size <= limit.toLong()) { "Scene entry exceeds its size limit." }
                    val data = ByteArray(declared.size.toInt())
                    var position = 0
                    while (position < data.size) {
                        val count = input.read(data, position, data.size - position)
                        require(count > 0) { "Truncated scene entry." }
                        position += count
                        total += count
                        require(total <= MAXIMUM_ARCHIVE_BYTES) { "Scene file exceeds its size limit." }
                    }
                    require(input.read() == -1 && entry.crc == declared.crc && entry.compressedSize == declared.packed && entry.method == declared.method)
                    if (entry.name.startsWith("media/")) resourceBytes += data.size
                    files[entry.name] = data
                    input.closeEntry()
                }
            }
            require(names == directory.keys) { "Missing ZIP entries." }
            return files
        }

        internal fun validateArchiveForWriting(files: Map<String, ByteArray>) {
            require(files.size <= 260)
            var total = 22L
            files.forEach { (name, bytes) ->
                val length = name.encodeToByteArray(throwOnInvalidSequence = true).size
                require(length <= 65535)
                total += 76L + 2L * length + bytes.size
                require(total <= MAXIMUM_ARCHIVE_BYTES)
            }
        }

        internal fun writeArchive(files: Map<String, ByteArray>): ByteArray {
            validateArchiveForWriting(files)
            val output = ByteArrayOutputStream()
            ZipOutputStream(output).use { zip ->
                files.toSortedMap().forEach { (name, bytes) ->
                    zip.putNextEntry(
                        ZipEntry(name).apply {
                            time = 315619200000L // 1980-01-02 UTC, within DOS time in every supported zone.
                            method = ZipEntry.STORED
                            size = bytes.size.toLong()
                            compressedSize = size
                            crc = CRC32().apply { update(bytes) }.value
                        },
                    )
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return output.toByteArray().also { require(it.size <= MAXIMUM_ARCHIVE_BYTES) }
        }

        private fun portable(
            node: ScreenObjectSnapshot,
            resources: Map<String, ByteArray>,
        ): ScreenObjectSnapshot {
            if (node.type !in setOf("screen", "container", "video", "image", "text", "asset")) return node
            val elements = node.elements.toMutableMap()
            if (node.type == "video" && !elements.containsKey("videoGravity")) elements["videoGravity"] = "resizeAspect"
            if (node.type == "image" || node.type == "asset") {
                val source = elements["source"]
                if (source != null && source.startsWith("file:", ignoreCase = true)) {
                    val name = java.io.File(java.net.URI(source).path).name
                    resources.keys.firstOrNull { canonical(it) == canonical(name) }?.let { elements["source"] = "media/$it" }
                }
            }
            if ((node.type == "image" || node.type == "asset") && elements["source"]?.startsWith("media/") == true) {
                val name = elements.getValue("source").removePrefix("media/")
                resources.keys.firstOrNull { canonical(it) == canonical(name) }?.let { elements["source"] = "media/$it" }
            }
            return node.copy(elements = elements, children = node.children.map { portable(it, resources) })
        }

        // Validate the complete ZIP before the streaming reader can accept a truncated prefix.
        private fun directory(bytes: ByteArray): Map<String, ZipInfo> {
            require(bytes.size >= 22)
            val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

            fun u16(offset: Int): Int = input.getShort(offset).toInt() and 0xffff

            fun u32(offset: Int): Long = input.getInt(offset).toLong() and 0xffffffffL
            val end =
                (bytes.size - 22 downTo maxOf(0, bytes.size - 65557)).firstOrNull {
                    u32(it) == 0x06054b50L && it + 22 + u16(it + 20) == bytes.size
                } ?: throw IllegalArgumentException("Missing ZIP directory.")
            require(u16(end + 4) == 0 && u16(end + 6) == 0 && u16(end + 8) == u16(end + 10))
            val count = u16(end + 10)
            val start = u32(end + 16)
            require(count <= 260 && start + u32(end + 12) == end.toLong())
            var cursor = start.toInt()
            val result = mutableMapOf<String, ZipInfo>()
            repeat(count) {
                require(cursor >= 0 && cursor <= end - 46 && u32(cursor) == 0x02014b50L)
                val length = u16(cursor + 28)
                val next = cursor.toLong() + 46 + length + u16(cursor + 30) + u16(cursor + 32)
                require(next <= end && u16(cursor + 34) == 0 && u32(cursor + 42) < start)
                val name = bytes.copyOfRange(cursor + 46, cursor + 46 + length).decodeToString(throwOnInvalidSequence = true)
                val offset = u32(cursor + 42).toInt()
                val packed = u32(cursor + 20)
                val size = u32(cursor + 24)
                val crc = u32(cursor + 16)
                val method = u16(cursor + 10)
                require((u32(cursor + 38) shr 16) and 0xf000L != 0xa000L) { "Symbolic links are not supported." }
                require(offset >= 0 && offset <= start - 30 && u32(offset) == 0x04034b50L)
                require(method in setOf(0, 8) && u16(offset + 8) == method && u16(offset + 6) == u16(cursor + 8) && u16(offset + 6) and 1 == 0)
                val localLength = u16(offset + 26)
                val dataOffset = offset.toLong() + 30 + localLength + u16(offset + 28)
                require(dataOffset + packed <= start && localLength == length)
                require(bytes.copyOfRange(offset + 30, offset + 30 + localLength).contentEquals(bytes.copyOfRange(cursor + 46, cursor + 46 + length)))
                if (u16(offset + 6) and 8 == 0) require(u32(offset + 14) == crc && u32(offset + 18) == packed && u32(offset + 22) == size)
                require(result.put(name, ZipInfo(crc, size, packed, method)) == null)

                cursor = next.toInt()
            }
            require(cursor == end)
            return result
        }

        private data class ZipInfo(val crc: Long, val size: Long, val packed: Long, val method: Int)

        private fun canonical(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFC)

        // Conservative portable case key, also available on Android API 23 (before platform ICU).
        private fun caseKey(name: String): String = canonical(canonical(name).lowercase(Locale.ROOT).uppercase(Locale.ROOT).lowercase(Locale.ROOT))

        private fun validName(name: String): Boolean =
            name.isNotEmpty() && name != "." && name != ".." &&
                !name.contains('/') && !name.contains('\\') && !name.contains(':') && !name.contains('\u0000')
    }

    init {
        rights.validate(resources)
        require(resources.keys.map { caseKey(it) }.toSet().size == resources.size) { "Colliding resource names." }
        require(resources.size <= 256 && resources.keys.all { validName(it) }) { "Invalid scene resource names." }
        require(resources.values.sumOf { it.size.toLong() } <= MAXIMUM_RESOURCE_BYTES) { "Scene resources exceed 128 MB." }

        fun validate(node: ScreenObjectSnapshot) {
            if (node.type == "image" || node.type == "asset") {
                val source = node.elements["source"] ?: ""
                if (!(node.type == "image" && source.startsWith("data:"))) {
                    require(source.startsWith("media/") && validName(source.removePrefix("media/")) && resources.keys.any { canonical(it) == canonical(source.removePrefix("media/")) }) { "Missing or invalid packaged media." }
                }
            }
            node.children.forEach { validate(it) }
        }
        validate(this.snapshot)
    }

    /** Creates a scene with an empty ledger, retaining the original JVM constructor signatures. */
    constructor(snapshot: ScreenObjectSnapshot, resources: Map<String, ByteArray> = emptyMap()) :
        this(snapshot, resources, SceneRights())

    /** Saves a portable 0.2.0 scene, preserving all supplied media, nodes and rights.
     * Permissions never filter media or replace nodes, including PAG, Lottie and unsupported media.
     * Playback support is separate. includeCredits generates UTF-8 attribution from the same ledger. */
    fun write(): ByteArray = write(false)

    /** Saves a one-entry SceneCollection with optional generated credits from the ledger. */
    fun write(includeCredits: Boolean): ByteArray {
        return SceneCollection(listOf(this)).write(includeCredits)
    }
}
