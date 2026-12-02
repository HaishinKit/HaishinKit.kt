# Module mcp

HaishinKit MCP is an optional Android API 26+ library exposing application-approved
composition tools through MCP Streamable HTTP. It uses the official MCP Kotlin SDK
0.8.4 and Ktor Netty 3.2.3. Neither dependency is added to the core media library. Netty uses API 26 method-handle APIs during initialization; only this optional
module requires API 26. The
core library retains API 23 support.

## Lifecycle and capture

Create one server per listening port. Explicitly start and stop it from an owned
coroutine scope; failures are propagated to the caller. The library does not create
an Android Service, start cameras, request permissions, log credentials, or own a
MediaMixer. Applications may include this module in release builds.

```kotlin
val server = McpServer()
// The application obtains camera permission and starts its own mixer.
server.attachScreen(mixer.screen)
try {
    server.start() // suspend; opens 127.0.0.1:8080/mcp off the UI thread
    kotlinx.coroutines.awaitCancellation() // keep this single owner's endpoint active
} finally {
    // Detach before stopping/disposal of this screen or mixer.
    server.detachScreen(mixer.screen)
    server.stop() // suspend; idempotent, also runs from a cancelled coroutine
}
```

Put the call to `start()` itself inside the `try`: the server has an independent
lifetime, so cancellation during blocking startup or while its successful result
is returning to the caller can report cancellation after the endpoint has opened.
`stop()` performs cleanup even from a cancelled coroutine. The example assumes
one lifecycle owner; coordinate shared owners in an application-owned controller.

Keep the server and mixer in an appropriate application-owned controller rather
than allocating them repeatedly during Compose recomposition. `stop()` retains the
attached Screen for a later restart; always detach when that Screen is no longer
approved for capture. Do not dispose a Screen while it is still attached. Separate
server instances have independent capture state and credentials.

Schedule `attachScreen` / `detachScreen` and disposal coordination on an independent
lifecycle/controller thread, such as the main thread in the sample. Never call them
inline from a Screen rendering/readback callback or on a worker that synchronous
`readPixels` is waiting for. In particular, post a requested change out of Vulkan's
`onEnterFrame` callback and return before the controller performs it; otherwise
capture and the render worker can deadlock. The timeout cannot break that lock cycle.

The built-in `capture_frame` tool accepts optional integer `maxWidth` (32–1920,
default 1280) and `quality` (1–100, default 85). It returns an MCP `image/jpeg`
image block and structured metadata: `width`, `height`, `renderer`, and
`readbackCompletedAtMillis`. `renderer` is the Screen implementation's simple class
name, for diagnostics only; applications must not depend on a particular value.
The whole composition is returned, including ScreenObjects and excluding preview
controls/cropping. It is the currently available composition, not a guaranteed
camera exposure after the request. The timestamp marks readback completion.

Readback requests are serialized per server and have a three-second asynchronous
wait/queue timeout. Scaling and JPEG compression run off the UI/rendering threads.
Synchronous GPU readback and compression cannot be forcibly interrupted. Detached
or cancelled captures discard results and release owned Bitmaps, including late
callbacks. Capture failures are tool results with `isError: true`. A Screen's own
readPixels implementation must deliver exactly one callback or throw on initiation.
Each callback transfers ownership of a distinct caller-owned Bitmap to MCP, which
recycles it after use or cancellation. Custom Screens must not pass a Bitmap still
used for display or retain/reuse it after the callback. The built-in renderers
already allocate a separate Bitmap for each readback.

`hello_android` remains available for connectivity checks and returns
`Hello from HaishinKit on Android!`.

## Application-owned tools

The constructor's `configureTools` lambda uses the official SDK `Server` API:

```kotlin
val server = McpServer {
    addTool(name = "get_scene_name", description = "Read the current scene name") {
        // Example: use your own controller and its synchronization policy.
        CallToolResult(content = listOf(TextContent("Main scene")))
    }
}
```

Import `CallToolResult` and `TextContent` from
`io.modelcontextprotocol.kotlin.sdk.types`. The lambda is invoked for each stateless
request; register handlers there without mutating application state. Perform the
operation inside the handler. The built-in names `hello_android` and `capture_frame`
are reserved. Register unique additional names and use SDK schemas/annotations.

