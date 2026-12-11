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

[SceneCollection][com.haishinkit.screen.scene.SceneCollection] reads and writes one `.scene` ZIP
with an ordered set of scenes, a zero-based selected index, per-scene rights and shared media.
The manifest remains `{"format":"haishinkit.scene","version":"0.2.0"}`. `scene.json` is a real
`{"selectedIndex":1,"scenes":[...]}` object. Each entry directly contains its camelCase snapshot
fields plus required `resources` (logical filename to physical ZIP path) and `rights` (`SceneRights`).
New output has no root rights.json. Each empty ledger is `{"assets":[]}` inside its own entry.

```kotlin
val first = SceneFile.capture(firstRoot)
val second = SceneFile.capture(secondRoot)
val archive = SceneCollection(listOf(first, second), selectedIndex = 1)
val bytes = archive.write(includeCredits = true)
val restored = SceneCollection.read(bytes)
val selected = restored.scenes[restored.selectedIndex]
```

The existing SceneFile entry/capture API remains available. Its write method emits a one-entry
collection. SceneFile.read unwraps one entry and explicitly rejects multi-entry archives rather
than silently selecting a scene. Use SceneCollection.read to retain every scene. Dedicated file
and rights readers validate wire input; generic serializer defaults are not file-validation APIs.

Each entry retains original logical filenames and references such as `media/clock.png` in elements
and rights. Its resources map resolves those names to `media/<sha256>.<ext>`. Equal bytes and ASCII-
lowercase extensions share physical files; different bytes or extensions remain separate. Extensions
use 1..16 ASCII alphanumeric characters, otherwise bin. Unknown references are not rewritten.
After loading, applications materialize scene-local bytes and resolve known media to local URIs.

1..256 scenes, UTF-8-distinct nonempty scene IDs, 256 physical media files, 128 MiB logical media
(counted per scene/name, including shared bytes), 8 MiB total scene JSON, 4 MiB per snapshot/rights
object/credits, 64 KiB manifest, 260 ZIP entries and 136 MiB archive are supported. A conservative
STORE-size estimate bounds aggregate data and ZIP overhead. Logical names are flat and unique
within each scene under NFC/lowercase/uppercase/lowercase/NFC (ROOT casing); names in separate
scenes are independent. No permission state filters bytes or merges per-scene ledgers.
Archive metadata JSON rejects duplicate object keys (including canonically equivalent spellings)
before decoding and allows at most 256 nested objects/arrays. Strings do not add nesting.
The read(bytes, maximumResourceBytes) overloads let constrained callers lower the logical media budget
before detached resource copies. The sample reader uses 32 MiB; the default library budget is 128 MiB.

STORE, DEFLATE/data descriptors, old integer version 1, manifestless ZIPs and standalone snapshots
without external resources remain readable. The earlier unreleased 0.2.0 single-snapshot ZIP with
rights.json is read-only compatibility input. Studio's unreleased app-specific collection manifest
is a different format. Unknown versions, rights data or collection metadata fail explicitly.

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

## Streaming compatibility — current main on Pixel 8

**Development main `29d4c52c` · newly measured December 1, 2026 (Japan) · no release tag.**

- **Verified:** The ordinary sample published RTMP/SRT/WHIP to MediaMTX with independently decoded video and non-silent stereo tones in FFmpeg. Independent FFmpeg publication was also measured through Android's RTMP/SRT/WHEP receive paths. Cloudflare results and retries are reported separately below.
- **Settings:** Select the test signal instead of camera/microphone and explicitly enable receive measurements. Android 17 required the sample's local-network permission and the Mac required incoming MediaMTX permission. Requested SDK publishing settings were SDR, 720p30, about 3.1 Mbps and a two-second keyframe interval.
- **Scope:** Physical display smoothness, speaker output, perceptual A/V synchronization, one-way latency and automatic network-loss recovery were not measured. Earlier emulator and dedicated-harness evidence is excluded from the new Pixel 8 totals.

**OK** meets the stated video/PCM/tone criteria; **NG** fails an exercised valid condition; **Unverified** lacks required evidence; **Excluded** was not exercised. Invalid external-tool trials count as neither SDK successes nor SDK failures.

### MediaMTX

#### Current ordinary sample / Pixel 8 (29d4c52c)

| Publisher | Publish protocol | Receive protocol | Video codec | Audio codec | Receiver | Result | Notes |
|---|---|---|---|---|---|---|---|
| HaishinKit.kt | RTMP | RTMP | H.264 (set) → Baseline L3.1 (observed) | AAC-LC (receive observed) | FFmpeg | OK | 2/2 trials met criteria; includes stop/start |
| FFmpeg | RTMP | RTMP | H.264 (publisher set) → SDK compressed format unverified | AAC-LC (publisher; SDK compressed format unverified) | HaishinKit.kt | OK | 2/2 trials met criteria; includes stop/start |
| HaishinKit.kt | SRT | SRT | H.264 (set) → Baseline L3.1 (observed) | AAC-LC (receive observed) | FFmpeg | OK | 2/2 trials met criteria; includes stop/start |
| FFmpeg | SRT | SRT | H.264 (publisher set) → SDK compressed format unverified | AAC-LC (publisher; SDK compressed format unverified) | HaishinKit.kt | OK | 2/2 trials met criteria; includes stop/start |
| HaishinKit.kt | WHIP | RTSP/TCP | H.264 (set) → Constrained Baseline L3.1 (observed) | Opus (receive observed) | FFmpeg | OK | 2/2 trials met criteria; includes stop/start |
| FFmpeg | WHIP | WHEP | H.264 (publisher set) → SDK compressed format unverified | Opus (publisher; SDK compressed format unverified) | HaishinKit.kt | OK | 2/2 trials met criteria; includes stop/start |

| Route / trial | Result | Total video frames | SDK PTS backsteps | Complete 1 s audio windows | One-way median / p95 ms |
|---|---|---:|---:|---:|---|
| RTMP → RTMP, FFmpeg, 1 | OK | 544 | Unmeasured | 20 | Unmeasured |
| RTMP → RTMP, FFmpeg, 2 | OK | 544 | Unmeasured | 20 | Unmeasured |
| RTMP → RTMP, HaishinKit.kt, 1 | OK | 566 | 0 | 18 | Unmeasured |
| RTMP → RTMP, HaishinKit.kt, 2 | OK | 564 | 0 | 18 | Unmeasured |
| SRT → SRT, FFmpeg, 1 | OK | 545 | Unmeasured | 19 | Unmeasured |
| SRT → SRT, FFmpeg, 2 | OK | 545 | Unmeasured | 19 | Unmeasured |
| SRT → SRT, HaishinKit.kt, 1 | OK | 594 | 0 | 20 | Unmeasured |
| SRT → SRT, HaishinKit.kt, 2 | OK | 595 | 0 | 20 | Unmeasured |
| WHIP → RTSP/TCP, FFmpeg, 1 | OK | 551 | Unmeasured | 20 | Unmeasured |
| WHIP → RTSP/TCP, FFmpeg, 2 | OK | 549 | Unmeasured | 20 | Unmeasured |
| WHIP → WHEP, HaishinKit.kt, 1 | OK | 624 | 0 | 20 | Unmeasured |
| WHIP → WHEP, HaishinKit.kt, 2 | OK | 590 | 0 | 20 | Unmeasured |

Separate FFmpeg reads observed H.264 Baseline L3.1 / AAC-LC, 1280×720 and 48 kHz stereo for RTMP/SRT publication. WHIP publication was independently decoded through MediaMTX's RTSP/TCP output as H.264 Constrained Baseline L3.1 / Opus. This does not establish independent WHEP reception. Android WHEP reception was separately exercised with an independent FFmpeg WHIP publisher.

Each 20-second SDK receive request requires at least 16 complete one-second tone windows, with every analyzed window meeting left 440/right 880 Hz, per-channel RMS ≥0.005 and tone fraction ≥0.25 (±2 Hz). The video threshold is 100 buffers in the whole trial, with non-silent PCM; it is not 100 frames per second. The sample does not expose the SDK's compressed receive codec/profile, actual decoder name or hardware/software selection; these remain null.

The full-window RTMP/SRT sender counts in the table come from additional offline analysis of retained PCM during review. All windows passed: 20 per RTMP trial and 19 per SRT trial. Each SRT PCM file contains 19.999979 seconds, one sample frame short of 20 seconds, so the nearly one-second tail is not rounded up to a complete window. These content checks supplement, rather than replace, the original central-one-second acceptance verdict. The direct local Android WHIP → MediaMTX → independent WHEP leg remains untested; the independent WHEP tool control and RTSP/TCP success do not fill that gap.

##### Preparation failures, tool corrections and stop/start

Two RTMP connection waits before LAN authorization and one additional trial stopped during the permission change remain unverified. Two USB TCP-forwarded RTMP publication trials passed, but do not substitute for SRT UDP or RTC. The final authorized LAN pair is used above.

In two WHIP→RTMP reads, MediaMTX omitted Opus, so audio could not be verified. Two subsequent RTSP attempts were invalid because the external FFmpeg command used an unsupported option. Only the corrected RTSP/TCP pair is adopted; no SDK fix was made.

Stop/start used the same ordinary screen. MCP does not report actual Session instance identities, so same-instance reuse or fresh-session creation is not asserted. The prior emulator error “The surface has been released” was not observed in these Pixel receive trials; its cause and any fix remain unconfirmed.

