"""Offline membership policy core. No network server, SMS provider or production auth."""
from __future__ import annotations

import hashlib
import hmac
import re
import secrets
import sqlite3
import time
import uuid
from contextlib import contextmanager
from pathlib import Path
from typing import Callable

from identity_policy import display_name as validated_display_name


class MembershipError(Exception):
    """Safe generic policy rejection; callers must not expose enumeration details."""


SCHEMA = """
CREATE TABLE IF NOT EXISTS members (
    id TEXT PRIMARY KEY,
    phone_key BLOB NOT NULL UNIQUE,
    display_name TEXT NOT NULL,
    role TEXT NOT NULL CHECK(role IN ('admin','moderator','member')),
    state TEXT NOT NULL CHECK(state IN ('pending','active','suspended','revoked'))
);
CREATE TABLE IF NOT EXISTS invites (
    token_key BLOB PRIMARY KEY,
    issuer TEXT NOT NULL REFERENCES members(id),
    expires INTEGER NOT NULL,
    consumed_by TEXT REFERENCES members(id)
);
CREATE TABLE IF NOT EXISTS sessions (
    id TEXT PRIMARY KEY,
    member_id TEXT NOT NULL REFERENCES members(id),
    access_key BLOB NOT NULL UNIQUE,
    refresh_key BLOB NOT NULL UNIQUE,
    access_expires INTEGER NOT NULL,
    refresh_expires INTEGER NOT NULL,
    revoked INTEGER NOT NULL DEFAULT 0 CHECK(revoked IN (0,1))
);
CREATE INDEX IF NOT EXISTS sessions_member ON sessions(member_id);
CREATE INDEX IF NOT EXISTS sessions_inventory ON sessions(member_id,revoked,id);
CREATE TABLE IF NOT EXISTS membership_audit (
    id INTEGER PRIMARY KEY,
    event TEXT NOT NULL,
    actor TEXT REFERENCES members(id),
    target TEXT REFERENCES members(id),
    recorded_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS membership_audit_actor_event_time ON membership_audit(actor,event,recorded_at);
CREATE INDEX IF NOT EXISTS invites_issuer_expiry ON invites(issuer,expires);
CREATE INDEX IF NOT EXISTS members_state_id ON members(state,id);
CREATE TRIGGER IF NOT EXISTS discard_invites_on_lost_privilege
AFTER UPDATE OF state,role ON members
WHEN NEW.state!='active' OR NEW.role NOT IN ('admin','moderator')
BEGIN
    DELETE FROM invites WHERE issuer=NEW.id AND consumed_by IS NULL;
END;
"""


