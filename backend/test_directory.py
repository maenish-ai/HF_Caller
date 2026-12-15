import hashlib
import hmac
import tempfile
import unittest
from pathlib import Path

from directory import DeviceDirectory
from membership import MembershipError


class TestProofVerifier:
    """Deliberately synthetic signature fixture. Not a production ECDSA implementation."""
    def verify(self, spki, message, signature):
        return hmac.compare_digest(signature, self.sign(spki, message))

    @staticmethod
    def sign(spki, message):
        return hmac.new(b"unit-test-only-proof-key", spki + message, hashlib.sha256).digest()


class DirectoryTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.now = 1000
        self.verifier = TestProofVerifier()
        self.store = DeviceDirectory(Path(tmp.name) / "directory.sqlite", b"t" * 32,
                                     self.verifier, lambda: self.now)
        self.admin = self.store.bootstrap_admin("+12025550100", "Admin")
        self.a = self.store.issue_verified("+12025550100").access_token
        invite = self.store.issue_invite(self.admin)
        self.member = self.store.redeem_invite("+12025550101", "Member", invite)
        self.store.approve(self.admin, self.member)
        self.b = self.store.issue_verified("+12025550101").access_token
        self.spki = b"synthetic DER public key fixture"

    def register(self, token=None, spki=None):
        token = token or self.b
        spki = spki or self.spki
        challenge = self.store.begin_registration(token, spki)
        return self.store.confirm_registration(token, spki, self.verifier.sign(spki, challenge))

    def test_proof_required_and_single_use(self):
        challenge = self.store.begin_registration(self.b, self.spki)
        pin = hashlib.sha256(self.spki).hexdigest()
        with self.assertRaises(MembershipError):
            self.store.publish(self.b, pin, "192.168.1.2", 41693)
        with self.assertRaises(MembershipError):
            self.store.confirm_registration(self.b, self.spki, b"wrong")
        with self.assertRaises(MembershipError):
            self.store.confirm_registration(self.b, self.spki, self.verifier.sign(self.spki, challenge))
        self.assertEqual(self.register(), pin)
        with self.assertRaises(MembershipError):
            self.store.begin_registration(self.a, self.spki)

    def test_expired_and_wrong_session_proof(self):
        challenge = self.store.begin_registration(self.b, self.spki)
        second = self.store.issue_verified("+12025550101").access_token
        with self.assertRaises(MembershipError):
            self.store.confirm_registration(second, self.spki, self.verifier.sign(self.spki, challenge))
        self.now += self.store.CHALLENGE_TTL
        with self.assertRaises(MembershipError):
            self.store.confirm_registration(self.b, self.spki, self.verifier.sign(self.spki, challenge))

    def test_selected_lookup_lease_and_owner_scoping(self):
        pin = self.register()
        self.assertEqual(self.store.lookup(self.a, ["+12025550101"]), [])
        with self.assertRaises(MembershipError):
            self.store.publish(self.a, pin, "192.168.1.2", 41693)
        for host in ("localhost", "127.0.0.1", "0.0.0.0", "http://bad.test", "fe80::1", "01.2.3.4"):
            with self.assertRaises(MembershipError):
                self.store.publish(self.b, pin, host, 41693)
        with self.assertRaises(MembershipError):
            self.store.publish(self.b, pin, "192.168.1.2", 443)
        self.store.publish(self.b, pin, "192.168.1.2", 41693)
        self.store.unpublish(self.a, pin)
        self.assertEqual(self.store.lookup(self.a, ["+12025550199"]), [])
        self.assertEqual(self.store.lookup(self.a, ["+12025550101"])[0]["publicKeySha256"], pin)
        self.now += 3600
        self.a = self.store.issue_verified("+12025550100").access_token
        self.assertEqual(self.store.lookup(self.a, ["+12025550101"]), [])

    def test_suspension_reinstatement_and_explicit_unpublish(self):
        pin = self.register()
        self.store.publish(self.b, pin, "example.test", 41693)
        self.store.suspend(self.admin, self.member)
        self.assertEqual(self.store.lookup(self.a, ["+12025550101"]), [])
        self.store.reinstate(self.admin, self.member)
        self.b = self.store.issue_verified("+12025550101").access_token
        self.assertEqual(self.store.lookup(self.a, ["+12025550101"]), [])
        self.store.publish(self.b, pin, "example.test", 41693)
        self.store.unpublish(self.b, pin)
        self.store.unpublish(self.b, pin)
        self.assertEqual(self.store.lookup(self.a, ["+12025550101"]), [])

    def test_one_published_device_and_removal(self):
        first = self.register()
        second = self.register(spki=b"second fixture")
        self.store.publish(self.b, first, "example.test", 41693)
        self.store.publish(self.b, second, "192.168.1.2", 41693)
        self.assertEqual(self.store.lookup(self.a, ["+12025550101"])[0]["publicKeySha256"], second)
        self.store.remove_device(self.b, second)
        self.assertEqual(self.store.lookup(self.a, ["+12025550101"]), [])

    def test_lookup_budget_and_request_bounds(self):
        numbers = ["+12025550" + f"{n:03d}" for n in range(10)]
        with self.assertRaises(MembershipError):
            self.store.lookup(self.a, numbers + ["+12025550199"])
        for _ in range(3):
            self.store.lookup(self.a, numbers)
        with self.assertRaises(MembershipError):
            self.store.lookup(self.a, ["+12025550101"])
        self.now += 3600
        self.a = self.store.issue_verified("+12025550100").access_token
        self.assertEqual(self.store.lookup(self.a, numbers), [])

    def test_verifier_failure_and_expiry_during_verification_consume_challenge(self):
        original = self.verifier.verify
        challenge = self.store.begin_registration(self.b, self.spki)
        def fail(*args):
            raise RuntimeError("adapter failure")
        self.verifier.verify = fail
        with self.assertRaises(MembershipError):
            self.store.confirm_registration(self.b, self.spki, self.verifier.sign(self.spki, challenge))
        self.verifier.verify = original
        with self.assertRaises(MembershipError):
            self.store.confirm_registration(self.b, self.spki, self.verifier.sign(self.spki, challenge))
        challenge = self.store.begin_registration(self.b, self.spki)
        def delayed(*args):
            self.now += self.store.CHALLENGE_TTL
            return original(*args)
        self.verifier.verify = delayed
        with self.assertRaises(MembershipError):
            self.store.confirm_registration(self.b, self.spki, self.verifier.sign(self.spki, challenge))
        self.verifier.verify = original
        self.assertEqual(self.register(), hashlib.sha256(self.spki).hexdigest())

    def test_own_device_listing_revocation_is_owner_scoped_and_durable(self):
        pin = self.register()
        self.store.publish(self.b, pin, "example.test", 41693)
        self.assertEqual(self.store.own_devices(self.a), [])
        self.assertEqual(self.store.own_devices(self.b)[0]["deviceId"], pin)
        self.assertTrue(self.store.own_devices(self.b)[0]["published"])
        self.store.remove_device(self.a, pin)
        self.assertEqual(len(self.store.own_devices(self.b)), 1)
        self.store.remove_device(self.b, pin)
        self.assertEqual(self.store.own_devices(self.b), [])
        with self.assertRaises(MembershipError):
            self.store.begin_registration(self.b, self.spki)
        with self.assertRaises(MembershipError):
            self.store.begin_registration(self.a, self.spki)

    def test_repeated_device_challenge_has_persistent_budget(self):
        for _ in range(self.store.REGISTRATION_HOURLY_BUDGET):
            self.store.begin_registration(self.b, self.spki)
        with self.assertRaises(MembershipError):
            self.store.begin_registration(self.b, self.spki)

    def test_proof_invalidated_by_session_rotation_and_logout(self):
        session = self.store.issue_verified("+12025550101")
        challenge = self.store.begin_registration(session.access_token, self.spki)
        current = self.store.refresh(session.refresh_token)
        with self.assertRaises(MembershipError):
            self.store.confirm_registration(current.access_token, self.spki,
                self.verifier.sign(self.spki, challenge))
        self.store.begin_registration(current.access_token, self.spki)
        self.store.logout_authenticated(current.access_token)
        with self.store._tx() as db:
            self.assertEqual(db.execute("SELECT COUNT(*) FROM device_challenges").fetchone()[0], 0)
        self.assertEqual(self.register(), hashlib.sha256(self.spki).hexdigest())

    def test_endpoint_format_validation(self):
        for bad in ("[example.test]", "[192.168.1.2]", "example.test..",
                    "\nexample.test", "example.test\r", "example.test" + " " * 300):
            with self.subTest(bad=repr(bad)):
                with self.assertRaises(MembershipError):
                    self.store._host(bad)
        for raw, expected in (("Example.Test.", "example.test"),
                              ("[2001:db8::1]", "2001:db8::1"),
                              ("192.168.1.2", "192.168.1.2")):
            self.assertEqual(self.store._host(raw), expected)
