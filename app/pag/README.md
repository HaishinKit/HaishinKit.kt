# 🎞️ PAG overlay sample (Android)

Open a local `.pag` file and preview it over a checkerboard in HaishinKit's `MediaMixer`. The preview reads the mixer output, not a separate PAG view. Choose **Open .pag** to replace the layer or **Clear** to remove it. An invalid replacement leaves the last working layer in place.

Clear also cancels an active import. Configuration changes restore the last accepted document without requesting persistent document access across fresh launches.

The example consumes the optional [`:pag` library](../../pag/module-docs.md), which exposes `com.haishinkit.pag.PagScreen` and a `pag` Maven publication, matching the separate Lottie module structure.

This is an opt-in example. The normal sample, CI and published SDK do not acquire a PAG dependency.

## 🛠️ Build and run

1. Install JDK 17+, Android SDK 37, NDK 28.2.13676358 and CMake 3.22.1. Put CMake/Ninja and Node.js on PATH. Follow libpag's dependency setup for the pinned checkout below. If using a symlinked workspace path, use the real path for dependency synchronization.
2. Build and install:

   ```sh
   git clone --branch v4.5.106 --depth 1 https://github.com/Tencent/libpag.git
   PAG_SOURCE="$(cd libpag && pwd -P)"
   npm install -g depsync@1.3.12
   (cd "$PAG_SOURCE" && depsync)
   ./gradlew -PpagSourceDir="$PAG_SOURCE" :pag-example:installDebug
   ```

   Put the checkout outside HaishinKit or ignore it locally. The upstream checkout uses Git LFS. See [libpag's build guide](https://github.com/Tencent/libpag/tree/v4.5.106#compiling) for platform requirements.
3. Open **HaishinKit PAG Sample** on an arm64 Android 8+ device. Select a trusted `.pag` file from Downloads or another document provider. To try Tencent's public fixtures without adding them to this repo, download [alpha.pag](https://media.githubusercontent.com/media/Tencent/libpag/v4.5.106/assets/alpha.pag) or [RootLayerBitmap.pag](https://media.githubusercontent.com/media/Tencent/libpag/v4.5.106/assets/RootLayerBitmap.pag). No asset is bundled.

The example compiles the native library and Java bindings from source. Android's `ffavc` and `libavc` software fallbacks are disabled, and upstream prebuilt JNI libraries are not packaged. For a distribution build, audit the actual binary, dependency notices and asset rights separately.

## 🔎 Scope

Default SDR/OpenGL ES composition path only; no camera, microphone, network delivery, or persistent document access. The sample limits imports to 16 MiB and source compositions to 4096 px on each axis. It uses a 320 px / 12 fps bitmap bridge to demonstrate the integration, not a zero-copy or production performance path. Some assets requiring a software decoder may fail on a given device. During playback, temporary decode misses retain the last frame; five seconds of sustained failure stops the decoder with an error.

If the pinned upstream vendor tool reports that `vendor_tools/vendor.json`
is missing, explicitly add `-s "${CMAKE_CURRENT_SOURCE_DIR}"` after
`/vendor-build` in both vendor-build invocations in the standalone libpag
checkout's `third_party/vendor_tools/vendor.cmake` and
`third_party/tgfx/third_party/vendor_tools/vendor.cmake`. This is a path
workaround; it does not change the runtime code.

## ✅ Verification

With the same `PAG_SOURCE` checkout:

```sh
./gradlew -PpagSourceDir="$PAG_SOURCE" :pag:testDebugUnitTest :pag:lintDebug :pag-example:assembleDebug
./gradlew -PpagSourceDir="$PAG_SOURCE" :pag:connectedDebugAndroidTest
```

Use a dedicated, awake and unlocked emulator for the device test; screen rendering
depends on display frame callbacks. It measures half-transparent white
on black through the SDK's offscreen screen and checks for half intensity.
Unit tests cover bounded reads, cancellation while reading or opening a stream, and playback retry/recovery timeouts.
Selection, replacement and rotation still need normal UI checks with trusted assets.

The optional `PagDecoderTest` needs a trusted PAG file in the target app's files
directory. Pass its file name as `-Pandroid.testInstrumentationRunnerArguments.pagFixture=fixture.pag`.
It reduces the composition to one source frame and verifies decoding. Without that
argument this fixture-dependent test is skipped; the pixel blending test still runs.
