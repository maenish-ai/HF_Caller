"""Authenticated, account-scoped profile/privacy and session recovery operations."""
from __future__ import annotations

import json
import unicodedata

from device_api import BadRequest, DeviceApi, Response, _object
from membership import MembershipError


class ProfileApi:
    """No public profile enumeration or access to conversation/device content."""

    def __init__(self, store):
        self.store = store

    @staticmethod
    def _profile(db, member):
        row = db.execute("""SELECT m.display_name,COALESCE(p.discoverable,1) AS discoverable,
                          COALESCE(p.revision,0) AS revision FROM members m
                          LEFT JOIN account_privacy p ON p.member_id=m.id WHERE m.id=?""",
                         (member,)).fetchone()
        if row is None:
            raise MembershipError("Not authorized")
        return {"displayName": row["display_name"], "discoverable": bool(row["discoverable"]),
                "revision": row["revision"]}

    @staticmethod
    def _name(value):
        if not isinstance(value, str):
            raise BadRequest("Invalid display name")
        name = value.strip()
        if not 1 <= len(name) <= 100 or any(unicodedata.category(c) in ("Cc", "Cs") or
                ord(c) in (0x061c, 0x200e, 0x200f) or 0x202a <= ord(c) <= 0x202e or
                0x2066 <= ord(c) <= 0x2069 for c in name):
            raise BadRequest("Invalid display name")
        return name

    def handle(self, method, path, authorization, body):
        routes = {"/v1/profile/me", "/v1/profile/update", "/v1/profile/revoke-other-sessions"}
        if method != "POST" or path not in routes:
            return Response(404, {"error": "Unavailable"})
        token = DeviceApi._token(authorization)
        if token is None:
            return Response(401, {"error": "Not authorized"})
        if not isinstance(body, bytes) or len(body) > 16 * 1024:
            return Response(400, {"error": "Invalid request"})
        try:
            def reject_constant(_):
                raise BadRequest("Invalid JSON")
            data = json.loads(body.decode("utf-8"), object_pairs_hook=_object,
                              parse_constant=reject_constant)
            with self.store._tx() as db:
                actor = self.store._actor(db, token)
                member = actor["member_id"]
                current = self._profile(db, member)
                if path.endswith("/me"):
                    DeviceApi._fields(data)
                    return Response(200, current)
                if path.endswith("/update"):
                    DeviceApi._fields(data, "displayName", "discoverable", "expectedRevision")
                    name = self._name(data["displayName"])
                    visible, revision = data["discoverable"], data["expectedRevision"]
                    if type(visible) is not bool or type(revision) is not int or not 0 <= revision < 2**53:
                        raise BadRequest("Invalid profile")
                    if revision != current["revision"]:
                        return Response(409, {"error": "Profile changed; reload"})
                    if name == current["displayName"] and visible == current["discoverable"]:
                        return Response(200, current)
                    if revision == 2**53 - 1:
                        raise MembershipError("Profile unavailable")
                    db.execute("UPDATE members SET display_name=? WHERE id=?", (name, member))
                    db.execute("""INSERT INTO account_privacy(member_id,discoverable,revision) VALUES(?,?,?)
                               ON CONFLICT(member_id) DO UPDATE SET discoverable=excluded.discoverable,
                               revision=excluded.revision""", (member, int(visible), revision + 1))
                    if not visible:
                        db.execute("UPDATE devices SET host=NULL,published_until=0 WHERE member_id=?", (member,))
                    self.store._audit(db, "profile_updated", member, None)
                    return Response(200, self._profile(db, member))
                DeviceApi._fields(data)
                # Keep this authenticated session, but invalidate other sessions and their proofs.
                db.execute("UPDATE sessions SET revoked=1 WHERE member_id=? AND id!=?",
                           (member, actor["session_id"]))
                db.execute("DELETE FROM device_challenges WHERE member_id=? AND session_id!=?",
                           (member, actor["session_id"]))
                # A lease is not bound to a session; clear all leases rather than guess ownership.
                db.execute("UPDATE devices SET host=NULL,published_until=0 WHERE member_id=?", (member,))
                self.store._audit(db, "other_sessions_revoked", member, None)
                return Response(204)
        except (ValueError, RecursionError):
            return Response(400, {"error": "Invalid request"})
        except MembershipError:
            return Response(403, {"error": "Request unavailable"})
