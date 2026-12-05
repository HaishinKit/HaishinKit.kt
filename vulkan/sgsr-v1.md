# Snapdragon GSR v1 playback display

The sample's Playback screen has a GSR v1 on/off button (off by default).
Select **Vulkan** in the sample's renderer settings before starting playback and
use SDR. OpenGL, HDR, and unavailable Vulkan devices retain their existing display effect (bicubic by default). Only Vulkan SDR comparison outputs explicitly select bilinear or GSR.
Changing renderer settings is a separate operation that stops existing sessions;
toggling **GSR v1** only updates the existing view's effect and does not reconnect.
If GSR pipeline creation or presentation fails, that effect instance uses the
ordinary bilinear shader on subsequent frames, and the sample disables the button
and reports the fallback. A new playback session resets this state.

## Rendering boundary

RTMP, SRT and RTC receivers update `Screen.frame` from decoded video dimensions.
The selected screen backend imports the decoder output and composes at that
source extent. `VkPixelTransform` requires `VkScreen`; it cannot consume an
OpenGL screen. GSR is therefore available only for an already-selected Vulkan
receiver. It runs in the existing final presentation draw, sampling the composed
2D image before presentation to the view surface. It does not filter the external
YCbCr decoder image directly. Composition, sender outputs, encoding and recording
are unchanged. Source dimensions come from `textureSize`, so stream format
changes and view layout changes do not require hardcoded sizes. The existing
aspect matrix, viewport and view size are shared by GSR and bilinear.

The public Compose overload without an effect retains its original JVM signature.
GSR is resolved only for composed output targets; applying it as a decoder layer
is rejected to prevent texture gathers on YCbCr-converted samplers. Only the
first GSR failure triggers fallback; later ordinary-display errors propagate
through the existing screen error handler.

GSR v1 uses a spatial filter and adaptive sharpening; no temporal history, motion
vectors or GSR v2 are involved. The adaptation retains upstream mode 1 (green
channel edge detection), edge threshold 8/255 and sharpness 2. The final alpha
is opaque, as upstream specifies. Device support remains subject to actual
Vulkan pipeline creation; no GPU vendor or model is assumed supported.

## Upstream and distribution notices

Source: https://github.com/SnapdragonGameStudios/snapdragon-gsr

Pinned revision: `d926f074bcb9d714e179f1ce0fcb9ee2eeb5074e`

Original file: `sgsr/v1/include/glsl/sgsr1_shader_mobile.frag`

Adapted file: `src/main/shaders/scene-sgsr.frag`

Changes: GLSL 450, existing descriptor binding and texture-coordinate interface,
texture dimensions from the actual input image instead of a uniform block, and
constant green-channel gather indices for Vulkan. The filter arithmetic is
retained. `textureLod(..., 0)` becomes `texture(...)` on the single-level composed
image. The original shader copyright (2025) remains in the shader. Upstream's
BSD-3-Clause LICENSE (2023 copyright) and the shader copyright are included in
`src/main/assets/licenses/Snapdragon-GSR-v1.txt`. This asset is packaged with the
Vulkan module and automatically listed by the sample's Licenses screen. Keep
this notice with source and binary distributions. The license requires notice,
conditions and disclaimer retention and prohibits endorsement using contributor
names without permission; it does not require a visual watermark.

## Verification and on-device comparison

Development environment: macOS, Android Studio bundled JBR, Android NDK
28.2.13676358. NDK `glslc` compiled the adapted shader successfully.
Validation completed on this working branch (base `50112e3f64d2c1bfb0f3c03b69d8f15d2cf8903e`):

- `:app:assembleDebug` succeeded, including optimized APK packaging and all four native ABIs.
- `:app:testDebugUnitTest`: 142 tests, no failures/errors/skips.
- `:vulkan:testDebugUnitTest`: 8 tests, no failures/errors/skips, including failed-GSR shader fallback.
- `:app:testUiTestUnitTest -PlicenseUiTests=true --tests com.haishinkit.app.LicenseCatalogTest.binaryDistributionIncludesOfflineGsrNoticeInLicenseCatalog`: passed (one resource-backed test).
- `:vulkan:ktlintCheck` and `:compose:ktlintCheck`: passed. App main-source ktlint remains blocked by four pre-existing violations in unchanged `LicenseCatalog.kt` and `LicenseScreen.kt`; none are in the changed Playback screen.
- NDK `spirv-val --target-env vulkan1.0` passed. The shader extracted from the initial APK matched standalone compilation (SHA-256 `94ed4da0074746a660b0e5974da4dfa127d65c3eb10980865d4c2ca9718e3e8d`). The APK contains the complete GSR license asset.
- PR-wide `git diff --check origin/main HEAD`: passed after shader whitespace cleanup.

`adb devices -l` returned no connected devices on 2026-12-03. No Pixel or Adreno
hardware results, GPU time, visual quality, frame-drop measurements or actual
live-receive toggle results are available from this run.

After the first independent review, the OpenGL/default-display behavior, legacy
Compose JVM overload, output-only GSR guard and one-time fallback transition were
revalidated: `:app:assembleDebug`, app JVM tests (142), Vulkan JVM tests (10),
Vulkan/Compose ktlint all passed. `javap` confirmed both the original public
Composable descriptor and the new effect overload. The resource-backed license
test remains unchanged and passed in the earlier run.

The second review removed shader trailing whitespace and repeated input-size
queries. The final SPIR-V has one `OpImageQuerySizeLod` instead of twelve; this
is an instruction-count observation, not a measured GPU-time improvement.
The final shader passed `glslc` and `spirv-val` and was rebuilt into the sample
APK (SHA-256 `c0518fec03844e39ea5d9c3a9e1f85ed76f9237a504399b73e29459243549709`).

To complete device verification:

1. Record device model, GPU/driver and Android version separately for Pixel and
   Adreno devices; inspect Vulkan support rather than assuming either works.
2. Feed a real RTMP/SRT/WHEP live receiver with the same 640×360, 30 fps source.
   Use MediaMTX for local interoperability checks. Record protocol and codecs.
3. Size the video content region to 1280×720 for the reference comparison, with
   identical aspect mode and layout in both modes. Other layouts remain valid.
4. Toggle GSR repeatedly during playback, including orientation/window resizing
   and source resolution changes. Confirm audio and video continue and the
   connection is unchanged. Inspect high-contrast edges, fine text, ringing,
   noise and motion; use identical input frames when comparing captured images.
5. Capture GPU timing around the final draw with device GPU tooling and report
   median/p95 with warmup and sample count. Separately report end-to-end receiver
   frame drops/freezes and the measurement boundary. CPU submission time is not
   GPU processing time. Record shader initialization or fallback failures.
6. Repeat with OpenGL, unsupported Vulkan, SDR/HDR and a forced GSR asset/pipeline
   failure to verify ordinary display. Confirm sender and recording outputs are
   unaffected.
