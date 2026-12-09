# 🎞️ HaishinKit PAG

[![Platform](https://img.shields.io/badge/platform-Android%2026%2B-green)](module-docs.md)
[![License](https://img.shields.io/badge/HaishinKit-BSD--3--Clause-blue)](../LICENSE.md)

Render `.pag` animations in HaishinKit's offscreen MediaMixer composition with
`com.haishinkit.pag.PagScreenObject`. This optional Android library follows the separate
Lottie module structure; the core SDK does not depend on libpag.

## ✨ Features

- Looping PAG animation with transparent SDR/OpenGL ES composition.
- Asynchronous decoding, cancellable input and explicit playback/resource control.
- Source-built libpag with bounded input and bitmap decoding.

## 📦 Installation

Add `pag` alongside the core HaishinKit module, using the same JitPack version
for both. Choose a tag or commit that includes PAG publishing.

```kotlin
dependencies {
    implementation("com.github.HaishinKit.HaishinKit~kt:pag:$haishinkitVersion")
}
```

For a source build, follow the [build guide](BUILDING.md) to sync and patch libpag.
Enable `:pag` with `-PpagSourceDir=/absolute/path/to/libpag` and add it to your app:

```kotlin
dependencies {
    implementation(project(":pag"))
}
```

The Maven publication is named `pag`. The Android API 26+ AAR targets
`arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86`.
See the [API and integration guide](module-docs.md) for ownership,
callbacks and limits. Vulkan, HDR and audio are outside the current implementation.

## ⚖️ GPL/LGPL avoidance

This build is configured to avoid GPL/LGPL dependencies in the libpag integration:

- Build libpag and its Java bindings from a local source checkout.
- Set `PAG_USE_FFAVC=OFF` and `PAG_USE_LIBAVC=OFF`, excluding those software video
  decoder paths. Assets requiring these fallbacks may fail on a device.
- Do not package upstream prebuilt libpag JNI binaries or depend on the official
  prebuilt libpag Maven artifact.

The AAR bundles upstream libpag/tgfx notice catalogs and individual component notices,
plus ReLinker and ExifInterface attribution, under `assets/licenses/libpag*.txt`. The sample app exposes
them in Settings → Licenses when PAG is enabled. The source JAR carries the same
collection under `META-INF/haishinkit-pag/licenses`. The upstream catalogs include optional
and other-platform components; listing a license does not mean that component is linked.

These are build settings, not a completed license audit of every transitive dependency
or a guarantee for modified builds. Before distributing a binary, check the actual
native dependencies and their license notices. HaishinKit's BSD-3-Clause license does
not replace libpag's Apache-2.0 license or the licenses of its dependencies and assets.

## 🧪 Examples

The [main sample app](../app/README.md) integrates PAG in its publishing screen when
built with `-PpagSourceDir`. Choose **Add object → PAG**, select a local document, and
use the existing move/delete controls. See [build and test instructions](BUILDING.md).
PAG currently requires SDR/OpenGL; scene-file persistence and PAG audio are unsupported.
No PAG animation assets are bundled.

The module's own BSD-3-Clause terms are included as `haishinkit-pag.txt` in the same
AAR and source JAR license directories, alongside the dependency notices.
