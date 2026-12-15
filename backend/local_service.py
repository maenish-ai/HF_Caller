"""Single-process, in-process account service for integration testing only.

No HTTP listener, provider implementation, production secrets or content transport.
A future HTTPS adapter must supply the trusted transport IP, enforce request/response
and distributed rate limits, and must never log credentials or payloads.
"""
from __future__ import annotations

from pathlib import Path

from account_api import AccountApi
from profile_api import ProfileApi
from admin_api import AdminApi
from device_api import DeviceApi, Response
from device_crypto import P256SignatureVerifier
from directory import DeviceDirectory
from verification import CodeProvider, VerificationCoordinator
from request_json import MAX_BODY


class LocalAccountService:
    def __init__(self, path: str | Path, membership_secret: bytes,
                 verification_secret: bytes, provider: CodeProvider,
                 clock=None, verification_clock=None):
        if provider is None or len(membership_secret) < 32 or len(verification_secret) < 32:
            raise ValueError("Explicit secrets and verification provider required")
        if membership_secret == verification_secret:
            raise ValueError("Independent service secrets required")
        self.store = DeviceDirectory(path, membership_secret, P256SignatureVerifier(), clock)
        kwargs = {} if verification_clock is None else {"clock": verification_clock}
        self.verification = VerificationCoordinator(self.store, provider, verification_secret, **kwargs)
        self.account = AccountApi(self.store, self.verification)
        self.device = DeviceApi(self.store)
        self.admin = AdminApi(self.store)
        self.profile = ProfileApi(self.store)

    def handle(self, method: str, path: str, body: bytes = b"",
               authorization: str | None = None, *, trusted_client_ip: str) -> Response:
        if not isinstance(method, str) or not isinstance(path, str) or len(path) > 256:
            return Response(400, {"error": "Invalid request"})
        if not isinstance(body, bytes) or len(body) > MAX_BODY:
            return Response(400, {"error": "Invalid request"})
        if (method not in ("POST", "DELETE") or not path.startswith("/v1/")
                or not path.isascii() or any(ord(c) <= 32 or ord(c) == 127 for c in path)
                or any(c in path for c in ("?", "#", "%", "\\"))):
            return Response(404, {"error": "Unavailable"})
        if path.startswith(("/v1/phone/", "/v1/session/")):
            return self.account.handle(method, path, body, trusted_client_ip, authorization)
        if path.startswith("/v1/profile/"):
            return self.profile.handle(method, path, authorization, body)
        if path.startswith("/v1/admin/"):
            return self.admin.handle(method, path, authorization, body)
        if path.startswith(("/v1/devices/", "/v1/directory/")):
            return self.device.handle(method, path, authorization, body)
        return Response(404, {"error": "Unavailable"})
