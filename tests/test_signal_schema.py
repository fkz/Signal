"""Exercise Bird SQL against column names from the prepared Signal checkout."""
import re
import sqlite3
import unittest
from string import Template

from test_audio_transcript import SOURCE, CREATE, MESSAGE_CHECK, ATTACHMENT_CHECK


def sql(source, name):
    return source.split(f'val {name} = """', 1)[1].split('"""', 1)[0]


def signal_table(db, name):
    # Project actual CREATE TABLE columns, not every constant in the file.
    # Omit Android-specific defaults and unrelated foreign key dependencies.
    source = (SOURCE / f"{name}Table.kt").read_text()
    constants = dict(re.findall(r'const val (\w+) = "(\w+)"', source))
    if name == "Reaction":
        # Preserve Signal's real uniqueness and replacement rules for live reactions.
        ddl = sql(source, "CREATE_TABLE")
        for parent in ("Message", "Recipient"):
            parent_source = (SOURCE / f"{parent}Table.kt").read_text()
            for key, value in re.findall(r'const val (TABLE_NAME|ID) = "(\w+)"', parent_source):
                ddl = ddl.replace("${" + parent + "Table." + key + "}", value)
        db.execute(Template(ddl).substitute(constants))
        return
    ddl = source.split("CREATE TABLE $TABLE_NAME (", 1)[1].split('"""', 1)[0]
    columns = []
    for key, definition in re.findall(r"^\s*\$(\w+) (.+)$", ddl, re.M):
        column = constants[key]
        if "PRIMARY KEY" in definition:
            column += " INTEGER PRIMARY KEY"
        columns.append(column)
    db.execute(f"CREATE TABLE {constants['TABLE_NAME']} ({', '.join(columns)})")


class SignalDatabase(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.execute("PRAGMA foreign_keys = ON")
        for table in ("Message", "Attachment", "Recipient", "Thread", "Reaction"):
            signal_table(self.db, table)
        self.db.execute(CREATE)
        self.history = (SOURCE / "ReactionHistory.kt").read_text()
        constants = dict(re.findall(r'const val (\w+) = "(\w+)"', self.history))
        for name in ("CREATE_TABLE", "CREATE_INDEX"):
            self.db.execute(Template(sql(self.history, name)).substitute(constants))


class SignalSchemaTest(SignalDatabase):
    def check_sql(self, query):
        self.db.execute("EXPLAIN " + query, [None] * query.count("?"))

    def test_foreign_keys(self):
        # SQLite defers checking parent tables and keys until the first write.
        for table in ("fkz_audio_transcript", "fkz_reaction_history"):
            self.check_sql(f"INSERT INTO {table} DEFAULT VALUES")

    def test_transcript(self):
        self.check_sql("SELECT 1 FROM message WHERE " + MESSAGE_CHECK)
        self.check_sql("SELECT 1 FROM attachment WHERE " + ATTACHMENT_CHECK)

    def test_history(self):
        self.check_sql(sql(self.history, "APPEND"))
        self.check_sql(sql(self.history, "UNDO_REMOVAL"))

    def test_cascade_constraints(self):
        for table, expected in {
            "fkz_audio_transcript": {("message_id", "message"), ("attachment_id", "attachment")},
            "fkz_reaction_history": {("message_id", "message"), ("author_id", "recipient")},
        }.items():
            keys = self.db.execute(f"PRAGMA foreign_key_list({table})")
            self.assertEqual({(row[3], row[2], row[4], row[6]) for row in keys},
                             {(column, parent, "_id", "CASCADE") for column, parent in expected})
