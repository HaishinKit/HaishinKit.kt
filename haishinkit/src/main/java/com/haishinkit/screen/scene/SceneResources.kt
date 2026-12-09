package com.haishinkit.screen.scene

/** Media bytes and asset declarations supplied by one object, independent of its type.
 * @property resources Flat filenames without the media/ prefix, mapped to original bytes.
 * @property assets Optional asset declarations; composition authorship belongs to SceneRights.scene.
 * Capture validates the merged result and detaches bytes and declarations from provider data.
 */
data class SceneResources(
    val resources: Map<String, ByteArray> = emptyMap(),
    val assets: List<SceneAssetRights> = emptyList(),
)

/** Opt-in resource export for application-defined ScreenObject implementations.
 * SceneFile.capture visits the root and every container descendant without app-side type switches.
 * Call capture on the hierarchy's owning thread, serialized with edits and rendering state changes.
 * Prepare bytes ahead of capture; callbacks are synchronous and must not mutate the hierarchy.
 */
interface SceneResourceProvider {
    /** Returns all media and asset declarations owned by this object.
     * Custom elements use media/<filename> references matching these resources.
     * All media types and permission states are retained. Throwing aborts capture without output.
     */
    fun sceneResources(): SceneResources
}
