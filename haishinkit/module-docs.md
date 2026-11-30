# Module haishinkit

Core APIs for capturing, composing, encoding, playing, and recording media.

<a href="#streaming-compatibility">Streaming compatibility report</a>

Use [MediaMixer][com.haishinkit.media.MediaMixer] to attach audio and video sources and route
media to streams, preview views, or a [MediaRecorder][com.haishinkit.media.MediaRecorder].
Build video compositions with [Screen][com.haishinkit.screen.Screen] and its screen objects.
[StreamSession][com.haishinkit.stream.StreamSession] provides a common publishing and playback
interface; register a protocol-specific factory before building a session.

## Audio mixing

`MediaMixer` mixes all attached audio inputs on one continuous output clock. The default
is 48,000 Hz, stereo, interleaved PCM16. Choose the rate and channel count **before first
starting capture or registering outputs**; create a new mixer to change its output format
after use. Registered streams and recorders inherit this format, including recorders
attached through a stream. Do not overwrite their audio rate/channel count afterwards.
The chosen output rate must be supported by the selected encoder; for example, Opus
supports 8/12/16/24/48 kHz, while AAC also supports 44.1 kHz.

```kotlin
val mixer = MediaMixer(context)
mixer.audioMixerSettings = AudioMixerSettings(sampleRate = 48_000, channels = 2)
val mic = AudioRecordSource(context).apply { sampleRate = 48_000 }
mixer.attachAudio(0, mic) // Mono microphone is copied to both stereo channels.

val clip = AssetScreenObject(context).apply { startReading(videoUri) }
mixer.screen.addChild(clip)
mixer.attachAudio(clip.audioTrack, clip.audioSource)

// On API 29+, with recording permission and an authorized MediaProjection:
mixer.attachAudio(1, MediaProjectionAudioSource(context, projection))
mixer.registerOutput(stream)
mixer.startRunning()
```

Attach at least one audio input before starting publication or recording. Tracks can then
be added, detached or muted without stopping the other tracks or their output clock.
An absent/late input contributes silence. Independent input workers prevent a blocking
microphone read from delaying file or projection audio. Master mute and per-track mute
consume input, so unmuting does not replay old queued samples.
An input instance belongs to one track in one mixer; use separate instances for separate
mixers. Once started, the mixed audio clock continues with silence after the last input
is detached, and `hasAudio` remains true until that clock stops.
Audio start/stop/disposal does not wait for video device operations. A failed input read
retires that input without stopping other tracks; explicitly attach it again to retry.

```kotlin
mixer.audioMixerSettings = mixer.audioMixerSettings.copy(
    tracks = mapOf(
        0 to AudioMixerTrackSettings(volume = 0.8f),
        1 to AudioMixerTrackSettings(isMuted = true),
        clip.audioTrack to AudioMixerTrackSettings(volume = 0.4f),
    ),
)
```

Gain ranges from 0 to 4. Summation uses Float32 headroom and saturates once when converting
to PCM16; lower track gains if the sum clips. Float32 has approximately 24 bits of
significand precision and is distinct from packed 24-bit integer PCM. The native mixer
accepts mono/stereo PCM16 and Float32, converts rates with a cached 32-tap windowed-sinc
filter, and bypasses resampling when rates match. Custom inputs should implement
`PcmAudioSource` to identify their actual format; legacy `AudioSource` implementations
are assumed to provide the configured output format. PCM must be interleaved in native
byte order. Heap inputs use reusable direct staging; direct inputs pass through JNI
without an intermediate Java copy.

The mix thread does no capture, decoding or network I/O. Rings are bounded to roughly
250 ms per input and discard oldest frames on overflow. Buffers/filter tables allocate
on track/format setup; steady native rendering reuses storage. Up to 32 tracks are
supported. ARM64 uses NEON for gain/addition and final PCM16 conversion; other ABIs use
portable C++. Oboe input is separate from this mixing implementation.

A reference Pixel 8/API 37 run on 2026-11-28 mixed 16 kHz mono, 44.1 kHz stereo and 48 kHz
stereo into 48 kHz stereo, 480 frames per render. Including JNI append, resampling, mixing
and PCM16 output, p50/p95/p99 were 0.146/0.153/0.171 ms per 10 ms of audio. This measures
processing throughput, excluding hardware capture, decoding, encoding, network latency
and UI work; results vary by device and load. Native tests also compare optimized C++
and NEON PCM16/int32 and Float32 kernels, including clipping and non-vector-sized tails.

### Input-track audio processors

`MediaMixer.attachAudio(track, source, AudioProcessor.Factory { format -> ... })` applies
a processor only to the selected input, before resampling and mixing. The two-argument
method keeps its existing behavior and does not create a processing pipeline. Factories
create independent processor instances per input/start/pushed-format change. Stop, detach and disposal
close them; pushed input discontinuities reset their state. Input-format changes recreate
the processor for pushed decoder input. Read-based `PcmAudioSource` formats are fixed while
open: detach before changing the format, then attach again. Processing failures retire only
that input, preserving the mixer clock and other inputs. Processors must preserve the PCM format and sample count over time.

