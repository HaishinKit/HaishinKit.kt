# Module pag

Render PAG animations with [PagScreenObject][com.haishinkit.pag.PagScreenObject] in a MediaMixer
SDR OpenGL ES composition. This optional library depends on HaishinKit; the core SDK
has no PAG dependency. The main `app` publishing screen consumes this module when enabled.

## Integration

For a JitPack tag or commit that includes PAG publishing, add
`com.github.HaishinKit.HaishinKit~kt:pag` with the same version as the core module.
See the [PAG installation guide](https://github.com/HaishinKit/HaishinKit.kt/blob/main/pag/README.md)
for the Gradle dependency.

To build from source, sync libpag v4.5.106, apply the HaishinKit build patch, and
pass `-PpagSourceDir=/absolute/path/to/libpag`. This enables `:pag` and its
integration in the main app. Add `implementation(project(":pag"))` to your
application. See [Building the PAG integration](https://github.com/HaishinKit/HaishinKit.kt/blob/main/pag/BUILDING.md) for setup.

The AAR targets Android API 26+ and includes
`arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86`, with FFAVC and LIBAVC
disabled.

```kotlin
val overlay = PagScreenObject(
    openDocument = { applicationContext.assets.open("animation.pag") },
    onReady = { width, height ->
        // Dispatch to your screen owner before setting the frame and adding overlay.
    },
    onError = { error -> /* Dispatch error reporting to your owner thread. */ },
)
overlay.playAnimation()
// Call overlay.setPaused(true) when inactive.
// Remove overlay from the screen and call overlay.close() when finished.
```

Each instance loads one document. Replace it with a new instance after its first frame
is ready. Loading, callbacks and decoding use a private worker; UI and screen mutations
must be dispatched by the caller. The module owns the opened stream. Supply `cancelOpen`
when a document provider may block during open. Close schedules native release without
joining the decode worker, but invokes `cancelOpen` and the active stream's `close()`
synchronously on the calling thread. Both implementations must return promptly when closing
from the UI thread; a custom stream that blocks during close can block that caller.

Imports are bounded to 16 MiB and 4096 px source dimensions. Bitmap output is limited to
320 px and at most 12 updates per second. Pausing skips work but does not freeze the
elapsed playback clock. Transient frame failures retain the last image; five seconds
of continuous failures terminates playback. Vulkan, HDR, audio and production performance
are outside this implementation. Assets needing software video fallbacks may fail.

Native source and Java bindings are built together; upstream prebuilt binaries are not
included. The AAR includes the upstream catalogs and component notices under `assets/licenses/libpag*.txt`; the sample displays them in Settings → Licenses. Before distributing an AAR, audit its native dependencies and notices as well
as the rights to your assets. Building this module is not a release or license audit.

The module's own BSD-3-Clause terms are included as `haishinkit-pag.txt` in the same
AAR and source JAR license directories, alongside the dependency notices.
