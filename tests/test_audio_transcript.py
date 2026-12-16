"""Run after scripts/prepare.sh. Exercise the SQL from the patched Android source."""
import json
from pathlib import Path
import re
import sqlite3
import unittest

SOURCE = Path(__file__).resolve().parents[1] / "work/app/src/main/java/org/thoughtcrime/securesms/database"
TABLE = (SOURCE / "AudioTranscriptTable.kt").read_text()
CREATE = TABLE.split('const val CREATE_TABLE = """', 1)[1].split('"""', 1)[0]
MESSAGE_CHECK, ATTACHMENT_CHECK = re.findall(r'\.where\("([^"]+)"', TABLE.split("fun save(", 1)[1])
SEGMENTS = [[0, 750, "Guten"], [750, 1620, "Tag!"]]


class TranscriptTest(unittest.TestCase):
    def setUp(self):
        db = self.db = sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        db.executescript("""
            PRAGMA foreign_keys = ON;
            PRAGMA user_version = 341;
            CREATE TABLE message(_id INTEGER PRIMARY KEY, date_sent, view_once, deleted_by);
            CREATE TABLE attachment(_id INTEGER PRIMARY KEY, message_id, data_file);
            INSERT INTO message VALUES (1, 123, 0, NULL);
            INSERT INTO attachment VALUES (2, 1, 'audio');
        """)
        db.execute(CREATE)
        self.save("Guten Tag!")

    def save(self, text):
        self.db.execute("""
            INSERT OR REPLACE INTO fkz_audio_transcript
              (message_id, attachment_id, transcript, provider_package, provider_service,
               provider_label, provider_version, completed_at_ms, contract_version, engine_id,
               engine_version, language_hint, segments_json)
            VALUES (1, 2, ?, 'com.example', 'Service', 'Example', '1', 12345, 3, 'engine', '2', '', ?)
        """, (text, json.dumps(SEGMENTS)))

    def test_reopening_keeps_metadata_and_upstream_version(self):
        self.db.execute(CREATE)
        self.assertEqual(self.db.execute("PRAGMA user_version").fetchone(), (341,))
        row = self.db.execute("SELECT transcript, model_name, segments_json FROM fkz_audio_transcript").fetchone()
        self.assertEqual(row[:2], ("Guten Tag!", None))
        self.assertEqual(json.loads(row[2]), SEGMENTS)

    def test_retranscribe_replaces_result(self):
        self.save("new")
        self.assertEqual(self.db.execute("SELECT transcript FROM fkz_audio_transcript").fetchall(), [("new",)])

    def test_delete_transcript_only(self):
        where = re.search(r'delete\(TABLE_NAME, "([^"]+)"', TABLE).group(1)
        sql = "DELETE FROM fkz_audio_transcript WHERE " + where
        self.assertEqual(self.db.execute(sql, (1, 3)).rowcount, 0)
        self.assertEqual(self.db.execute(sql, (1, 2)).rowcount, 1)
        self.assertEqual(self.db.execute("SELECT data_file FROM attachment WHERE message_id=1").fetchone(), ("audio",))
        self.assertEqual(self.db.execute("SELECT _id FROM message").fetchone(), (1,))
        self.save("again")

    def test_delete_message(self):
        self.db.execute("DELETE FROM message")
        self.assertIsNone(self.db.execute("SELECT 1 FROM fkz_audio_transcript").fetchone())

    def test_delete_attachment(self):
        self.db.execute("DELETE FROM attachment")
        self.assertIsNone(self.db.execute("SELECT 1 FROM fkz_audio_transcript").fetchone())

    def test_late_result_guards(self):
        def allowed():
            return bool(self.db.execute("SELECT 1 FROM message WHERE " + MESSAGE_CHECK, (1, 123)).fetchone()
                        and self.db.execute("SELECT 1 FROM attachment WHERE " + ATTACHMENT_CHECK, (2, 1)).fetchone())
        self.assertTrue(allowed())
        for change in ("message SET deleted_by = 9", "message SET view_once = 1", "message SET date_sent = 456",
                       "attachment SET message_id = 3", "attachment SET data_file = NULL"):
            self.db.execute("SAVEPOINT initial")
            self.db.execute("UPDATE " + change)
            self.assertFalse(allowed(), change)
            self.db.execute("ROLLBACK TO initial")
            self.db.execute("RELEASE initial")


if __name__ == "__main__":
    unittest.main()
