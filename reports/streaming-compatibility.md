# Module reports

## Streaming compatibility report

**Tested November 29, 2026 (Japan time)** · [日本語](https://github.com/HaishinKit/HaishinKit.kt/blob/main/reports/streaming-compatibility.ja.md)

**Release version:** unassigned — preliminary development test.

All six short tests delivered decoded video and non-silent stereo audio. Retries and untested areas are listed below.

## Test conditions

- **Publisher:** Pixel 5a, Android 14 / API 34.
- **Receiver:** arm64 Mac, macOS 27.2.1 (26B131); Android playback was not tested. Swift SDK for MediaMTX/WHEP; FFmpeg 9.0.2 for HLS.
- **Source:** the same Swift-generated 60-second test clip for both SDKs, with runtime timestamps and frame numbers.
- **Video settings:** SDR H.264 Baseline 3.1, 1280×720, 30 fps, 3 Mbps target, two-second keyframe interval, no B frames.
- **Audio settings:** 48 kHz stereo, 128 kbps; AAC-LC for RTMP/SRT, Opus for WHIP. Left: 440 Hz; right: 880 Hz.

Latency runs from timestamp overlay to decoded video, before display. p95 means 95% of valid marker samples were at or below that value. ADB clock correction was measured before and after each case; the table includes its estimated error. Clock asymmetry or changes can add error.

## MediaMTX connection tests

MediaMTX v1.21.4 on a Mac on the same LAN. Publishing: 20 seconds per case; reception: up to 8 seconds per attempt.

| Publish → receive | Video / audio | Valid markers | Median ms | p95 ms | Max ms | Clock-correction error ms |
|---|---|---:|---:|---:|---:|---|
| RTMP → RTMP | Decoding verified | 220 | 93.2 | 210.4 | 274.2 | ±21.8 |
| SRT → SRT | Decoding verified | 214 | 382.8 | 415.5 | 535.9 | ±22.4 |
| WHIP → WHEP | Decoding verified | 55 | 74.3 | 174.5 | 177.7 | ±20.3 |

**Retries and setup changes**

- The first WHEP attempt failed to establish ICE. The second received 55 valid markers near the end of publishing; the observation was brief.

## Cloudflare Stream connection tests

Publishing: 50 seconds per case. HLS reception: 15 seconds of media; WHEP reception: 20 seconds. Methods ran sequentially.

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
