"""Real local ECDSA proof verifier; no network, private keys or fallback."""
import hashlib

from cryptography.exceptions import InvalidSignature, UnsupportedAlgorithm
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec


class P256SignatureVerifier:
    PREFIX = b"HF_Caller device registration v1\x00"

    def verify(self, spki: bytes, message: bytes, signature: bytes) -> bool:
        if (not isinstance(spki, bytes) or not 1 <= len(spki) <= 4096
                or not isinstance(signature, bytes) or not 1 <= len(signature) <= 256
                or not isinstance(message, bytes) or len(message) != len(self.PREFIX) + 64
                or not message.startswith(self.PREFIX + hashlib.sha256(spki).digest())):
            return False
        try:
            public_key = serialization.load_der_public_key(spki)
            if not isinstance(public_key, ec.EllipticCurvePublicKey) or not isinstance(public_key.curve, ec.SECP256R1):
                return False
            if public_key.public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo) != spki:
                return False
            public_key.verify(signature, message, ec.ECDSA(hashes.SHA256()))
            return True
        except (InvalidSignature, UnsupportedAlgorithm, ValueError, TypeError):
            return False