#### Earlier measurements (excluded from the new Pixel totals)

The revisions, dates and entry points below describe their original measurements.




##### Local Android receiving (305545fd)

Codec columns describe the verified FFmpeg copy source. The SDK's compressed receive format/profile is not independently exposed by this sample. All media observations end before MediaLink scheduling. The two services use the same eight-column summary format as the Swift report.

| Publisher | Publish protocol | Receive protocol | Video codec | Audio codec | Receiver | Result | Notes |
|---|---|---|---|---|---|---|---|
| FFmpeg | RTMP | RTMP | H.264 (copy source) | AAC-LC (copy source) | HaishinKit.kt | OK | Latest pair passed after app restart; an earlier stop/start failed with a released Surface. No fix claimed |
| FFmpeg | SRT | SRT | H.264 (copy source) | AAC-LC (copy source) | HaishinKit.kt | OK | Both stop/start trials passed, including decoded L440/R880 content |

###### Audio evidence and limits

SDK/sample revision `305545fdbb41831cc9478a8c5f74ef4d61dbe166` adds debug-only stereo-tone measurements to [PR #522](https://github.com/HaishinKit/HaishinKit.kt/pull/522). The ordinary optimized ARM64 debug APK, Android 16/API 36 emulator, OpenGL ES host GPU, MediaMTX v1.21.4 and FFmpeg 9.1 were used. No camera or microphone was used.

The reused common fixture SHA-256 is `9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1`. A fresh decode checked 60 complete one-second stereo-content windows, all passing. Adjacent AAC PTS differences had no intervals ≥50 ms; the maximum was 21.334 ms. This fixture control is distinct from the diagnostic Android recording in the earlier pilot.

Each trial observes 20 seconds after the start request returns. The pilot criteria are at least 100 decoded video buffers in the whole trial, non-silent PCM, all analyzed one-second windows passing RMS ≥0.005 and expected-tone fraction ≥0.25 per channel (±2 Hz), and at least 16 complete tone windows. Incomplete tails and unsupported PCM are disclosed; no complete window remains unassessable rather than a measured tone failure.

| Trial | Decoded video buffers | Complete tone windows | Tone content | Result | Notes |
|---|---:|---:|---|---|---|
| RTMP initial 1 | 555 | 18 | Passed | OK | |
| RTMP initial 2 | 0 | 0 | Unassessable | NG | Decoder setup reported a released Surface; connection closed before decoded output |
| SRT 1 | 582 | 19 | Passed | OK | |
| SRT 2 | 582 | 19 | Passed | OK | Stop/start |
| RTMP app-restart 1 | 591 | 19 | Passed | OK | Fresh app process |
| RTMP app-restart 2 | 574 | 18 | Passed | OK | Stop/start in that process |

Pre-change APK `2c8819aa` also underwent two five-second and two twenty-second RTMP control trials. All produced decoded video/non-silent PCM, and the Surface failure was not reproduced there. That version cannot verify channel tones. The controls do not establish whether the intermittent failure is pre-existing or caused by the added measurement; no root cause is assigned.

The chart measures first decoded callbacks from a fresh pre-connect measurement baseline, and the largest decoder callback gaps. Missing output is labeled, not plotted as zero. These are not player startup, displayed freezes, physical A/V sync or one-way latency.

![Local Android decoded-buffer times and callback gaps, including the failed attempt](reports/sample-local-tone-startup-and-gaps.png)

<a href="reports/streaming-local-tone-2026-12-01-measurements.json">Sanitized six-trial measurements, separate pre-change controls and fixture checks</a>. The Surface failure and Android recording timestamp gaps remain open findings. The earlier sample and physical-device observations below remain separate cohorts.

##### Ordinary Android sample and independent peers (2c8819aa)

**Development sample-MCP pilot · measured December 1, 2026 (Japan) · unmerged candidate · no release tag.**

- **Verified:** The ordinary Android sample can drive RTMP/SRT publishing and receiving through MCP and produce numerical trial reports. Android → FFmpeg passed the stated video/stereo-tone checks in four trials, including stop/start. FFmpeg → Android produced decoded video and non-silent PCM in four trials; its full audio verdict remains unverified.
- **Settings:** Select the sample's test signal for publishing. It requests 1280×720 at 30 fps without camera/microphone input. Enable playback measurements only for the test. The independent publishing reads identified H.264 Constrained Baseline L3.2 and AAC-LC, 48 kHz stereo; an encoded 30 fps descriptor is not the measured output cadence.
- **Scope:** This is an API 36 emulator pilot of the development sample, not main/release or Pixel verification. Android channel-tone detection, physical output, A/V sync and one-way latency are unavailable. The recorded MP4 still has audio PTS gaps and is diagnostic material. WHIP/WHEP, Cloudflare and B-frame variants were not rerun in this pilot; earlier physical-device results remain a separate cohort below.

**OK** means the row's stated decoded-video and central stereo-tone criteria passed. **Unverified** means evidence for the complete verdict is missing, even if decoded buffers were observed. **NG** means an exercised criterion failed; **Excluded** means not attempted. These counts do not certify continuous or perceptually synchronized playback.

All four routes use the normal sample UI's ViewModels/StreamSession actions through its debug MCP endpoint. No instrumentation APK or Swift receiver was used in this pilot. Each row includes two 20-second observations separated by stop/start; MCP does not expose Session instance identity. For the Android receiving rows, video decoding and non-silent PCM are confirmed; Unverified identifies the missing channel-tone check and the diagnostic fixture with audio PTS gaps.

| Publisher | Publish protocol | Receive protocol | Video codec | Audio codec | Receiver | Result | Notes |
|---|---|---|---|---|---|---|---|
| HaishinKit.kt | RTMP | RTMP | H.264 (independent read) | AAC-LC (independent read) | FFmpeg | OK | 555 / 531 decoded frames; image changes and L440/R880 Hz PCM verified |
| HaishinKit.kt | SRT | SRT | H.264 (independent read) | AAC-LC (independent read) | FFmpeg | OK | 529 / 529 decoded frames; image changes and L440/R880 Hz PCM verified |
| FFmpeg | RTMP | RTMP | H.264 (copy-source; SDK receive format unverified) | AAC-LC (copy-source; SDK receive format unverified) | HaishinKit.kt | Unverified | Video/non-silent PCM confirmed (537 / 559 video buffers); channel tones unmeasured; diagnostic fixture has PTS gaps |
| FFmpeg | SRT | SRT | H.264 (copy-source; SDK receive format unverified) | AAC-LC (copy-source; SDK receive format unverified) | HaishinKit.kt | Unverified | Video/non-silent PCM confirmed (539 / 541 video buffers); channel tones unmeasured; diagnostic fixture has PTS gaps |

The sending rows observe changing decoded images, not numeric marker order. Their central tone checks and additional complete one-second PCM-content windows passed. Neither check audits source/transport timestamp continuity or speaker output.

###### Sample pilot measurement details

- Measured SDK/sample `2c8819aa3a05c466668e6eb24747a9ba0f3540b8`, based on main `865af431`; development dependency [sample MCP PR #522](https://github.com/HaishinKit/HaishinKit.kt/pull/522). Ordinary optimized ARM64 debug APK (`isDebuggable=false`), OpenGL ES host GPU, Android Emulator `sdk_gphone64_arm64`, Android 16/API 36. MediaMTX v1.21.4 and FFmpeg/FFprobe 9.1 run on the Mac. Device-side server access uses the emulator host alias, with no hosted credentials.
- Publishing uses live sample bars and tones. FFmpeg decodes 20 seconds to changing image hashes and stereo s16le PCM. The pilot threshold is at least 100 decoded frames over each complete 20-second trial, including ten distinct images, and a central one-second RMS ≥0.005 plus expected-tone fraction ≥0.25 in each channel. These are functional pilot thresholds, not a 30 fps performance guarantee. Independent codec/profile reads are separate reads of the same MediaMTX path.
- Android receiving uses the sample's recorded MP4 as a diagnostic FFmpeg copy source. Decoder observations are explicitly enabled before connect and sampled approximately once per second, for 20 seconds after the start request returns. First-buffer times start at the new measurement instance immediately before connection; they are neither player startup nor network latency. Callback order and gaps are before MediaLink scheduling, not displayed order or freezes.
- The MP4 has SHA-256 `5b82ca58617d4099287da958414e45393e7b791754ba3a2314127b7d18b95137`, duration 53.531 s, H.264 Constrained Baseline L3.2/1280×720 and AAC-LC/48 kHz stereo. Its decoded PCM is 51.669 s. Central tones and all 51 complete one-second content windows passed, but ten adjacent AAC PTS intervals are ≥50 ms (largest 620 ms). It is **not an accepted common fixture**; the cause remains unassigned. PCM-content continuity does not prove timestamp continuity.
- Android's `toneVerified` and `physicalOutputVerified` remain null. RMS alone cannot verify channel frequencies, speakers or sync. Actual receiving video codec/profile, decoder hardware/software selection and displayed marker order are not exposed here. No external live-frame clock is available, so one-way latency remains null; device clock correction cannot recover a missing source timestamp.

The chart ends at Android decoder callbacks before MediaLink. The left values are time from the measurement baseline; the right values are callback gaps. Neither plot compares screen latency, freezes or A/V sync.

![Android sample first decoded buffers and callback gaps](reports/sample-mcp-startup-and-gaps.png)

<a href="reports/streaming-sample-mcp-2026-12-01-measurements.json">Sanitized eight-trial sample measurements and fixture provenance</a>. Raw recordings, PCM, tokens and server logs remain private. Further work needs Android-side tone/content evidence and a timestamp-continuous fixture before upgrading the receiving rows to full media verification.

##### Earlier main / physical-device measurements (865af431)

Android publishes; HaishinKit.swift receives. Independent codec observations use a second RTMP read of the same server path, including SRT-published paths. MediaMTX remuxing is distinct from compressed input observed inside the Swift receiver. WHIP receive codec/payload mapping is unverified; decoded dimensions and PCM alone do not identify it.

| Publisher | Publish protocol | Receive protocol | Video codec | Audio codec | Receiver | Result | Notes |
|---|---|---|---|---|---|---|---|
| HaishinKit.kt | RTMP | RTMP | H.264 Baseline, max B=0 → h264 Baseline L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | fresh-session republication; Swift buffer 0 ms |
| HaishinKit.kt | SRT | SRT | H.264 Baseline, max B=0 → h264 Baseline L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | fresh-session republication; Swift buffer 0 ms |
| HaishinKit.kt | WHIP | WHEP | H.264 Baseline, max B=0 → Unverified | Opus → opus 48000 2ch (SDK input) | HaishinKit.swift | OK | fresh-session republication; earlier extra PCM check NG; repeat passed |
| HaishinKit.kt | RTMP | RTMP | H.264 Main, max B=0 → h264 Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms; receive request 2/2 |
| HaishinKit.kt | RTMP | RTMP | H.264 Main, max B=2 → h264 Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms; receive request 2/2 |
| HaishinKit.kt | SRT | SRT | HEVC, max B=0 → Unverified | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |
| HaishinKit.kt | SRT | SRT | HEVC, max B=2 → hevc Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |
| HaishinKit.kt | RTMP | RTMP | H.264 Main, max B=2 → h264 Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 300 ms |
| HaishinKit.kt | SRT | SRT | HEVC, max B=2 → hevc Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 300 ms; extra PCM continuity-tone check NG |
| HaishinKit.kt | RTMP | RTMP | HEVC, max B=0 → hevc Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |
| HaishinKit.kt | RTMP | RTMP | HEVC, max B=2 → hevc Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |
| HaishinKit.kt | RTMP | RTMP | HEVC, max B=2 → hevc Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 300 ms |
| HaishinKit.kt | SRT | SRT | H.264 Main, max B=0 → h264 Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |
| HaishinKit.kt | SRT | SRT | H.264 Main, max B=2 → h264 Main L3.1 | AAC-LC → aac LC 48000 2ch | HaishinKit.swift | OK | Swift buffer 0 ms |

###### Local basic routes, stop/republication and B frames

Each repeat creates a new connection/session on the same dedicated server/path. This does not verify same-instance reuse or automatic network-loss recovery. Local result rows below distinguish no-buffer order controls and 300 ms Swift playback-buffer comparisons; no retrograde-frame discard is added.

| Route / condition | Result | Frames | Marker / PTS backsteps | Median / p95 / max latency ms | Markers | Observed seconds | Clock error ±ms | Actual B frames |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| local-baseline-rtmp-2 | OK | 1050 | 0 / 0 | 293.8 / 297.8 / 349.3 | 1049 | 35.0 | 60.2 | 0 |
| local-baseline-srt-1 | OK | 1001 | 0 / 0 | 477.6 / 482.3 / 487.9 | 1001 | 33.3 | 44.7 | 0 |
| local-baseline-srt-2 | OK | 1001 | 0 / 0 | 462.8 / 466.1 / 470.7 | 1001 | 33.3 | 47.8 | 0 |
| local-baseline-whip-1 | OK | 996 | 0 / 0 | 211.5 / 216.8 / 282.3 | 996 | 33.2 | 45.3 | 0 |
| local-baseline-whip-2 | OK | 1024 | 0 / 0 | 176.6 / 193.7 / 205.2 | 1024 | 34.1 | 44.9 | 0 |
| local-main-no-b-rtmp | OK | 1024 | 0 / 0 | 175.5 / 179.9 / 224.0 | 1024 | 34.1 | 53.0 | 0 |
| local-main-b-rtmp | OK | 1012 | 0 / 0 | 324.1 / 328.3 / 372.6 | 1012 | 33.7 | 52.7 | 1082 |
| local-hevc-no-b-srt | OK | 999 | 0 / 0 | 467.9 / 484.5 / 494.6 | 999 | 33.3 | 43.7 | — |
| local-hevc-b-srt | OK | 989 | 0 / 0 | 586.5 / 601.7 / 611.4 | 989 | 32.9 | 51.8 | 59 (read-side) |
| local-baseline-rtmp-3 | OK | 996 | 0 / 0 | 168.0 / 173.1 / 185.8 | 996 | 33.2 | 59.0 | 0 |
| local-main-b-rtmp-buffer300 | OK | 988 | 0 / 0 | 628.2 / 634.1 / 645.1 | 988 | 32.9 | 57.1 | 1084 |
| local-hevc-b-srt-buffer300 | OK | 996 | 0 / 0 | 901.2 / 906.2 / 954.6 | 996 | 33.2 | 51.6 | 58 (read-side) |
| local-hevc-no-b-rtmp | OK | 997 | 0 / 0 | 185.2 / 191.0 / 220.3 | 997 | 33.2 | 46.3 | 0 (read-side) |
| local-hevc-b-rtmp | OK | 996 | 0 / 0 | 285.0 / 290.1 / 294.3 | 996 | 33.2 | 51.2 | 57 (read-side) |
| local-hevc-b-rtmp-buffer300 | OK | 987 | 0 / 0 | 591.9 / 608.8 / 627.1 | 987 | 32.9 | 59.8 | 58 (read-side) |
| local-main-no-b-srt | OK | 994 | 0 / 0 | 487.9 / 492.3 / 499.1 | 994 | 33.1 | 48.9 | 0 |
| local-main-b-srt | OK | 993 | 0 / 0 | 614.6 / 629.6 / 640.0 | 993 | 33.1 | 52.3 | 1084 |

![Local B-frame codec and receiver-buffer latency conditions; not physical display latency.](reports/streaming-main-2026-12-01-codec-latency.png)

![B-frame marker order at decoded SDK output; not physical display smoothness.](reports/streaming-main-2026-12-01-frame-order.png)

##### Post-review sender checks (f7a63e3e)

Local MediaMTX:

Latency is marker-to-Swift output, not physical display latency.

| Route / condition | Result | Frames | Marker / PTS backsteps | Median / p95 latency, ms |
|---|---|---:|---:|---:|
| RTMP → RTMP / H.264 / B≤1 | OK | 993 | 0 / 0 | 563.1 / 585.1 |
| RTMP → RTMP / HEVC / B≤2 | OK | 994 | 0 / 0 | 615.0 / 620.5 |
| SRT → SRT / H.264 / B≤1 | OK | 988 | 0 / 0 | 860.6 / 864.5 |
| SRT → SRT / HEVC / B≤2 | OK | 981 | 0 / 0 | 888.8 / 896.6 |

##### Earlier local measurements

Original main `73260a5a`, Baseline/no B, fresh sessions.

Latency is marker-to-Swift output, not physical display latency.

| Route / condition | Result | Frames | Marker / PTS backsteps | Median / p95 latency, ms |
|---|---|---:|---:|---:|
| RTMP → RTMP / Baseline / trial 1 | OK | 603 | 0 / 0 | 178.3 / 183.2 |
| RTMP → RTMP / Baseline / trial 2 | OK | 578 | 0 / 0 | 193.7 / 199.6 |
| SRT → SRT / Baseline / trial 1 | OK | 565 | 0 / 0 | 493.5 / 497.0 |
| SRT → SRT / Baseline / trial 2 | OK | 568 | 0 / 0 | 480.6 / 498.1 |
| WHIP → WHEP / Baseline / trial 1 | OK | 603 | 0 / 0 | 231.1 / 235.7 |
| WHIP → WHEP / Baseline / trial 2 | OK | 574 | 0 / 0 | 240.5 / 244.7 |

###### Additional codecs

Earlier fixed sender (`3b783c1a` / `864b6eba`), HEVC Main+B/AAC and a repeated AVC ingress-observer case.

Latency is marker-to-Swift output, not physical display latency.

| Route / condition | Result | Frames | Marker / PTS backsteps | Median / p95 latency, ms |
|---|---|---:|---:|---:|
| RTMP → RTMP / H.264 / B≤2 / ingress observer | OK | 994 | 0 / 0 | 607.3 / 611.1 |
| RTMP → RTMP / HEVC / B≤2 / trial 1 | OK | 988 | 0 / 0 | 606.0 / 610.6 |
| RTMP → RTMP / HEVC / B≤2 / ingress observer | OK | 992 | 0 / 0 | 590.0 / 606.7 |
| SRT → SRT / HEVC / B≤2 / trial 1 | OK | 988 | 0 / 0 | 896.0 / 913.4 |

HEVC read-side TS and direct RTMP publisher bytes independently identify Main/level 3.1/720p and actual B pictures. The first HEVC RTMP FFprobe subscription exposed audio only; the later direct publisher capture fills that metadata gap. Swift decoded video/PCM in both trials. This is not a HEVC/SRT restart result.

###### B frames and 300 ms buffering

All rows below use the earlier fixed Android sender (`3b783c1a` / `864b6eba`) and a 300 ms Swift receiver buffer. No unbuffered comparison was measured for this sender revision; these rows do not isolate the effect of receiver buffering.

Latency is marker-to-Swift output, not physical display latency.

| Route / condition | Result | Frames | Marker / PTS backsteps | Median / p95 latency, ms |
|---|---|---:|---:|---:|
| RTMP → RTMP / H.264 Main / B=0 | OK | 987 | 0 / 0 | 478.1 / 494.4 |
| RTMP → RTMP / H.264 Main / B≤2 / input 15 fps | OK | 493 | 0 / 0 | 735.4 / 741.2 |
| RTMP → RTMP / H.264 Main / B≤2 / input 60 fps | OK | 2048 | 0 / 0 | 536.4 / 546.2 |
| RTMP → RTMP / H.264 Main / B≤2 / trial 1 | OK | 993 | 0 / 0 | 658.5 / 664.2 |
| RTMP → RTMP / H.264 Main / B≤2 / trial 2 | OK | 997 | 0 / 0 | 620.8 / 634.9 |
| SRT → SRT / H.264 Main / B=0 | OK | 994 | 0 / 0 | 788.1 / 792.4 |
| SRT → SRT / H.264 Main / B≤2 / trial 1 | OK | 994 | 0 / 0 | 911.4 / 916.8 |
| SRT → SRT / H.264 Main / B≤2 / trial 2 | OK | 989 | 0 / 0 | 932.0 / 935.6 |

Actual 15/60 fps input versus configured 30 fps passed clock stress checks. At 60 fps the device emits AVC level 3.1 despite requesting Main 4.0: this is a clock test, not AVC-level conformance. MediaCodec provides PTS, not DTS; reconstructed timestamps are not native encoder DTS. Startup/lookahead add latency and pending lookahead is discarded on stop.

Earlier measurements (`73260a5a`, `3b783c1a` / `864b6eba`), not the latest eight-case rerun. Local latency ends at Swift output; HLS latency ends at FFmpeg decode. Physical display latency is unmeasured.

![First 100 decoded B-frame outputs; annotations describe each complete trial.](reports/streaming-main-frame-order.png)


### Cloudflare Stream

#### Current ordinary sample / Pixel 8 (29d4c52c)

| Publisher | Publish protocol | Receive protocol | Video codec | Audio codec | Receiver | Result | Notes |
|---|---|---|---|---|---|---|---|
| HaishinKit.kt | RTMPS | HLS | H.264 Baseline (set) → H.264 High L3.1 (HLS observed) | AAC-LC (receive observed) | FFmpeg | Unverified | 1/2 trials met criteria; includes stop/start; first passing request: none/2; live counters checked |
| HaishinKit.kt | SRT | HLS | H.264 Baseline (set) → H.264 High L3.1 (HLS observed) | AAC-LC (receive observed) | FFmpeg | OK | 2/2 trials met criteria; includes stop/start; first passing request: 2/2; live counters checked |
| HaishinKit.kt | WHIP | WHEP | H.264 (set) → H.264 (actual RTP) | Opus (receive observed) | aiortc | OK | 2/2 trials met criteria; includes stop/start |
| FFmpeg | WHIP | WHEP | H.264 (publisher set) → SDK compressed format unverified | Opus (publisher; SDK compressed format unverified) | HaishinKit.kt | OK | 2/2 trials met criteria; includes stop/start |

| Route / trial | Result | Total video frames | SDK PTS backsteps | Complete 1 s audio windows | One-way median / p95 ms |
|---|---|---:|---:|---:|---|
| RTMPS → HLS, FFmpeg, 1 | Unverified | Unmeasured | Unmeasured | Unassessable; no PCM | Unmeasured |
| RTMPS → HLS, FFmpeg, 2 | OK | 301 | Unmeasured | 10 | Unmeasured |
| SRT → HLS, FFmpeg, 1 | OK | 300 | Unmeasured | 10 | Unmeasured |
| SRT → HLS, FFmpeg, 2 | OK | 299 | Unmeasured | 10 | Unmeasured |
| WHIP → WHEP, aiortc, 1 | OK | 565 | Unmeasured | 20 | Unmeasured |
| WHIP → WHEP, aiortc, 2 | OK | 555 | Unmeasured | 19 | Unmeasured |
| WHIP → WHEP, HaishinKit.kt, 1 | OK | 605 | 0 | 20 | Unmeasured |
| WHIP → WHEP, HaishinKit.kt, 2 | OK | 620 | 0 | 20 | Unmeasured |

RTMPS/SRT use independent FFmpeg HLS decoding. A live source counter is OCR-read from the ordinary sample's MCP image before publishing; at least two received HLS images must carry a counter at or after that value. Recorded clocks are not used. Although 20 seconds were requested, accepted final HLS requests returned about ten seconds of PCM / ten complete windows; this is not a continuous 20-second viewing verdict. HLS acceptance requires at least 100 total video frames, changing images, central-one-second stereo tones and current-source freshness. The additional ten-window PCM checks passed, but are distinct from the SDK receiver's 16-window criterion. In the first final RTMPS publication, all three HLS requests failed to obtain media, then the auxiliary FFprobe hit its 12-second timeout. The case ended after approximately 23 seconds, without exhausting the 90-second case budget, and remains unverified; the following RTMPS publication and both SRT publications returned stale counters on request 1, then passed freshness on request 2. Observed HLS High/Main profiles belong to Cloudflare output, not the service input; the actual service-input profile remains unverified.

WHIP publication uses independent aiortc 1.9.0 / PyAV 12.3.0 WHEP reception. This external receiver was checked against FFmpeg→MediaMTX and is not bundled into the APK. It checks changing decoded images, PCM and every complete one-second tone window. Actual received RTP payloads mapped type 101 to H.264 and type 96 to Opus (48 kHz, two channels). SDP profile-level-id is negotiated metadata, not an independent input-SPS analysis. Android WHEP reception is a separate FFmpeg WHIP publication trial.

##### Retries and unverified routes

The JSON retains every receive request and freshness observation in the adopted pairs. Earlier RTMPS diagnostics decoded on request 3 after requests 1 and 2 failed, then on request 1 in the second publication. In earlier SRT diagnostics, three HLS requests obtained no media and an auxiliary FFprobe timed out after 12 seconds; the first case lasted approximately 22 seconds, without exhausting its 90-second budget. The second publication decoded media. These lack current-publish freshness proof and are excluded from the adopted-pair success count. Two initial freshness-tool trials were invalid due to Ruby compatibility; corrected trials use new output directories.

Reverse SDK receiving for RTMPS/SRT input remains unverified. The configured viewing route is HLS/DASH; the ordinary sample's StreamSession treats HTTP(S) as WHEP and has no HLS player. Input, recording and LL-HLS settings were not changed. Current settings or absence of warnings are not used to infer prior publishing conditions.

#### Earlier measurements (excluded from the new Pixel totals)





##### Earlier emulator receiving edition (305545fd)

No new hosted result is claimed. Previous results below retain their original measured revision and receiver.

##### Sample MCP pilot (2c8819aa; not rerun)

No new hosted result is claimed. The preceding physical-device Cloudflare measurements and retry history are retained below with their original SDK revision and receiver implementation.

##### Earlier main / physical-device measurements (865af431)

RTMPS/SRT → FFmpeg HLS and WHIP → HaishinKit.swift WHEP are separate paths and measurement boundaries. Codec arrows show Android settings → same-trial HLS identification where available. HLS profiles are service output, not Cloudflare ingress profiles. Android SPS/slice evidence is retained separately. Identification uses FFprobe or runtime FFmpeg demuxer-input descriptors, independently of decoded RGB/PCM.

| Publisher | Publish protocol | Receive protocol | Video codec | Audio codec | Receiver | Result | Notes |
|---|---|---|---|---|---|---|---|
| HaishinKit.kt | RTMPS | HLS | H.264 Baseline, max B=0 → h264 High L3.1 | AAC-LC → aac LC 48000 2ch | FFmpeg | OK | fresh-session republication |
| HaishinKit.kt | SRT | HLS | H.264 Baseline, max B=0 → h264 High L3.1 | AAC-LC → aac LC 48000 2ch | FFmpeg | OK | fresh-session republication; receive request 2/2 |
| HaishinKit.kt | WHIP | WHEP | H.264 Baseline, max B=0 → Unverified | Opus → opus 48000 2ch (SDK input) | HaishinKit.swift | OK | fresh-session republication |
| HaishinKit.kt | RTMPS | HLS | H.264 Main, max B=0 → h264 High L3.1 | AAC-LC → aac LC 48000 2ch | FFmpeg | OK |  |
| HaishinKit.kt | RTMPS | HLS | H.264 Main, max B=2 → h264 High L3.1 | AAC-LC → aac LC 48000 2ch | FFmpeg | OK | receive request 2/2 |
| HaishinKit.kt | SRT | HLS | H.264 Main, max B=0 → h264 High L3.1 | AAC-LC → aac LC 48000 2ch | FFmpeg | OK | receive request 2/2 |
| HaishinKit.kt | SRT | HLS | H.264 Main, max B=2 → h264 High | AAC-LC → aac LC 48000 2ch | FFmpeg | OK | previous publishing case NG; fresh publication passed |

Cloudflare's live LL-HLS setting and per-session events could not be read from the provided endpoint-only configuration. No service setting was changed. B-frame warning absence is not used to infer the setting. [Cloudflare documents B frames as unsupported with LL-HLS enabled](https://developers.cloudflare.com/changelog/post/2026-11-19-ll-hls-b-frame-warning/). This does not establish the cause of any individual startup result.

###### Per-trial measurements

These latencies end at HLS decoded output or the Swift WHEP callback, before display. HLS and SDK results are not a display-performance comparison. HLS PTS-order data is missing, not zero. Observed seconds is the native decoded-video span or HLS first-to-last valid-marker callback span, not HLS media duration.

The first Main+B/SRT publication is NG for observation volume: request 1 had 660 valid markers among 840 decoded frames (180 previous-publication markers), request 2 had 480 current markers/frames, and request 3 had no completed report at the deadline. The fresh publication passed with 899 current markers on its first receive request. This distinguishes the threshold failure from publishing or decoding failure.

| Route / condition | Result | Frames | Marker / PTS backsteps | Median / p95 / max latency ms | Markers | Observed seconds | Clock error ±ms | Actual B frames |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| cloud-baseline-rtmps-1 | OK | 900 | 0 / — | 11408.8 / 15375.6 / 16076.8 | 900 | 25.6 | 52.2 | 0 |
| cloud-baseline-srt-1 | OK | 899 | 0 / — | 9550.8 / 14301.1 / 15351.6 | 899 | 23.9 | 50.5 | 0 |
| cloud-baseline-whip-1 | OK | 1024 | 0 / 0 | 230.4 / 247.5 / 256.0 | 1024 | 34.1 | 50.9 | 0 |
| cloud-main-no-b-rtmps | OK | 899 | 0 / — | 9276.5 / 13948.3 / 14959.3 | 899 | 25.9 | 54.7 | 0 |
| cloud-main-b-rtmps | OK | 897 | 0 / — | 9584.9 / 27650.4 / 29093.3 | 897 | 40.2 | 55.5 | 1083 |
| cloud-baseline-rtmps-2 | OK | 900 | 0 / — | 9221.6 / 15231.6 / 16244.2 | 900 | 25.2 | 59.1 | 0 |
| cloud-baseline-srt-2 | OK | 840 | 0 / — | 9478.0 / 29125.3 / 30497.3 | 840 | 40.2 | 51.0 | 0 |
| cloud-baseline-whip-2 | OK | 1023 | 0 / 0 | 206.7 / 222.7 / 233.4 | 1023 | 34.1 | 42.1 | 0 |
| cloud-main-no-b-srt | OK | 898 | 0 / — | 8976.9 / 14670.9 / 15622.8 | 898 | 25.3 | 77.5 | 0 |
| cloud-main-b-srt | NG | — | — / — | — / — / — | — | — | 46.9 | 1084 |
| cloud-main-b-srt-fresh-retry | OK | 899 | 0 / — | 11752.8 / 15135.5 / 15837.7 | 899 | 23.8 | 46.2 | 1084 |

##### Post-review sender checks (f7a63e3e)

Cloudflare Stream (H.264/AAC publishing, H.264 High/AAC-LC HLS output):

Latency is marker-to-FFmpeg HLS decode, not physical display latency.

| Route / condition | Result | Frames | Marker / PTS backsteps | Median / p95 latency, ms |
|---|---|---:|---:|---:|
| RTMPS → HLS / H.264 / B≤1 / receive request 1 | OK | 898 | 0 / — | 9171.8 / 14227.0 |
| RTMPS → HLS / H.264 / B≤2 / receive request 1 | OK | 899 | 0 / — | 9169.7 / 13959.8 |
| SRT → HLS / H.264 / B≤1 / receive request 2 | OK | 899 | 0 / — | 9137.2 / 27244.4 |
| SRT → HLS / H.264 / B≤2 / receive request 2 | OK | 840 | 0 / — | 9169.6 / 27390.6 |

##### Earlier Cloudflare measurements

Original-main Baseline and fixed-sender Main rows are labeled by condition; the numeric supplement identifies each revision.

HLS latency is marker-to-FFmpeg decode; WHEP is marker-to-SDK output. These are not physical display latency comparisons.

| Route / condition | Result | Frames | Marker / PTS backsteps | Median / p95 latency, ms |
|---|---|---:|---:|---:|
| RTMPS → HLS / Baseline / trial 1 | OK | 329 | 0 / — | 23437.0 / 25892.6 |
| RTMPS → HLS / Baseline / trial 2 | OK | 390 | 0 / — | 20474.8 / 24712.0 |
| SRT → HLS / Baseline / trial 1 | OK | 448 | 0 / — | 9569.4 / 13894.9 |
| SRT → HLS / Baseline / trial 2 | OK | 448 | 0 / — | 10006.0 / 13549.6 |
| WHIP → WHEP / Baseline / trial 1 | OK | 590 | 0 / 0 | 215.3 / 232.0 |
| WHIP → WHEP / Baseline / trial 2 | OK | 564 | 0 / 0 | 249.6 / 253.2 |
| RTMPS → HLS / Main / B≤0 / trial 1 | NG | 899 | 0 / — | 9174.3 / 13554.8 |
| RTMPS → HLS / Main / B≤0 / trial 2 | OK | 899 | 0 / — | 9297.5 / 13656.7 |
| RTMPS → HLS / Main / B≤2 / trial 1 | OK | 899 | 0 / — | 8929.6 / 13624.7 |
| RTMPS → HLS / Main / B≤2 / trial 2 | OK | 900 | 0 / — | 9045.8 / 13738.9 |
| SRT → HLS / Main / B≤0 / trial 1 | OK | 899 | 0 / — | 8327.7 / 11334.0 |
| SRT → HLS / Main / B≤2 / trial 1 | OK | 899 | 0 / — | 9023.2 / 13439.2 |
| SRT → HLS / Main / B≤2 / trial 2 | OK | 899 | 0 / — | 9106.2 / 12557.2 |

The zero-B RTMPS condition is **OK**, based on the successful fresh retry. Its earlier trial received 899 frames and the expected PCM, then crashed in the debug `FrameTracker` reset/iteration race; that historical trial remains NG in the evidence. The race is fixed in [PR #520](https://github.com/HaishinKit/HaishinKit.kt/pull/520), with regression tests and CI passed. That fix is not included in these measured revisions, so device verification of the fix itself remains separate. In this earlier cohort, Main+B publications passed on their first receive requests. In the latest eight-case cohort, both Cloudflare SRT cases required a second receive request during the same publication; this differs from the fresh-publication zero-B retry above. HLS PTS-order metrics are unmeasured, not zero; HLS success does not establish native RTMP playback order.


### Shared measurement conditions and history

#### New shared conditions, provenance and boundaries

The remote main was checked and pinned to `29d4c52ce1d1c157ec3823695b4971327c599860`. PR #522 had merged at 2026-12-01 11:11:42 UTC. Skill revision: `0d9fdec309cebd7fb38589b6d7cebaf3cefe439f`, with a clean skill checkout. The original SDK checkout and unrelated worktrees were preserved. This updates report PR #521 and is not release/tag verification.

The ordinary `com.haishinkit.app` arm64-v8a debug APK was newly built with R8 and resource shrinking enabled, debuggable=false and ABI-injected testOnly=true. APK SHA-256: `344e662dded9201ab00003e3a5b82d6e75794f1f6482b1c6716cf2e2c57f5497`. JDK 21.0.10; NDK 28.2.13676358. The first build lacked the fresh worktree's Vulkan submodules; fetching their pinned revisions resolved that preparation failure without SDK edits.

Physical Pixel 8 (shiba_beta), Android 17 / API 37, build DP11.261030.003, arm64-v8a, Android user 0, OpenGL / SDR. Every device operation selected the recorded serial; the full serial is retained privately. Camera and microphone permissions stayed denied. Dedicated MediaMTX v1.21.4 processes were LAN-bound, with FFmpeg/FFprobe 9.1. OBS settings and processes were untouched.

Ordinary-sample MP4 SHA-256: `a47564503fa60b615efcfe20e555cfd450d2708ef2a55a535746d5862f1786e0`. It contained 612 decoded frames / 612 distinct hashes, H.264 Baseline L3.1 at 1280×720, a 20.4034-second video track and 20.373333 seconds of AAC-LC 48 kHz stereo PCM. Recording requested the 640 kbps default; publication requested 3109 kbps. All 20 complete one-second windows passed: minimum RMS L0.140212/R0.140077 and tone fractions L0.986693/R0.983666. Maximum adjacent AAC PTS difference was 21.334 ms, with zero ≥50 ms gaps or backsteps; video maximum was 33.511 ms with zero backsteps. Independent RTMP/SRT publishers stream-copied this approved MP4 (640 kbps recording setting). WHIP publishers re-encoded it with libx264 Baseline at 3 Mbps, g60/bf0 and libopus at 128 kbps. File-loop counter resets are neither transport backsteps nor live clocks.

The existing Swift fixture `9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1` was also rechecked: 60 complete tone windows and maximum AAC PTS spacing 21.334 ms. It was not needed as a substitute for the new Android receive trials. Earlier Android-recording timestamp gaps belong to a different file/run; this passing recording establishes neither their cause nor a fix.

SDK video/PCM observations are decoder callbacks before MediaLink scheduling. Startup begins with a measurement instance created before connection, not when connect returns. FPS is the callback average over its observed span, distinct from total frames. Maximum callback gaps are not display-freeze counts. Host-minus-device clock checks: -2808.3 to -2772.5 ms; midpoint uncertainty 23.4–49.1 ms. No corresponding live wall-clock boundary was established, so one-way latency, physical display, speaker output and perceptual A/V sync remain null.

New primary trial counts by result: `{"Cloudflare Stream":{"Unverified":1,"OK":7},"MediaMTX":{"OK":12}}`. Preparation, USB supplements, invalid external-tool trials and HLS without freshness proof are separate cohorts. HEVC, AV1, VP8/VP9, Enhanced RTMP Opus, B frames and HLG were not verified in this physical ordinary-sample run; older revisions do not fill those gaps.

<a href="reports/pixel8-main-2026-12-01-measurements.json">Sanitized trials, fixture validation, environment and clock checks</a>. Endpoints, keys, raw logs, PCM and recordings are not published.

![Ordinary-sample receive callback measurements, not physical playback latency.](reports/pixel8-main-startup-and-gaps.png)

The chart shows only measured SDK receive startup, maximum callback gaps and complete tone windows. No one-way latency chart or invented missing values is included.

#### Earlier shared conditions and history





##### Main / physical-device conditions (865af431)

These physical-device results measured the earlier main implementation with a dedicated test entry and different receiver. They are retained as SDK-to-SDK/hosted evidence, not substituted for the Android sample receiving tests above.

**Separately measured main candidate · no release tag · measured December 1, 2026 (Japan).**

- **Verified:** The MediaMTX and Cloudflare routes marked OK for this measured revision delivered progressing video and decoded non-silent stereo PCM. Main/B and HEVC/B output-order controls are reported separately. 27/28 completed cases met the media runner criteria; this count is not an output-order verdict.
- **Settings:** Publishing used 720p30, approximately 3 Mbps, a two-second keyframe interval, 48 kHz stereo, AAC-LC for RTMP/SRT and Opus for WHIP. B-frame generation is measured separately from the requested maximum. A Swift receiver buffer is a receiver-side comparison setting; no Android publishing buffer recommendation is inferred.
- **Scope:** Two received PCM windows missed the additional tone-continuity threshold despite passing the central tone check; details and an offline source control are below. Physical display, speakers, player-clock progress and perceptual A/V sync were not measured. SDK compressed-video receive codec/profile and WebRTC payload mapping remain unverified; audio-converter input formats are recorded separately. Retries are retained.

**OK** meets the row's video/PCM conditions and, for local rows, zero marker/PTS backsteps. **NG** fails an exercised condition. **Unverified** lacks required evidence. **Excluded** is outside this edition. Media-runner success and output-order judgments are separate; successful retries retain earlier failed requests.



- Publisher SDK `865af43130d6f6553a5344c450ad02a61de0b522`; Swift receiver `bde6935286572c24ffb986661c8cb3e42d8b3418`. Pixel 8, Android 17/API 37 (`DP11.261030.003`); arm64 Mac, macOS 27.2.1 (26B131), pinned Xcode 27.2 (27B52). Test-app targetSdk is 28 except the first Cloudflare Baseline RTMPS case (37). MediaMTX v1.21.4 on the same LAN; Cloudflare deployed version unavailable. FFmpeg 9.0.2.
- Shared Swift-generated 60-second SDR fixture SHA-256 `9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1`; generator revision `578c0aa845e1eaf98fa3d1e7c6ebc35506eaae4c`. Existing source material was reused and hash-checked; all numerical trials in this edition were newly measured. The old Pixel 5a/development report was read only for missing evidence and contributes no measurements here.
- Publishers run up to 60 seconds, native receive requests 35 seconds, HLS 30 seconds, per-case decision deadline 90 seconds. Native thresholds: 900 decoded frames/markers and ≥30 s observed video; HLS: 810 decoded frames/markers and stereo tone checks. Publisher completion and connected-at-end are required. Native local output ordering is an additional report verdict, separate from runner media pass.
- Publishing encoder diagnostics inspect MediaCodec output formats and AVC SPS; a test-only output listener forwards ownership/callbacks unchanged while counting AVC I/P/B. This adds diagnostic overhead. AVC counters attach three seconds after publication; independent read snapshots cover about five seconds, while direct ingress captures cover the publishing session. HEVC B evidence comes from an independent compressed read, not the AVC listener. Read-side packet timing is not native encoder DTS or direct ingress capture.
- Native Swift video is observed at StreamOutput after MediaLink; AudioPlayer is not attached. Playback-head progress, displayed frames and speaker sound are not inferred from callbacks.
- SDK latency runs from Android runtime marker overlay to the Swift decoded-frame callback; HLS latency ends at FFmpeg decoded RGB output. ADB host/device clock midpoint correction is measured before and after every completed case; conservative uncertainty is shown per trial. Timestamp resolution is 1 ms. Callback gaps and HLS segment catch-up are not display freezes. Initial video/audio timing differences are not A/V sync measurements.
- PCM is checked at 48 kHz stereo against L440/R880 Hz in a central one-second window. A second check inspects each complete one-second PCM window; its partial tail is excluded. This is decoded content continuity, not speaker output, a PTS/loss audit or perceptual sync. All receive requests with PCM are retained, including unsuccessful requests.

###### Startup requests and audio evidence

The additional whole-window PCM check is separate from the predefined central one-second acceptance criterion. It found a right-channel tone fraction below 0.25 at PCM-file seconds 23–24 in local Baseline WHIP (0.2052; RMS 0.06494) and 11–12 in local HEVC+B/SRT with 300 ms Swift buffering (0.2332; RMS 0.05618). RMS exceeded the 0.005 threshold; these are spectral-threshold misses, not observed silence. The Baseline WHIP repeat passed this additional check. The common fixture's offline AAC decode passed all 60 complete one-second windows. Sender, transport, receiver and measurement contributions are not isolated; the cause remains unconfirmed and no SDK fix is claimed. Full minima, thresholds and failing windows remain in the data.

A zero-window PCM check is unassessable, not an observed tone-threshold failure. The original receive-request failures and machine-readable flags are retained.

28 publishing cases contain 36 receive requests. 7 cases required multiple receive requests; request numbers and failed/short attempts remain in the data. Video/audio startup begins at each receive request, not publisher connect. HLS audio is first PCM-file write; SDK audio is first decoded callback.

| Route / attempt | Runner pass | Publish connect ms | First video ms | First audio ms | PCM seconds / central tone / continuity |
|---|---|---:|---:|---:|---|
| cloud-baseline-rtmps-1 / 1 | true | 968.2 | 4805.6 | 4813.2 | 30.0 / true / true |
| local-baseline-rtmp-2 / 1 | false | 245.4 | — | — | 0.0 / unverified / unassessable (no PCM) |
| local-baseline-rtmp-2 / 2 | true | 245.4 | 218.4 | 216.1 | 35.2 / true / true |
| local-baseline-srt-1 / 1 | true | 209.1 | 2110.5 | 170.9 | 35.3 / true / true |
| local-baseline-srt-2 / 1 | true | 156.3 | 1715.3 | 157.6 | 34.9 / true / true |
| local-baseline-whip-1 / 1 | true | 315.3 | 1888.6 | 178.6 | 37.3 / true / false |
| local-baseline-whip-2 / 1 | true | 411.8 | 1865.7 | 143.8 | 38.3 / true / true |
| local-main-no-b-rtmp / 1 | false | 259.1 | — | — | 0.0 / unverified / unassessable (no PCM) |
| local-main-no-b-rtmp / 2 | true | 259.1 | 1293.3 | 26.8 | 35.4 / true / true |
| local-main-b-rtmp / 1 | false | 254.5 | — | — | 0.0 / unverified / unassessable (no PCM) |
| local-main-b-rtmp / 2 | true | 254.5 | 1555.5 | 35.0 | 35.3 / true / true |
| local-hevc-no-b-srt / 1 | true | 214.5 | 2138.8 | 153.0 | 35.3 / true / true |
| local-hevc-b-srt / 1 | true | 242.2 | 2176.8 | 176.9 | 35.0 / true / true |
| cloud-baseline-srt-1 / 1 | true | 843.9 | 5387.4 | 5394.4 | 30.0 / true / true |
| cloud-baseline-whip-1 / 1 | true | 1446.9 | 1868.7 | 1226.8 | 37.1 / true / true |
| cloud-main-no-b-rtmps / 1 | true | 788.9 | 5818.0 | 5826.8 | 30.0 / true / true |
| cloud-main-b-rtmps / 1 | false | 448.2 | 2829.4 | 2836.7 | 29.9 / true / true |
| cloud-main-b-rtmps / 2 | true | 448.2 | 1645.1 | 1653.6 | 30.0 / true / true |
| local-baseline-rtmp-3 / 1 | true | 202.6 | 1968.4 | 31.0 | 35.2 / true / true |
| local-main-b-rtmp-buffer300 / 1 | true | 232.2 | 2279.1 | 22.0 | 35.2 / true / true |
| local-hevc-b-srt-buffer300 / 1 | true | 166.8 | 2358.5 | 156.7 | 35.3 / true / false |
| local-hevc-no-b-rtmp / 1 | true | 292.3 | 1885.3 | 38.4 | 35.1 / true / true |
| local-hevc-b-rtmp / 1 | true | 324.9 | 1927.3 | 41.1 | 35.1 / true / true |
| local-hevc-b-rtmp-buffer300 / 1 | true | 259.6 | 2203.2 | 26.5 | 35.1 / true / true |
| local-main-no-b-srt / 1 | true | 223.0 | 2142.5 | 164.6 | 35.1 / true / true |
| local-main-b-srt / 1 | true | 203.6 | 2064.5 | 168.4 | 35.1 / true / true |
| cloud-baseline-rtmps-2 / 1 | true | 598.5 | 5587.7 | 5596.2 | 30.0 / true / true |
| cloud-baseline-srt-2 / 1 | false | 434.6 | 2311.8 | 2319.6 | 30.0 / true / true |
| cloud-baseline-srt-2 / 2 | true | 434.6 | 1802.3 | 1811.6 | 28.0 / true / true |
| cloud-baseline-whip-2 / 1 | true | 1561.8 | 1881.3 | 1104.5 | 37.2 / true / true |
| cloud-main-no-b-srt / 1 | false | 391.4 | — | — | — / nil / nil |
| cloud-main-no-b-srt / 2 | true | 391.4 | 2995.8 | 3005.0 | 30.0 / true / true |
| cloud-main-b-srt / 1 | false | 501.8 | 2850.5 | 2857.9 | 28.0 / true / true |
| cloud-main-b-srt / 2 | false | 501.8 | 2419.6 | 2427.5 | 16.0 / true / true |
| cloud-main-b-srt / 3 | Unverified | 501.8 | — | — | — / nil / nil |
| cloud-main-b-srt-fresh-retry / 1 | true | 785.9 | 6172.4 | 6180.1 | 30.0 / true / true |

###### Preparation history and evidence

Additional RTMP cases used a transparent TCP relay to the same MediaMTX solely for direct publisher-byte capture. This adds diagnostic overhead and is not another streaming server. All-tag arrival order and individual audio/video DTS order are separate observations; cross-track interleaving alone is not classified as a timestamp defect. The Main/RTMP buffer comparison also changes this diagnostic path, so its latency difference is not an isolated buffer-effect estimate. These direct bytes are distinct from server read-side normalization; no native MediaCodec DTS was exposed.

| Case | Video / audio DTS backsteps | All-tag DTS backsteps | CTS min / max ms | Direct compressed B pictures |
|---|---:|---:|---:|---:|
| local-baseline-rtmp-3 | 0 / 0 | 1778 | 0 / 0 | 0 |
| local-main-b-rtmp-buffer300 | 0 / 0 | 0 | 32 / 135 | 1138 |
| local-hevc-no-b-rtmp | 0 / 0 | 379 | 0 / 0 | 0 |
| local-hevc-b-rtmp | 0 / 0 | 0 | 33 / 101 | 869 |
| local-hevc-b-rtmp-buffer300 | 0 / 0 | 0 | 33 / 101 | 869 |

The first local targetSdk-37 attempt timed out before the publishing stage and has no completed sender report. It is an invalid/incomplete preparation attempt, not an SDK media NG. Shell TCP and ping were reachable; targetSdk-28 test-app runs subsequently reached MediaMTX. The exact cause of the target-37 LAN timeout remains undetermined. The first Cloudflare Baseline RTMPS case used targetSdk 37; remaining cases used targetSdk 28. Test-app target settings do not alter SDK source.

The original test APK targetSdk 23 was rejected by Android 17 before execution. The current fixture generator helper references a moved Swift source path, so the hash-verified common fixture was used. The private receiver was extended only to select the existing Swift `setBufferTime` API. Homebrew FFmpeg lacks SRT input, so independent SRT-path codec observations use MediaMTX RTMP remux readout. These are tool/setup adjustments, not SDK fixes. No SDK executable source was changed.

<a href="reports/streaming-0.21.2-main-2026-12-01-measurements.json">Sanitized per-trial data</a> retains all completed cases, every receiver request, max latency, sample counts, missing values, codec/profile observations and PCM checks. <a href="reports/streaming-0.21.2-main-2026-12-01-provenance.json">Provenance and references</a> identifies the skill revision and consulted files. Secret configurations, raw logs, PCM, recordings and private playlist URLs are excluded from the SDK repository. Source skill revision: `7c630a4510d3b1d9a4343faf76475baec131cb7a`.

###### Evidence to collect next and comparison charts

![Entire SDK callback windows; independent axes, not physical display-freeze counts.](reports/streaming-main-2026-12-01-callback-intervals.png)

Observe compressed SDK receiving tracks, actual WHEP payload/codec mapping, decoder hardware/software selection, direct publishing DTS/CTS and Cloudflare ingress independently where access permits. Obtain read access to actual LL-HLS settings and same-trial event logs before diagnosing B-only hosted failures. Physical screen/speaker observation and a synchronized capture method are required for display freezes and perceptual A/V sync. Loss/bandwidth stress, long-run behavior, alternate resolutions, Twitch, same-instance reuse and forced-disconnect recovery were outside this edition. This is candidate evidence, not release verification.

![Runtime marker to decoded output; MediaMTX and Cloudflare have independent axes and boundaries.](reports/streaming-main-2026-12-01-latency.png)

##### Earlier measured revisions — retained history

The following snapshot is historical: original-main `73260a5a` (12 OK), the earlier fixed-sender sweep (18 OK / 1 NG), and reviewed `f7a63e3e` (8 OK) remain separate from the new `865af4313` cohort. References to ‘latest’ below describe that historical snapshot only. Its failed sender, successful retry, omissions, test counts, original dates, numeric data and four chart bytes are preserved; none are new-main results.

The retained earlier report reformatted existing measurements; this documentation update adds no connection trial. The earlier fixed-sender sweep comprises **18 OK / 1 NG**, with the failed zero-B RTMPS trial and successful retry retained separately. Original-main Baseline has 12 OK trials, reported separately. Earlier/intermediate diagnostics are excluded from those counts.

###### Earlier shared conditions

- Pixel 8, Android 17/API 37, OpenGL; arm64 Mac/macOS 27.2.1 receiver. MediaMTX 1.21.4 on the same LAN and the existing Cloudflare Stream input are reported separately.
- Common Swift-generated SDR source: 1280×720, 30 fps, target video 3 Mbps, 2-second keyframes. Actual compressed bitrate can be lower for this simple signal. RTMP/SRT use AAC-LC 48 kHz stereo/128 kbps; WHIP uses Opus. PCM is checked against L=440 Hz / R=880 Hz.
- Fixed publications last 60 seconds. Local requests last 35 seconds and require ≥30 seconds of progressing video; HLS requests 30 media seconds. Baseline publications last 50 seconds, with 20-second native/15-second HLS requests. Startup can shorten actual decoded windows; frame counts are not comparable FPS measurements. Each case is bounded to 90 seconds.
- Native video is observed at Swift `StreamOutput` after `MediaLink`; audio is decoded PCM. `AudioPlayer` was **not attached**. HLS is observed at decoded RGB/PCM pipes, with segment buffering/catch-up. Callback gaps are not physical display-freeze counts.
- Runtime marker latency is corrected using ADB midpoint clock measurements before/after each case. The supplement retains median/p95/**maximum**, marker counts, PCM duration and per-trial clock uncertainty. First video/PCM decode-time differences are not perceptual A/V-sync measurements.
- In the 19 fixed-sender trials, every complete one-second PCM window was checked for RMS and tone energy (±2 Hz): 629 windows passed, including received audio from the failed sender trial; the final partial second is excluded. Original-main Baseline checked a central one-second excerpt only. Neither check measures speaker output or packet loss.
- Physical display, audible output, audio playback-clock progress, perceptual A/V sync, Android receiving, HDR, long-duration operation, timestamp wrap, same-instance reuse, network-loss recovery, arbitrary midstream drops/cadence changes and bandwidth starvation remain unverified/outside scope.

###### Post-review shared conditions and totals (f7a63e3e)

Reviewed executable `f7a63e3ea29e475f8b5a2b00adb6f5f9b09b028e` was additionally measured on December 1, 2026: **8/8 OK**. The revision tolerates representable ordinary PTS jitter and calibrates initial cadence only from resolved timestamps, including when first audio is delayed. Fresh connections/StreamSessions and the same device, source, codecs, 60-second publication and receiver boundaries were used. Local Swift receivers retain 300 ms buffering. The earlier 19-trial sweep and its NG remain separate evidence; the charts below retain their earlier measured revisions, not this post-review rerun.

AVC B pictures were observed in all six H.264 publishers. Direct HEVC RTMP publisher bytes and the HEVC SRT read capture independently confirm actual B pictures. Every complete one-second PCM window in the eight accepted receive attempts passed (256 additional windows); physical output and perceptual A/V sync remain unmeasured. The numerical supplement, including all eight latest cases, retains the clock uncertainty, maximum latency, attempt count, observed codecs and exact revision for each case.

Local checks for the reviewed revision passed: 8 common timing tests, 147 RTMP tests, and 29 SRT tests with 38 skips/zero failures. Earlier test counts below belong to the original sweep.

###### Earlier sender diagnostics

Original main `73260a5a` produced only two decoded local Main+B frames per trial: non-monotonic PTS differences were written as unsigned RTMP timestamp deltas with CTS=0. An intermediate RTMP fix restored local video while Cloudflare HLS stayed HTTP 204. The later shared timing change retains track origins and orders emission by DTS; Cloudflare subsequently passed. Its internal rejection reason is unknown. Invalid observer-startup and expiring-segment calibration trials are not acceptance successes.

Direct publisher-ingress captures before MediaMTX contain 4,599 AVC/AAC and 4,596 HEVC/AAC media tags, with zero global DTS backsteps, no per-track DTS duplicates and nonnegative video CTS. These observations are distinct from MediaMTX read-side normalization. SRT read-side PES has separate PTS/DTS; observed PCR did not reverse.

###### Earlier comparison charts, output intervals and evidence

Earlier measurements (`73260a5a`, `3b783c1a` / `864b6eba`), not the latest eight-case rerun. Local latency ends at Swift output; HLS latency ends at FFmpeg decode. Physical display latency is unmeasured.

![Marker-to-output latency; local SDK and hosted HLS have separate axes and measurement boundaries.](reports/streaming-local-hosted-latency.png)

Earlier measurements (`73260a5a`, `3b783c1a` / `864b6eba`), not the latest eight-case rerun. Local latency ends at Swift output; HLS latency ends at FFmpeg decode. Physical display latency is unmeasured.

![Additional local codec latency.](reports/streaming-codec-latency.png)

Earlier measurements (`73260a5a`, `3b783c1a` / `864b6eba`), not the latest eight-case rerun. Local latency ends at Swift output; HLS latency ends at FFmpeg decode. Physical display latency is unmeasured.

![SDK output intervals; separate axes, not screen-freeze counts.](reports/streaming-callback-intervals.png)

The dashed line is 33.3 ms at 30 fps. Output batches and callback gaps do not describe display refresh or speaker timing. Codec metadata identifies hardware `c2.exynos.h264.encoder` / `c2.exynos.hevc.encoder` and software `c2.android.aac.encoder` / `c2.android.opus.encoder`. Baseline AVC SPS is profile_idc 66/level_idc 31; Main AVC is 77/31. Swift decoder hardware/software selection and WHEP compressed payload/profile mapping are unverified.

[Sanitized per-trial numeric data](https://github.com/HaishinKit/HaishinKit.kt/blob/6193fddc8e1d5ac7a7f5eb8bd6eced86ff01d56f/haishinkit/reports/streaming-0.21.2-measurements.json) retains failed trials and missing values. Fixed SDK: `3b783c1ad4c2737f939af0c563ea3e19fc3fbb53`; formatting-only extra/retry SDK: `864b6eba6a5b1467ec058527bd7965160583f1c9`. Baseline SDK: `73260a5a67055243613060189d0a2b3ca6f7c67a`; Swift receiver: `3f209822387d64e404a1998c428402aca77912b8`. Source SHA-256: `9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1`. Tools, raw endpoint logs and recordings stay private.

Focused timing tests: 6 passed; RTMP: 146 passed; SRT: 28 passed/38 skipped/zero failures. Skips are not successes, and unit checks are separate from live interoperability. Affected Kotlin style, Android lint, Dokka and probe APK builds passed.

###### Evidence to collect next

Prioritize WHEP compressed payload/profile identification, actual Swift decoder selection, and Cloudflare Live Input LL-HLS settings/events where accessible. Do not infer them from decoder output or the service's general capabilities. Prepare observation methods before checking physical display, audible output, audio-clock progress or perceptual A/V sync. Same-instance reuse, loss and bandwidth shortage require future agreed scope.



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

## Optional playback observations

`Stream.playbackObserver` accepts a `StreamPlaybackObserver` for explicit diagnostic
sessions. It is `null` by default. The observer receives decoded video timestamps
and read-only PCM views before MediaLink scheduling; it must consume buffers
synchronously, be thread-safe, and avoid blocking codec threads. Detach it before
releasing application-owned measurement state, accounting for an in-flight callback.
These are decoder observations, not rendered-frame or audible-output guarantees.
The sample's debug MCP tools demonstrate opt-in numerical tracking without a
separate instrumentation APK.

## Audio/video test signal

`TestSignalScreenObject` renders moving 720p bars without a camera. Its optional
`audioSource` produces PCM16 stereo at 48 kHz (left 440 Hz/right 880 Hz, peak 0.2).
Attach this input explicitly to a free MediaMixer audio track, as with an asset's
audio source. Audio is not sent to the local speaker. Detaching the input stops it;
opening it again resets the sample timeline. Its generated audio/video clocks are
not calibrated for absolute synchronization measurements.

```kotlin
val signal = TestSignalScreenObject()
mixer.screen.addChild(signal)
mixer.attachAudio(0, signal.audioSource).getOrThrow()
// Start the regular mixer and publishing/recording session.
// Later: mixer.attachAudio(0, null); mixer.screen.removeChild(signal)
```

The sample selects this source through the same visible UI and debug MCP controls,
and can record it to MP4 for reuse by independent FFmpeg/OBS peers.


### Portable scenes and rights (development)

`SceneCollection.write(includeCredits = false)` is the multi-scene 0.2.0 save API; SceneFile writes one entry in that same format. It
preserves the complete snapshot, every supplied resource and every rights entry,
including unreferenced media, PAG, Lottie JSON and unknown node types. Permissions
never remove media or create replacement nodes, even when denied, unknown or conditional.
The receiver's playback capabilities are a separate concern. External URLs and linked
animation images/fonts are not fetched automatically; callers supply all required bytes.

Each entry requires its own rights object, using `{"assets":[]}` when empty; new collections do not contain root rights.json. Legacy integer version 1
(0.1.0), manifestless legacy ZIPs and resource-free standalone JSON remain readable.
Unknown versions or rights fields/permission values fail instead of being discarded.
Pass the loaded rights and resources into any reconstructed SceneFile. Ledger asset
IDs need not equal node IDs; mediaPath references a scene-local logical resource resolved by that entry’s resources map. IDs may repeat with different declarations in another scene.

The optional SceneRights.scene / SceneAttribution records title, creators,
rightsHolders, sourceUrl, license, credit and modifications for the composition.
All fields are optional, and scene-only attribution with an empty assets array is valid.
Its license never overrides individual asset licenses. Credits list the scene first.

Rights are descriptive metadata, not DRM, tamper prevention, a legal guarantee or
redistribution enforcement. Signatures and detection of extracted/repacked media changes
are deferred. SHA-256 addresses must match the supplied bytes for deduplication consistency, but neither those addresses nor ZIP CRC establish an author-approved original. Saving or copying does not grant permission. Applications
present declarations and obtain any necessary confirmations. No permission is inferred
from license names alone. The API preserves metadata without URL/text sanitization;
keep credentials and private evidence outside portable archives.

The root assets array and unique nonempty asset IDs are required; other fields are
optional. liveStreaming, monetizedStreaming, archive, templateRedistribution and
appBundling accept allowed/denied/unknown/conditional. Missing means unknown; conditions
belong in license.terms. All states are preserved without affecting saved media.
Custom license URLs/terms survive without an SPDX ID. rights.credits and optional
CREDITS.txt derive from the same ledger, including license links and modifications.

Limits are aggregate as described above; each ledger permits at most 256 assets. Compare expanded entry names, JSON and
media bytes for interoperability, not compression output.

The existing sample editors explicitly reject imports with nonempty ledgers because
they do not yet retain them. Use the library APIs for 0.2.0 rights workflows; no rights
editor is introduced here.


A custom ScreenObject implements SceneResourceProvider and returns SceneResources
with its media bytes and optional asset declarations. Its elements serialize state and
media/<filename> references. The app calls SceneFile.capture(root, rights = authorship)
and then write(); it does not switch on node types or gather per-type resources.

```kotlin
class TimerScreenObject(private val clockPNG: ByteArray) : ScreenObject("timer"), SceneResourceProvider {
    override val type = "example.timer"
    override var elements = mapOf("mode" to "countdown", "clockImage" to "media/clock.png")
    override fun sceneResources() = SceneResources(
        resources = mapOf("clock.png" to clockPNG),
        assets = listOf(SceneAssetRights("clock-face", "media/clock.png"))
    )
}
val file = SceneFile.capture(root, rights = sceneAuthorship)
val bytes = file.write(includeCredits = true)
```

Capture visits the root and all container descendants, invoking each provider once.
Call it on the hierarchy's owning thread, serialized with state edits. Synchronous
providers return prepared bytes and must not mutate the tree. Contributions are copied
away from provider-owned byte arrays, maps and lists. Same name/same bytes and same
asset ID/same declaration are deduplicated; conflicts, invalid paths/aliases, provider
failures, cycles and limits abort. Providers choose stable names within each scene; capture
does not rename custom references. All media types and permission states are preserved.
Scene authorship remains in SceneRights.scene, separate from provider asset declarations.

The contract is opt-in; capture does not introspect arbitrary fields or fetch URLs for
non-provider objects. Pass loaded resources/rights as the base when recapturing imported
unsupported objects. The custom-timers.scene attachment is also generated from actual
provider objects in both SDKs, with the clock supplied by the objects rather than app-side
collection. The timer fields are illustrative, not a built-in timer renderer.
