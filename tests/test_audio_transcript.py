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
GET, = re.findall(r'\.where\("([^"]+)"', TABLE.split("fun save(", 1)[0])
READ_COLUMNS = re.findall(r'cursor\.require\w+\("(\w+)"', TABLE)
WRITE_COLUMNS = re.findall(r'"(\w+)" to ', TABLE.split("db.insertInto(", 1)[1])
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
        values = {
            "message_id": 1, "attachment_id": 2, "transcript": text,
            "provider_package": "com.example", "provider_service": "Service",
            "provider_label": "Example", "provider_version": "1", "completed_at_ms": 12345,
            "contract_version": 1, "engine_id": "engine", "engine_version": "2",
            "language_hint": "de", "model_name": None, "segments_json": json.dumps(SEGMENTS),
        }
        self.assertCountEqual(WRITE_COLUMNS, values.keys())
        self.assertIn("conflictStrategy = SQLiteDatabase.CONFLICT_REPLACE", TABLE)
        columns = ", ".join(WRITE_COLUMNS)
        params = ", ".join(":" + key for key in WRITE_COLUMNS)
        self.db.execute(f"INSERT OR REPLACE INTO fkz_audio_transcript ({columns}) VALUES ({params})", values)
        return values

    def test_read_by_message_and_attachment(self):
        values = self.save("Hallo")
        self.assertCountEqual(READ_COLUMNS, values.keys() - {"message_id", "attachment_id"})
        query = f"SELECT {', '.join(READ_COLUMNS)} FROM fkz_audio_transcript WHERE {GET}"
        self.assertEqual(self.db.execute(query, (1, 2)).fetchone(),
                         tuple(values[key] for key in READ_COLUMNS))
        for ids in ((1, 3), (3, 2)):
            self.assertIsNone(self.db.execute(query, ids).fetchone())

    def test_unique_message_and_attachment(self):
        self.db.execute("INSERT INTO message VALUES (3, 123, 0, NULL)")
        self.db.execute("INSERT INTO attachment VALUES (4, 1, 'other')")
        for field, value in (("message_id", 3), ("attachment_id", 4)):
            columns = ", ".join(str(value) if key == field else key for key in WRITE_COLUMNS)
            with self.assertRaisesRegex(sqlite3.IntegrityError, "UNIQUE"):
                self.db.execute(f"INSERT INTO fkz_audio_transcript ({', '.join(WRITE_COLUMNS)}) "
                                f"SELECT {columns} FROM fkz_audio_transcript")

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
