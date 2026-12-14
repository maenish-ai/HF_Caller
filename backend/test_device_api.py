import base64
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from device_api import DeviceApi
from device_crypto import P256SignatureVerifier
from directory import DeviceDirectory


class DeviceApiTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.store = DeviceDirectory(Path(self.tmp.name) / "local.sqlite", b"t" * 32, P256SignatureVerifier())
        admin = self.store.bootstrap_admin("+12025550100", "Approved name")
        self.token = self.store.issue_verified("+12025550100").access_token
        invite = self.store.issue_invite(admin)
        member = self.store.redeem_invite("+12025550101", "Other", invite)
        self.store.approve(admin, member)
        self.other = self.store.issue_verified("+12025550101").access_token
        self.api = DeviceApi(self.store)
        self.key = ec.generate_private_key(ec.SECP256R1())
        self.spki = self.key.public_key().public_bytes(serialization.Encoding.DER,
                                                       serialization.PublicFormat.SubjectPublicKeyInfo)
        self.pin = hashlib.sha256(self.spki).hexdigest()

    @staticmethod
    def enc(value):
        return base64.urlsafe_b64encode(value).decode().rstrip("=")

    def post(self, path, data, token=None):
        return self.api.handle("POST", "/v1/" + path, "Bearer " + (token or self.token),
                               json.dumps(data).encode())

    def register(self):
        start = self.post("devices/registration/start", {"publicKeySpki": self.enc(self.spki)})
        self.assertEqual(start.status, 200)
        self.assertEqual(start.body["deviceId"], self.pin)
        challenge = base64.urlsafe_b64decode(start.body["challenge"] + "=" * (-len(start.body["challenge"]) % 4))
        confirm = {"publicKeySpki": self.enc(self.spki),
                   "signature": self.enc(self.key.sign(challenge, ec.ECDSA(hashes.SHA256())))}
        self.assertEqual(self.post("devices/registration/confirm", confirm).status, 200)
        self.assertEqual(self.post("devices/registration/confirm", confirm).status, 403)

    def test_full_registration_publish_lookup_unpublish(self):
        data = {"deviceId": self.pin, "publicKeySha256": self.pin, "displayName": "Alias",
                "host": "192.168.1.2", "port": 41693}
        self.assertEqual(self.post("devices/publish", data).status, 403)
        self.register()
        self.assertEqual(self.post("devices/publish", data, self.other).status, 403)
        self.assertEqual(self.post("devices/publish", data).status, 200)
        matches = self.post("directory/lookup", {"phoneNumbers": ["+12025550100", "+12025550199"]},
                            self.other).body["matches"]
        self.assertEqual(matches, [{"phoneNumber": "+12025550100", "displayName": "Approved name",
                                    "host": "192.168.1.2", "publicKeySha256": self.pin}])
        for token in (self.other, self.token, self.token):
            result = self.api.handle("DELETE", "/v1/devices/" + self.pin, "Bearer " + token)
            self.assertEqual(result.status, 204)
        self.assertEqual(self.post("directory/lookup", {"phoneNumbers": ["+12025550100"]}, self.other).body,
                         {"matches": []})

    def test_strict_input_auth_and_unknown_routes(self):
        path = "/v1/devices/registration/start"
        auth = "Bearer " + self.token
        self.assertEqual(self.api.handle("POST", path, None, b"{}").status, 401)
        self.assertEqual(self.api.handle("POST", path, "Bearer " + "a" * 43, b"{}").status, 401)
        self.assertEqual(self.api.handle("GET", path, auth).status, 404)
        for body in (b"{}", b"[]", b"\xff", b'{"publicKeySpki":"AA","publicKeySpki":"AA"}',
                     b'{"publicKeySpki":"AA="}', b'{"publicKeySpki":NaN}',
                     b'{"publicKeySpki":' + b'1' * 5000 + b'}', b'x' * (DeviceApi.MAX_BODY + 1)):
            self.assertEqual(self.api.handle("POST", path, auth, body).status, 400)
        self.assertEqual(self.post("directory/lookup", {"phoneNumbers": ["+12025550100"] * 11}).status, 403)
        self.store.logout(self.token)
        self.assertEqual(self.api.handle("POST", path, auth, b"{}").status, 401)
