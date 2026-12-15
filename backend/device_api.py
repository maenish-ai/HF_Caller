"""In-process JSON device API boundary. No HTTP listener, TLS termination, or deployment."""
from __future__ import annotations

import base64
import binascii
import hashlib
import json
import re
from dataclasses import dataclass, field

from directory import DeviceDirectory
from membership import MembershipError


@dataclass(frozen=True)
class Response:
    status: int
    body: dict | None = field(default=None, repr=False)


class BadRequest(ValueError):
    pass


def _object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise BadRequest("Duplicate JSON property")
        result[key] = value
    return result


def _encode(value: bytes) -> str:
    return base64.urlsafe_b64encode(value).decode("ascii").rstrip("=")


def _decode(value, maximum: int) -> bytes:
    if (not isinstance(value, str) or not 1 <= len(value) <= ((maximum + 2) // 3) * 4
            or not re.fullmatch(r"[A-Za-z0-9_-]+", value)):
        raise BadRequest("Invalid encoding")
    try:
        decoded = base64.b64decode(value + "=" * (-len(value) % 4), altchars=b"-_", validate=True)
    except (ValueError, binascii.Error):
        raise BadRequest("Invalid encoding") from None
    if not 1 <= len(decoded) <= maximum or _encode(decoded) != value:
        raise BadRequest("Invalid encoding")
    return decoded


class DeviceApi:
    MAX_BODY = 16 * 1024

    def __init__(self, directory: DeviceDirectory):
        self.directory = directory

    @staticmethod
    def _fields(body, *names):
        if not isinstance(body, dict) or set(body) != set(names):
            raise BadRequest("Invalid fields")
        return body

    @staticmethod
    def _token(authorization):
        if not isinstance(authorization, str):
            return None
        match = re.fullmatch(r"Bearer ([A-Za-z0-9_-]{43})", authorization)
        return match.group(1) if match else None

    def handle(self, method: str, path: str, authorization: str | None, body: bytes = b"") -> Response:
        """Only a trusted future HTTPS adapter may invoke this; never log request bodies."""
        routes = {"/v1/devices/registration/start", "/v1/devices/registration/confirm",
                  "/v1/devices/publish", "/v1/devices/list", "/v1/devices/remove", "/v1/directory/lookup"}
        delete = re.fullmatch(r"/v1/devices/([0-9a-f]{64})", path)
        if not ((method == "POST" and path in routes) or (method == "DELETE" and delete)):
            return Response(404, {"error": "Unavailable"})
        token = self._token(authorization)
        if token is None:
            return Response(401, {"error": "Not authorized"})
        try:
            self.directory.authenticate(token)
        except MembershipError:
            return Response(401, {"error": "Not authorized"})
        if not isinstance(body, bytes) or len(body) > self.MAX_BODY:
            return Response(400, {"error": "Invalid request"})
        try:
            if method == "DELETE":
                if body:
                    raise BadRequest("Unexpected body")
                self.directory.unpublish(token, delete.group(1))
                return Response(204)
            def reject_constant(_):
                raise BadRequest("Non-finite JSON value")
            payload = json.loads(body.decode("utf-8"), object_pairs_hook=_object,
                                 parse_constant=reject_constant)
            if path == "/v1/devices/registration/start":
                data = self._fields(payload, "publicKeySpki")
                spki = _decode(data["publicKeySpki"], 4096)
                challenge = self.directory.begin_registration(token, spki)
                return Response(200, {"deviceId": hashlib.sha256(spki).hexdigest(),
                                      "challenge": _encode(challenge),
                                      "expiresInSeconds": self.directory.CHALLENGE_TTL})
            if path == "/v1/devices/registration/confirm":
                data = self._fields(payload, "publicKeySpki", "signature")
                pin = self.directory.confirm_registration(token, _decode(data["publicKeySpki"], 4096),
                                                          _decode(data["signature"], 256))
                return Response(200, {"deviceId": pin, "registered": True})
            if path == "/v1/devices/list":
                self._fields(payload)
                return Response(200, {"devices": self.directory.own_devices(token)})
            if path == "/v1/devices/remove":
                data = self._fields(payload, "deviceId")
                self.directory.remove_device(token, data["deviceId"])
                return Response(204)
            if path == "/v1/devices/publish":
                data = self._fields(payload, "deviceId", "displayName", "host", "port", "publicKeySha256")
                if not isinstance(data["displayName"], str) or not 1 <= len(data["displayName"].strip()) <= 100:
                    raise BadRequest("Invalid display name")
                if any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in data["displayName"]):
                    raise BadRequest("Invalid display name")
                if data["deviceId"] != data["publicKeySha256"]:
                    raise BadRequest("Device mismatch")
                # Directory returns the approved member display name, not a caller-provided alias.
                return Response(200, self.directory.publish(token, data["deviceId"], data["host"], data["port"]))
            data = self._fields(payload, "phoneNumbers")
            return Response(200, {"matches": self.directory.lookup(token, data["phoneNumbers"])})
        except (ValueError, RecursionError):
            return Response(400, {"error": "Invalid request"})
        except MembershipError:
            return Response(403, {"error": "Request unavailable"})
