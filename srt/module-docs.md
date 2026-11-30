# Module srt

Coroutine-based Android SRT connections and MPEG-TS publishing/playback.

`SrtConnection` owns a single libsrt 1.5.7 peer and exposes transport state,
messages and statistics. `SrtStream` connects the existing HaishinKit media
pipeline to H.264/H.265 and AAC transport streams. `SrtLogger` configures
process-wide native logging.

## Publishing reordered AVC / HEVC

On API 29+, an encoder supporting the selected profile can be asked to use B frames
through `videoSetting.options` and `CodecOption(MediaFormat.KEY_MAX_B_FRAMES, 2)`.
A positive limit permits B frames but does not guarantee that the device generates them.
Set the profile, rate and limit before publishing; default zero-B settings are unchanged.

SRT and RTMP use the same bounded timing implementation. It observes the actual
encoder presentation timestamps, preserves coded video order, and supplies distinct
DTS/PTS to MPEG-TS PES packets. Audio and video keep one input-clock origin and are
interleaved by DTS, so the program clock does not follow backwards B-frame PTS.
MediaMixer provides that common monotonic microsecond clock; custom sources must
use the same time base.
For ordinary timestamp jitter, a synthesized DTS may move earlier to the picture's
shifted PTS if it still advances the decode clock. Source PTS and the common audio/video
headroom are unchanged; timing that cannot maintain increasing DTS is rejected.

Startup waits for `maxBFrames + 2` video pictures and the first audio unit when audio
is expected. Continued lookahead retains at most the configured B-frame count of
unassigned video pictures. Shared presentation headroom is based on observed cadence,
not the configured frame rate. Startup is limited to two seconds, pending media span
to two seconds, and owned timing payloads to eight MiB. Limits from 1 to 16 are accepted.
Invalid timing fails the publishing run; stop/dispose discard pending data. This adds
buffering and does not promise measured display latency or perceptual A/V synchronization.
Arbitrary midstream drops or cadence changes remain outside this mode.
