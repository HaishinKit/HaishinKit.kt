package com.haishinkit.stream

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.OutputStream
import java.util.UUID

data class StreamSessionRecordingSummary(
    val id: String,
    val startedAtMillis: Long,
    val durationMillis: Long,
    val protocol: String,
    val videoCodec: String,
    val status: String,
    val sampleCount: Long,
    val averageSendBitrate: Double?,
    val peakSendBitrate: Double?,
    val limited: Boolean,
)

data class StreamSessionRatePoint(val elapsedMillis: Long, val bitrate: Double, val attemptId: String? = null)

/** Android SQLite archive with a platform-neutral schema and JSON Lines interchange records. */
class StreamSessionRecordingStore(private val directory: File) {
    class Recording internal constructor(val id: String, val attemptId: String, internal val metadata: JsonObject) {
        var samples = 0L
        var sumBitrate = 0.0
        var peakBitrate = 0.0
        var limited = false
        var storedBytes = 0L
        var originMillis: Long = metadata["startedAtMillis"]!!.jsonPrimitive.longOrNull!!
    }

    private var connection: SQLiteDatabase? = null
    private var selectedId: String? = null

    @Synchronized
    fun begin(
        settings: StreamSessionRecordingMetadata,
        timeMillis: Long = System.currentTimeMillis(),
        recordingId: String = UUID.randomUUID().toString(),
        elapsedNanos: Long = 0,
    ): Recording {
        val id = validId(recordingId)
        select(id, create = true)
        val attempt = UUID.randomUUID().toString()
        val metadata =
            buildJsonObject {
                put("format", "com.haishinkit.stream-session-recording")
                put("schemaVersion", 1)
                put("type", "start")
                put("recordingId", id)
                put("attemptId", attempt)
                put("id", id)
                put("startedAtMillis", timeMillis)
                put("recordedAtMillis", timeMillis)
                put("elapsedNanos", elapsedNanos)
                put("protocol", settings.protocol)
                put("videoCodec", settings.videoCodec)
                put("audioCodec", settings.audioCodec)
                put("targetVideoBitrate", settings.targetVideoBitrate)
            }
        val recording = Recording(id, attempt, metadata)
        database().rawQuery("SELECT sample_count, bitrate_sum, peak_bitrate, stored_bytes, limited, started_at_ms FROM recordings WHERE recording_id=?", arrayOf(id)).use { cursor ->
            if (cursor.moveToFirst()) {
                recording.samples = cursor.getLong(0)
                recording.sumBitrate = cursor.getDouble(1)
                recording.peakBitrate = cursor.getDouble(2)
                recording.storedBytes = cursor.getLong(3)
                recording.limited = cursor.getInt(4) != 0
                recording.originMillis = cursor.getLong(5)
                database().update("recordings", ContentValues().apply { put("status", "interrupted") }, "recording_id=?", arrayOf(id))
                event(recording, "reconnect", elapsedNanos)
            } else {
                database().insertOrThrow(
                    "recordings",
                    null,
                    ContentValues().apply {
                        put("recording_id", id)
                        put("started_at_ms", timeMillis)
                        put("protocol", settings.protocol)
                        put("video_codec", settings.videoCodec)
                        put("audio_codec", settings.audioCodec)
                    },
                )
                write(recording, metadata)
            }
        }
        event(recording, "connection_attempt", elapsedNanos)
        prune(id)
        return recording
    }

    @Synchronized
    fun append(
        recording: Recording,
        statistics: StreamSessionStatistics,
        targetBitrate: Int,
        elapsedMillis: Long,
        elapsedNanos: Long = elapsedMillis * 1_000_000,
    ) {
        select(recording.id)
        if (recording.limited) return
        if (recording.storedBytes >= MAX_RECORDING_BYTES) {
            database().update("recordings", ContentValues().apply { put("limited", 1) }, "recording_id=?", arrayOf(recording.id))
            recording.limited = true
            event(recording, "recording_limit", elapsedMillis * 1_000_000)
            return
        }
        val samples = recording.samples + 1
        val sum = recording.sumBitrate + statistics.sendBitrate
        val peak = maxOf(recording.peakBitrate, statistics.sendBitrate)
        val row =
            buildJsonObject {
                envelope(recording, "sample", elapsedNanos)
                put("elapsedMillis", elapsedMillis)
                put("targetVideoBitrate", targetBitrate)
                put("statistics", statistics.toJson())
            }
        val previousBytes = recording.storedBytes
        database().beginTransaction()
        try {
            write(recording, row, statistics.sendBitrate)
            database().update(
                "recordings",
                ContentValues().apply {
                    put("sample_count", samples)
                    put("bitrate_sum", sum)
                    put("peak_bitrate", peak)
                    put("duration_ms", elapsedMillis)
                },
                "recording_id=?",
                arrayOf(recording.id),
            )
            database().setTransactionSuccessful()
        } catch (error: Throwable) {
            recording.storedBytes = previousBytes
            throw error
        } finally {
            database().endTransaction()
        }
        recording.samples = samples
        recording.sumBitrate = sum
        recording.peakBitrate = peak
    }