class MembershipStore:
    """Internal policy layer; IDs MUST come from authenticated server-side sessions.

    verified_phone must come from successful provider verification, never directly
    from an untrusted request. This class is not a production authentication API.
    """

    def __init__(self, path: str | Path, pepper: bytes, clock: Callable[[], float] = time.time):
        if len(pepper) < 32:
            raise ValueError("Membership lookup key must be at least 32 bytes")
        self._path = str(path)
        self._pepper = bytes(pepper)
        self._clock = clock
        db = self._connect()
        try:
            db.executescript(SCHEMA)
        finally:
            db.close()

    def _connect(self):
        db = sqlite3.connect(self._path, timeout=5, isolation_level=None)
        db.row_factory = sqlite3.Row
        db.execute("PRAGMA foreign_keys = ON")
        return db

    @contextmanager
    def _tx(self):
        db = self._connect()
        try:
            db.execute("BEGIN IMMEDIATE")
            yield db
            db.commit()
        except BaseException:
            if db.in_transaction:
                db.rollback()
            raise
        finally:
            db.close()

    def _now(self) -> int:
        return int(self._clock())

    def _digest(self, purpose: bytes, value: str) -> bytes:
        return hmac.new(self._pepper, purpose + b"\x00" + value.encode("utf-8"), hashlib.sha256).digest()

    def _phone_key(self, verified_phone: str) -> bytes:
        if not isinstance(verified_phone, str) or not re.fullmatch(r"\+[1-9][0-9]{7,14}", verified_phone):
            raise MembershipError("Invalid verified identity")
        return self._digest(b"phone-v1", verified_phone)

    @staticmethod
    def _name(display_name: str) -> str:
        try:
            return validated_display_name(display_name)
        except ValueError:
            raise MembershipError("Invalid display name") from None

    @staticmethod
    def _member(db, member_id: str):
        return db.execute("SELECT id,role,state FROM members WHERE id=?", (member_id,)).fetchone()

    def _require_actor(self, db, actor_id: str, roles: tuple[str, ...]):
        member = self._member(db, actor_id)
        if member is None or member["state"] != "active" or member["role"] not in roles:
            raise MembershipError("Not authorized")
        return member

    def _audit(self, db, event: str, actor: str | None, target: str | None):
        db.execute("INSERT INTO membership_audit(event,actor,target,recorded_at) VALUES(?,?,?,?)",
                   (event, actor, target, self._now()))

    def bootstrap_admin(self, verified_phone: str, display_name: str) -> str:
        """Local operator bootstrap only; never expose as a public endpoint."""
        phone_key, name = self._phone_key(verified_phone), self._name(display_name)
        with self._tx() as db:
            if db.execute("SELECT 1 FROM members LIMIT 1").fetchone():
                raise MembershipError("Bootstrap unavailable")
            member_id = uuid.uuid4().hex
            db.execute("INSERT INTO members VALUES(?,?,?,?,?)",
                       (member_id, phone_key, name, "admin", "active"))
            self._audit(db, "bootstrap", member_id, member_id)
            return member_id

    INVITE_HOURLY_LIMIT = 20
    INVITE_DAILY_LIMIT = 100
    INVITE_OUTSTANDING_LIMIT = 20

    def _issue_invite_in_tx(self, db, actor_id: str, ttl_seconds: int) -> str:
        if type(ttl_seconds) is not int or not 60 <= ttl_seconds <= 7 * 86400:
            raise MembershipError("Invalid invitation lifetime")
        self._require_actor(db, actor_id, ("admin", "moderator"))
        now = self._now()
        hour, day = db.execute("""SELECT COALESCE(SUM(CASE WHEN recorded_at>? THEN 1 ELSE 0 END),0),
                                  COUNT(*) FROM membership_audit WHERE actor=? AND event='invite_issued'
                                  AND recorded_at>?""", (now-3600, actor_id, now-86400)).fetchone()
        outstanding = db.execute("""SELECT COUNT(*) FROM invites WHERE issuer=? AND consumed_by IS NULL
                                    AND expires>?""", (actor_id, now)).fetchone()[0]
        if (hour >= self.INVITE_HOURLY_LIMIT or day >= self.INVITE_DAILY_LIMIT
                or outstanding >= self.INVITE_OUTSTANDING_LIMIT):
            raise MembershipError("Invitation unavailable")
        # Never reuse tokens. Expired unconsumed keys are not needed for authentication.
        db.execute("DELETE FROM invites WHERE issuer=? AND consumed_by IS NULL AND expires<=?", (actor_id, now))
        token = secrets.token_urlsafe(32)
        db.execute("INSERT INTO invites(token_key,issuer,expires) VALUES(?,?,?)",
                   (self._digest(b"invite-v1", token), actor_id, now + ttl_seconds))
        self._audit(db, "invite_issued", actor_id, None)
        return token

    def issue_invite(self, actor_id: str, ttl_seconds: int = 3600) -> str:
        with self._tx() as db:
            return self._issue_invite_in_tx(db, actor_id, ttl_seconds)

    def redeem_invite(self, verified_phone: str, display_name: str, token: str) -> str:
        phone_key, name = self._phone_key(verified_phone), self._name(display_name)
        if not isinstance(token, str) or not re.fullmatch(r"[A-Za-z0-9_-]{43}", token):
            raise MembershipError("Invitation unavailable")
        token_key = self._digest(b"invite-v1", token)
        with self._tx() as db:
            invite = db.execute("SELECT issuer,expires,consumed_by FROM invites WHERE token_key=?",
                                (token_key,)).fetchone()
            if invite is None or invite["consumed_by"] is not None or invite["expires"] <= self._now():
                raise MembershipError("Invitation unavailable")
            self._require_actor(db, invite["issuer"], ("admin", "moderator"))
            if db.execute("SELECT 1 FROM members WHERE phone_key=?", (phone_key,)).fetchone():
                raise MembershipError("Invitation unavailable")
            member_id = uuid.uuid4().hex
            db.execute("INSERT INTO members VALUES(?,?,?,?,?)",
                       (member_id, phone_key, name, "member", "pending"))
            changed = db.execute("UPDATE invites SET consumed_by=? WHERE token_key=? AND consumed_by IS NULL",
                                 (member_id, token_key))
            if changed.rowcount != 1:
                raise MembershipError("Invitation unavailable")
            self._audit(db, "invite_redeemed", invite["issuer"], member_id)
            return member_id

    def approve(self, actor_id: str, member_id: str):
        with self._tx() as db:
            self._require_actor(db, actor_id, ("admin",))
            changed = db.execute("UPDATE members SET state='active' WHERE id=? AND state='pending' AND role='member'",
                                 (member_id,))
            if changed.rowcount != 1:
                raise MembershipError("Invalid membership transition")
            self._audit(db, "approved", actor_id, member_id)

    def set_role(self, actor_id: str, member_id: str, role: str):
        # Additional administrator provisioning/recovery is intentionally not exposed.
        if role not in ("member", "moderator"):
            raise MembershipError("Invalid role")
        with self._tx() as db:
            self._require_actor(db, actor_id, ("admin",))
            changed = db.execute("UPDATE members SET role=? WHERE id=? AND state='active' AND role!='admin'",
                                 (role, member_id))
            if changed.rowcount != 1:
                raise MembershipError("Invalid membership transition")
            self._audit(db, "role_changed", actor_id, member_id)

    def suspend(self, actor_id: str, member_id: str):
        self._transition(actor_id, member_id, "active", "suspended")

    def reinstate(self, actor_id: str, member_id: str):
        self._transition(actor_id, member_id, "suspended", "active")

    def revoke(self, actor_id: str, member_id: str):
        with self._tx() as db:
            self._require_actor(db, actor_id, ("admin",))
            changed = db.execute("UPDATE members SET state='revoked' WHERE id=? AND role!='admin' AND state!='revoked'",
                                 (member_id,))
            if changed.rowcount != 1:
                raise MembershipError("Invalid membership transition")
            db.execute("UPDATE sessions SET revoked=1 WHERE member_id=?", (member_id,))
            self._audit(db, "revoked", actor_id, member_id)

    def _transition(self, actor_id: str, member_id: str, before: str, after: str):
        with self._tx() as db:
            self._require_actor(db, actor_id, ("admin",))
            changed = db.execute("UPDATE members SET state=? WHERE id=? AND state=? AND role!='admin'",
                                 (after, member_id, before))
            if changed.rowcount != 1:
                raise MembershipError("Invalid membership transition")
            if after == "suspended":
                db.execute("UPDATE sessions SET revoked=1 WHERE member_id=?", (member_id,))
            self._audit(db, after, actor_id, member_id)

    def can_access(self, member_id: str) -> bool:
        db = self._connect()
        try:
            member = self._member(db, member_id)
            return member is not None and member["state"] == "active"
        finally:
            db.close()
