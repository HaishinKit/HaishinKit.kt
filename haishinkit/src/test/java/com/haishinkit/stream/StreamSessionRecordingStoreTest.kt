package com.haishinkit.stream

import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class StreamSessionRecordingStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val metadata = StreamSessionRecordingMetadata("RTMP", "H.264", "AAC", 2_000_000)

    @Test fun sqliteRoundTripPreservesUnknownsAndReconnectIdentity() {
        val directory = temporary.newFolder()
        val store = StreamSessionRecordingStore(directory)
        val first = store.begin(metadata, timeMillis = 1000)
        val value =
            StreamSessionStatistics(
                10,
                1000,
                200,
                8000.0,
                1600.0,
                50,
                transportLayer = "tcp_transport",
                encoding = StreamEncodingStatistics(2_000_000, 128_000, 1_500_000, null, EncodedMediaStatistics(7, 900, 30, 7200.0, 30.0, 1000.0)),
            )
        store.event(first, "connection_success", 10)
        store.append(first, value, 2_000_000, 1000)
        store.finish(first, "disconnected", 2000)
        val second = store.begin(metadata, timeMillis = 3000, recordingId = first.id, elapsedNanos = 3_000_000_000)
        assertNotEquals(first.attemptId, second.attemptId)
        store.event(second, "connection_error", 3_100_000_000, "rtmp://secret.example/live/private?token=hidden")
        store.append(second, value.copy(totalBytesSent = 10), 2_000_000, 4000)
        store.finish(second, "stopped", 5000)
        assertEquals(1_000_000_000L, store.sampleAt(first.id, 3_000_000_000)!!.elapsedNanos)
        org.junit.Assert.assertNull(store.sampleAt(first.id, 500_000_000))
        val summary = store.list().single()
        assertEquals(first.id, summary.id)
        assertEquals(2L, summary.sampleCount)
        assertEquals(1000L, summary.startedAtMillis)
        assertEquals(5000L, summary.durationMillis)
        assertEquals(8000.0, summary.averageSendBitrate!!, 0.001)
        assertEquals(2, store.points(first.id).map { it.attemptId }.toSet().size)
        assertEquals(value.copy(totalBytesSent = 10), store.latestSample(first.id)!!.statistics)
        val output = ByteArrayOutputStream()
        store.exportJsonLines(first.id, output)
        val text = output.toString("UTF-8")
        assertFalse(text.contains("secret.example"))
        assertFalse(text.contains("hidden"))
        val rows = text.lineSequence().filter { it.isNotBlank() }.map { Json.parseToJsonElement(it).jsonObject }.toList()
        assertTrue(rows.all { it["schemaVersion"]!!.jsonPrimitive.content == "1" })
        assertTrue(rows.all { it["recordingId"]!!.jsonPrimitive.content == first.id })
        val sample = rows.first { it["type"]!!.jsonPrimitive.content == "sample" }["statistics"]!!.jsonObject
        assertEquals(JsonNull, sample["roundTripTimeMillis"])
        assertEquals(JsonNull, sample["capture"])
        val fixtureSample =
            javaClass.classLoader!!.getResourceAsStream("stream-session-recording-v1.jsonl")!!.bufferedReader().useLines { lines ->
                lines.map { Json.parseToJsonElement(it).jsonObject }.first { it["type"]!!.jsonPrimitive.content == "sample" }["statistics"]!!.jsonObject
            }
        assertEquals(fixtureSample, sample)
        assertEquals(1, directory.listFiles()!!.count { it.extension == "sqlite" })
        val archive = ByteArrayOutputStream()
        store.export(first.id, archive)
        assertTrue(archive.toByteArray().copyOfRange(0, 16).contentEquals("SQLite format 3\u0000".toByteArray()))

        assertEquals("7200.0", sample["encoding"]!!.jsonObject["video"]!!.jsonObject["bitrate"]!!.jsonPrimitive.content)
        store.close()
        val reopened = StreamSessionRecordingStore(directory)
        assertEquals(2L, reopened.list().single().sampleCount)
        SQLiteDatabase.openDatabase(File(directory, "${first.id}.sqlite").path, null, SQLiteDatabase.OPEN_READONLY).use { db -> assertEquals(1, db.version) }
        reopened.delete(first.id)
        assertTrue(reopened.list().isEmpty())
        reopened.close()
    }

    @Test
    fun readsSQLiteArchiveCreatedBySwiftUsingOnlyTheSystemLibrary() {
        val directory = temporary.newFolder()
        val id = "00000000-0000-4000-8000-000000000001"
        javaClass.classLoader!!.getResourceAsStream("stream-session-recording-v1.sqlite")!!.use { input ->
            File(directory, "$id.sqlite").outputStream().use { input.copyTo(it) }
        }
        val store = StreamSessionRecordingStore(directory)
        assertEquals(id, store.list().single().id)
        assertEquals(1000L, store.latestSample(id)!!.statistics.totalBytesSent)
        assertEquals(7200.0, store.latestSample(id)!!.statistics.encoding!!.video!!.bitrate!!, 0.001)
        assertEquals(1, store.points(id).size)
        store.close()
    }

    @Test fun readsMissingNullableMeasurementsFromSwiftStyleArchives() {
        val directory = temporary.newFolder()
        val store = StreamSessionRecordingStore(directory)
        val recording = store.begin(metadata)
        store.append(recording, StreamSessionStatistics(1, 2, 3, 4.0, 5.0), 2_000_000, 1000)
        store.close()
        val payload = """{"timestampNanos":1,"totalBytesSent":2,"totalBytesReceived":3,"sendBitrate":4.0,"receiveBitrate":5.0,"encoding":{"configuredVideoBitrate":2000000,"configuredAudioBitrate":128000,"encoderVideoTargetBitrate":2000000,"video":{"generation":1,"totalBytes":0,"totalOutputBuffers":0}},"capture":{"generation":1,"completedRequests":0,"failedRequests":0}}"""
        SQLiteDatabase.openDatabase(File(directory, "${recording.id}.sqlite").path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            val wrapper = """{"statistics":$payload}"""
            db.execSQL("UPDATE records SET payload_json=? WHERE record_type='sample'", arrayOf(wrapper))
        }
        val statistics = store.latestSample(recording.id)!!.statistics
        org.junit.Assert.assertNull(statistics.queuedSendBytes)
        org.junit.Assert.assertNull(statistics.encoding!!.audio)
        org.junit.Assert.assertNull(statistics.encoding!!.video!!.bitrate)
        org.junit.Assert.assertNull(statistics.capture!!.completedRequestsPerSecond)
        store.close()
    }

    @Test fun readsFoundationStyleUppercaseUuidFileNames() {
        val directory = temporary.newFolder()
        val store = StreamSessionRecordingStore(directory)
        val uppercase = java.util.UUID.randomUUID().toString().uppercase()
        store.begin(metadata, recordingId = uppercase)
        store.close()
        assertEquals(uppercase, directory.listFiles()!!.single { it.extension == "sqlite" }.nameWithoutExtension)
        assertEquals(uppercase, store.list().single().id)
        assertTrue(store.points(uppercase).isEmpty())
        store.close()
    }

    @Test fun retentionKeepsNewestTwentyBroadcastsAndIncompleteAttemptsAreMarkedInterrupted() {
        val store = StreamSessionRecordingStore(temporary.newFolder())
        val ids = (1..21).map { store.begin(metadata.copy(protocol = "SRT"), timeMillis = it.toLong()).id }
        assertEquals(ids.takeLast(20).reversed(), store.list().map { it.id })
        assertTrue(store.list().all { it.status == "interrupted" })
        store.close()
    }
}
