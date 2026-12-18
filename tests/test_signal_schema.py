"""Compile Bird SQL against column names from the prepared Signal checkout."""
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
    ddl = source.split("CREATE TABLE $TABLE_NAME (", 1)[1].split('"""', 1)[0]
    columns = []
    for key, definition in re.findall(r"^\s*\$(\w+) (.+)$", ddl, re.M):
        column = constants[key]
        if "PRIMARY KEY" in definition:
            column += " INTEGER PRIMARY KEY"
        columns.append(column)
    db.execute(f"CREATE TABLE {constants['TABLE_NAME']} ({', '.join(columns)})")


class SignalSchemaTest(unittest.TestCase):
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

    def test_recent_reactions(self):
        source = (SOURCE / "ReactionTable.kt").read_text().split("fun getRecentReactions(", 1)[1]
        query = Template(sql(source, "query"))
        rank, = re.findall(r'"(ROW_NUMBER\(\).*?)"', source)
        received, sent, scope = re.findall(r'"(AND [^"]+)"', source.split("val query =", 1)[0])
        for table in ("reaction", sql(self.history, "FEED")):
            for direction in ("", received, sent):
                for thread in ("", scope):
                    with self.subTest(history=table != "reaction", direction=direction, thread=thread):
                        self.check_sql(query.substitute(source=table, direction=direction,
                                                        rank="1" if thread else rank, scope=thread))
