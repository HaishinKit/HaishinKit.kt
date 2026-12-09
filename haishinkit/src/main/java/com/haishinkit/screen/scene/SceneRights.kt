package com.haishinkit.screen.scene

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.net.URI

/** Public attribution ledger, never private evidence or a legal compliance guarantee. Missing permissions mean unknown. */
@Serializable
data class SceneRights(val assets: List<SceneAssetRights> = emptyList()) {
    /** Copyable public attribution including license links and modifications. */
    val credits: String
        get() = assets.joinToString("\n\n") { asset ->
            listOfNotNull(asset.title ?: asset.id, asset.creators?.joinToString(", "), asset.rightsHolders?.joinToString(", "),
                asset.credit, asset.sourceUrl, asset.license?.spdxId, asset.license?.url, asset.license?.terms, asset.modifications).joinToString("\n")
        }

    companion object {
        /** Reads UTF-8 JSON, rejecting unknown fields and declarations instead of dropping them. */
        fun read(bytes: ByteArray): SceneRights {
            require(bytes.size <= 4 * 1024 * 1024)
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            require(Json.parseToJsonElement(text).jsonObject.containsKey("assets"))
            return Json.decodeFromString<SceneRights>(text).also { it.validateDeclarations() }
        }
    }

    internal fun validate(resources: Map<String, ByteArray>) {
        validateDeclarations()
        assets.forEach { asset ->
            asset.mediaPath?.let { require(it.startsWith("media/") && resources.containsKey(it.removePrefix("media/"))) }
        }
    }

    private fun validateDeclarations() {
        require(assets.size <= 256 && assets.map { it.id }.toSet().size == assets.size && assets.all { it.id.isNotEmpty() })
        assets.forEach { asset ->
            asset.permissions?.forEach { (key, value) ->
                require(key in setOf("liveStreaming", "monetizedStreaming", "archive", "templateRedistribution", "appBundling"))
                require(value in setOf("allowed", "denied", "unknown", "conditional"))
            }
        }
    }
}

/** Public asset declarations. IDs are stable and unique; mediaPath references packaged media only.
 * Permissions are caller-confirmed allowed/denied/unknown/conditional declarations. Missing values are unknown.
 * License identifiers alone grant no permission. Do not store credentials, private evidence or local paths.
 */
@Serializable
data class SceneAssetRights(
    val id: String,
    val mediaPath: String? = null,
    val title: String? = null,
    val creators: List<String>? = null,
    val rightsHolders: List<String>? = null,
    val sourceUrl: String? = null,
    val license: SceneAssetLicense? = null,
    val credit: String? = null,
    val modifications: String? = null,
    val permissions: Map<String, String>? = null,
)

/** Declared SPDX identifier or custom public license URL and terms, including unresolved conditions. */
@Serializable
data class SceneAssetLicense(val spdxId: String? = null, val url: String? = null, val terms: String? = null)

/** Exports PNG templates using the caller's confirmed redistribution declarations.
 * Only packaged PNG images with matching node IDs/media paths and explicit allowed are included.
 * Other images become replacement slots. Unsupported payloads fail closed. No legal compliance guarantee.
 * Throws IllegalArgumentException for ambiguous references, unsupported node payloads or unsafe public URLs.
 */
fun SceneFile.writeShared(): ByteArray {
    val included = mutableMapOf<String, ByteArray>()
    val ledger = mutableListOf<SceneAssetRights>()
    val visited = mutableSetOf<String>()
    fun publicURL(value: String?) {
        if (value == null) return
        val uri = URI(value)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null)
    }
    fun publicText(value: String) {
        require(!Regex("""(^|[\s"'(])(/|[A-Za-z]:[\\/]|\\\\)""").containsMatchIn(value))
        Regex("""[A-Za-z][A-Za-z0-9+.-]*://[^\s]+""").findAll(value).forEach { publicURL(it.value) }
    }
    rights.assets.forEach { asset ->
        publicURL(asset.sourceUrl)
        publicURL(asset.license?.url)
        val strings = listOfNotNull(asset.id, asset.title, asset.credit, asset.modifications, asset.license?.terms, asset.license?.spdxId) +
            (asset.creators ?: emptyList()) + (asset.rightsHolders ?: emptyList())
        strings.forEach { publicText(it) }
    }
    fun transform(node: ScreenObjectSnapshot): ScreenObjectSnapshot {
        publicText(node.id)
        require(!node.id.contains("/") && !node.id.contains("\\") && visited.add(node.id))
        val children = node.children.map { transform(it) }
        var type = node.type
        var elements = node.elements
        val asset = rights.assets.firstOrNull { it.id == node.id }
        if (node.type == "image" || node.type == "asset") {
            require(node.children.isEmpty())
            val path = asset?.mediaPath
            val bytes = path?.let { resources[it.removePrefix("media/")] }
            val png = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)
            if (node.type == "image" && node.elements.keys.all { it == "source" } &&
                asset?.permissions?.get("templateRedistribution") == "allowed" && path == node.elements["source"] &&
                bytes != null && bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(png)) {
                included[path!!.removePrefix("media/")] = bytes
                ledger.add(asset)
            } else {
                type = "haishinkit.asset-placeholder"
                elements = mapOf("assetId" to node.id)
                ledger.add(asset?.copy(mediaPath = null) ?: SceneAssetRights(node.id))
            }
        } else if (node.type == "haishinkit.asset-placeholder") {
            require(elements == mapOf("assetId" to node.id))
            ledger.add(asset?.copy(mediaPath = null) ?: SceneAssetRights(node.id))
        } else {
            require(node.type in setOf("screen", "container") && elements.isEmpty()) { "Unsupported shared node payload." }
        }
        return node.copy(type = type, elements = elements, children = children)
    }
    val sharedSnapshot = transform(snapshot)
    return SceneFile(sharedSnapshot, included, SceneRights(ledger)).write(includeCredits = true)
}
