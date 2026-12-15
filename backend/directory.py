"""Local trusted-device and selected-number directory policy, no HTTP or live provider."""
from __future__ import annotations

import hashlib
import ipaddress
import re
import secrets
from typing import Protocol

from membership import MembershipError
from sessions import SessionStore


class SignatureVerifier(Protocol):
    def verify(self, spki: bytes, message: bytes, signature: bytes) -> bool:
        """Trusted adapter must verify ECDSA P-256 SHA-256 over DER SPKI; no network or fallback."""


SCHEMA = """
CREATE TABLE IF NOT EXISTS account_privacy (
    member_id TEXT PRIMARY KEY REFERENCES members(id),
    discoverable INTEGER NOT NULL CHECK(discoverable IN (0,1)),
    revision INTEGER NOT NULL CHECK(revision>=0)
);
CREATE TABLE IF NOT EXISTS account_avatars (
    member_id TEXT PRIMARY KEY REFERENCES members(id),
    avatar TEXT NOT NULL CHECK(avatar IN ('circle','star','shield','leaf','sun'))
);
CREATE TABLE IF NOT EXISTS devices (
    fingerprint TEXT PRIMARY KEY,
    member_id TEXT NOT NULL REFERENCES members(id),
    spki BLOB NOT NULL,
    host TEXT,
    published_until INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS devices_member ON devices(member_id);
CREATE TABLE IF NOT EXISTS revoked_device_keys (
    fingerprint TEXT PRIMARY KEY,
    member_id TEXT NOT NULL REFERENCES members(id),
    revoked_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS device_registration_events (
    member_id TEXT NOT NULL REFERENCES members(id),
    recorded_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS device_registration_member_time ON device_registration_events(member_id,recorded_at);
CREATE TABLE IF NOT EXISTS device_challenges (
    fingerprint TEXT NOT NULL,
    member_id TEXT NOT NULL REFERENCES members(id),
    session_id TEXT NOT NULL REFERENCES sessions(id),
    nonce BLOB NOT NULL,
    expires INTEGER NOT NULL,
    PRIMARY KEY(member_id,fingerprint)
);
CREATE TABLE IF NOT EXISTS directory_events (
    member_id TEXT NOT NULL REFERENCES members(id),
    recorded_at INTEGER NOT NULL,
    amount INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS directory_events_member_time ON directory_events(member_id,recorded_at);
CREATE TRIGGER IF NOT EXISTS clear_device_leases_on_inactive
AFTER UPDATE OF state ON members WHEN NEW.state != 'active'
BEGIN
    UPDATE devices SET host=NULL,published_until=0 WHERE member_id=NEW.id;
    DELETE FROM device_challenges WHERE member_id=NEW.id;
END;
CREATE TRIGGER IF NOT EXISTS clear_device_proofs_on_session_change
AFTER UPDATE OF revoked,access_key ON sessions
WHEN NEW.revoked=1 OR NEW.access_key != OLD.access_key
BEGIN
    DELETE FROM device_challenges WHERE session_id=NEW.id;
END;
CREATE INDEX IF NOT EXISTS device_challenges_session ON device_challenges(session_id);
CREATE INDEX IF NOT EXISTS device_challenges_expiry ON device_challenges(expires);
"""


