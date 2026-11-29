// Run on macOS with the system SQLite3 module; no external package is needed.
import Foundation
import SQLite3

struct Statistics: Decodable {
    struct Encoding: Decodable {
        struct Video: Decodable { let generation: Int64; let totalBytes: Int64; let totalOutputBuffers: Int64; let bitrate: Double? }
        let configuredVideoBitrate: Int64
        let video: Video?
    }
    let timestampNanos: Int64
    let totalBytesSent: Int64
    let sendBitrate: Double
    let roundTripTimeMillis: Double?
    let encoding: Encoding?
}
struct Record: Decodable {
    let format: String
    let schemaVersion: Int
    let type: String
    let recordingId: String
    let attemptId: String
    let recordedAtMillis: Int64
    let elapsedNanos: Int64
    let statistics: Statistics?
}
let arguments = CommandLine.arguments
precondition(arguments.count == 4, "Usage: CreateRecordingFixture.swift schema.sql input.jsonl output.sqlite")
let schema = try String(contentsOfFile: arguments[1], encoding: .utf8)
let lines = try String(contentsOfFile: arguments[2], encoding: .utf8).split(separator: "\n").map(String.init)
let records = try lines.map { try JSONDecoder().decode(Record.self, from: Data($0.utf8)) }
precondition(records.allSatisfy { $0.schemaVersion == 1 && $0.format == "com.haishinkit.stream-session-recording" })
let sample = records.first { $0.type == "sample" }!
precondition(sample.statistics?.encoding?.video?.generation == 7 && sample.statistics?.roundTripTimeMillis == nil)
try? FileManager.default.removeItem(atPath: arguments[3])
var database: OpaquePointer?
precondition(sqlite3_open(arguments[3], &database) == SQLITE_OK)
defer { sqlite3_close(database) }
func execute(_ sql: String) { precondition(sqlite3_exec(database, sql, nil, nil, nil) == SQLITE_OK, String(cString: sqlite3_errmsg(database))) }
execute(schema)
execute("INSERT INTO recordings(recording_id,started_at_ms,protocol,video_codec,audio_codec,status,duration_ms,sample_count,bitrate_sum,peak_bitrate,stored_bytes) VALUES ('\(sample.recordingId)',1700000000000,'RTMP','H.264','AAC','interrupted',1000,1,8000,8000,\(lines.reduce(0) { $0 + $1.utf8.count + 1 }))")
let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
for (record, payload) in zip(records, lines) {
    var statement: OpaquePointer?
    precondition(sqlite3_prepare_v2(database, "INSERT INTO records(recording_id,attempt_id,record_type,elapsed_ns,timestamp_ms,send_bitrate,payload_json) VALUES (?,?,?,?,?,?,?)", -1, &statement, nil) == SQLITE_OK)
    record.recordingId.withCString { _ = sqlite3_bind_text(statement, 1, $0, -1, transient) }
    record.attemptId.withCString { _ = sqlite3_bind_text(statement, 2, $0, -1, transient) }
    record.type.withCString { _ = sqlite3_bind_text(statement, 3, $0, -1, transient) }
    sqlite3_bind_int64(statement, 4, record.elapsedNanos)
    sqlite3_bind_int64(statement, 5, record.recordedAtMillis)
    if let bitrate = record.statistics?.sendBitrate { sqlite3_bind_double(statement, 6, bitrate) } else { sqlite3_bind_null(statement, 6) }
    payload.withCString { _ = sqlite3_bind_text(statement, 7, $0, -1, transient) }
    precondition(sqlite3_step(statement) == SQLITE_DONE)
    sqlite3_finalize(statement)
}
print("Swift decoded shared JSON Lines and created the shared SQLite v1 fixture")
