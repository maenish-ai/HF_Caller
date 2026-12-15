import sqlite3
import unittest

from session_inventory import page, revoke


class SessionInventoryTests(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.row_factory = sqlite3.Row
        self.db.executescript("""
            CREATE TABLE sessions(id TEXT PRIMARY KEY,member_id TEXT,revoked INTEGER,
                                  access_expires INTEGER,refresh_expires INTEGER);
            CREATE TABLE device_challenges(member_id TEXT,session_id TEXT);
            CREATE TABLE devices(member_id TEXT,host TEXT,published_until INTEGER);
        """)
        self.ids = [f"{i:032x}" for i in range(1, 7)]
        self.db.executemany("INSERT INTO sessions VALUES(?,?,?,?,?)", [
            (self.ids[0], "a", 0, 110, 200), (self.ids[1], "a", 0, 90, 200),
            (self.ids[2], "a", 0, 110, 100), (self.ids[3], "a", 1, 110, 200),
            (self.ids[4], "b", 0, 110, 200), (self.ids[5], "a", 0, 110, 200)])
        self.db.executemany("INSERT INTO device_challenges VALUES(?,?)",
                            [("a", self.ids[0]), ("a", self.ids[1]), ("b", self.ids[4])])
        self.db.executemany("INSERT INTO devices VALUES(?,?,?)",
                            [("a", "a.test", 200), ("b", "b.test", 200)])

    def test_paging_and_privacy(self):
        first = page(self.db, "a", self.ids[0], 100, "", 2)
        self.assertEqual(first["nextAfter"], self.ids[1])
        self.assertEqual(first["sessions"], [
            {"sessionId": self.ids[0], "current": True, "accessExpiresInSeconds": 10,
             "refreshExpiresInSeconds": 100},
            {"sessionId": self.ids[1], "current": False, "accessExpiresInSeconds": 0,
             "refreshExpiresInSeconds": 100}])
        second = page(self.db, "a", self.ids[0], 100, first["nextAfter"], 2)
        self.assertEqual([r["sessionId"] for r in second["sessions"]], [self.ids[5]])
        self.assertIsNone(second["nextAfter"])

    def test_revoke_scope_and_replay(self):
        for target in (self.ids[2], self.ids[3], self.ids[4]):
            self.assertFalse(revoke(self.db, "a", self.ids[0], 100, target))
        with self.assertRaises(ValueError):
            revoke(self.db, "a", self.ids[0], 100, self.ids[0])
        self.assertTrue(revoke(self.db, "a", self.ids[0], 100, self.ids[1]))
        self.assertFalse(revoke(self.db, "a", self.ids[0], 100, self.ids[1]))
        self.assertEqual([tuple(r) for r in self.db.execute(
            "SELECT * FROM device_challenges ORDER BY member_id")],
            [("a", self.ids[0]), ("b", self.ids[4])])
        self.assertEqual([tuple(r) for r in self.db.execute(
            "SELECT * FROM devices ORDER BY member_id")], [("a", None, 0), ("b", "b.test", 200)])
        self.assertEqual([r[0] for r in self.db.execute(
            "SELECT revoked FROM sessions ORDER BY id")], [0, 1, 0, 1, 0, 0])

    def test_malformed_pages_and_ids(self):
        for after, limit in ((None, 2), ("x", 2), ("", True), ("", 0), ("", 21)):
            with self.subTest(after=after, limit=limit), self.assertRaises(ValueError):
                page(self.db, "a", self.ids[0], 100, after, limit)
        for target in (None, [], "", "G" * 32):
            with self.subTest(target=target), self.assertRaises(ValueError):
                revoke(self.db, "a", self.ids[0], 100, target)
