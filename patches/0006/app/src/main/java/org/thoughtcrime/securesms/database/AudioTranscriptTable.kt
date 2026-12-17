package org.thoughtcrime.securesms.database

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.signal.core.database.exists
import org.signal.core.database.insertInto
import org.signal.core.database.select
import org.signal.core.util.requireInt
import org.signal.core.util.requireLong
import org.signal.core.util.requireNonNullString
import org.signal.core.util.requireString

data class TranscriptSegment(val startMs: Long, val endMs: Long, val text: String)

data class AudioTranscript(
  val attachmentId: Long,
  val text: String,
  val providerPackage: String,
  val providerService: String,
  val providerLabel: String,
  val providerVersion: String,
  val completedAtMs: Long,
  val contractVersion: Int,
  val engineId: String,
  val engineVersion: String,
  val languageHint: String,
  val segments: List<TranscriptSegment>,
  // Open Transcribe does not currently identify the selected model.
  val modelName: String? = null
)

/** Fork-local, created on open independently of upstream user_version. One result per audio message. */
object AudioTranscriptTable {
  const val TABLE_NAME = "fkz_audio_transcript"
  const val CREATE_TABLE = """
    CREATE TABLE IF NOT EXISTS fkz_audio_transcript (
      message_id INTEGER PRIMARY KEY REFERENCES message(_id) ON DELETE CASCADE,
      attachment_id INTEGER NOT NULL UNIQUE REFERENCES attachment(_id) ON DELETE CASCADE,
      transcript TEXT NOT NULL,
      provider_package TEXT NOT NULL,
      provider_service TEXT NOT NULL,
      provider_label TEXT NOT NULL,
      provider_version TEXT NOT NULL,
      completed_at_ms INTEGER NOT NULL,
      contract_version INTEGER NOT NULL,
      engine_id TEXT NOT NULL,
      engine_version TEXT NOT NULL,
      language_hint TEXT NOT NULL,
      model_name TEXT,
      segments_json TEXT NOT NULL
    )
  """

  fun get(messageId: Long, attachmentId: Long): AudioTranscript? {
    return SignalDatabase.readableDatabase.select()
      .from(TABLE_NAME)
      .where("message_id = ? AND attachment_id = ?", messageId, attachmentId)
      .run()
      .use { cursor ->
        if (!cursor.moveToFirst()) return null
        val segments = JSONArray(cursor.requireNonNullString("segments_json"))
        AudioTranscript(
          attachmentId = attachmentId,
          text = cursor.requireNonNullString("transcript"),
          providerPackage = cursor.requireNonNullString("provider_package"),
          providerService = cursor.requireNonNullString("provider_service"),
          providerLabel = cursor.requireNonNullString("provider_label"),
          providerVersion = cursor.requireNonNullString("provider_version"),
          completedAtMs = cursor.requireLong("completed_at_ms"),
          contractVersion = cursor.requireInt("contract_version"),
          engineId = cursor.requireNonNullString("engine_id"),
          engineVersion = cursor.requireNonNullString("engine_version"),
          languageHint = cursor.requireNonNullString("language_hint"),
          modelName = cursor.requireString("model_name"),
          segments = List(segments.length()) { index ->
            val part = segments.getJSONArray(index)
            TranscriptSegment(part.getLong(0), part.getLong(1), part.getString(2))
          }
        )
      }
  }

  fun delete(messageId: Long, attachmentId: Long) {
    SignalDatabase.writableDatabase.delete(TABLE_NAME, "message_id = ? AND attachment_id = ?", arrayOf(messageId.toString(), attachmentId.toString()))
  }

  fun save(messageId: Long, sent: Long, result: AudioTranscript): Boolean {
    val segments = JSONArray()
    for (part in result.segments) {
      segments.put(JSONArray().put(part.startMs).put(part.endMs).put(part.text))
    }
    val json = segments.toString()
    // Leave room for metadata in an Android cursor window.
    require(result.text.toByteArray().size + json.toByteArray().size < 1024 * 1024)
    return SignalDatabase.runInTransaction { db ->
      // A late callback must never recreate a deleted or replaced message.
      if (!db.exists(MessageTable.TABLE_NAME)
          .where("_id = ? AND date_sent = ? AND view_once = 0 AND deleted_by IS NULL", messageId, sent)
          .run()) return@runInTransaction false
      if (!db.exists(AttachmentTable.TABLE_NAME)
          .where("_id = ? AND message_id = ? AND data_file IS NOT NULL", result.attachmentId, messageId)
          .run()) return@runInTransaction false

      db.insertInto(TABLE_NAME)
        .values(
          "message_id" to messageId,
          "attachment_id" to result.attachmentId,
          "transcript" to result.text,
          "provider_package" to result.providerPackage,
          "provider_service" to result.providerService,
          "provider_label" to result.providerLabel,
          "provider_version" to result.providerVersion,
          "completed_at_ms" to result.completedAtMs,
          "contract_version" to result.contractVersion,
          "engine_id" to result.engineId,
          "engine_version" to result.engineVersion,
          "language_hint" to result.languageHint,
          "model_name" to result.modelName,
          "segments_json" to json
        )
        .run(conflictStrategy = SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }
  }
}
