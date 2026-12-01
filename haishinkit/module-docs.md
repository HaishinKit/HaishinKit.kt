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

## Streaming compatibility report

**Tested November 29, 2026 (Japan time)** · [日本語](https://github.com/HaishinKit/HaishinKit.kt/blob/main/haishinkit/streaming-compatibility.ja.md)

**Release version:** unassigned — preliminary development test.

All six short tests delivered decoded video and non-silent stereo audio. Retries and untested areas are listed below.

## Why this report matters

Support for the same protocol does not guarantee the same behavior across services. A connection can succeed while publishing or audio playback fails. Past reports include:

- [HaishinKit.kt #448](https://github.com/HaishinKit/HaishinKit.kt/issues/448): an extra RTMP command argument prevented publishing to Cloudflare Stream.
- [HaishinKit.swift #1540](https://github.com/HaishinKit/HaishinKit.swift/issues/1540): SRT audio was reported missing on Mux and later confirmed working after a fix.

These cases make tests against real streaming services necessary, including received video and audio. To sustain this testing and publish the results, we ask corporate sponsors to help cover paid service subscriptions and streaming traffic.

## Test conditions

- **Publisher:** Pixel 5a, Android 14 / API 34.
- **Receiver:** arm64 Mac, macOS 27.2.1 (26B131); Android playback was not tested. Swift SDK for MediaMTX/WHEP; FFmpeg 9.0.2 for HLS.
- **Source:** the same Swift-generated 60-second test clip for both SDKs, with runtime timestamps and frame numbers.
- **Video settings:** SDR H.264 Baseline 3.1, 1280×720, 30 fps, 3 Mbps target, two-second keyframe interval, no B frames.
- **Audio settings:** 48 kHz stereo, 128 kbps; AAC-LC for RTMP/SRT, Opus for WHIP. Left: 440 Hz; right: 880 Hz.

Latency runs from timestamp overlay to decoded video, before display. p95 means 95% of valid marker samples were at or below that value. ADB clock correction was measured before and after each case; the table includes its estimated error. Clock asymmetry or changes can add error.

## MediaMTX connection tests

[MediaMTX v1.21.4](https://github.com/bluenviron/mediamtx/releases/tag/v1.21.4) on a Mac on the same LAN. Publishing: 20 seconds per case; reception: up to 8 seconds per attempt.

| Publish → receive | Video / audio | Valid markers | Median ms | p95 ms | Max ms | Clock-correction error ms |
|---|---|---:|---:|---:|---:|---|
| RTMP → RTMP | Decoding verified | 220 | 93.2 | 210.4 | 274.2 | ±21.8 |
| SRT → SRT | Decoding verified | 214 | 382.8 | 415.5 | 535.9 | ±22.4 |
| WHIP → WHEP | Decoding verified | 55 | 74.3 | 174.5 | 177.7 | ±20.3 |

**Retries and setup changes**

- The first WHEP attempt failed to establish ICE. The second received 55 valid markers near the end of publishing; the observation was brief.

## Cloudflare Stream connection tests

[Cloudflare Stream](https://www.cloudflare.com/products/stream/). Publishing: 50 seconds per case. HLS reception: 15 seconds of media; WHEP reception: 20 seconds. Methods ran sequentially.

| Publish → receive | Video / audio | Valid markers | Median ms | p95 ms | Max ms | Clock-correction error ms |
|---|---|---:|---:|---:|---:|---|
| RTMPS → HLS | Decoding verified | 446 | 19122.0 | 21548.0 | 22274.8 | ±23.4 |
| SRT → HLS | Decoding verified | 327 | 10753.4 | 13534.5 | 14028.1 | ±22.0 |
| WHIP → WHEP | Decoding verified | 556 | 81.4 | 208.6 | 421.7 | ±19.0 |

HLS includes buffering and segment delivery. HLS and WHEP figures are not a like-for-like performance comparison.

**Retries and exclusions**

- The first RTMPS test was accidentally interrupted by the next test. It was excluded and rerun on its own. SRT and WHIP received media on their first attempts.

### Initial reception

Times start at the receive request. HLS audio records the first detected PCM-file write; WHEP audio records the first decoded callback. Audible playback was not measured.

| Route | First decoded video, s | First audio observation, s | Audio boundary | Attempt |
|---|---:|---:|---|---|
| RTMPS → HLS | 12.683 | 12.688 | PCM file write | Standalone rerun after an interrupted test |
| SRT → HLS | 5.089 | 5.097 | PCM file write | First receive attempt |
| WHIP → WHEP | 1.916 | 1.229 | Decoded-audio callback | First receive attempt |

RTMPS values use the completed standalone rerun.

## Untested and unmeasured

- Long-running stability, continuous loss-free delivery, disconnect/reconnect, and receiver recovery time.
- Display/speaker output, display freezes, audio latency, and A/V synchronization.
- Other devices/networks, bandwidth/RTT/loss, and a complete per-case audit of received video format, bitrate, and frame rate.

Publishing completion and advancing video markers were verified. Audio checks used PCM duration plus RMS and channel tones in a central one-second window. These are observations in the stated environment, not service-provider certification or a production guarantee. HaishinKit defines the test conditions and criteria.

<details>
<summary>Measurement and reproducibility details</summary>

- Measured source: [`4b647cfd99006ee4945894fbedd09e36f0ecfa0b`](https://github.com/HaishinKit/HaishinKit.kt/commit/4b647cfd99006ee4945894fbedd09e36f0ecfa0b).
- Clip SHA-256: `9586eb2dc7f64adb3d423a98b1ff451e1d03d9df0a227da01608eca95f16cfd1`.
- Percentiles use nearest rank. Marker counts are sample counts, not a frame-loss audit. Static tones do not measure audio latency or A/V sync.
- Reproduction: pin the source, generate and hash the clip, run publishers/receivers sequentially, and retain raw timestamps, PCM checks, retries, and clock measurements.
- Reports and redacted logs are retained locally. A public evidence bundle and related issue links are not publicly attached. Cloudflare's deployed software version was not recorded.

</details>

## Support this work

The service subscriptions needed for this report are funded by sponsorship. We plan to use support through [GitHub Sponsors](https://github.com/sponsors/shogo4405) for service fees, streaming and data transfer, devices, mobile connectivity, testing, and report writing. Results will be public, with updates at the same URL for each minor release. Previous editions remain in Git history.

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
