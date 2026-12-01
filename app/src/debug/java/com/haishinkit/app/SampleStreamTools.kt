package com.haishinkit.app

import com.haishinkit.stream.StreamSession
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Main-thread adapter to the visible sample screen, never an independent test session. */
internal object SampleStreamTools {
    private val observerScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
    private var metricsEnabled = false
    private var metrics: SamplePlaybackMetrics? = null
    private var control: SampleStreamControl? = null
    private var navigationOwner: Any? = null
    private var navigate: ((StreamSession.Mode) -> Unit)? = null

    fun attach(control: SampleStreamControl) {
        if (this.control === control) return
        this.control?.beforeConnect = null
        this.control?.beforeClose = null
        this.control?.connectionAttemptFinished = null
        metrics?.stop()
        this.control = control
        control.beforeClose = { metrics?.stop() }
        control.connectionAttemptFinished = { connected ->
            if (!connected || control.currentSession?.readyState?.value == StreamSession.ReadyState.CLOSED) metrics?.stop()
        }
        control.beforeConnect = { session ->
            metrics?.stop()
            metrics =
                if (metricsEnabled && control.mode == StreamSession.Mode.PLAYBACK) {
                    SamplePlaybackMetrics().also {
                        it.attach(session.stream)
                        it.observeEnd(session.readyState, observerScope)
                    }
                } else {
                    null
                }
        }
    }

    fun detach(control: SampleStreamControl) {
        if (this.control === control) {
            control.beforeConnect = null
            control.beforeClose = null
            control.connectionAttemptFinished = null
            metrics?.stop()
            this.control = null
        }
    }

    fun attachNavigation(
        owner: Any,
        navigate: (StreamSession.Mode) -> Unit,
    ) {
        navigationOwner = owner
        this.navigate = navigate
    }

    fun detachNavigation(owner: Any) {
        if (navigationOwner === owner) {
            navigationOwner = null
            navigate = null
        }
    }

    fun register(server: Server) {
        SampleRecordingTools.register(server, ::requireControl)
        server.addTool(
            "sample_set_source",
            "Select camera or test_signal on the stopped Publish screen, using the same source selection as the UI. Test signal uses moving bars plus 48 kHz stereo tones (left 440 Hz, right 880 Hz), without camera/microphone. Existing scene assets can still contribute audio.",
            inputSchema =
                ToolSchema(
                    properties =
                        buildJsonObject {
                            put(
                                "source",
                                buildJsonObject {
                                    put("type", "string")
                                    put("enum", JsonArray(listOf("camera", "test_signal").map(::JsonPrimitive)))
                                },
                            )
                        },
                    required = listOf("source"),
                ),
        ) { request ->
            reply {
                val args = arguments(request, setOf("source"))
                val selected = requireControl()
                check(selected.mode == StreamSession.Mode.PUBLISH && !selected.busy)
                val enabled =
                    when (string(args, "source")) {
                        "camera" -> false
                        "test_signal" -> true
                        else -> error("Invalid source")
                    }
                checkNotNull(selected.selectTestSignal)(enabled).getOrThrow()
                snapshot()
            }
        }
        server.addTool(
            "sample_measure_playback",
            "Opt into numerical decoder diagnostics on the Playback screen only. Actions: start/reset (fresh baseline), snapshot, stop. Includes complete one-second left440/right880Hz stereo PCM checks. Disabled by default; no PCM/images retained. Decoder order/content checks do not prove display order, timestamp continuity or physical A/V sync.",
            inputSchema =
                ToolSchema(
                    properties =
                        buildJsonObject {
                            put(
                                "action",
                                buildJsonObject {
                                    put("type", "string")
                                    put("enum", JsonArray(listOf("start", "reset", "snapshot", "stop").map(::JsonPrimitive)))
                                },
                            )
                        },
                    required = listOf("action"),
                ),
        ) { request ->
            reply {
                val args = arguments(request, setOf("action"))
                val selected = requireControl()
                check(selected.mode == StreamSession.Mode.PLAYBACK)
                when (string(args, "action")) {
                    "start", "reset" -> {
                        check(!selected.busy)
                        val session = checkNotNull(selected.currentSession)
                        metricsEnabled = true
                        metrics?.stop()
                        metrics =
                            SamplePlaybackMetrics().also { tracker ->
                                tracker.attach(session.stream)
                                tracker.observeEnd(session.readyState, observerScope)
                            }
                    }
                    "stop" -> {
                        metricsEnabled = false
                        metrics?.stop()
                    }
                    "snapshot" -> Unit
                    else -> error("Invalid measurement action")
                }
                metrics?.snapshot() ?: buildJsonObject { put("active", false) }
            }
        }
        server.addTool("sample_stream_status", "Read the visible sample stream's state and transport counters. Connection/counters do not prove decoded media delivery.") { request ->
            reply {
                arguments(request, emptySet())
                snapshot()
            }
        }
        server.addTool(
            "sample_open_stream",
            "Open the sample Publish or Playback screen. Stop the current stream first; poll sample_stream_status until the requested screen is ready.",
            inputSchema =
                ToolSchema(
                    properties =
                        buildJsonObject {
                            put(
                                "mode",
                                buildJsonObject {
                                    put("type", "string")
                                    put("enum", JsonArray(listOf(JsonPrimitive("publish"), JsonPrimitive("playback"))))
                                },
                            )
                        },
                    required = listOf("mode"),
                ),
        ) { request ->
            reply {
                val args = arguments(request, setOf("mode"))
                val mode =
                    when (string(args, "mode")) {
                        "publish" -> StreamSession.Mode.PUBLISH
                        "playback" -> StreamSession.Mode.PLAYBACK
                        else -> error("Invalid mode")
                    }
                check(control?.recordingActive?.invoke() != true && control?.busy != true && control?.currentSession?.readyState?.value?.let { it != StreamSession.ReadyState.CLOSED } != true)
                checkNotNull(navigate)(mode)
                buildJsonObject { put("requestedMode", mode.name.lowercase()) }
            }
        }
        server.addTool(
            "sample_configure_stream",
            "Update the stopped visible sample stream using the same settings/session builder as its UI. RTMP URL excludes streamName; SRT uses a complete URL. WHEP playback uses whepURL when URL is HTTP(S). Credentials are not returned.",
            inputSchema =
                ToolSchema(
                    properties =
                        buildJsonObject {
                            for (key in listOf("url", "streamName", "whepURL", "bearerToken", "iceServers")) put(key, buildJsonObject { put("type", "string") })
                        },
                    required = listOf("url"),
                ),
        ) { request ->
            reply {
                val args = arguments(request, setOf("url", "streamName", "whepURL", "bearerToken", "iceServers"))
                val previous = Preference.shared
                val preference =
                    previous.copy(
                        streamURL = string(args, "url"),
                        streamName = optionalString(args, "streamName") ?: "",
                        whepURL = optionalString(args, "whepURL") ?: "",
                        bearerToken = optionalString(args, "bearerToken") ?: "",
                        iceServers = optionalString(args, "iceServers") ?: "",
                    )
                requireControl().configure(preference).getOrThrow()
                metrics?.stop()
                snapshot()
            }
        }
        server.addTool("sample_start_stream", "Connect the visible sample stream via the same action as its Start button. Uses current camera/scene and existing permissions; does not request permissions or substitute a test source.") { request ->
            reply {
                arguments(request, emptySet())
                requireControl().connect().getOrThrow()
                snapshot()
            }
        }
        server.addTool("sample_stop_stream", "Close the visible sample stream through the same action as its Stop button.") { request ->
            reply {
                arguments(request, emptySet())
                requireControl().close().getOrThrow()
                metrics?.stop()
                snapshot()
            }
        }
    }