The optional `rnnoise` module provides a 48 kHz noise suppressor and a microphone wrapper
that checks Android session noise suppression to avoid stacking it with RNNoise. See the
rnnoise module documentation for configuration, A/B latency and limitations.

### Projection and asset lifetime

`MediaProjectionAudioSource` needs `RECORD_AUDIO`, explicit screen-capture consent and
the appropriate foreground service. Capturable playback is limited by the producing
application's usage, capture policy and user profile; see the
[platform capture rules](https://developer.android.com/media/platform/av-capture).
By default this application's playback is excluded to avoid feedback/double-mixing;
`capturedUid` selects a single application instead. Closing the source releases its
recorder and callback without stopping the supplied projection, which can also feed
`MediaProjectionSource` for video. Projection revocation silences that input while
other mixed inputs continue.

Asset audio is optional: attaching `clip.audioSource` enables an additional OS audio
decoder; no local speaker output is created. `clip.audioTrack` is a generated negative
ID, so use distinct track IDs for application capture. Audio follows video start,
cancel, detach and loop boundaries. Closing the asset also detaches its audio input,
including when the mixer is stopped. Audio decoder output is limited to stereo;
surround downmix depends on the OS decoder honoring that request. Unsupported audio
formats report through the asset's `onError`; video playback can continue.
When decoder lag exceeds 100 ms, expired PCM and queued stale audio are discarded until
the decoder catches up with the current video clock. Ordinary scheduling jitter is tolerated.

## Bluetooth microphone and a fixed audio format

Opt into headset microphones before attaching the source:

```kotlin
val mic = AudioRecordSource(context).apply {
    sampleRate = 48_000
    preferBluetoothMicrophone = true
}
mixer.attachAudio(0, mic)
mixer.registerOutput(stream) // Inherits the mixer's selected output rate/channels.
```

Declare `RECORD_AUDIO` and `MODIFY_AUDIO_SETTINGS` and obtain recording permission.
API 31+ uses the communication-device API for HFP/BLE headsets. Legacy SCO on API 30
and earlier is best-effort at the requested client rate: Android documents 8 kHz mono
for SCO input. Configure `sampleRate = 8_000` and mono capture on those devices and let
the mixer produce the desired output rate. A 44.1/48 kHz request depends on device
conversion and may remain on the built-in microphone. No pre-31 headset route has been
verified on hardware. See [legacy SCO restrictions](https://developer.android.com/reference/android/media/AudioManager#startBluetoothSco()).
RNNoise requires 48 kHz input; this 8 kHz legacy configuration cannot feed it directly.
A2DP-only playback devices are not microphone inputs. The sample enables this preference
for camera and screen-sharing microphone capture.

Android converts the device input into the requested client PCM format. Recreating a dead
recorder preserves that rate/channel count; the mixer's output and encoder configuration
remain fixed when the headset disconnects and system input takes over. A 16 kHz microphone
converted to 48 kHz does not gain additional frequency detail. See the platform's
[audio input conversion](https://developer.android.com/media/platform/sharing-audio-input).

Communication routing can also send playback to the headset and enable voice processing.
Transitions may briefly interrupt capture. Short reads/errors discard stale PCM, and closing
the final opted-in source releases the shared application route and callbacks. A source
only releases a mode request it acquired, including when a call owns the effective mode. On a Pixel 8 with soundcore AeroFit Pro,
Bluetooth-to-built-in-to-Bluetooth transitions retained 48 kHz mono input and 48 kHz stereo
AAC output without restarting the encoder. A reconnect capture gap of about 184 ms was
observed. This verifies format continuity; audible transitions and A/V synchronization
require separate listening and video tests. Other headset/OS combinations may differ.

## Screen snapshot compatibility

[ScreenObjectSnapshot][com.haishinkit.screen.scene.ScreenObjectSnapshot] shares its JSON
fields with HaishinKit.swift for `container`, `video`, `text`, and `image`. A `screen` snapshot
is restored as a container. Sizes and margins use integer values, alignment uses 0/1/2
(left/center/right or top/middle/bottom), and children retain their order.

Text elements use `value`, `fontSize`, and `color` (`#AARRGGBB`). The default font size is 32,
with a bold system font. Text supports explicit newlines and wrapping within its requested
bounds. Layout preserves the requested size in the snapshot. Font metrics, glyphs, and line
breaks can vary between Android and Apple system fonts; pixel-identical text is not guaranteed.
Image elements use `source` with a base64 data URI or local file URI, and video elements use `track`.
Video gravity is encoded as `resize`, `resizeAspect`, or `resizeAspectFill`. SceneFile
normalizes an omitted gravity to `resizeAspect`. Legacy snapshot/SceneManager restoration
keeps its original fill default; newly captured video snapshots encode gravity explicitly.

Custom types require platform-specific support. Unsupported objects are invisible and preserve
original snapshots, including visibility intent and subtrees, when captured again. Android's
`NullScreenObject` retains Apple's unsupported `asset` video-file objects this way.

## Portable scene files

[SceneFile][com.haishinkit.screen.scene.SceneFile] reads and writes `.scene` ZIP
files shared with Apple platforms. The ZIP contains camelCase `scene.json` (a snapshot without
an envelope), `manifest.json` (`{"format":"haishinkit.scene","version":1}`), and flat
`media/<filename>` entries. STORE and DEFLATE archives, including Java data descriptors, are
supported; standalone snapshot JSON is accepted without external media.

```kotlin
val archive = SceneFile(snapshot, mapOf("overlay.png" to imageBytes))
val bytes = archive.write()
val restored = SceneFile.read(bytes)
```

Use `media/<filename>` in image/asset `elements["source"]`. Matching local file URLs are
normalized when resources are supplied by basename. After reading, copy resources into app
storage and resolve known media references to local file URIs before constructing screen
objects. Preserve opaque objects and all their resources during edits. Archives do not grant
device permissions or restore network credentials. Resource names cannot contain directories
or traversal and must be unique under a conservative portable case key
(NFC, lowercase, uppercase, lowercase, NFC with ROOT/default Unicode casing); limits are 256 files, 128 MiB of resources, and 4 MiB of JSON.

## Editing screen objects

[ScreenCoordinateTransform][com.haishinkit.screen.ScreenCoordinateTransform] maps between
composition pixels and preview-local pixels for `RESIZE`, `RESIZE_ASPECT`, and
`RESIZE_ASPECT_FILL`. Supply the preview's actual pixel size and matching gravity, and recreate
the transform when the preview or composition changes size. Letterbox coordinates are not clamped.

[ScreenObjectEditor][com.haishinkit.screen.ScreenObjectEditor] provides hit testing, movement,
and proportional scaling for editable direct children of a composition, without a Compose dependency.
Supply eligible objects in drawing order (back to front), excluding background video. Register and
unregister objects alongside scene changes; the editor does not manage rendering resources.

```kotlin
val editor = ScreenObjectEditor(mixer.screen, listOf(image, text))
val coordinates = ScreenCoordinateTransform(
    Size(1280, 720), Size(preview.width, preview.height), VideoGravity.RESIZE_ASPECT_FILL,
)
val point = coordinates.toScreen(PointF(event.x, event.y))
val target = point?.let { editor.hitTest(it) }
if (point != null && target != null) {
    editor.transform(target, anchor = point, scale = 1.1f)
    val selectionBounds = editor.getBounds(target)?.let { coordinates.toPreview(it) }
}
```

Use `moveTo` for top-left positioning, or `transform` with separate anchor and destination points
to combine scaling and panning. Geometry retains fractional precision between input events,
resolves alignment into a left/top frame, and clamps position and proportional size to the
composition; text font size scales with its frame. After external layout changes, call
`invalidateBounds` so editing uses the newly rendered geometry. Keep editor calls on one thread,
as with direct frame changes. Gesture detection, focus state, dialogs, and selection decorations
belong to the UI layer; the camera example demonstrates these with Compose.

## Camera torch and zoom

Keep a `Camera2Source` for each camera to control its torch and zoom independently:

```kotlin
val camera = Camera2Source(context, cameraId).apply {
    isTorchEnabled = true
    zoomRatio = 2f
}
mixer.attachVideo(0, camera).getOrThrow()
// After the camera has opened:
val torchSupported = camera.isTorchSupported
val zoomRange = camera.zoomRatioRange
camera.zoomRatio = zoomRange.clamp(3f)
```

Settings are retained before opening and applied together to the first repeating request,
including after session recreation. Unsupported torch requests are ignored. Zoom must be
finite and positive; the applied ratio is clamped to the opened camera's range while the
property retains the requested value. Before opening, capabilities report no torch and 1x.
Android 11+ uses zoom-ratio control where available; other cameras use a centered sensor crop.
The legacy `MediaMixer.isToucheEnabled` setter updates currently attached cameras together;
attaching a source preserves that source's own torch setting.

## HLG video composition

Create `MediaMixer(context, dynamicRangeMode = DynamicRangeMode.HLG)` before attaching
sources to opt into a 10-bit BT.2020 HLG pipeline. The default remains SDR. The OpenGL
renderer uses floating-point linear-light composition, converts SDR assets into that
space, and renders HLG to 10-bit encoder or display surfaces. Use `HkSurfaceView` for
preview; `HkTextureView`, Vulkan, HDR bitmap export and HDR-to-SDR tone mapping are
not supported by this path.

HLG requires Android 13 or later and compatible graphics, display and codec hardware.
`Camera2Source(context, dynamicRangeMode = DynamicRangeMode.HLG)` requests HLG10
capture and rejects unsupported cameras. Encoding requires an HDR/HLG-editing capable
Main10 HEVC or AV1 encoder. Configure a new mixer or playback stream to change range.
See the RTMP module's Enhanced RTMP guide for publishing/playback configuration.

## Local video assets

`AssetScreenObject` renders a local video's first video track using Android's
`MediaExtractor` and a device-provided `MediaCodec` decoder. No additional codec
library is bundled. File, content and `android.resource` URIs are supported;
network playback, DRM and HDR assets are not supported by this object. Its optional
`audioSource` can be attached to the mixer as described under Audio mixing.
SDR assets can be included in an HLG composition through the existing SDR conversion.

```kotlin
val clip = AssetScreenObject(context).apply {
    frame = android.graphics.Rect(40, 40, 400, 280)
    isLooping = true
    onError = { error -> /* Marshal to the UI thread if needed. */ }
    startReading(videoUri)
}
mixer.screen.addChild(clip)
mixer.attachAudio(clip.audioTrack, clip.audioSource) // Optional synchronized asset audio.
// Removing an actively playing object stops its decoder; reattaching restarts it.
mixer.screen.removeChild(clip)
clip.close()
```

`videoGravity` controls fit/fill, and file rotation metadata is applied without
following device rotation. Cropping and non-square pixel aspect ratios are used
when fitting the video. `currentTimeUs` reports the current pass's last frame;
looping starts a new pass at zero. `cancelReading()` stops playback but retains the
source URI for serialization. After cancellation or non-looping EOF, call
`startReading()` explicitly to play again. `close()` permanently closes this instance. Loading
and decoding are asynchronous; `onError` may run on the playback or renderer thread.
Rendering supports both OpenGL and the optional Vulkan backend. Each attached
asset uses its own decoder and renderer-owned surface, independent of capture tracks.

Use `ScreenObjectFactory(context)` to recreate video assets from scene snapshots.
Without a context, asset nodes remain opaque and are retained for future use.
Custom `asset` creators may override video reconstruction, for example for Lottie.
Scene archives must package the movie bytes under `media/` and reference that path;
resolve packaged paths to local URIs before calling the factory. Content permissions
and playback positions are not part of a portable scene.


<a id="streaming-compatibility"></a>

## Streaming compatibility — 0.21.2 release candidate

**Target version: 0.21.2 · Tag: not created · Test date: December 1, 2026 (Japan).** This is development-candidate evidence, not verification of a released tag.

RTMP and SRT publishing with actual H.264 Main B pictures is tested below. The sender now infers increasing DTS from observed PTS with bounded lookahead, retains the initial audio/video phase, and interleaves both tracks by DTS. MediaCodec provides no native DTS; this is a supported timing reconstruction, not recovery of an encoder-provided timestamp. Default zero-B publishing is unchanged.

The common source is Swift-generated SDR video with a runtime frame/time marker and stereo tones (left 440 Hz, right 880 Hz). Settings: 1280×720, 30 fps, target video 3 Mbps, 2-second keyframes, AAC-LC 48 kHz stereo/128 kbps. Main+B explicitly requests `KEY_MAX_B_FRAMES=2`; AVC slice inspection confirms B pictures on Pixel 8. The actual compressed bitrate can be below its target for this simple signal.

### MediaMTX

MediaMTX 1.21.4 on the same LAN receives Android publishing. A Mac Swift SDK receiver decodes RTMP/SRT with a 300 ms playback buffer. Each final publication lasts 60 seconds; native reception requests 35 seconds and requires at least 30 seconds of advancing video, valid markers and the expected PCM tones. Counts below are decoded frames, not a frame-loss calculation.

| Publish → receive | Main+B: first / restart | Main, B=0 |
|---|---|---|
| RTMP → RTMP | OK (993) / OK (997) | OK (987) |
| SRT → SRT | OK (994) / OK (989) | OK (994) |

Independent compressed-stream captures from the first final RTMP/SRT trials confirm H.264 Main/level 3.1/720p, actual B pictures, AAC-LC/48 kHz stereo, strictly increasing video DTS and nonnegative composition offsets. SRT PES carries separate PTS/DTS. These captures are at the MediaMTX read boundary; server normalization is not direct evidence of publisher ingress.

Additional HEVC Main+B/AAC checks: RTMP → RTMP OK (988), repeated through the transparent ingress observer OK (992); SRT → SRT OK (988). Direct RTMP publisher capture and independent SRT read capture confirm HEVC Main/level 3.1/720p and actual B pictures. The first RTMP FFprobe subscription exposed audio only; the later direct publisher capture fills that metadata gap. Swift SDK video/audio decoding passed in both RTMP trials. HEVC was not tested on Cloudflare.

Transparent publisher-ingress captures contain 4,599 AVC/AAC and 4,596 HEVC/AAC media tags. Both have zero global DTS backsteps across audio/video, zero per-track DTS duplicates, and nonnegative video CTS. These are direct sender observations before MediaMTX, unlike the server-read captures above.

### Cloudflare Stream

RTMPS and SRT inputs are received through HLS and decoded with FFmpeg 9.0.2 for 30 media seconds; video markers and both PCM tones are required. Each trial is bounded to 90 seconds including startup/retries. No Live Input, recording or low-latency settings were changed.

| Publish → receive | Main+B: first / restart | Main, B=0 |
|---|---|---|
| RTMPS → HLS | OK (899) / OK (900) | Failed (899); retry OK (899) |
| SRT → HLS | OK (899) / OK (899) | OK (899) |

The selected 720p HLS rendition is H.264 High with AAC-LC/48 kHz stereo. This is Cloudflare's output format, not the publisher's input profile. The publisher's own output SPS is Main/level 3.1. The Live Input's Low-Latency HLS setting and service-side event logs were unavailable; Cloudflare explicitly does not support B frames when LL-HLS is enabled ([official notice](https://developers.cloudflare.com/changelog/post/2026-11-19-ll-hls-b-frame-warning/)). Successful trials apply to this configured input; they do not establish LL-HLS B-frame support.

The first final zero-B RTMPS trial decoded 899 video frames and the expected stereo PCM, but the Android instrumentation crashed in the existing debug `FrameTracker` statistics/reset race before returning its final sender report. That trial is a **failure**, not a successful SDK run; the retry is shown separately. The independent fix is PR #520, excluded from these measured sender revisions. It has a regression that fails on main and passes with per-track synchronization; it has not been device-tested here.

### Baseline on original main

Before the sender change, main `73260a5a` passed the following Baseline/no-B checks, each twice with a fresh connection/Session. Publications last 50 seconds; native receivers request 20 seconds and HLS 15 seconds. WHIP uses Opus instead of AAC. These results belong to that original revision and do not replace the final Main+B cases above.

| Publish → receive | First / restart: decoded video frames |
|---|---|
| local-rtmps | OK (603) / OK (578) |
| local-srt | OK (565) / OK (568) |
| local-whip | OK (603) / OK (574) |
| cloudflare-rtmps | OK (329) / OK (390) |
| cloudflare-srt | OK (448) / OK (448) |
| cloudflare-whip | OK (590) / OK (564) |
AVC encoder: hardware `c2.exynos.h264.encoder`; AAC: software `c2.android.aac.encoder`; Opus: software `c2.android.opus.encoder`. Output SPS confirms Baseline/level 3.1 in these baseline cases. WHEP compressed payload/profile mapping and the Swift decoder's hardware/software selection were not available from the probe and remain unmeasured.

### Regression diagnosis and limits

On original main, local Main+B produced only two decoded video frames per trial: non-monotonic encoder PTS was incorrectly sent as unsigned RTMP timestamp deltas with CTS=0. An intermediate RTMP fix restored local video but Cloudflare HLS stayed HTTP 204. The final shared timing change also preserves track origins and orders audio/video emission by DTS; final results are above. Intermediate HLS observer errors/segment-expiry trials are excluded from acceptance. Cloudflare's precise internal rejection reason is unknown.

Actual-input cadence stress at 15/60 fps, while configured encoder FPS remains 30, is recorded separately in the numerical supplement. At 60 fps the hardware still emits AVC level 3.1 despite requesting Main 4.0, so that case tests clock handling, not AVC level conformance. Cadence changes, arbitrary encoder drops, bandwidth starvation and long-duration operation are outside this fix.

Measurements stop at decoded SDK callbacks or RGB/PCM pipes. Physical screen/speaker playback, perceptual A/V sync, audio playback-clock progression and display freezes are **not measured**. HLS segment arrival/decoder gaps are not display-freeze counts. Marker latency uses ADB midpoint clock correction measured before/after each trial; the numerical supplement includes uncertainty. No first-video/first-audio timing difference is presented as lip-sync accuracy. Restarts create new connections and StreamSessions, not same-instance reuse or network-loss recovery. Android receiving, HDR, and codecs outside the explicitly tested cases remain unverified.

### Reproducibility and measurements

The decoded PCM was additionally checked in every complete one-second window for RMS and expected left/right tone energy (±2 Hz search); the short final partial window is excluded. This checks decoded audio content, not sound at a speaker or perceptual synchronization.

- Final executable source: `3b783c1ad4c2737f939af0c563ea3e19fc3fbb53`; additional HEVC/ingress and retry trials use formatting-only revision `864b6eba6a5b1467ec058527bd7965160583f1c9`. Each numerical row identifies its actual source revision. Original main: `73260a5a67055243613060189d0a2b3ca6f7c67a`.
- Pixel 8, Android 17/API 37, OpenGL. Receiver: arm64 Mac/macOS 27.2.1, Swift `3f209822387d64e404a1998c428402aca77912b8`.
- Fixture SHA-256: `9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1`. Private skill base `eb41436`; additional probes recorded in the numerical evidence.
- Focused timing tests: 6 passed; RTMP: 146 passed; SRT: 28 passed, 38 skipped, zero failures. Skips are not successes and unit tests are separate from interoperability results. Kotlin style, affected Android lint, Dokka and probe APK builds passed.
- Sanitized per-trial data: `haishinkit/reports/streaming-0.21.2-measurements.json`. Credentials, endpoint paths, raw logs and recordings are excluded.

| Trial | Frames / markers | PTS / marker backsteps | PCM s | Marker-to-decode p50 / p95 / max ms | Clock error ms |
|---|---:|---:|---:|---:|---:|
| cloudflare-rtmps-main-b0-1 | 899 / 899 | unmeasured / 0 | 30.0 | 9174.3 / 13554.8 / 14335.7 | ±59.0 |
| cloudflare-rtmps-main-b0-2 | 899 / 899 | unmeasured / 0 | 30.0 | 9297.5 / 13656.7 / 14897.8 | ±48.7 |
| cloudflare-rtmps-main-b2-1 | 899 / 899 | unmeasured / 0 | 30.0 | 8929.6 / 13624.7 / 14796.2 | ±51.6 |
| cloudflare-rtmps-main-b2-2 | 900 / 900 | unmeasured / 0 | 30.0 | 9045.8 / 13738.9 / 14855.2 | ±53.9 |
| cloudflare-srt-main-b0-1 | 899 / 839 | unmeasured / 0 | 29.9 | 8327.7 / 11334.0 / 12659.2 | ±56.5 |
| cloudflare-srt-main-b2-1 | 899 / 899 | unmeasured / 0 | 30.0 | 9023.2 / 13439.2 / 14843.3 | ±44.6 |
| cloudflare-srt-main-b2-2 | 899 / 899 | unmeasured / 0 | 30.0 | 9106.2 / 12557.2 / 13370.9 | ±52.5 |
| local-rtmps-avc-b2-extra | 994 / 994 | 0 / 0 | 35.3 | 607.3 / 611.1 / 650.8 | ±60.5 |
| local-rtmps-hevc-b2-extra | 988 / 988 | 0 / 0 | 35.2 | 606.0 / 610.6 / 689.2 | ±47.0 |
| local-rtmps-hevc-b2-proxy-extra | 992 / 992 | 0 / 0 | 35.3 | 590.0 / 606.7 / 637.6 | ±52.7 |
| local-rtmps-main-b0-1 | 987 / 987 | 0 / 0 | 35.1 | 478.1 / 494.4 / 508.4 | ±50.0 |
| local-rtmps-main-b2-1-input15 | 493 / 493 | 0 / 0 | 35.1 | 735.4 / 741.2 / 755.3 | ±52.8 |
| local-rtmps-main-b2-1-input60 | 2048 / 2048 | 0 / 0 | 35.3 | 536.4 / 546.2 / 618.8 | ±53.0 |
| local-rtmps-main-b2-1 | 993 / 993 | 0 / 0 | 35.2 | 658.5 / 664.2 / 674.0 | ±57.4 |
| local-rtmps-main-b2-2 | 997 / 997 | 0 / 0 | 35.5 | 620.8 / 634.9 / 642.2 | ±52.5 |
| local-srt-hevc-b2-extra | 988 / 988 | 0 / 0 | 35.1 | 896.0 / 913.4 / 949.5 | ±50.0 |
| local-srt-main-b0-1 | 994 / 994 | 0 / 0 | 35.4 | 788.1 / 792.4 / 809.6 | ±50.6 |
| local-srt-main-b2-1 | 994 / 994 | 0 / 0 | 35.4 | 911.4 / 916.8 / 929.7 | ±50.1 |
| local-srt-main-b2-2 | 989 / 989 | 0 / 0 | 35.2 | 932.0 / 935.6 / 958.8 | ±52.6 |

## Statistics for bitrate adaptation

`StreamSession.getStatistics(resetInterval)` takes a fresh snapshot without starting a timer.
It returns `null` unless the session is open (or the custom transport does not provide statistics).
The application chooses its sampling cadence, for example from a lifecycle-bound coroutine:

```kotlin
val statistics = session.getStatistics(resetInterval = true)
statistics?.let {
    println("Sending ${it.sendBitrate} bit/s; queued ${it.queuedSendBytes} bytes")
}
```

`true` starts the next rate interval after the snapshot; `false` preserves the current interval.
Cumulative totals survive interval resets and start over on reconnect. Other readers on the
same connection share the rate interval, including protocol-specific statistics readers.
Receiver feedback is the latest available remote observation and is not cleared by a reset.

| Measurement | RTMP/RTMPS | SRT | WHIP/WHEP |
| --- | --- | --- | --- |
| Send/receive bitrate and cumulative bytes | TCP transport | Native SRT transport | RTP before SRTP |
| Queued send bytes | Unwritten TCP bytes, including write in progress | Native send buffer | Encoded frames awaiting native submission |
| RTT | Unavailable | Native RTT | Sender's RTCP receiver reports, when available |
| Available bitrate estimate | Unavailable | Native bandwidth estimate | Latest REMB, when received |
| Loss / retransmission totals | Unavailable | Native counters | Video loss from remote RTCP reports |
| Video loss fraction / jitter | Unavailable | Unavailable | Remote RTCP reports |

RTMP socket counters exclude TCP/IP headers and TLS framing; RTMPS counts decrypted/plaintext application bytes. Missing measurements are `null`. RTC counters exclude ICE, DTLS, SRTP overhead, RTCP,
data-channel traffic and NACK retransmissions, so they are not wire throughput. RTC queue
bytes describe the application queue, not a kernel/network queue. SRT loss counts are
transport events and differ from RTCP's signed cumulative receiver loss count.

Use queue growth across samples, sustained rate changes, RTT and available receiver feedback
to inform an application-specific bitrate policy. **Measured send bitrate is not available
bandwidth**: a low-motion encoder can send less than its target on a healthy network.
Check `receiverReportAgeMillis`, `roundTripTimeAgeMillis` and `estimatedAvailableBitrateAgeMillis` before using feedback;
an old report is retained, not reported as fresh. RTCP video loss fractions use the remote
report's interval, independent of the local sampling interval. Audio-only RTT can be available
without video loss data. No automatic bitrate controller is added by this API.

Apply the chosen encoder target through `session.stream.videoSetting.bitRate` while publishing.
For RTC, existing REMB handling also caps the encoder target at the configured bitrate.

## Recording connection history

`StreamSessionRecorder` is an opt-in SQLite recorder for any `StreamSession` that provides
statistics. Ordinary sessions and connections do not start polling. Calling `start` observes
lifecycle events and polls only while OPEN, at the caller-selected interval (default one second).
The recorder calls `getStatistics(resetInterval = true)`, so use one recorder per session and
coordinate other interval-resetting readers.
Call `start` before connecting. Built-in adapters declare `hasLifecycleEvents` and report
ordered attempt/open/closed events, so even a rapid retry retains separate attempt IDs.
Custom adapters without those events fall back to `readyState`; its conflation can omit
short-lived transitions, so complete retry histories require implementing the event contract.

```kotlin
val recorder = StreamSessionRecorder(
    File(context.filesDir, "stream-history"),
    lifecycleScope,
    intervalMillis = 1000,
)
recorder.start(session, capture = { cameraSource.captureStatistics }) {
    StreamSessionRecordingMetadata(
        protocol = "RTMP",
        videoCodec = "H.264",
        audioCodec = "AAC",
        targetVideoBitrate = session.stream.videoSetting.bitRate,
    )
}
session.connect()
// Before deliberately ending this broadcast:
recorder.markStopRequested()
session.close()
recorder.stop()
```

Observe `recorder.state` for live metrics and `recorder.history` for summaries. Use `points`,
`latestSample`, `sampleAt`, `events`, and `export` for retrospective views. Export writes to a caller-owned `OutputStream`; it does not upload anything. `export` creates a standalone SQLite snapshot; `exportJsonLines` creates the interchange timeline. `stop` joins the recorder and closes the database.
Do not start multiple recorder instances on the same database/session concurrently.

A broadcast retains its `recordingId` through unexpected disconnection and reconnecting the
same session. Each attempt gets a fresh `attemptId`. Marking a client-requested stop ends that
broadcast; the next connect starts another. Replacing the watched session or restarting the
process starts a new broadcast. No automatic reconnect is added.

Encoding metrics are measured in `Codec.onOutputBufferAvailable`, before muxing or networking.
They count compressed payload bytes and completed output access units; configuration/empty
buffers are excluded, and partial access units are counted only at their final fragment.
Audio access units are not PCM sample frames. Video access-unit rate is shown as encoder output
FPS. Encoder restart changes its generation and begins a fresh rate baseline; its first rate
sample is unmeasured (`null`), not zero. Subsequent idle intervals are measured zero.

An optional Camera2 provider counts completed and failed capture requests independently of
encoder output. Camera request completion does not prove that a frame reached the compositor
or encoder. Other capture sources and GPU/encoder/muxer drop counters remain unmeasured.
The existing `FrameTracker` is a debug logger with its own aggregation and is not reused as a
capture FPS measurement. SRT supplies native send-buffer duration; RTMP/RTC queue residence
time is not inferred from queue bytes.

Lifecycle events distinguish transport connection success, protocol publication start, and
media progress. With the default RTMP transport, `media_send_started`/`media_send_resumed`
means that the first coded audio/video chunk completed a **local TCP write** in that attempt.
It does not mean a full frame reached a server or viewer. Custom RTMP transports without write
completion do not fabricate this event. RTC additionally reports `rtp_media_submitted` when
its RTP-handler counters show media submission; this is not a wire-delivery confirmation.
SRT transport readiness and media creation are recorded, but no exact media-write event is
inferred from its aggregate counters. Failure reasons use protocol identifiers or numeric SRT
codes; destination URLs, stream keys, authorization headers and raw error messages are excluded.

Each broadcast is stored in its own UUID-named `.sqlite` file, containing indexed timelines and a summary. Reconnect attempts append to that same file. The history list reads these files; there is no shared history database. The default policy keeps the newest 20 broadcasts,
limits sample payload per broadcast to about 8 MiB and retained payload to about 40 MiB. SQLite
file/WAL overhead is additional; these are payload budgets, not physical-file-size promises.
At the sample limit, live metrics continue and the UI reports that new samples are not saved.
Older histories are pruned automatically. Interrupted processes leave readable partial history.
The sample's history screen shows TX trends, time-selectable detailed samples, recent connection events,
export and delete actions, without placing a large panel over the camera preview.

See [Recording format](https://github.com/HaishinKit/HaishinKit.kt/blob/main/haishinkit/recording-format.md) for the shared Swift/Kotlin SQLite and JSON Lines contract.

## Video-only test signal

`TestSignalScreenObject` renders 1280 × 720 color bars, a moving marker and a frame
counter without a camera or microphone. Set `frameRate` (1–240, default 30) to select
the pattern's animation rate; the mixer's output FPS remains independently configured.

```kotlin
val signal = TestSignalScreenObject().apply {
    frame = android.graphics.Rect(0, 0, 640, 360)
    frameRate = 30
}
mixer.screen.addChild(signal)
```

The built-in factory restores `type: "testSignal"` from `.scene` files, including
nested containers. `elements.frameRate` is shared with the Swift implementation;
missing values use 30. No media resources or audio are stored/generated. Animation
restarts on first render after restoration. Both renderers use the existing image
path; the pattern bitmap is reused between frames. The moving marker and color bars
are deterministic; platform font rendering can differ. This is an SDR diagnostic
pattern, not a calibrated color, HDR or latency measurement source.

## Web page overlays

In the Android example, tap an empty part of the publishing preview and choose **WebView**. Choose URL or HTML, set the snapshot rate, and apply. Tap an existing WebView to edit it. New sources use a local HTML clock; page settings are included when saving a `.scene` file.

`WebViewScreenObject(context)` renders a web page as a video-only bitmap overlay. Set `url` to an HTTP(S) page, or `html` to inline HTML (`url` then supplies the base URL). Configure it on the composition thread. The default viewport is 1280 × 720; set `frame` to change it. `frameRate` limits snapshots to 1–30 per second, default 15. Browser work runs on the main thread with one request in flight, while composition uses the last completed bitmap. Viewports above 4096 pixels per dimension or 8,388,608 total pixels render nothing. Call `stop()` before removing or discarding the object to release its browser and clear its image; `start()` recreates the page when rendered again. Hidden objects skip snapshots, but scripts can continue until stopped.

```kotlin
val web = WebViewScreenObject(context).apply {
    url = "https://example.com/overlay"
    frame = Rect(0, 0, 1280, 720)
    frameRate = 15
}
// Run from the composition thread, for example a Screen.Callback.
screen.addChild(web)
```

### Scene files

The portable snapshot type is `webView`. `elements` stores `url`, `html`, and decimal `frameRate`; layout, visibility, and corner radius use common snapshot fields. Unknown keys are retained. `SceneFile` saves configuration and inline HTML, but not downloaded resources, cookies, or browser history. Linked resources still need network access. Restore with `ScreenObjectFactory(context)`; without a context the node is retained as an invisible placeholder. A restored browser loads when first rendered. The same scene format is used by the Swift implementation; tvOS retains the node invisibly.

Only load trusted scenes: pages can run JavaScript and make network requests. Navigation is limited to HTTP(S) and the blank inline document. There is no native script bridge; file/content access and mixed-content loading are disabled. The app needs the Internet permission for remote content, and its network security policy still applies. Do not save credentials in scene URLs or HTML. Browser storage may be shared with other WebViews in the application; this is not an isolated browser profile.

### Limitations

**Web page playback audio is not imported into MediaMixer.** This object has no audio track. Media autoplay requires a user gesture; this feature is intended for captions and browser graphics. It does not use screen capture or playback-audio capture.

Software snapshots may omit protected media, hardware-accelerated video, WebGL, and other browser surfaces. There is no pointer/keyboard interaction or guaranteed video-frame synchronization. Rendering depends on the installed Android System WebView and may differ from the Swift browser engine. Test each actual page on target devices.

Stopping releases the browser on the main thread and schedules bitmap clearing on the next composition layout, even when hidden. Keep the object attached through that layout when retaining a stopped scene; discard detached objects rather than retaining their last bitmap indefinitely. On Android 8 or later, browser-renderer termination stops only the affected overlay; use `start()` to create a new browser after the failure has been observed by the compositor.
