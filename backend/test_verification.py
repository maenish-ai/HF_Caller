import tempfile
import unittest
from pathlib import Path

from sessions import SessionStore
from verification import VerificationCoordinator, VerificationError


class RecordingProvider:
    """Test-only adapter; never selected by production configuration."""
    def __init__(self):
        self.codes = {}
        self.fail = False

    def deliver(self, phone, code):
        if self.fail:
            raise RuntimeError("test delivery failure")
        self.codes[phone] = code


class VerificationTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.clock = 1000
        self.store = SessionStore(Path(temp.name) / "members.sqlite",
                                  b"test-membership-key".ljust(32, b"!"), lambda: self.clock)
        self.phone = "+12025550100"
        self.admin = self.store.bootstrap_admin(self.phone, "Admin")
        self.provider = RecordingProvider()
        self.verify = VerificationCoordinator(self.store, self.provider,
                                              b"test-verification-key".ljust(32, b"!"),
                                              lambda: self.clock)

    def start(self, phone=None, ip="192.0.2.1"):
        return self.verify.start(phone or self.phone, ip).challenge_id

    def test_verified_existing_member_and_replay(self):
        cid = self.start()
        code = self.provider.codes[self.phone]
        outcome = self.verify.confirm(cid, code)
        self.assertEqual(outcome.member_id, self.admin)
        self.assertEqual(self.store.authenticate(outcome.session.access_token), self.admin)
        with self.assertRaises(VerificationError):
            self.verify.confirm(cid, code)

    def test_invite_registers_pending_then_admin_approval(self):
        phone = "+12025550101"
        invite = self.store.issue_invite(self.admin)
        cid = self.start(phone)
        result = self.verify.confirm(cid, self.provider.codes[phone], invite, "Member")
        self.assertEqual(result.state, "pending")
        self.assertIsNone(result.session)
        self.assertFalse(self.store.can_access(result.member_id))
        self.store.approve(self.admin, result.member_id)
        self.clock += 60
        cid = self.start(phone)
        self.assertEqual(self.verify.confirm(cid, self.provider.codes[phone]).state, "active")

    def test_attempts_expiry_and_resend(self):
        cid = self.start()
        actual = self.provider.codes[self.phone]
        wrong = "000000" if actual != "000000" else "111111"
        for _ in range(5):
            with self.assertRaises(VerificationError):
                self.verify.confirm(cid, wrong)
        with self.assertRaises(VerificationError):
            self.verify.confirm(cid, actual)
        with self.assertRaises(VerificationError):
            self.start()
        self.clock += 60
        second = self.start()
        self.clock += 300
        with self.assertRaises(VerificationError):
            self.verify.confirm(second, self.provider.codes[self.phone])
        third = self.start()
        self.clock += 60
        with self.assertRaises(VerificationError):
            self.start()

    def test_delivery_failure_no_valid_challenge_and_budget_kept(self):
        self.provider.fail = True
        with self.assertRaises(VerificationError):
            self.start()
        self.assertEqual(len(self.verify._challenges), 0)
        self.provider.fail = False
        with self.assertRaises(VerificationError):
            self.start()
        self.clock += 60
        self.assertTrue(self.start())

    def test_unknown_phone_and_invalidated_old_challenge(self):
        phone = "+12025550199"
        first = self.start(phone)
        old_code = self.provider.codes[phone]
        self.clock += 60
        second = self.start(phone)
        with self.assertRaises(VerificationError):
            self.verify.confirm(first, old_code)
        with self.assertRaises(VerificationError):
            self.verify.confirm(second, self.provider.codes[phone])

    def test_ip_limit_and_mapped_address(self):
        for n in range(20):
            self.start("+12025552" + f"{n:03d}", "192.0.2.1")
        with self.assertRaises(VerificationError):
            self.start("+12025553000", "::ffff:192.0.2.1")
        self.assertTrue(self.start("+12025553000", "192.0.2.2"))

    def test_capacity_and_invalid_inputs(self):
        self.verify = VerificationCoordinator(self.store, self.provider, b"x" * 32,
                                              lambda: self.clock, capacity=1)
        for phone, ip in [("invalid", "192.0.2.1"), (self.phone, "invalid")]:
            with self.assertRaises(VerificationError):
                self.verify.start(phone, ip)
        self.start()
        with self.assertRaises(VerificationError):
            self.start("+12025550101", "192.0.2.2")

    def test_transport_ip_and_challenge_receipt_privacy(self):
        for ip in (None, 123, b"192.0.2.1", "fe80::1%eth0", "fe80::1%eth1"):
            with self.subTest(ip=ip):
                with self.assertRaises(VerificationError):
                    self.verify.start(self.phone, ip)
        receipt = self.verify.start(self.phone, "2001:db8::1")
        self.assertNotIn(receipt.challenge_id, repr(receipt))
        self.assertEqual(self.verify.confirm(receipt.challenge_id,
                                            self.provider.codes[self.phone]).state, "active")

    def test_resend_replaces_challenge_at_capacity(self):
        self.verify = VerificationCoordinator(self.store, self.provider, b"x" * 32,
                                              lambda: self.clock, capacity=1)
        first = self.start()
        old_code = self.provider.codes[self.phone]
        self.clock += self.verify.RESEND
        second = self.start()
        self.assertNotEqual(first, second)
        self.assertEqual(len(self.verify._challenges), 1)
        with self.assertRaises(VerificationError):
            self.verify.confirm(first, old_code)
        with self.assertRaises(VerificationError):
            self.start("+12025550101", "192.0.2.1")
        self.assertEqual(self.verify.confirm(second, self.provider.codes[self.phone]).state, "active")


if __name__ == "__main__":
    unittest.main()
