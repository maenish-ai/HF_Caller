import concurrent.futures
import tempfile
import unittest
from pathlib import Path

from membership import MembershipError
from sessions import SessionStore


class SessionTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / "sessions.sqlite"
        self.now = 1000
        self.store = SessionStore(self.path, b"test-only-session-key".ljust(32, b"!"), lambda: self.now)
        self.admin = self.store.bootstrap_admin("+12025550100", "Admin")
        invite = self.store.issue_invite(self.admin)
        self.member = self.store.redeem_invite("+12025550101", "Member", invite)

    def issue(self):
        self.store.approve(self.admin, self.member)
        return self.store.issue_verified("+12025550101")

    def test_pending_and_unknown_cannot_login(self):
        for phone in ("+12025550101", "+12025550199"):
            with self.assertRaises(MembershipError):
                self.store.issue_verified(phone)

    def test_tokens_are_distinct_private_and_rotated(self):
        first = self.issue()
        self.assertEqual(self.store.authenticate(first.access_token), self.member)
        self.assertNotEqual(first.access_token, first.refresh_token)
        self.assertNotIn(first.access_token, repr(first))
        self.assertNotIn(first.refresh_token, repr(first))
        with self.assertRaises(MembershipError):
            self.store.authenticate(first.refresh_token)
        second = self.store.refresh(first.refresh_token)
        self.assertEqual(self.store.authenticate(second.access_token), self.member)
        with self.assertRaises(MembershipError):
            self.store.authenticate(first.access_token)
        with self.assertRaises(MembershipError):
            self.store.refresh(first.refresh_token)
        for token in (first.access_token, first.refresh_token, second.access_token, second.refresh_token):
            self.assertNotIn(token.encode(), self.path.read_bytes())

    def test_expiry_and_absolute_refresh_limit(self):
        first = self.issue()
        self.now += self.store.ACCESS_TTL
        with self.assertRaises(MembershipError):
            self.store.authenticate(first.access_token)
        self.now = 1000 + self.store.REFRESH_TTL - 30
        second = self.store.refresh(first.refresh_token)
        self.assertEqual(second.expires_in_seconds, 30)
        self.now += 30
        with self.assertRaises(MembershipError):
            self.store.authenticate(second.access_token)
        with self.assertRaises(MembershipError):
            self.store.refresh(second.refresh_token)

    def test_suspend_reinstate_and_revoke(self):
        first = self.issue()
        self.store.suspend(self.admin, self.member)
        with self.assertRaises(MembershipError):
            self.store.authenticate(first.access_token)
        with self.assertRaises(MembershipError):
            self.store.issue_verified("+12025550101")
        self.store.reinstate(self.admin, self.member)
        with self.assertRaises(MembershipError):
            self.store.refresh(first.refresh_token)
        second = self.store.issue_verified("+12025550101")
        self.store.revoke(self.admin, self.member)
        with self.assertRaises(MembershipError):
            self.store.authenticate(second.access_token)
        with self.assertRaises(MembershipError):
            self.store.refresh(second.refresh_token)

    def test_logout_and_concurrent_refresh(self):
        first = self.issue()
        def attempt(_):
            try:
                return self.store.refresh(first.refresh_token)
            except MembershipError:
                return None
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
            winners = [s for s in pool.map(attempt, range(2)) if s]
        self.assertEqual(len(winners), 1)
        current = winners[0]
        self.store.logout(current.access_token)
        self.store.logout(current.access_token)
        with self.assertRaises(MembershipError):
            self.store.refresh(current.refresh_token)

    def test_authenticated_logout_after_rotation_and_expiry(self):
        first = self.issue()
        current = self.store.refresh(first.refresh_token)
        with self.assertRaises(MembershipError):
            self.store.logout_authenticated(first.access_token)
        self.assertEqual(self.store.authenticate(current.access_token), self.member)
        self.store.logout_authenticated(current.access_token)
        with self.assertRaises(MembershipError):
            self.store.logout_authenticated(current.access_token)
        with self.assertRaises(MembershipError):
            self.store.refresh(current.refresh_token)
        next_session = self.store.issue_verified("+12025550101")
        self.now += self.store.ACCESS_TTL
        with self.assertRaises(MembershipError):
            self.store.logout_authenticated(next_session.access_token)
        self.assertEqual(self.store.refresh(next_session.refresh_token).member_id, self.member)


if __name__ == "__main__":
    unittest.main()
