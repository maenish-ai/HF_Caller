"""Provider-independent local session policy. No public endpoint or live SMS."""
from __future__ import annotations

from dataclasses import dataclass, field
import re
import hmac
import secrets
import uuid

from membership import MembershipError, MembershipStore


@dataclass(frozen=True)
class Session:
    member_id: str
    access_token: str = field(repr=False)
    refresh_token: str = field(repr=False)
    expires_in_seconds: int = 3600


class SessionStore(MembershipStore):
    ACCESS_TTL = 3600
    REFRESH_TTL = 30 * 86400

    def _token_key(self, purpose: bytes, token: str) -> bytes:
        if not isinstance(token, str) or not re.fullmatch(r"[A-Za-z0-9_-]{43}", token):
            raise MembershipError("Invalid session")
        return self._digest(purpose, token)

    def _new_tokens(self, member_id: str) -> Session:
        return Session(member_id, secrets.token_urlsafe(32), secrets.token_urlsafe(32), self.ACCESS_TTL)

    def issue_verified(self, verified_phone: str) -> Session:
        """Internal only: caller must establish phone ownership using trusted verification."""
        key = self._phone_key(verified_phone)
        with self._tx() as db:
            member = db.execute("SELECT id,state FROM members WHERE phone_key=?", (key,)).fetchone()
            if member is None or member["state"] != "active":
                raise MembershipError("Not authorized")
            session = self._new_tokens(member["id"])
            now = self._now()
            db.execute("INSERT INTO sessions(id,member_id,access_key,refresh_key,access_expires,refresh_expires) VALUES(?,?,?,?,?,?)",
                       (uuid.uuid4().hex, session.member_id,
                        self._token_key(b"access-v1", session.access_token),
                        self._token_key(b"refresh-v1", session.refresh_token),
                        now + self.ACCESS_TTL, now + self.REFRESH_TTL))
            return session

    def authenticate(self, access_token: str) -> str:
        key = self._token_key(b"access-v1", access_token)
        db = self._connect()
        try:
            now = self._now()
            row = db.execute("""SELECT s.member_id FROM sessions s JOIN members m ON m.id=s.member_id
                                WHERE s.access_key=? AND s.revoked=0 AND m.state='active'
                                AND s.access_expires>? AND s.refresh_expires>?""",
                             (key, now, now)).fetchone()
            if row is None:
                raise MembershipError("Invalid session")
            return row["member_id"]
        finally:
            db.close()

    def refresh(self, refresh_token: str, expected_phone: str | None = None) -> Session:
        key = self._token_key(b"refresh-v1", refresh_token)
        with self._tx() as db:
            now = self._now()
            row = db.execute("""SELECT s.id,s.member_id,s.refresh_expires,m.phone_key FROM sessions s
                                JOIN members m ON m.id=s.member_id WHERE s.refresh_key=?
                                AND s.revoked=0 AND m.state='active' AND s.refresh_expires>?""",
                             (key, now)).fetchone()
            if row is None:
                raise MembershipError("Invalid session")
            if expected_phone is not None and not hmac.compare_digest(row["phone_key"], self._phone_key(expected_phone)):
                raise MembershipError("Invalid session")
            session = self._new_tokens(row["member_id"])
            lifetime = min(self.ACCESS_TTL, row["refresh_expires"] - now)
            db.execute("UPDATE sessions SET access_key=?,refresh_key=?,access_expires=? WHERE id=?",
                       (self._token_key(b"access-v1", session.access_token),
                        self._token_key(b"refresh-v1", session.refresh_token), now + lifetime, row["id"]))
            return Session(session.member_id, session.access_token, session.refresh_token, lifetime)

    def logout(self, access_token: str) -> None:
        key = self._token_key(b"access-v1", access_token)
        with self._tx() as db:
            db.execute("UPDATE sessions SET revoked=1 WHERE access_key=?", (key,))

    def logout_authenticated(self, access_token: str) -> None:
        """Revoke the exact active session in one transaction; reject stale tokens."""
        key = self._token_key(b"access-v1", access_token)
        with self._tx() as db:
            now = self._now()
            changed = db.execute("""UPDATE sessions SET revoked=1
                                    WHERE access_key=? AND revoked=0
                                    AND access_expires>? AND refresh_expires>?
                                    AND EXISTS(SELECT 1 FROM members m
                                        WHERE m.id=sessions.member_id AND m.state='active')""",
                                 (key, now, now))
            if changed.rowcount != 1:
                raise MembershipError("Invalid session")
