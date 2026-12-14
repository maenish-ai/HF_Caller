import hashlib
import tempfile
import unittest
from pathlib import Path

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

from device_crypto import P256SignatureVerifier
from directory import DeviceDirectory
from membership import MembershipError


class RealDeviceProofTests(unittest.TestCase):
    @staticmethod
    def spki(key):
        return key.public_key().public_bytes(serialization.Encoding.DER,
                                             serialization.PublicFormat.SubjectPublicKeyInfo)

    def test_register_with_real_p256_signature_and_reject_wrong_key(self):
        with tempfile.TemporaryDirectory() as tmp:
            store = DeviceDirectory(Path(tmp) / "directory.sqlite", b"t" * 32, P256SignatureVerifier())
            store.bootstrap_admin("+12025550100", "Admin")
            token = store.issue_verified("+12025550100").access_token
            key = ec.generate_private_key(ec.SECP256R1())
            other = ec.generate_private_key(ec.SECP256R1())
            public = self.spki(key)
            message = store.begin_registration(token, public)
            with self.assertRaises(MembershipError):
                store.confirm_registration(token, public, other.sign(message, ec.ECDSA(hashes.SHA256())))
            message = store.begin_registration(token, public)
            signature = key.sign(message, ec.ECDSA(hashes.SHA256()))
            self.assertEqual(store.confirm_registration(token, public, signature),
                             hashlib.sha256(public).hexdigest())
            with self.assertRaises(MembershipError):
                store.confirm_registration(token, public, signature)

    def test_verifier_rejects_tampering_wrong_curve_and_bad_der(self):
        verifier = P256SignatureVerifier()
        for curve in (ec.SECP256R1(), ec.SECP384R1()):
            key = ec.generate_private_key(curve)
            public = self.spki(key)
            message = verifier.PREFIX + hashlib.sha256(public).digest() + b"x" * 32
            signature = key.sign(message, ec.ECDSA(hashes.SHA256()))
            self.assertEqual(verifier.verify(public, message, signature), isinstance(curve, ec.SECP256R1))
            self.assertFalse(verifier.verify(public, message[:-1] + b"y", signature))
            self.assertFalse(verifier.verify(public, message, b"bad"))
            self.assertFalse(verifier.verify(public + b"junk", message, signature))
        self.assertFalse(verifier.verify(b"bad", b"bad", b"bad"))