class DeviceDirectory(SessionStore):
    PORT = 41693
    LEASE = 3600
    CHALLENGE_TTL = 120
    MAX_DEVICES = 5
    REGISTRATION_HOURLY_BUDGET = 30
    REGISTRATION_DAILY_BUDGET = 100
    MAX_REVOKED_KEYS_PER_MEMBER = 128
    MAX_PER_REQUEST = 10
    HOURLY_BUDGET = 30
    DAILY_BUDGET = 100

    def __init__(self, path, pepper, verifier: SignatureVerifier, clock=None):
        if verifier is None:
            raise ValueError("A trusted signature verifier is required")
        if clock is None:
            super().__init__(path, pepper)
        else:
            super().__init__(path, pepper, clock)
        self._verifier = verifier
        db = self._connect()
        try:
            db.executescript(SCHEMA)
        finally:
            db.close()

    def _actor(self, db, token: str):
        now = self._now()
        row = db.execute("""SELECT s.id AS session_id,s.member_id FROM sessions s
                            JOIN members m ON m.id=s.member_id
                            WHERE s.access_key=? AND s.revoked=0 AND m.state='active'
                            AND s.access_expires>? AND s.refresh_expires>?""",
                         (self._token_key(b"access-v1", token), now, now)).fetchone()
        if row is None:
            raise MembershipError("Not authorized")
        return row

    @staticmethod
    def _fingerprint(spki: bytes) -> str:
        if not isinstance(spki, bytes) or not 1 <= len(spki) <= 4096:
            raise MembershipError("Invalid device")
        return hashlib.sha256(spki).hexdigest()

    @staticmethod
    def _check_pin(pin: str):
        if not isinstance(pin, str) or not re.fullmatch(r"[0-9a-f]{64}", pin):
            raise MembershipError("Invalid device")

    @staticmethod
    def _host(value: str) -> str:
        if (not isinstance(value, str) or len(value) > 255 or
                any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in value)):
            raise MembershipError("Invalid endpoint")
        host = value.strip().lower()
        if host.startswith("[") or host.endswith("]"):
            if not (host.startswith("[") and host.endswith("]") and ":" in host):
                raise MembershipError("Invalid endpoint")
            host = host[1:-1]
        elif host.endswith("."):
            host = host[:-1]
        if not host or len(host) > 253 or "%" in host:
            raise MembershipError("Invalid endpoint")
        try:
            ip = ipaddress.ip_address(host)
        except ValueError:
            if (":" in host or re.fullmatch(r"[0-9.]+", host) or host == "localhost"
                    or host.endswith(".localhost") or not all(
                        re.fullmatch(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", label)
                        for label in host.split("."))):
                raise MembershipError("Invalid endpoint") from None
            return host
        if ip.is_loopback or ip.is_unspecified or ip.is_multicast or ip.is_link_local:
            raise MembershipError("Invalid endpoint")
        if isinstance(ip, ipaddress.IPv4Address):
            if ip.packed[0] == 0 or ip.packed[0] >= 224:
                raise MembershipError("Invalid endpoint")
        elif ip.ipv4_mapped or ip.is_reserved:
            raise MembershipError("Invalid endpoint")
        return str(ip)

    def begin_registration(self, access_token: str, spki: bytes) -> bytes:
        pin = self._fingerprint(spki)
        with self._tx() as db:
            actor = self._actor(db, access_token)
            member = actor["member_id"]
            now = self._now()
            db.execute("DELETE FROM device_challenges WHERE expires<=?", (now,))
            db.execute("DELETE FROM device_registration_events WHERE recorded_at<=?", (now-86400,))
            if db.execute("SELECT 1 FROM revoked_device_keys WHERE fingerprint=?", (pin,)).fetchone():
                raise MembershipError("Device unavailable")
            hour, day = db.execute("""SELECT COALESCE(SUM(CASE WHEN recorded_at>? THEN 1 ELSE 0 END),0),
                                      COUNT(*) FROM device_registration_events WHERE member_id=?""",
                                   (now-3600, member)).fetchone()
            if hour >= self.REGISTRATION_HOURLY_BUDGET or day >= self.REGISTRATION_DAILY_BUDGET:
                raise MembershipError("Device unavailable")
            known = db.execute("SELECT member_id FROM devices WHERE fingerprint=?", (pin,)).fetchone()
            if known and known["member_id"] != member:
                raise MembershipError("Device unavailable")
            outstanding = db.execute("SELECT count(*) FROM device_challenges WHERE member_id=? AND fingerprint!=?",
                                     (member, pin)).fetchone()[0]
            if outstanding >= self.MAX_DEVICES:
                raise MembershipError("Device unavailable")
            db.execute("INSERT INTO device_registration_events VALUES(?,?)", (member, now))
            nonce = secrets.token_bytes(32)
            db.execute("""INSERT OR REPLACE INTO device_challenges
                          (fingerprint,member_id,session_id,nonce,expires) VALUES(?,?,?,?,?)""",
                       (pin, member, actor["session_id"], nonce, now + self.CHALLENGE_TTL))
            return self._proof_message(pin, nonce)

    @staticmethod
    def _proof_message(pin: str, nonce: bytes) -> bytes:
        return b"HF_Caller device registration v1\x00" + bytes.fromhex(pin) + nonce

    def confirm_registration(self, access_token: str, spki: bytes, signature: bytes) -> str:
        pin = self._fingerprint(spki)
        if not isinstance(signature, bytes) or not 1 <= len(signature) <= 256:
            raise MembershipError("Device unavailable")
        # Serialize proof consumption, registration, removal and member revocation.
        # The required verifier is a local CPU-only cryptographic adapter; no network calls.
        registered = False
        with self._tx() as db:
            actor = self._actor(db, access_token)
            member = actor["member_id"]
            row = db.execute("""SELECT nonce,expires FROM device_challenges
                                WHERE fingerprint=? AND member_id=? AND session_id=?""",
                             (pin, member, actor["session_id"])).fetchone()
            if row is None or row["expires"] <= self._now():
                raise MembershipError("Device unavailable")
            db.execute("DELETE FROM device_challenges WHERE fingerprint=? AND member_id=?", (pin, member))
            try:
                valid = self._verifier.verify(spki, self._proof_message(pin, row["nonce"]), signature) is True
            except Exception:
                valid = False
            if valid and self._now() < row["expires"]:
                # A verification taking too long must not extend access-token lifetime.
                try:
                    self._actor(db, access_token)
                except MembershipError:
                    valid = False
                if valid and not db.execute("SELECT 1 FROM revoked_device_keys WHERE fingerprint=?", (pin,)).fetchone():
                    known = db.execute("SELECT member_id FROM devices WHERE fingerprint=?", (pin,)).fetchone()
                    if known:
                        registered = known["member_id"] == member
                    else:
                        count = db.execute("SELECT count(*) FROM devices WHERE member_id=?", (member,)).fetchone()[0]
                        if count < self.MAX_DEVICES:
                            db.execute("INSERT INTO devices(fingerprint,member_id,spki) VALUES(?,?,?)", (pin, member, spki))
                            registered = True
        # Raise outside transaction: invalid proofs consume their challenge permanently.
        if not registered:
            raise MembershipError("Device unavailable")
        return pin

    def publish(self, access_token: str, pin: str, host: str, port: int) -> dict:
        self._check_pin(pin)
        endpoint = self._host(host)
        if type(port) is not int or port != self.PORT:
            raise MembershipError("Invalid endpoint")
        with self._tx() as db:
            actor = self._actor(db, access_token)
            privacy = db.execute("SELECT discoverable FROM account_privacy WHERE member_id=?", (actor["member_id"],)).fetchone()
            if privacy is not None and privacy["discoverable"] != 1:
                raise MembershipError("Device unavailable")
            changed = db.execute("""UPDATE devices SET host=?,published_until=?
                                    WHERE fingerprint=? AND member_id=?""",
                                 (endpoint, self._now() + self.LEASE, pin, actor["member_id"]))
            if changed.rowcount != 1:
                raise MembershipError("Device unavailable")
            # Existing Android client accepts one match per number. Explicit publish replaces other leases.
            db.execute("UPDATE devices SET host=NULL,published_until=0 WHERE member_id=? AND fingerprint!=?",
                       (actor["member_id"], pin))
            return {"deviceId": pin, "published": True, "expiresInSeconds": self.LEASE}

    def unpublish(self, access_token: str, pin: str) -> None:
        self._check_pin(pin)
        with self._tx() as db:
            actor = self._actor(db, access_token)
            db.execute("UPDATE devices SET host=NULL,published_until=0 WHERE fingerprint=? AND member_id=?",
                       (pin, actor["member_id"]))

    def own_devices(self, access_token: str) -> list[dict]:
        with self._tx() as db:
            actor = self._actor(db, access_token)
            now = self._now()
            rows = db.execute("""SELECT fingerprint,host,published_until FROM devices
                                 WHERE member_id=? ORDER BY fingerprint LIMIT ?""",
                              (actor["member_id"], self.MAX_DEVICES)).fetchall()
            return [{"deviceId": row["fingerprint"],
                     "published": row["host"] is not None and row["published_until"] > now,
                     "expiresInSeconds": max(0, row["published_until"]-now) if row["host"] is not None else 0}
                    for row in rows]

    def remove_device(self, access_token: str, pin: str) -> None:
        """Revoke a registered key permanently at this account service.
        Existing independently paired direct peers must still unlink/block locally.
        """
        self._check_pin(pin)
        with self._tx() as db:
            actor = self._actor(db, access_token)
            member = actor["member_id"]
            if not db.execute("SELECT 1 FROM devices WHERE fingerprint=? AND member_id=?",
                              (pin, member)).fetchone():
                return
            count = db.execute("SELECT count(*) FROM revoked_device_keys WHERE member_id=?", (member,)).fetchone()[0]
            if count >= self.MAX_REVOKED_KEYS_PER_MEMBER:
                raise MembershipError("Device unavailable")
            db.execute("INSERT INTO revoked_device_keys VALUES(?,?,?)", (pin, member, self._now()))
            db.execute("DELETE FROM device_challenges WHERE fingerprint=?", (pin,))
            db.execute("DELETE FROM devices WHERE fingerprint=? AND member_id=?", (pin, member))
            self._audit(db, "device_revoked", member, None)

    def lookup(self, access_token: str, phone_numbers: list[str]) -> list[dict]:
        if not isinstance(phone_numbers, list) or not 1 <= len(phone_numbers) <= self.MAX_PER_REQUEST:
            raise MembershipError("Invalid lookup")
        if any(not isinstance(phone, str) for phone in phone_numbers):
            raise MembershipError("Invalid lookup")
        requested = list(dict.fromkeys(phone_numbers))
        keys = [(phone, self._phone_key(phone)) for phone in requested]
        with self._tx() as db:
            actor = self._actor(db, access_token)
            member = actor["member_id"]
            now = self._now()
            db.execute("DELETE FROM directory_events WHERE recorded_at<=?", (now - 86400,))
            hour, day = db.execute("""SELECT COALESCE(SUM(CASE WHEN recorded_at>? THEN amount ELSE 0 END),0),
                                      COALESCE(SUM(amount),0) FROM directory_events WHERE member_id=?""",
                                   (now - 3600, member)).fetchone()
            if hour + len(keys) > self.HOURLY_BUDGET or day + len(keys) > self.DAILY_BUDGET:
                raise MembershipError("Lookup unavailable")
            db.execute("INSERT INTO directory_events VALUES(?,?,?)", (member, now, len(keys)))
            matches = []
            for phone, key in keys:
                row = db.execute("""SELECT m.display_name,d.host,d.fingerprint FROM members m
                                    JOIN devices d ON d.member_id=m.id
                                    LEFT JOIN account_privacy p ON p.member_id=m.id
                                    WHERE m.phone_key=? AND m.state='active' AND d.host IS NOT NULL
                                    AND COALESCE(p.discoverable,1)=1
                                    AND d.published_until>? ORDER BY d.published_until DESC,d.fingerprint LIMIT 1""",
                                 (key, now)).fetchone()
                if row:
                    matches.append({"phoneNumber": phone, "displayName": row["display_name"],
                                    "host": row["host"], "publicKeySha256": row["fingerprint"]})
            return matches
