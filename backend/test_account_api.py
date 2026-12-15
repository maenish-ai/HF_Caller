import json
import tempfile
import unittest
from pathlib import Path

from account_api import AccountApi
from sessions import SessionStore
from verification import VerificationCoordinator


class RecordingProvider:
    """Test-only code capture; never a deployed SMS provider."""
    def __init__(self):
        self.codes = {}

    def deliver(self, phone, code):
        self.codes[phone] = code


class AccountApiTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.now = 1000
        self.store = SessionStore(Path(self.tmp.name) / "local.sqlite", b"x" * 32, lambda: self.now)
        self.admin = self.store.bootstrap_admin("+12025550100", "Admin")
        self.provider = RecordingProvider()
        self.verifier = VerificationCoordinator(self.store, self.provider, b"v" * 32, lambda: self.now)
        self.api = AccountApi(self.store, self.verifier)

    def post(self, path, body, authorization=None):
        return self.api.handle("POST", "/v1/" + path, json.dumps(body).encode(),
                               "192.0.2.1", authorization)

    def confirm(self, phone, invitation=None):
        response = self.post("phone/verification/start", {"phoneNumber": phone})
        self.assertEqual(response.status, 200)
        data = {"challengeId": response.body["challengeId"], "code": self.provider.codes[phone],
                "displayName": "Member"}
        if invitation is not None:
            data["invitation"] = invitation
        return self.post("phone/verification/confirm", data)

    def test_invitation_pending_then_approval_and_login(self):
        phone = "+12025550101"
        invite = self.store.issue_invite(self.admin)
        pending = self.confirm(phone, invite)
        self.assertEqual(pending.status, 202)
        self.assertEqual(pending.body, {"state": "pending", "phoneNumber": phone})
        self.now += 60
        self.assertEqual(self.confirm(phone).status, 403)
        db = self.store._connect()
        try:
            member = db.execute("SELECT id FROM members WHERE state='pending'").fetchone()["id"]
        finally:
            db.close()
        self.store.approve(self.admin, member)
        self.now += 60
        login = self.confirm(phone)
        self.assertEqual(login.status, 200)
        self.assertEqual(login.body["phoneNumber"], phone)
        self.assertEqual(self.store.authenticate(login.body["accessToken"]), member)

    def test_refresh_bound_to_verified_phone_and_logout(self):
        phone = "+12025550100"
        first = self.confirm(phone).body
        data = {"refreshToken": first["refreshToken"], "phoneNumber": "+12025550199"}
        self.assertEqual(self.post("session/refresh", data).status, 403)
        data["phoneNumber"] = phone
        rotated = self.post("session/refresh", data)
        self.assertEqual(rotated.status, 200)
        self.assertNotEqual(rotated.body["refreshToken"], first["refreshToken"])
        self.assertEqual(self.post("session/refresh", data).status, 403)
        auth = "Bearer " + rotated.body["accessToken"]
        self.assertEqual(self.post("session/logout", {}, auth).status, 204)
        self.assertEqual(self.post("session/refresh", {"refreshToken": rotated.body["refreshToken"],
                                                        "phoneNumber": phone}).status, 403)

    def test_unknown_and_invalid_inputs(self):
        self.assertEqual(self.confirm("+12025550199").status, 403)
        for body in (b'{"phoneNumber":NaN}', b'{"phoneNumber":"a","phoneNumber":"b"}',
                     b'{"phoneNumber":123}', b'[]', b'x' * 16385):
            self.assertEqual(self.api.handle("POST", "/v1/phone/verification/start", body,
                                             "192.0.2.1").status, 400)
        self.assertEqual(self.post("session/logout", {}).status, 401)
        self.assertEqual(self.post("admin/bootstrap", {}).status, 404)

    def test_no_plaintext_phone_in_membership_database(self):
        self.assertEqual(self.confirm("+12025550100").status, 200)
        self.assertNotIn(b"+12025550100", (Path(self.tmp.name) / "local.sqlite").read_bytes())

    def test_logout_after_rotation_and_repeated_logout(self):
        first = self.store.issue_verified("+12025550100")
        current = self.store.refresh(first.refresh_token)
        self.assertEqual(self.post("session/logout", {}, "Bearer " + first.access_token).status, 403)
        self.assertEqual(self.store.authenticate(current.access_token), self.admin)
        auth = "Bearer " + current.access_token
        self.assertEqual(self.post("session/logout", {}, auth).status, 204)
        self.assertEqual(self.post("session/logout", {}, auth).status, 403)
