"""Local provider-independent verification coordinator. No deployed SMS or HTTP."""
from __future__ import annotations

from dataclasses import dataclass, field
import hashlib
import hmac
import ipaddress
import re
import secrets
import threading
import time
from typing import Callable, Protocol

from membership import MembershipError
from sessions import Session, SessionStore


class VerificationError(Exception):
    """Generic rejection, safe for a future API boundary."""


class CodeProvider(Protocol):
    def deliver(self, phone_number: str, code: str) -> None:
        """Trusted adapter. Must not log secrets. Raise on delivery failure."""


@dataclass(frozen=True)
class ChallengeReceipt:
    challenge_id: str = field(repr=False)
    expires_in_seconds: int = 300
    resend_after_seconds: int = 60


@dataclass(frozen=True)
class VerificationOutcome:
    state: str
    member_id: str
    session: Session | None = field(default=None, repr=False)
    phone_number: str = field(default="", repr=False)


@dataclass
class _Challenge:
    phone: str = field(repr=False)
    code_digest: bytes = field(repr=False)
    expires: float
    attempts: int = 0
    ready: bool = False


class VerificationCoordinator:
    TTL = 300
    RESEND = 60
    WINDOW = 3600
    PHONE_LIMIT = 3
    IP_LIMIT = 20
    ATTEMPTS = 5

    def __init__(self, sessions: SessionStore, provider: CodeProvider, secret: bytes,
                 clock: Callable[[], float] = time.monotonic, capacity: int = 10_000):
        if len(secret) < 32 or capacity < 1:
            raise ValueError("Invalid verification configuration")
        self._sessions = sessions
        self._provider = provider
        self._secret = bytes(secret)
        self._clock = clock
        self._capacity = capacity
        self._lock = threading.Lock()
        self._challenges: dict[str, _Challenge] = {}
        self._phone_events: dict[bytes, list[float]] = {}
        self._ip_events: dict[bytes, list[float]] = {}

    def _key(self, purpose: bytes, value: str) -> bytes:
        return hmac.new(self._secret, purpose + b"\x00" + value.encode(), hashlib.sha256).digest()

    def _prune(self, now: float):
        for challenge_id in list(self._challenges):
            if self._challenges[challenge_id].expires <= now:
                del self._challenges[challenge_id]
        for table in (self._phone_events, self._ip_events):
            for key in list(table):
                events = [event for event in table[key] if event > now - self.WINDOW]
                if events:
                    table[key] = events
                else:
                    del table[key]

    def start(self, phone: str, trusted_client_ip: str) -> ChallengeReceipt:
        if not isinstance(phone, str) or not re.fullmatch(r"\+[1-9][0-9]{7,14}", phone):
            raise VerificationError("Verification unavailable")
        try:
            if not isinstance(trusted_client_ip, str) or "%" in trusted_client_ip:
                raise ValueError("Invalid transport address")
            address = ipaddress.ip_address(trusted_client_ip)
            # Prevent IPv4-mapped IPv6 addresses from bypassing an IPv4 budget.
            if isinstance(address, ipaddress.IPv6Address) and address.ipv4_mapped:
                address = address.ipv4_mapped
            ip = str(address)
        except ValueError:
            raise VerificationError("Verification unavailable") from None
        phone_key = self._key(b"phone-rate-v1", phone)
        ip_key = self._key(b"ip-rate-v1", ip)
        with self._lock:
            now = self._clock()
            self._prune(now)
            phone_events = self._phone_events.get(phone_key, [])
            ip_events = self._ip_events.get(ip_key, [])
            prior_ids = [cid for cid, challenge in self._challenges.items()
                         if challenge.phone == phone]
            if (len(phone_events) >= self.PHONE_LIMIT or len(ip_events) >= self.IP_LIMIT
                    or (phone_events and now - phone_events[-1] < self.RESEND)
                    or (not prior_ids and len(self._challenges) >= self._capacity)
                    or (phone_key not in self._phone_events and len(self._phone_events) >= self._capacity)
                    or (ip_key not in self._ip_events and len(self._ip_events) >= self._capacity)):
                raise VerificationError("Verification unavailable")
            challenge_id = secrets.token_urlsafe(32)
            code = f"{secrets.randbelow(1_000_000):06d}"
            challenge = _Challenge(phone, self._key(b"code-v1", challenge_id + ":" + code), now + self.TTL)
            # Invalidate a previous challenge for this number, including concurrent delivery.
            for old_id in prior_ids:
                del self._challenges[old_id]
            self._challenges[challenge_id] = challenge
            self._phone_events[phone_key] = phone_events + [now]
            self._ip_events[ip_key] = ip_events + [now]
        try:
            self._provider.deliver(phone, code)
        except Exception:
            with self._lock:
                self._challenges.pop(challenge_id, None)
            raise VerificationError("Verification unavailable") from None
        with self._lock:
            if self._challenges.get(challenge_id) is not challenge or challenge.expires <= self._clock():
                self._challenges.pop(challenge_id, None)
                raise VerificationError("Verification unavailable")
            challenge.ready = True
        return ChallengeReceipt(challenge_id)

    def confirm(self, challenge_id: str, code: str, invitation: str | None = None,
                display_name: str | None = None) -> VerificationOutcome:
        if not isinstance(challenge_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{43}", challenge_id):
            raise VerificationError("Verification unavailable")
        with self._lock:
            now = self._clock()
            self._prune(now)
            challenge = self._challenges.get(challenge_id)
            if challenge is None or not challenge.ready:
                raise VerificationError("Verification unavailable")
            challenge.attempts += 1
            valid = (isinstance(code, str) and re.fullmatch(r"[0-9]{6}", code)
                     and hmac.compare_digest(challenge.code_digest,
                                            self._key(b"code-v1", challenge_id + ":" + code)))
            if not valid:
                if challenge.attempts >= self.ATTEMPTS:
                    del self._challenges[challenge_id]
                raise VerificationError("Verification unavailable")
            # Consume before any membership operation, even when that operation rejects.
            del self._challenges[challenge_id]
            phone = challenge.phone
        try:
            if invitation is not None:
                if not isinstance(display_name, str):
                    raise MembershipError("Invalid registration")
                member_id = self._sessions.redeem_invite(phone, display_name, invitation)
                return VerificationOutcome("pending", member_id, phone_number=phone)
            session = self._sessions.issue_verified(phone)
            return VerificationOutcome("active", session.member_id, session, phone)
        except MembershipError:
            raise VerificationError("Verification unavailable") from None
