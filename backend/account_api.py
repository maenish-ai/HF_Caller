"""Local account API contract adapter. No HTTP listener or live SMS provider."""
from __future__ import annotations

import json
import re

from device_api import BadRequest, DeviceApi, Response, _object
from membership import MembershipError
from sessions import SessionStore
from verification import VerificationCoordinator, VerificationError


class AccountApi:
    MAX_BODY = 16 * 1024

    def __init__(self, sessions: SessionStore, verifier: VerificationCoordinator):
        self.sessions = sessions
        self.verifier = verifier

    @staticmethod
    def _phone(value):
        if not isinstance(value, str) or not re.fullmatch(r"\+[1-9][0-9]{7,14}", value):
            raise BadRequest("Invalid phone")
        return value

    @staticmethod
    def _secret(value):
        if not isinstance(value, str) or not re.fullmatch(r"[A-Za-z0-9_-]{43}", value):
            raise BadRequest("Invalid token")
        return value

    @staticmethod
    def _session(session, phone):
        return {"phoneNumber": phone, "accessToken": session.access_token,
                "refreshToken": session.refresh_token, "expiresInSeconds": session.expires_in_seconds}

    def handle(self, method: str, path: str, body: bytes,
               trusted_client_ip: str, authorization: str | None = None) -> Response:
        routes = {"/v1/phone/verification/start", "/v1/phone/verification/confirm",
                  "/v1/session/refresh", "/v1/session/logout"}
        if method != "POST" or path not in routes:
            return Response(404, {"error": "Unavailable"})
        if not isinstance(body, bytes) or len(body) > self.MAX_BODY:
            return Response(400, {"error": "Invalid request"})
        try:
            def reject_constant(_):
                raise BadRequest("Non-finite JSON value")
            payload = json.loads(body.decode("utf-8"), object_pairs_hook=_object,
                                 parse_constant=reject_constant)
            if path.endswith("/start"):
                data = DeviceApi._fields(payload, "phoneNumber")
                receipt = self.verifier.start(self._phone(data["phoneNumber"]), trusted_client_ip)
                return Response(200, {"challengeId": receipt.challenge_id,
                                      "expiresInSeconds": receipt.expires_in_seconds,
                                      "resendAfterSeconds": receipt.resend_after_seconds})
            if path.endswith("/confirm"):
                if not isinstance(payload, dict):
                    raise BadRequest("Invalid fields")
                required = {"challengeId", "code", "displayName"}
                if set(payload) not in (required, required | {"invitation"}):
                    raise BadRequest("Invalid fields")
                challenge = self._secret(payload["challengeId"])
                code, name = payload["code"], payload["displayName"]
                if not isinstance(code, str) or not re.fullmatch(r"[0-9]{6}", code):
                    raise BadRequest("Invalid code")
                if not isinstance(name, str) or not 1 <= len(name.strip()) <= 100 or any(
                        ord(c) < 32 or 127 <= ord(c) <= 159 for c in name):
                    raise BadRequest("Invalid display name")
                invite = self._secret(payload["invitation"]) if "invitation" in payload else None
                result = self.verifier.confirm(challenge, code, invite, name)
                if result.state == "pending":
                    return Response(202, {"state": "pending", "phoneNumber": result.phone_number})
                return Response(200, self._session(result.session, result.phone_number))
            if path.endswith("/refresh"):
                data = DeviceApi._fields(payload, "refreshToken", "phoneNumber")
                phone = self._phone(data["phoneNumber"])
                session = self.sessions.refresh(self._secret(data["refreshToken"]), expected_phone=phone)
                return Response(200, self._session(session, phone))
            DeviceApi._fields(payload)
            token = DeviceApi._token(authorization)
            if token is None:
                return Response(401, {"error": "Not authorized"})
            self.sessions.authenticate(token)
            self.sessions.logout(token)
            return Response(204)
        except (ValueError, RecursionError):
            return Response(400, {"error": "Invalid request"})
        except (MembershipError, VerificationError):
            return Response(403, {"error": "Request unavailable"})
