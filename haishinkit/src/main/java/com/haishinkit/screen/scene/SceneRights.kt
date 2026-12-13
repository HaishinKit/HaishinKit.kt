package com.haishinkit.screen.scene

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** Public attribution ledger, never private evidence or a legal compliance guarantee. Missing permissions mean unknown. */
@Serializable
data class SceneRights(val assets: List<SceneAssetRights> = emptyList(), val scene: SceneAttribution? = null) {
    /** Copyable public attribution including license links and modifications. */
    val credits: String
        get() {
            val sceneCredit =
                scene?.let { value ->
                    listOfNotNull(
                        value.title ?: "Scene", value.creators?.joinToString(", "), value.rightsHolders?.joinToString(", "),
                        value.credit, value.sourceUrl, value.license?.spdxId, value.license?.url, value.license?.terms, value.modifications,
                    ).joinToString("\n")
                }
            val assetCredits =
                assets.map { asset ->
                    listOfNotNull(
                        asset.title ?: asset.id, asset.creators?.joinToString(", "), asset.rightsHolders?.joinToString(", "),
                        asset.credit, asset.sourceUrl, asset.license?.spdxId, asset.license?.url, asset.license?.terms, asset.modifications,
                    ).joinToString("\n")
                }
            return (listOfNotNull(sceneCredit) + assetCredits).joinToString("\n\n")
        }

    companion object {
        /** Reads UTF-8 JSON, rejecting unknown fields and declarations instead of dropping them. */
        fun read(bytes: ByteArray): SceneRights {
            require(bytes.size <= 4 * 1024 * 1024)
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            require(SceneCollection.checkedJson(bytes).jsonObject.containsKey("assets"))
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
        fun unicode(values: List<String?>) {
            values.forEach { it?.encodeToByteArray(throwOnInvalidSequence = true) }
        }
        scene?.let { value ->
            unicode(
                listOf(
                    value.title, value.sourceUrl, value.credit, value.modifications,
                    value.license?.spdxId, value.license?.url, value.license?.terms,
                ) +
                    value.creators.orEmpty() + value.rightsHolders.orEmpty(),
            )
        }
        require(assets.size <= 256 && assets.map { it.id }.toSet().size == assets.size && assets.all { it.id.isNotEmpty() })
        assets.forEach { asset ->
            unicode(
                listOf(
                    asset.id, asset.mediaPath, asset.title, asset.sourceUrl, asset.credit, asset.modifications,
                    asset.license?.spdxId, asset.license?.url, asset.license?.terms,
                ) +
                    asset.creators.orEmpty() + asset.rightsHolders.orEmpty(),
            )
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

/** Public authorship and license for the scene composition, independent of asset licenses.
 * All fields are optional. This declaration never grants rights over bundled assets.
 * title names the scene; creators and rightsHolders identify composition authors/owners;
 * sourceUrl, license, credit and modifications retain public provenance and attribution.
 */
@Serializable
data class SceneAttribution(
    val title: String? = null,
    val creators: List<String>? = null,
    val rightsHolders: List<String>? = null,
    val sourceUrl: String? = null,
    val license: SceneAssetLicense? = null,
    val credit: String? = null,
    val modifications: String? = null,
)
