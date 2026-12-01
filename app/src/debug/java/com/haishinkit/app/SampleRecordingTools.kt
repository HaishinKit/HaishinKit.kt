package com.haishinkit.app

import android.util.Base64
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.RandomAccessFile

/** Exports only the generated reference recording created by the current sample ViewModel. */
internal object SampleRecordingTools {
    fun register(
        server: Server,
        selected: () -> SampleStreamControl,
    ) {
        server.addTool(
            "sample_record_signal",
            "Start, stop or inspect the sample's normal MP4 recorder with the selected test signal. action: start|stop|status. Stop finalizes the file; this does not verify its media. Other asset sources must be removed first.",
            inputSchema = ToolSchema(properties = buildJsonObject { put("action", buildJsonObject { put("type", "string") }) }, required = listOf("action")),
        ) { request ->
            reply {
                val args = request.arguments ?: JsonObject(emptyMap())
                require(args.keys == setOf("action"))
                val action = args["action"] as? JsonPrimitive
                require(action?.isString == true)
                val control = selected()
                check(!control.busy)
                when (action.content) {
                    "start" -> checkNotNull(control.startSignalRecording)().getOrThrow()
                    "stop" -> checkNotNull(control.stopSignalRecording)().getOrThrow()
                    "status" -> Unit
                    else -> error("Invalid action")
                }
                val file = control.signalRecordingStatus?.invoke()
                buildJsonObject {
                    put("recording", control.signalRecordingActive?.invoke() == true)
                    if (file != null) {
                        put("fileName", file.name)
                        put("bytes", file.length())
                    }
                }
            }
        }
        server.addTool(
            "sample_read_signal_recording",
            "Read a finalized generated signal MP4 in base64 chunks (offset in bytes, length 1..65536, default 65536). Only the current generated recording is accessible; no path argument. Save locally, verify decoded video/tones and compute SHA-256 before FFmpeg/OBS use.",
            inputSchema =
                ToolSchema(
                    properties =
                        buildJsonObject {
                            for (key in listOf("offset", "length")) put(key, buildJsonObject { put("type", "integer") })
                        },
                ),
        ) { request ->
            reply {
                val args = request.arguments ?: JsonObject(emptyMap())
                require(args.keys.all { it == "offset" || it == "length" })

                fun number(key: String): Long? {
                    if (key !in args) return null
                    val value = args[key] as? JsonPrimitive
                    require(value != null && !value.isString)
                    return checkNotNull(value.longOrNull)
                }
                val offset = number("offset") ?: 0
                val requested = number("length") ?: 65536
                require(requested in 1..65536)
                val control = selected()
                check(control.recordingActive?.invoke() != true)
                val file = checkNotNull(control.signalRecording?.invoke())
                withContext(Dispatchers.IO) {
                    RandomAccessFile(file, "r").use { input ->
                        val size = input.length()
                        require(size > 0 && offset in 0..size)
                        input.seek(offset)
                        val bytes = ByteArray(minOf(requested, size - offset).toInt())
                        input.readFully(bytes)
                        buildJsonObject {
                            put("fileName", file.name)
                            put("totalBytes", size)
                            put("offset", offset)
                            put("nextOffset", offset + bytes.size)
                            put("complete", offset + bytes.size == size)
                            put("dataBase64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                        }
                    }
                }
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
                CallToolResult(isError = true, content = listOf(TextContent("Recording operation failed. Select a stopped Publish screen with a pure test signal, finalize recording before reading, and check arguments.")))
            }
        }
}