Future MediaMixer and ScreenObject editing tools can be registered here without
modifying the server transport. The application decides which operations to expose,
validates arguments/authorization, and dispatches mutations to the thread required
by its controller (for example `withContext(Dispatchers.Main)`). The server provides
no unrestricted object lookup, camera start, or automatic editing permission.

## Authentication and connection

The only listening address is IPv4 loopback. Use adb port forwarding for local
clients; direct LAN/browser connections and TLS termination are outside this API.

```sh
adb forward tcp:8080 tcp:8080
```

Set `Authorization: Bearer <server.configuration.bearerToken>` on every MCP request.
Securely share the instance-specific token through your application's UI or trusted
configuration; the library never logs it. The sample offers **Settings → MCP → Copy MCP token** for explicit retrieval; it never logs the token. A custom `McpServerConfiguration` can change the port or
supply a token (32–256 URL-safe ASCII characters). A configuration object does not
print its credential through `toString()`.

Unexpected Host headers and all Origin headers are rejected. If forwarding to a
different local port, send a Host header matching the configured device port.
The SDK uses stateless JSON responses; no session ID is required. Keep the endpoint
opt-in and stop/detach it when the user revokes access. Token authentication covers
custom tools too; per-tool user consent remains an application responsibility.

## Android packaging and distribution

The AAR contributes INTERNET permission and Netty/R8 consumer rules. It does not
add camera/microphone permissions beyond those already in the core dependency.
Consuming APKs must exclude `META-INF/INDEX.LIST` and merge
`META-INF/io.netty.versions.properties` in `android.packaging.resources`, as the
sample does. These Gradle packaging choices cannot be delivered via consumer rules.

The release AAR and sources JAR are published through this repository's existing
Maven/JitPack multi-module build as artifact `mcp`. This is a new module: older
release tags do not contain it. Validate the intended release tag before using
`com.github.HaishinKit.HaishinKit~kt:mcp:<version>`; keep core and MCP versions equal.


## Android AI chat sample

The Android sample includes **Publish → AI chat** in debug and release builds.
Keep Publish open, grant camera access, then choose **Continue with ChatGPT**.
Complete approval in the system browser and return to HaishinKit. The model picker
loads the selected account's current model catalog. Ask, for example, “What product
is in the camera view?” No streaming destination or active broadcast is needed.

