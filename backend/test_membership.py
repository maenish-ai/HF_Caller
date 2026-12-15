import concurrent.futures
import sqlite3
import tempfile
import unittest
from pathlib import Path

from membership import MembershipError, MembershipStore


class MembershipTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name) / "test.sqlite"
        self.now = 1_000
        self.store = MembershipStore(self.path, b"test-only-key-not-for-deployment".ljust(32, b"!"),
                                     lambda: self.now)
        self.admin = self.store.bootstrap_admin("+12025550100", "Admin")

    def pending(self, phone="+12025550101", issuer=None):
        invite = self.store.issue_invite(issuer or self.admin)
        return self.store.redeem_invite(phone, "عضو", invite)

    def test_pending_access_and_single_use(self):
        token = self.store.issue_invite(self.admin)
        member = self.store.redeem_invite("+12025550101", "عضو", token)
        self.assertFalse(self.store.can_access(member))
        with self.assertRaises(MembershipError):
            self.store.redeem_invite("+12025550102", "Other", token)
        self.store.approve(self.admin, member)
        self.assertTrue(self.store.can_access(member))

    def test_expiry_exact_boundary(self):
        token = self.store.issue_invite(self.admin, 60)
        self.now += 60
        with self.assertRaises(MembershipError):
            self.store.redeem_invite("+12025550101", "Other", token)

    def test_roles_and_revocation(self):
        member = self.pending()
        self.store.approve(self.admin, member)
        with self.assertRaises(MembershipError):
            self.store.issue_invite(member)
        with self.assertRaises(MembershipError):
            self.store.set_role(member, member, "moderator")
        self.store.set_role(self.admin, member, "moderator")
        second = self.pending("+12025550102", member)
        with self.assertRaises(MembershipError):
            self.store.approve(member, second)
        outstanding = self.store.issue_invite(member)
        self.store.suspend(self.admin, member)
        self.assertFalse(self.store.can_access(member))
        with self.assertRaises(MembershipError):
            self.store.redeem_invite("+12025550103", "Other", outstanding)
        self.store.reinstate(self.admin, member)
        self.assertTrue(self.store.can_access(member))
        self.store.revoke(self.admin, member)
        self.assertFalse(self.store.can_access(member))
        with self.assertRaises(MembershipError):
            self.store.reinstate(self.admin, member)
        with self.assertRaises(MembershipError):
            self.store.revoke(self.admin, self.admin)

    def test_duplicate_identity_does_not_consume_invite(self):
        self.pending()
        token = self.store.issue_invite(self.admin)
        with self.assertRaises(MembershipError):
            self.store.redeem_invite("+12025550101", "Duplicate", token)
        member = self.store.redeem_invite("+12025550102", "Other", token)
        self.assertFalse(self.store.can_access(member))

    def test_concurrent_redeem_one_winner(self):
        token = self.store.issue_invite(self.admin)
        def redeem(phone):
            try:
                return self.store.redeem_invite(phone, "Other", token)
            except MembershipError:
                return None
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
            results = list(pool.map(redeem, ["+12025550101", "+12025550102"]))
        self.assertEqual(sum(result is not None for result in results), 1)

    def test_bootstrap_and_no_plaintext_phone_or_invitation(self):
        with self.assertRaises(MembershipError):
            self.store.bootstrap_admin("+12025550102", "Other")
        token = self.store.issue_invite(self.admin)
        self.store.redeem_invite("+12025550101", "Other", token)
        raw = self.path.read_bytes()
        self.assertNotIn(b"+12025550100", raw)
        self.assertNotIn(b"+12025550101", raw)
        self.assertNotIn(token.encode(), raw)
        with sqlite3.connect(self.path) as db:
            self.assertEqual(db.execute("SELECT length(phone_key) FROM members").fetchall(), [(32,), (32,)])
        self.assertFalse(self.store.can_access("unknown"))

    def test_invitations_do_not_reactivate_after_privilege_loss(self):
        moderator = self.pending()
        self.store.approve(self.admin, moderator)
        self.store.set_role(self.admin, moderator, "moderator")
        consumed = self.store.issue_invite(moderator)
        self.store.redeem_invite("+12025550102", "Member", consumed)
        outstanding = self.store.issue_invite(moderator)
        self.store.set_role(self.admin, moderator, "member")
        self.store.set_role(self.admin, moderator, "moderator")
        with self.assertRaises(MembershipError):
            self.store.redeem_invite("+12025550103", "Member", outstanding)
        next_invite = self.store.issue_invite(moderator)
        self.store.suspend(self.admin, moderator)
        self.store.reinstate(self.admin, moderator)
        with self.assertRaises(MembershipError):
            self.store.redeem_invite("+12025550103", "Member", next_invite)
        with self.assertRaises(MembershipError):
            self.store.redeem_invite("+12025550103", "Member", consumed)
        with self.store._tx() as db:
            self.assertEqual(db.execute("SELECT COUNT(*) FROM invites WHERE issuer=? AND consumed_by IS NOT NULL",
                                       (moderator,)).fetchone()[0], 1)
        fresh = self.store.issue_invite(moderator)
        self.assertTrue(self.store.redeem_invite("+12025550103", "Member", fresh))


if __name__ == "__main__":
    unittest.main()
