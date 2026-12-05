# Module pag

Render PAG animations with [PagScreenObject][com.haishinkit.pag.PagScreenObject] in a MediaMixer
SDR OpenGL ES composition. This optional library depends on HaishinKit; the core SDK
has no PAG dependency. The main `app` publishing screen consumes this module when enabled.

## Integration

For source builds, sync libpag v4.5.106 and pass `-PpagSourceDir=/absolute/path/to/libpag`.
This enables `:pag` and its integration in the main app. Add `implementation(project(":pag"))`
to your application. The release publication is named `pag`; no published release
is claimed by this development branch. The current native build targets arm64-v8a,
Android API 26+, with FFAVC and LIBAVC disabled. See [Building the PAG integration](https://github.com/HaishinKit/HaishinKit.kt/blob/main/pag/BUILDING.md) for tool setup.

Restrict the consuming application's native ABIs to `arm64-v8a`, including when other
dependencies provide additional ABIs. An AAR's native build filter does not filter those
other libraries: an APK containing another ABI without `libpag.so` can install on an
unsupported device and then fail to load PAG.

```kotlin
android {
    defaultConfig {
        ndk { abiFilters.add("arm64-v8a") }
    }
}
```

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