    @Synchronized
    fun finish(
        recording: Recording,
        status: String,
        durationMillis: Long,
        elapsedNanos: Long = durationMillis * 1_000_000,
    ) {
        select(recording.id)
        val previousBytes = recording.storedBytes
        database().beginTransaction()
        try {
            write(
                recording,
                buildJsonObject {
                    envelope(recording, "end", elapsedNanos)
                    put("status", status)
                    put("elapsedMillis", durationMillis)
                    put("sampleCount", recording.samples)
                    put("averageSendBitrate", if (recording.samples > 0) JsonPrimitive(recording.sumBitrate / recording.samples) else JsonNull)
                    put("peakSendBitrate", if (recording.samples > 0) JsonPrimitive(recording.peakBitrate) else JsonNull)
                    put("limited", recording.limited)
                },
            )
            database().update(
                "recordings",
                ContentValues().apply {
                    put("status", status)
                    put("duration_ms", durationMillis)
                },
                "recording_id=?",
                arrayOf(recording.id),
            )
            database().setTransactionSuccessful()
        } catch (error: Throwable) {
            recording.storedBytes = previousBytes
            throw error
        } finally {
            database().endTransaction()
        }
        prune(null)
    }

    @Synchronized
    fun event(
        recording: Recording,
        name: String,
        elapsedNanos: Long,
        reason: String? = null,
    ) {
        write(
            recording,
            buildJsonObject {
                envelope(recording, "event", elapsedNanos)
                put("event", name)
                put("reason", reason?.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{1,128}")) }?.let { JsonPrimitive(it) } ?: JsonNull)
            },
        )
    }

    @Synchronized
    fun list(excluding: String? = null): List<StreamSessionRecordingSummary> {
        val result = mutableListOf<StreamSessionRecordingSummary>()
        recordingFiles().filter { it.nameWithoutExtension != excluding }.forEach { file ->
            runCatching {
                select(file.nameWithoutExtension)
                database().rawQuery("SELECT recording_id, started_at_ms, duration_ms, protocol, video_codec, status, sample_count, bitrate_sum, peak_bitrate, limited FROM recordings", null).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val id = cursor.getString(0)
                        check(id == file.nameWithoutExtension && cursor.count == 1) { "Invalid broadcast file" }
                        val count = cursor.getLong(6)
                        result += StreamSessionRecordingSummary(id, cursor.getLong(1), cursor.getLong(2), cursor.getString(3), cursor.getString(4), cursor.getString(5), count, if (count > 0) cursor.getDouble(7) / count else null, if (count > 0) cursor.getDouble(8) else null, cursor.getInt(9) != 0)
                    }
                }
            }
        }
        return result.sortedByDescending { it.startedAtMillis }
    }

    @Synchronized
    fun points(id: String): List<StreamSessionRatePoint> {
        select(id)
        val result = mutableListOf<StreamSessionRatePoint>()
        database().rawQuery("SELECT elapsed_ns, send_bitrate, attempt_id FROM records WHERE recording_id=? AND record_type='sample' ORDER BY elapsed_ns, sequence", arrayOf(validId(id))).use { cursor ->
            while (cursor.moveToNext()) result += StreamSessionRatePoint(cursor.getLong(0) / 1_000_000, cursor.getDouble(1), cursor.getString(2))
        }
        val bucketSize = maxOf(1, (result.size + 239) / 240)
        return result.groupBy { it.attemptId }.values.flatMap { points -> points.chunked(bucketSize).map { it.maxBy { point -> point.bitrate } } }
    }

    fun latestSample(id: String): StreamSessionRecordedSample? = sampleAt(id, Long.MAX_VALUE)

    /** Latest recorded sample at or before [elapsedNanos]; gaps are not interpolated. */
    @Synchronized
    fun sampleAt(
        id: String,
        elapsedNanos: Long,
    ): StreamSessionRecordedSample? {
        select(id)
        database().rawQuery("SELECT elapsed_ns,timestamp_ms,payload_json FROM records WHERE recording_id=? AND record_type='sample' AND elapsed_ns<=? ORDER BY elapsed_ns DESC,sequence DESC LIMIT 1", arrayOf(validId(id), elapsedNanos.toString())).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val payload = RECORDING_JSON.parseToJsonElement(cursor.getString(2)).jsonObject
            return StreamSessionRecordedSample(cursor.getLong(1), cursor.getLong(0), RECORDING_JSON.decodeFromJsonElement(payload["statistics"]!!))
        }
    }

    @Synchronized
    fun events(
        id: String,
        limit: Int = 100,
    ): List<StreamSessionRecordedEvent> {
        select(id)
        require(limit in 1..10000)
        val events = mutableListOf<StreamSessionRecordedEvent>()
        database().rawQuery("SELECT elapsed_ns,timestamp_ms,attempt_id,payload_json FROM records WHERE recording_id=? AND record_type='event' ORDER BY elapsed_ns DESC,sequence DESC LIMIT ?", arrayOf(validId(id), limit.toString())).use { cursor ->
            while (cursor.moveToNext()) {
                val payload = RECORDING_JSON.parseToJsonElement(cursor.getString(3)).jsonObject
                events += StreamSessionRecordedEvent(cursor.getLong(1), cursor.getLong(0), cursor.getString(2), payload["event"]!!.jsonPrimitive.content, payload["reason"]?.jsonPrimitive?.contentOrNull)
            }
        }
        return events.asReversed()
    }

    @Synchronized
    fun exportJsonLines(
        id: String,
        output: OutputStream,
    ) {
        select(id)
        database().rawQuery("SELECT payload_json FROM records WHERE recording_id=? ORDER BY elapsed_ns, sequence", arrayOf(validId(id))).use { cursor ->
            check(cursor.moveToFirst()) { "History is no longer available" }
            do {
                output.write((cursor.getString(0) + "\n").toByteArray(Charsets.UTF_8))
            } while (cursor.moveToNext())
        }
    }

    /** Exports a consistent standalone SQLite file; an open WAL is checkpointed first. */
    @Synchronized
    fun export(
        id: String,
        output: OutputStream,
    ) {
        select(id)
        database().rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
            check(cursor.moveToFirst() && cursor.getInt(0) == 0) { "Recording database is busy" }
        }
        database().disableWriteAheadLogging()
        close()
        File(directory, "$id.sqlite").inputStream().use { it.copyTo(output) }
    }

    @Synchronized
    fun delete(id: String) {
        select(id)
        close()
        check(File(directory, "$id.sqlite").delete()) { "Cannot delete recording" }
        listOf("-wal", "-shm").forEach { suffix -> File(directory, "$id.sqlite$suffix").let { if (it.exists()) check(it.delete()) } }
    }

    @Synchronized
    fun close() {
        connection?.close()
        connection = null
        selectedId = null
    }

    private fun select(
        id: String,
        create: Boolean = false,
    ) {
        validId(id)
        if (selectedId == id && connection != null) return
        if (!create) check(File(directory, "$id.sqlite").isFile) { "History is no longer available" }
        close()
        selectedId = id
    }

    private fun recordingFiles(): List<File> = directory.listFiles()?.filter { it.extension == "sqlite" && runCatching { UUID.fromString(it.nameWithoutExtension).toString().equals(it.nameWithoutExtension, ignoreCase = true) }.getOrDefault(false) }.orEmpty()

    private fun validId(id: String): String = id.also { require(UUID.fromString(it).toString().equals(it, ignoreCase = true)) }

    private fun database(): SQLiteDatabase {
        connection?.let { return it }
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create recording directory" }
        val db = SQLiteDatabase.openOrCreateDatabase(File(directory, "${checkNotNull(selectedId)}.sqlite"), null)
        try {
            check(db.version <= 1) { "Unsupported connection history schema" }
            db.execSQL("PRAGMA foreign_keys=ON")
            db.enableWriteAheadLogging()
            db.execSQL("CREATE TABLE IF NOT EXISTS recordings (recording_id TEXT PRIMARY KEY, started_at_ms INTEGER NOT NULL, protocol TEXT NOT NULL, video_codec TEXT NOT NULL, audio_codec TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'interrupted', duration_ms INTEGER NOT NULL DEFAULT 0, sample_count INTEGER NOT NULL DEFAULT 0, bitrate_sum REAL NOT NULL DEFAULT 0, peak_bitrate REAL NOT NULL DEFAULT 0, stored_bytes INTEGER NOT NULL DEFAULT 0, limited INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE IF NOT EXISTS records (sequence INTEGER PRIMARY KEY AUTOINCREMENT, recording_id TEXT NOT NULL REFERENCES recordings(recording_id) ON DELETE CASCADE, attempt_id TEXT NOT NULL, record_type TEXT NOT NULL, elapsed_ns INTEGER NOT NULL, timestamp_ms INTEGER NOT NULL, send_bitrate REAL, payload_json TEXT NOT NULL)")
            db.execSQL("CREATE INDEX IF NOT EXISTS records_timeline ON records(recording_id, elapsed_ns, sequence)")
            db.version = 1
            connection = db
            return db
        } catch (error: Throwable) {
            db.close()
            throw error
        }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.envelope(
        recording: Recording,
        type: String,
        elapsedNanos: Long,
    ) {
        put("format", "com.haishinkit.stream-session-recording")
        put("schemaVersion", 1)
        put("type", type)
        put("recordingId", recording.id)
        put("attemptId", recording.attemptId)
        put("recordedAtMillis", recording.originMillis + elapsedNanos / 1_000_000)
        put("elapsedNanos", elapsedNanos)
    }

    private fun write(
        recording: Recording,
        row: JsonObject,
        sendBitrate: Double? = null,
    ) {
        select(recording.id)
        val text = row.toString()
        val size = text.toByteArray(Charsets.UTF_8).size + 1
        database().insertOrThrow(
            "records",
            null,
            ContentValues().apply {
                put("recording_id", recording.id)
                put("attempt_id", recording.attemptId)
                put("record_type", row["type"]!!.jsonPrimitive.content)
                put("elapsed_ns", row["elapsedNanos"]!!.jsonPrimitive.longOrNull ?: 0)
                put("timestamp_ms", row["recordedAtMillis"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis())
                put("send_bitrate", sendBitrate)
                put("payload_json", text)
            },
        )
        recording.storedBytes += size
        database().execSQL("UPDATE recordings SET stored_bytes=? WHERE recording_id=?", arrayOf<Any>(recording.storedBytes, recording.id))
    }

    private fun prune(active: String?) {
        val summaries = list()
        var bytes = 0L
        var kept = 0
        summaries.forEach { summary ->
            select(summary.id)
            val size =
                database().rawQuery("SELECT stored_bytes FROM recordings", null).use { cursor ->
                    cursor.moveToFirst()
                    cursor.getLong(0)
                }
            kept++
            bytes += size
            if (summary.id != active && (kept > MAX_RECORDINGS || bytes > MAX_TOTAL_BYTES)) delete(summary.id)
        }
    }

    private fun StreamSessionStatistics.toJson(): JsonObject = RECORDING_JSON.encodeToJsonElement(this).jsonObject

    private companion object {
        val RECORDING_JSON =
            Json {
                encodeDefaults = true
                explicitNulls = true
                ignoreUnknownKeys = true
            }
        const val MAX_RECORDINGS = 20
        const val MAX_RECORDING_BYTES = 8L * 1024 * 1024
        const val MAX_TOTAL_BYTES = 40L * 1024 * 1024
    }
}

data class StreamSessionRecordingMetadata(val protocol: String, val videoCodec: String, val audioCodec: String, val targetVideoBitrate: Int)

data class StreamSessionRecordedSample(val timestampMillis: Long, val elapsedNanos: Long, val statistics: StreamSessionStatistics)

data class StreamSessionRecordedEvent(val timestampMillis: Long, val elapsedNanos: Long, val attemptId: String, val name: String, val reason: String?)
