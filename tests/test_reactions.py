"""Exercise SQL from the patched reaction classes with synthetic chat data."""
import re
from string import Template

from test_signal_schema import SOURCE, SignalDatabase, sql

REACTIONS = (SOURCE / "ReactionTable.kt").read_text()


class ReactionTest(SignalDatabase):
    def setUp(self):
        super().setUp()
        self.db.executescript("""
            INSERT INTO recipient (_id) VALUES (1), (2), (3);
            INSERT INTO thread (_id, recipient_id) VALUES (10, 2), (20, 3);
            INSERT INTO message (_id, thread_id, from_recipient_id, expires_in, view_once,
                                 story_type, parent_story_id, scheduled_date)
            VALUES (11, 10, 1, 0, 0, 0, 0, -1), (12, 10, 2, 0, 0, 0, 0, -1),
                   (21, 20, 1, 0, 0, 0, 0, -1);
        """)
        self.has_query, events = re.findall(r'rawQuery\(\s*"([^"]+)"', self.history)
        self.events_query = Template(events)
        self.author_filter, = re.findall(r'"(AND author_id = \?)"', self.history)

    def has_history(self, message):
        return self.db.execute(self.has_query, (message,)).fetchone() is not None

    def events(self, message, author=None):
        query = self.events_query.substitute(scope="" if author is None else self.author_filter)
        args = (message,) if author is None else (message, author)
        return self.db.execute(query, args).fetchall()

    def react(self, message, author, emoji, time):
        # Record before replacing/deleting the live row, as ReactionTable does.
        self.db.execute(sql(self.history, "APPEND"), (message, author, emoji, time, time + 1, emoji))
        if emoji is None:
            self.db.execute("DELETE FROM reaction WHERE message_id=? AND author_id=?", (message, author))
        else:
            self.db.execute("INSERT INTO reaction(message_id, author_id, emoji, date_sent, date_received) "
                            "VALUES (?, ?, ?, ?, ?)", (message, author, emoji, time, time + 1))

    def test_one_live_reaction_per_author_and_message(self):
        self.react(11, 2, "👍", 10)
        self.react(11, 2, "❤️", 20)
        self.react(11, 3, "👍", 30)
        self.react(12, 2, "😂", 40)
        rows = self.db.execute("SELECT message_id, author_id, emoji FROM reaction ORDER BY 1, 2")
        self.assertEqual(rows.fetchall(), [(11, 2, "❤️"), (11, 3, "👍"), (12, 2, "😂")])

    def test_change_remove_and_filter_by_author(self):
        self.react(11, 2, "👍", 10)
        self.react(11, 2, "👍", 20)
        self.assertFalse(self.has_history(11))
        self.react(11, 2, "❤️", 30)
        self.react(11, 3, "👍", 40)
        self.react(11, 3, None, 50)
        self.react(11, 3, None, 60)
        self.assertTrue(self.has_history(11))
        self.assertFalse(self.has_history(12))
        self.assertEqual(self.events(11), [(3, None, 50, 51), (3, "👍", 40, 41), (2, "👍", 20, 21)])
        self.assertEqual(self.events(11, 2), [(2, "👍", 20, 21)])

    def test_undo_only_latest_matching_pair(self):
        for time in (10, 30):
            self.react(11, 2, "👍", time)
            self.react(11, 2, None, time + 5)
        undo = sql(self.history, "UNDO_REMOVAL")
        for event in (("👍", 10, 11), ("👍", 30, 32), ("❤️", 30, 31)):
            self.db.execute(undo, (11, 2, *event))
            self.assertEqual(len(self.events(11)), 4)
        self.db.execute(undo, (11, 2, "👍", 30, 31))
        self.assertEqual(self.events(11), [(2, None, 15, 16), (2, "👍", 10, 11)])

    def test_history_exclusions(self):
        for field in ("expires_in", "view_once", "deleted_by", "story_type", "parent_story_id"):
            with self.subTest(field=field):
                self.db.execute("SAVEPOINT initial")
                self.db.execute(f"UPDATE message SET {field}=1 WHERE _id=11")
                self.react(11, 2, "👍", 10)
                self.react(11, 2, "❤️", 20)
                self.react(11, 2, None, 30)
                self.assertEqual(self.events(11), [])
                self.db.execute("ROLLBACK TO initial")
                self.db.execute("RELEASE initial")

    def maintain(self, method, *args):
        body = REACTIONS.split(f"fun {method}(", 1)[1].split("\n  }", 1)[0]
        query, = re.findall(r'execSQL\("([^"]*fkz_reaction_history[^"]*)"', body)
        self.db.execute(query, args)

    def test_merge_move_and_delete(self):
        for message, author in ((11, 2), (21, 1)):
            self.react(message, author, "👍", 10)
            self.react(message, author, None, 20)
        self.maintain("remapRecipient", 3, 2)
        self.maintain("moveReactionsToNewMessage", 12, 11)
        self.assertFalse(self.has_history(11))
        self.assertEqual(self.events(12), [(3, None, 20, 21), (3, "👍", 10, 11)])
        self.maintain("onDeletedRecipient", 3)
        self.assertFalse(self.has_history(12))
        self.assertEqual(len(self.events(21)), 2)
        self.maintain("deleteReactions", 21)
        self.assertFalse(self.has_history(21))

    def test_cascading_deletes(self):
        for message, author in ((11, 2), (21, 3)):
            self.react(message, author, "👍", 10)
            self.react(message, author, None, 20)
        self.db.execute("DELETE FROM message WHERE _id=11")
        self.assertFalse(self.has_history(11))
        self.assertTrue(self.has_history(21))
        self.db.execute("DELETE FROM recipient WHERE _id=3")
        self.assertFalse(self.has_history(21))

    def feed(self, direction="all", thread=None, history=False):
        source = REACTIONS.split("fun getRecentReactions(", 1)[1]
        rank, = re.findall(r'"(ROW_NUMBER\(\).*?)"', source)
        received, sent, scope = re.findall(r'"(AND [^"]+)"', source.split("val query =", 1)[0])
        clause, args = {"all": ("", ()), "received": (received, (1, 1)), "sent": (sent, (1,))}[direction]
        query = Template(sql(source, "query")).substitute(
            source=sql(self.history, "FEED") if history else "reaction", direction=clause,
            rank=rank if thread is None else "1", scope="" if thread is None else scope)
        cursor = self.db.execute(query, args if thread is None else (*args, thread))
        fields = [column[0] for column in cursor.description]
        return [(row[fields.index("message_id")], row[fields.index("emoji")]) for row in cursor]

    def test_filter_before_ranking(self):
        self.react(11, 2, "👍", 10)
        self.react(21, 3, "❤️", 20)
        self.react(12, 1, "😂", 30)
        for history in (False, True):
            for direction, global_rows, chat_rows in (
                ("all", [(12, "😂"), (21, "❤️")], [(12, "😂"), (11, "👍")]),
                ("received", [(21, "❤️"), (11, "👍")], [(11, "👍")]),
                ("sent", [(12, "😂")], [(12, "😂")]),
            ):
                with self.subTest(history=history, direction=direction):
                    self.assertEqual(self.feed(direction, history=history), global_rows)
                    self.assertEqual(self.feed(direction, 10, history), chat_rows)

    def test_removed_entry_replaced_by_live_reaction(self):
        self.react(11, 2, "👍", 10)
        self.react(11, 2, None, 20)
        self.assertEqual(self.feed(), [])
        self.assertEqual(self.feed(history=True), [(11, None)])
        self.react(11, 2, "❤️", 30)
        self.assertEqual(self.feed(thread=10, history=True), [(11, "❤️")])

    def test_feed_exclusions(self):
        self.react(11, 2, "👍", 10)
        for field in ("story_type", "parent_story_id", "scheduled_date", "latest_revision_id", "deleted_by"):
            with self.subTest(field=field):
                self.db.execute("SAVEPOINT initial")
                self.db.execute(f"UPDATE message SET {field}=1 WHERE _id=11")
                self.assertEqual(self.feed(), [])
                self.db.execute("ROLLBACK TO initial")
                self.db.execute("RELEASE initial")
