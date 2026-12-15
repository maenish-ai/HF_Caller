import base64
import json
import tempfile
import unittest
from pathlib import Path

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from local_service import LocalAccountService


class TestCodeProvider:
    def __init__(self):
        self.codes = {}

    def deliver(self, phone, code):
        self.codes[phone] = code


class LocalServiceIntegrationTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.now = 1000
        self.provider = TestCodeProvider()
        self.service = LocalAccountService(Path(tmp.name) / "local.sqlite", b"m" * 32,
                                           b"v" * 32, self.provider,
                                           lambda: self.now, lambda: self.now)
        self.service.store.bootstrap_admin("+12025550100", "Admin")

    def post(self, path, body, token=None):
        return self.service.handle("POST", "/v1/" + path, json.dumps(body).encode(),
                                   "Bearer " + token if token else None, trusted_client_ip="192.0.2.1")

    def verify(self, phone, invitation=None):
        start = self.post("phone/verification/start", {"phoneNumber": phone})
        self.assertEqual(start.status, 200)
        data = {"challengeId": start.body["challengeId"], "code": self.provider.codes[phone],
                "displayName": "Member"}
        if invitation:
            data["invitation"] = invitation
        return self.post("phone/verification/confirm", data)

    @staticmethod
    def encode(value):
        return base64.urlsafe_b64encode(value).decode().rstrip("=")

    def test_complete_invite_approve_proof_publish_revoke_flow(self):
        admin = self.verify("+12025550100")
        self.assertEqual(admin.status, 200)
        admin_token = admin.body["accessToken"]
        invite = self.post("admin/invitations", {"ttlSeconds": 3600}, admin_token)
        self.assertEqual(invite.status, 201)
        self.assertNotIn(invite.body["invitation"], repr(invite))
        pending = self.verify("+12025550101", invite.body["invitation"])
        self.assertEqual(pending.status, 202)
        self.assertNotIn("accessToken", pending.body)
        page = self.post("admin/members/list", {"state": "pending", "after": "", "limit": 20}, admin_token)
        member = page.body["members"][0]["memberId"]
        self.assertEqual(self.post("admin/members/action", {"memberId": member, "action": "approve"},
                                   admin_token).status, 204)
        self.now += 60
        login = self.verify("+12025550101")
        self.assertEqual(login.status, 200)
        token = login.body["accessToken"]
        self.assertNotIn(token, repr(login))
        self.assertEqual(self.post("admin/me", {}, token).body["role"], "member")
        self.assertEqual(self.post("admin/members/list", {"state":"active","after":"","limit":20}, token).status, 403)
        key = ec.generate_private_key(ec.SECP256R1())
        spki = self.encode(key.public_key().public_bytes(serialization.Encoding.DER,
                                                         serialization.PublicFormat.SubjectPublicKeyInfo))
        start = self.post("devices/registration/start", {"publicKeySpki": spki}, token)
        self.assertEqual(start.status, 200)
        encoded = start.body["challenge"]
        challenge = base64.urlsafe_b64decode(encoded + "=" * (-len(encoded) % 4))
        pin = start.body["deviceId"]
        self.assertEqual(self.post("devices/registration/confirm", {"publicKeySpki": spki,
            "signature": self.encode(key.sign(challenge, ec.ECDSA(hashes.SHA256())))}, token).status, 200)
        publication = {"deviceId": pin, "publicKeySha256": pin, "displayName": "Member",
                       "host": "192.168.1.2", "port": 41693}
        self.assertEqual(self.post("devices/publish", publication, token).status, 200)
        self.assertEqual(self.post("directory/lookup", {"phoneNumbers":["+12025550101"]},
                                   admin_token).body["matches"][0]["publicKeySha256"], pin)
        self.assertEqual(self.post("admin/members/action", {"memberId":member,"action":"suspend"},
                                   admin_token).status, 204)
        self.assertEqual(self.post("directory/lookup", {"phoneNumbers":["+12025550101"]},
                                   admin_token).body["matches"], [])
        self.assertEqual(self.post("devices/publish", publication, token).status, 401)
        self.assertEqual(self.post("session/refresh", {"phoneNumber":"+12025550101",
                                  "refreshToken":login.body["refreshToken"]}).status, 403)
        self.assertEqual(self.post("session/logout", {}, admin_token).status, 204)
        self.assertEqual(self.post("admin/me", {}, admin_token).status, 403)

    def test_profile_privacy_and_recovery(self):
        login = self.verify("+12025550100")
        token = login.body["accessToken"]
        self.assertEqual(self.post("profile/me", {}).status, 401)
        initial = self.post("profile/me", {}, token)
        self.assertEqual(initial.body, {"displayName": "Admin", "discoverable": True, "revision": 0})
        self.assertEqual(self.post("profile/update", {"displayName": "x", "discoverable": 1,
                              "expectedRevision": 0}, token).status, 400)
        self.assertEqual(self.post("profile/update", {"displayName": "\u202eHidden", "discoverable": False,
                              "expectedRevision": 0}, token).status, 400)
        self.assertEqual(self.post("profile/update", {"displayName": "x", "discoverable": False,
                              "expectedRevision": 0, "memberId": "other"}, token).status, 400)
        invite = self.post("admin/invitations", {"ttlSeconds": 3600}, token)
        pending = self.verify("+12025550101", invite.body["invitation"])
        self.assertEqual(pending.status, 202)
        member = self.post("admin/members/list", {"state":"pending","after":"","limit":20}, token).body["members"][0]["memberId"]
        self.assertEqual(self.post("admin/members/action", {"memberId":member,"action":"approve"}, token).status, 204)
        self.now += 60
        member_login = self.verify("+12025550101")
        member_token = member_login.body["accessToken"]
        key = ec.generate_private_key(ec.SECP256R1())
        spki = self.encode(key.public_key().public_bytes(serialization.Encoding.DER,
                                                         serialization.PublicFormat.SubjectPublicKeyInfo))
        start = self.post("devices/registration/start", {"publicKeySpki": spki}, token)
        encoded = start.body["challenge"]
        challenge = base64.urlsafe_b64decode(encoded + "=" * (-len(encoded) % 4))
        pin = start.body["deviceId"]
        self.assertEqual(self.post("devices/registration/confirm", {"publicKeySpki":spki,
            "signature":self.encode(key.sign(challenge, ec.ECDSA(hashes.SHA256())))}, token).status, 200)
        publication = {"deviceId":pin,"publicKeySha256":pin,"displayName":"Admin","host":"192.168.1.2","port":41693}
        self.assertEqual(self.post("devices/publish", publication, token).status, 200)
        self.assertEqual(len(self.post("directory/lookup", {"phoneNumbers":["+12025550100"]}, member_token).body["matches"]), 1)
        change = {"displayName":"New name","discoverable":False,"expectedRevision":0}
        self.assertEqual(self.post("profile/update", change, token).body["revision"], 1)
        self.assertEqual(self.post("profile/update", change, token).status, 409)
        self.assertEqual(self.post("directory/lookup", {"phoneNumbers":["+12025550100"]}, member_token).body["matches"], [])
        self.assertEqual(self.post("devices/publish", publication, token).status, 403)
        self.assertEqual(self.post("profile/me", {}, member_token).body["displayName"], "Member")
        change.update(discoverable=True, expectedRevision=1)
        self.assertEqual(self.post("profile/update", change, token).status, 200)
        self.assertEqual(self.post("directory/lookup", {"phoneNumbers":["+12025550100"]}, member_token).body["matches"], [])
        self.assertEqual(self.post("devices/publish", publication, token).status, 200)
        matches = self.post("directory/lookup", {"phoneNumbers":["+12025550100"]}, member_token).body["matches"]
        self.assertEqual(matches[0]["displayName"], "New name")
        other = self.service.store.issue_verified("+12025550100")
        self.assertEqual(self.post("profile/revoke-other-sessions", {}, token).status, 204)
        self.assertEqual(self.post("profile/me", {}, token).status, 200)
        self.assertEqual(self.post("profile/me", {}, other.access_token).status, 403)
        self.assertEqual(self.post("session/refresh", {"phoneNumber":"+12025550100",
                              "refreshToken":other.refresh_token}).status, 403)
        self.assertEqual(self.post("profile/me", {}, member_token).status, 200)
        self.assertFalse(self.post("devices/list", {}, token).body["devices"][0]["published"])

    def test_dispatch_no_content_or_bootstrap_route(self):
        for path in ("admin/bootstrap", "messages", "backup", "calls/media", "admin/me?x=1"):
            self.assertEqual(self.post(path, {}).status, 404)
        result = self.service.handle("POST", "/v1/admin/me", b"x" * 16385, trusted_client_ip="192.0.2.1")
        self.assertEqual(result.status, 400)
        self.assertNotIn("body", repr(result))

    def test_name_policy_preserves_valid_registration_challenge(self):
        login = self.verify("+12025550100")
        token = login.body["accessToken"]
        invite = self.post("admin/invitations", {"ttlSeconds": 3600}, token).body["invitation"]
        phone = "+12025550101"
        start = self.post("phone/verification/start", {"phoneNumber": phone})
        self.assertEqual(start.status, 200)
        data = {"challengeId": start.body["challengeId"], "code": self.provider.codes[phone],
                "invitation": invite, "displayName": "Member"}
        for bad in ("Name\u202e", "\tName", "\ud800", None):
            with self.subTest(bad=repr(bad)):
                self.assertEqual(self.post("phone/verification/confirm",
                                           dict(data, displayName=bad)).status, 400)
                self.assertEqual(self.post("profile/update", {"displayName": bad,
                    "discoverable": True, "expectedRevision": 0}, token).status, 400)
        result = self.post("phone/verification/confirm", dict(data, displayName="  عضو  "))
        self.assertEqual(result.status, 202)
        pending = self.post("admin/members/pending", {"after": "", "limit": 10}, token)
        self.assertEqual(pending.body["members"][0]["displayName"], "عضو")
        self.assertEqual(self.post("profile/me", {}, token).body["revision"], 0)

    def test_strict_json_rejected_on_all_account_boundaries(self):
        token = self.service.store.issue_verified("+12025550100").access_token
        routes = ("phone/verification/start", "admin/me", "profile/me", "devices/list")
        malformed = (b'[]', b'{"a":1,"a":2}', b'{"a":1e999}', br'{"a":"\ud800"}',
                     b'{"a":' + b'[' * 20 + b'0' + b']' * 20 + b'}')
        for route in routes:
            for body in malformed:
                with self.subTest(route=route, body=body):
                    result = self.service.handle("POST", "/v1/" + route, body,
                        "Bearer " + token, trusted_client_ip="192.0.2.1")
                    self.assertEqual(result.status, 400)
        for path in ("/v1/admin/%6de", "/v1/admin/me\n", "/v1/admin\\me", "/v1/admin/م"):
            with self.subTest(path=path):
                self.assertEqual(self.service.handle("POST", path, b'{}',
                    "Bearer " + token, trusted_client_ip="192.0.2.1").status, 404)
        self.assertEqual(self.post("admin/me", {}, token).status, 200)
        self.assertEqual(self.post("profile/me", {}, token).body["revision"], 0)
        self.assertEqual(self.post("devices/list", {}, token).body, {"devices": []})

    def test_individual_session_management_is_account_scoped(self):
        first = self.service.store.issue_verified("+12025550100")
        other = self.service.store.issue_verified("+12025550100")
        token = first.access_token
        result = self.post("profile/sessions/list", {"after": "", "limit": 20}, token)
        self.assertEqual(result.status, 200)
        rows = result.body["sessions"]
        self.assertEqual(len(rows), 2)
        self.assertEqual(sum(row["current"] for row in rows), 1)
        self.assertTrue(all(set(row) == {"sessionId", "current", "accessExpiresInSeconds",
                                       "refreshExpiresInSeconds"} for row in rows))
        current = next(row["sessionId"] for row in rows if row["current"])
        target = next(row["sessionId"] for row in rows if not row["current"])
        self.assertEqual(self.post("profile/sessions/revoke", {"sessionId": current}, token).status, 400)
        self.assertEqual(self.post("profile/sessions/revoke", {"sessionId": target}, token).status, 204)
        self.assertEqual(self.post("profile/sessions/revoke", {"sessionId": target}, token).status, 403)
        self.assertEqual(self.post("profile/me", {}, other.access_token).status, 403)
        self.assertEqual(self.post("profile/me", {}, token).status, 200)
        self.assertEqual(self.post("profile/sessions/list", {"after": "", "limit": 20}).status, 401)