This is an on-device, open-source demonstration of
[Sign in with ChatGPT](https://developers.openai.com/siwc/token-sharing-open-source),
subject to OpenAI's current account eligibility and preview availability. It uses
ChatGPT plan usage rather than a separately configured API key. Commercial/hosted
integrations must check OpenAI's applicable onboarding requirements instead of
reusing this sample's local registration flow.

### Authentication and storage

`ChatGptAuth` starts a temporary IPv4 loopback callback listener before opening
the system browser. Each attempt has fresh state, nonce and S256 PKCE values.
The issued client ID is saved before code exchange, then reused for that account
and workspace. ID-token signature, issuer, audience, expiry and nonce are checked
against OpenAI's OIDC metadata/JWKS before an account becomes active. Account and
workspace registrations are separate choices even if their email labels match.
The suffix shown in the account picker distinguishes their issued client IDs.

Credentials and a stable installation host ID are stored as one AES-GCM encrypted
atomic record in Android's no-backup directory; the key remains in AndroidKeyStore.
Refreshes for the same credential file are serialized across Activity owners in
the app process; each operation reloads the atomic record before modifying it.
Rotated credentials are saved atomically. Once renewal
starts, stopping inference leaves only that renewal running, with a 15-second
network deadline followed by atomic storage; HTTP cleanup waits for it. A canceled
caller never proceeds to inference. Confirmed terminal refresh errors clear tokens
while retaining the registration for sign-in; temporary failures retain credentials. Sign out
revokes the refresh token when reachable and clears local tokens. If remote
revocation cannot be confirmed, the UI says so and links to ChatGPT usage settings.
No client secret, shared Codex registration, credential logging, or credential
export is used. Interrupted or expired browser sign-in can be retried with the
saved registration. Process death during a pending sign-in requires a new attempt.

### Local MCP and image approval

`LocalMcpBridge` connects the official MCP Kotlin client to an application-owned
`McpServer` at `127.0.0.1:8081`. Its random bearer token stays on the device and is
never included in an OpenAI request. The sample control endpoint uses another port.
Only `hello_android` and `capture_frame` are exposed to the model. The sample maps
these MCP schemas into a function namespace and executes requested tools locally;
it does not expose the local endpoint as a hosted OpenAI MCP connector.

A capture request displays a confirmation **before** reading camera pixels.
Declining returns a refusal to the model without reading or sending an image.
Approval captures a single JPEG of the composition and sends it to OpenAI with the
next model request. Images may include people, text and private information visible
in the scene. This is still-image analysis, not continuous audio/video transmission.

Chat history and approved images remain in memory for at most six completed turns.
Pending questions are discarded after a failed or stopped turn. The UI retains
only image-presence metadata, and connection metadata synchronizes after a stopped
renewal finishes.
Later requests in the same chat may resend these images as context. **New chat**,
account changes and successful sign-out clear them from future requests. These
controls do not recall data already sent to OpenAI. Closing the sheet or backgrounding
the app cancels inference and closes its MCP connection; reopening the sheet can
resume the in-memory chat. Browser authentication is allowed to finish while the
browser is in front. The Screen is detached before its mixer stops or is disposed.

Requests use streaming Responses with `store: false`, explicit context and encrypted
reasoning continuity. A response is committed only after `response.completed`;
interrupted streams, incomplete responses and usage-limit failures remain failures.
Model changes require a new chat. The sample limits tool rounds and does not retry
inference automatically. See OpenAI's
[preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations)
for supported inputs and tools. `store: false` is an API conversation-storage setting,
not a promise of zero retention or a replacement for OpenAI's data policies.

### Validation

Host tests exercise PKCE, signed identity checks, callback rejection, streamed
terminal events, tool allowlisting, declined capture and image/context handling:

```sh
./gradlew :app:testDebugUnitTest :app:testUiTestUnitTest
```

Device tests use a synthetic blue composition, with no camera or OpenAI account:

```sh
./gradlew :app:connectedUiTestAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.haishinkit.app.chatgpt.LocalMcpBridgeTest,com.haishinkit.app.chatgpt.AiChatContentTest,com.haishinkit.app.chatgpt.ChatGptAuthTest
```

A real account is still required to verify browser authorization, refresh/revocation,
account-specific model availability, usage limits and live visual answers end to end.
For a manual check, sign in, ask about the composition, decline the first image request,
then ask again and approve. Check **New chat**, background/resume and **Sign out** too.
Never put real tokens, callback URLs, camera images or account details into test logs.

## Sample application control

The Android sample's **debug and release builds** adds the following application-owned tools to
its existing authenticated loopback endpoint. They operate the visible Publish or
Playback screen and the same ViewModel actions as the buttons, not a second test
pipeline. Both build types start the authenticated loopback endpoint while the sample is active.

| Tool | Purpose |
|---|---|
| `sample_open_stream` | Select `mode: publish` or `playback`; poll status until that screen is ready. Stop the current stream before switching. |
| `sample_configure_stream` | Change the stopped screen's destination: `url`, optional `streamName`, `whepURL`, `bearerToken`, `iceServers`. Omitted optional fields are cleared. |
| `sample_set_source` | Select `camera` or `test_signal` on the stopped Publish screen. |
| `sample_record_signal` | Start/stop/inspect a generated signal MP4 using the normal sample recorder. |
| `sample_read_signal_recording` | Retrieve only the finalized generated clip in bounded base64 chunks. |
| `sample_start_stream` | Start the visible screen using its current scene, codec settings and permissions. |
| `sample_stop_stream` | Stop the visible screen. |
| `sample_stream_status` | Read connection state and available transport byte counters without resetting shared intervals. |
| `sample_measure_playback` | Opt-in decoder measurements: `action: start`, `reset`, `snapshot`, or `stop`. |

Forward the existing endpoint with `adb -s SERIAL forward tcp:8080 tcp:8080` and
use its bearer authentication with an MCP client. Keep credentials outside saved
requests and reports. RTMP uses the connection URL and separate stream name;
SRT uses its complete URL including publish/read streamid. For HTTP(S), playback
uses the complete `whepURL`. Configuration goes through the sample's existing
session builder; a successful configuration does not establish a connection.

The Publish screen uses its ordinary camera/microphone or scene assets. MCP does
not request permissions or start a test Activity. Its visible source selector offers
camera/microphone or a 720p30 TestSignalScreenObject with generated 48 kHz stereo tones
(left 440 Hz, right 880 Hz). Test signal mode requires neither camera nor microphone
and uses the same MediaMixer as normal capture. Other scene assets may still mix
audio, so remove them before creating a reference recording. Scene-file controls
are unavailable while the temporary test source is selected. Select media and grant permissions through the sample as usual.
`capture_frame` supports the visible Playback composition as well as Publish.

Decoder measurements are disabled by default and are available in every sample build.
They keep bounded numerical counters, never PCM recordings or image histories.
Enable them on the Playback screen before starting; each subsequent connection
starts a fresh measurement baseline while enabled. Reset establishes another
baseline; stop disables subsequent tracking, preserves the last snapshot and
ignores in-flight late callbacks. Connection failure, asynchronous session closure,
closing the stream, or leaving the screen also
stops the current tracker.

The snapshot includes first decoded output times relative to the baseline,
decoded video/audio buffer counts, decoder callback FPS and maximum callback gap,
decoder-order PTS backsteps, PCM bytes,
aggregate RMS across channels, and the latest PCM format. Missing times/RMS are
`null`, not zero. Unknown PCM formats are counted but excluded from RMS.
Observation is **before MediaLink playback scheduling**. It does not establish
presentation order, audible output, display freezes or
A/V synchronization. Transport byte counters and connection state likewise do
not prove decoded delivery. Use independent FFmpeg/OBS peers for each SDK direction
and identify these measurement boundaries in the compatibility report.

For the known stereo test signal, `toneVerified` checks each complete one-second
PCM content window for left 440 Hz/right 880 Hz (±2 Hz), RMS ≥0.005 and tone
fraction ≥0.25 per channel. `stereoTones` includes analyzed windows, partial-tail
frames, unsupported buffers and the minimum per-channel results. A measured
window failure is false; no complete window or unsupported input without a known
failure remains null. PCM16 and float stereo use the actual output sample rate.
No PCM is retained. These content checks do not audit PTS continuity, detect
speaker output or establish A/V synchronization. Arbitrary music is not expected
to pass this test-signal check.

### Reuse a sample-generated MP4 in independent peers

On the Publish screen, select `test_signal` and invoke `sample_record_signal` with
`action: start`. After the chosen source duration (for example 60 seconds), use
`action: stop` to finalize it. The same recorder is used by the sample's recording
button; recordings use 1280×720/30 fps when test signal mode is selected.
Use `sample_read_signal_recording` with successive `offset` values until `complete`
is true, decode each `dataBase64` chunk and save it locally. This works with the
optimized non-debuggable debug variant without relying on `run-as`. No arbitrary
application files can be read. Recording is not proof of a valid MP4: independently
verify decoded moving video, both tone channels, duration and actual codecs, then
record SHA-256 and the producing SDK/sample revision before using it in FFmpeg/OBS.

Use the same checked MP4 as the independent publisher's source, recording each
publisher's actual output codec/profile separately from the file's codec. Record
its loop/restart boundaries; a clip's recorded timestamps are not live wall-clock
markers and cannot by themselves yield network latency or physical A/V sync.
Keep the file private/local; publish sanitized measurements, not raw recordings.

Generated clip storage holds at most the current candidate and the latest finalized
recording. A replacement is committed on successful stop, then the superseded clip
is removed; clearing the ViewModel removes owned temporary clips. Abandoned clips
in the dedicated signal cache are reclaimed before the first recording in a new
process. Export the clip
before clearing the screen's ViewModel. Normal user recordings are neither exposed
nor deleted by these tools, and the generated-recording stop tool cannot stop them.