    private suspend fun reply(block: suspend () -> JsonObject): CallToolResult =
        withContext(Dispatchers.Main.immediate) {
            try {
                val data = block()
                CallToolResult(content = listOf(TextContent(data.toString())), structuredContent = data)
            } catch (cause: CancellationException) {
                throw cause
            } catch (_: Exception) {
                // SDK errors may contain stream keys, credentials or complete endpoint URLs.
                CallToolResult(isError = true, content = listOf(TextContent("Sample operation failed. Check the active screen, stopped state, arguments, permissions and destination settings.")))
            }
        }

    private fun requireControl(): SampleStreamControl = checkNotNull(control) { "Open a sample stream screen first." }

    private suspend fun snapshot(): JsonObject =
        buildJsonObject {
            val selected = control
            put("screenReady", selected != null)
            if (selected != null) {
                put("mode", selected.mode.name.lowercase())
                selected.testSignalSelected?.let { put("source", if (it()) "test_signal" else "camera") }
                put("busy", selected.busy)
                selected.recordingActive?.let { put("recording", it()) }
                put("operationFailed", selected.failed)
                val session = selected.currentSession
                put("connectionState", session?.readyState?.value?.name ?: "UNPREPARED")
                session?.let {
                    put(
                        "protocol",
                        when (it.stream) {
                            is com.haishinkit.rtmp.RtmpStream -> "RTMP"
                            is com.haishinkit.srt.SrtStream -> "SRT"
                            else -> "RTC"
                        },
                    )
                    val statistics = it.getStatistics(resetInterval = false)
                    if (statistics != null) {
                        put("timestampNanos", statistics.timestampNanos)
                        put("sendBitrate", statistics.sendBitrate)
                        put("receiveBitrate", statistics.receiveBitrate)
                        put("totalBytesSent", statistics.totalBytesSent)
                        put("totalBytesReceived", statistics.totalBytesReceived)
                        statistics.transportLayer?.let { layer -> put("transportLayer", layer) }
                    }
                }
            }
            put("decodedMediaVerified", JsonNull)
        }

    private fun arguments(
        request: CallToolRequest,
        allowed: Set<String>,
    ): JsonObject {
        val args = request.arguments ?: JsonObject(emptyMap())
        require(args.keys.all { it in allowed })
        return args
    }

    private fun string(
        args: JsonObject,
        key: String,
    ): String = checkNotNull(optionalString(args, key))

    private fun optionalString(
        args: JsonObject,
        key: String,
    ): String? {
        val value = args[key] ?: return null
        require(value is JsonPrimitive && value.isString && value.content.length <= 8192)
        return value.content
    }
}
