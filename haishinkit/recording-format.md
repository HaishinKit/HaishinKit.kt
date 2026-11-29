# Connection recording format v1

This is a platform-neutral contract for HaishinKit Swift and Kotlin implementations. Kotlin
currently implements the writer/reader; this specification does not add a Swift recorder.

## SQLite container

The canonical DDL is [`stream-session-recording-v1.sql`](src/main/assets/stream-session-recording-v1.sql).
There is exactly one broadcast per `<recordingId>.sqlite` file. Reconnect attempts stay in that file.
Use `PRAGMA user_version = 1`, foreign keys enabled, and UTF-8 text. Extra platform metadata
such as Android's `android_metadata` table is permitted. WAL is an implementation detail;
copying an open database file alone is not a supported export. The Kotlin `export` method checkpoints and closes its owned database before copying a standalone SQLite snapshot. `exportJsonLines` produces the interchange timeline.

- `recordings`: one UUID `recording_id` per broadcast, original Unix start time in milliseconds,
  codec/protocol labels, current status, duration, sample count and sample-mean/peak send bitrate.
- `records`: append-only observations indexed by `(recording_id, elapsed_ns, sequence)`.
  `attempt_id` is a fresh UUID for every connect attempt. `record_type` is `start`, `event`,
  `sample`, or `end`. `payload_json` is the complete interchange object; `send_bitrate` is
  also indexed as a queryable numeric sample column. `sequence` breaks same-time ties.

Each observation belongs to one attempt and one broadcast. Reconnection does not change the
broadcast ID. There is no delta calculation across transport counter resets or encoder generations.
SQLite REAL and JSON rate values map to Swift `Double` and Kotlin `Double`; counters/times map
to `Int64`/`Long`. Never decode them through 32-bit integers. UUIDs and reason codes are strings.

## JSON Lines interchange

Export is UTF-8, one complete JSON object per line, sorted by monotonic elapsed time and then
sequence. All records have `format: "com.haishinkit.stream-session-recording"`, `schemaVersion: 1`,
`type`, `recordingId`, `attemptId`, `recordedAtMillis`, and `elapsedNanos`.

`recordedAtMillis` is Unix milliseconds mapped from the broadcast's original wall-clock anchor.
`elapsedNanos` is the source event's monotonic offset from that broadcast's first observed start.
Queued initial events can have a small negative offset. Do not reorder observations by the wall
clock or compare absolute monotonic clock values across devices. Samples are approximately
one second apart; rates are calculated from actual monotonic intervals, not assumed timer ticks.
An encoder `generation` and statistics `timestampNanos` are process-local opaque monotonic values;
use `elapsedNanos` for the cross-record timeline. Swift should use explicit integer milliseconds,
not the default `Date` Codable encoding (which uses a different epoch).

- `start`: broadcast metadata, including original `startedAtMillis`, protocol and codec labels.
- `event`: `event` identifier and nullable `reason`. Defined identifiers include `connection_attempt`,
  `connection_success`, `publish_started`, `session_open`, `disconnected`, `connection_closed`,
  `connection_error`, `reconnect`, `media_send_started`, `media_send_resumed`, `rtp_media_submitted`,
  `recording_limit`, and `recording_stopped`.
- `sample`: `targetVideoBitrate` plus `statistics`, using the public `StreamSessionStatistics`
  field names. Bytes and packets are cumulative within the underlying connection/generation.
  `transportLayer` identifies `tcp_transport`, `srt_transport`, or `rtp_pre_srtp` accounting.
  Rates use bits/second, durations use milliseconds, and loss fractions use [0, 1]. `encoding`
  separates configured video/audio targets, the current encoder video target, and real compressed
  audio/video byte/output counters and rates. `capture` is optional Camera2 request-completion
  statistics; it is not an encoder or compositor frame count.
- `end`: current attempt outcome and broadcast summary. A recording can contain multiple `end`
  records followed by reconnect events. Absence of a final end means interrupted/incomplete data.

Unknown/unavailable numeric measurements are JSON `null`, never invented zeroes. A measured idle
interval can be zero. Missing optional fields must also be treated as unknown. Readers ignore
unknown fields and event names within version 1; a newer schema version must be handled explicitly.
Receiver feedback is the latest remote observation, with its age; it is not reset by local sampling.

No source URLs, stream names/keys, authorization values, device identifiers, raw exception text,
OS-wide TrafficStats or automatic bitrate decisions are part of this format.
