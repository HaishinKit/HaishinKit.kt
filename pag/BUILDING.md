# 🛠️ Building the PAG integration

Enable PAG in the main application's publishing screen. Use **Add object → PAG** to select a local document, then move or delete it with the normal screen object controls.

The core SDK and default app builds have no PAG dependency.

Choose PAG files before publishing or recording: the external document picker can
stop capture while it covers the app. Already-loaded PAG objects remain usable
during publishing. Wait for one PAG import to finish before starting another,
or use **Cancel PAG import** in Camera tools. Scene saving shows its PAG restriction
next to the Save button; an unfinished import can be canceled there without clearing
the existing scene.

## 🛠️ Build and run

1. Install JDK 17+, Android SDK 37, NDK 28.2.13676358 and CMake 3.22.1. Put CMake/Ninja and Node.js on PATH. Follow libpag's dependency setup for the pinned checkout below. If using a symlinked workspace path, use the real path for dependency synchronization.
2. From the HaishinKit checkout, sync and patch libpag, then build and install:

   ```sh
   git clone --branch v4.5.106 --depth 1 https://github.com/Tencent/libpag.git
   PAG_SOURCE="$(cd libpag && pwd -P)"
   npm install -g depsync@1.3.12
   (cd "$PAG_SOURCE" && depsync)
   patch -d "$PAG_SOURCE" -p1 < pag/patches/libpag-v4.5.106-android.patch
   ./gradlew -PpagSourceDir="$PAG_SOURCE" :app:installDebug
   ```

   Put the checkout outside HaishinKit or ignore it locally. The upstream checkout uses Git LFS. See [libpag's build guide](https://github.com/Tencent/libpag/tree/v4.5.106#compiling) for platform requirements.
3. Open the main HaishinKit app on a supported Android 10+ device or emulator. In the publishing screen, choose **Add object → PAG** and select a trusted `.pag` file. No asset is bundled.

The example compiles the native library and Java bindings from source. Android's `ffavc` and `libavc` software fallbacks are disabled, and upstream prebuilt JNI libraries are not packaged. For a distribution build, audit the actual binary, dependency notices and asset rights separately.

## 🔎 Scope

PAG supports the SDR/OpenGL ES composition path only. Select it in Settings before adding a PAG. The object is included in the existing mixer output; actual network delivery and audio synchronization are not verified. PAG audio and saving/restoring PAG documents in scene files are unsupported. The sample limits imports to 16 MiB and source compositions to 4096 px on each axis. It uses a 320 px / 12 fps bitmap bridge to demonstrate the integration, not a zero-copy or production performance path. Some assets requiring a software decoder may fail on a given device. During playback, temporary decode misses retain the last frame; five seconds of sustained failure stops the decoder with an error.

The patch enables 32-bit x86 in both vendored build tools, passes the source
directory explicitly, and disables Highway's standalone tests during the library
build. Apply it to a fresh dependency checkout after `depsync`.

## 📦 Build the release AAR

```sh
./gradlew -PpagSourceDir="$PAG_SOURCE" :pag:assembleRelease
unzip -Z1 pag/build/outputs/aar/pag-release.aar | grep '^jni/[^/]*/libpag\.so

With the same `PAG_SOURCE` checkout:

```sh
./gradlew -PpagSourceDir="$PAG_SOURCE" :pag:testDebugUnitTest :pag:lintDebug :app:assembleDebug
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

```

PAG CI checks the AAR for `libpag.so` under `arm64-v8a`, `armeabi-v7a`, `x86`,
and `x86_64`. Run the device tests below to check decoding and rendering on a
particular device or emulator.

## ✅ Verification

With the same `PAG_SOURCE` checkout:

```sh
./gradlew -PpagSourceDir="$PAG_SOURCE" :pag:testDebugUnitTest :pag:lintDebug :app:assembleDebug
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
