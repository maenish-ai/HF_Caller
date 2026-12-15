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
                          COALESCE(p.revision,0) AS revision,COALESCE(a.avatar,'initials') AS avatar FROM members m
                          LEFT JOIN account_privacy p ON p.member_id=m.id
                          LEFT JOIN account_avatars a ON a.member_id=m.id WHERE m.id=?""",
                         (member,)).fetchone()
        if row is None:
            raise MembershipError("Not authorized")
        result = {"displayName": row["display_name"], "discoverable": bool(row["discoverable"]),
                  "revision": row["revision"]}
        if row["avatar"] != "initials":
            result["avatar"] = row["avatar"]
        return result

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
                    has_avatar = isinstance(data, dict) and "avatar" in data
                    fields = ("displayName", "discoverable", "expectedRevision")
                    DeviceApi._fields(data, *fields, *(("avatar",) if has_avatar else ()))
                    avatar = data.get("avatar", current.get("avatar", "initials"))
                    if not isinstance(avatar, str) or avatar not in ("initials", "circle", "star", "shield", "leaf", "sun"):
                        raise BadRequest("Invalid avatar")
                    name = self._name(data["displayName"])
                    visible, revision = data["discoverable"], data["expectedRevision"]
                    if type(visible) is not bool or type(revision) is not int or not 0 <= revision < 2**53:
                        raise BadRequest("Invalid profile")
                    if revision != current["revision"]:
                        return Response(409, {"error": "Profile changed; reload"})
                    if (name == current["displayName"] and visible == current["discoverable"] and
                            avatar == current.get("avatar", "initials")):
                        return Response(200, current)
                    if revision == 2**53 - 1:
                        raise MembershipError("Profile unavailable")
                    db.execute("UPDATE members SET display_name=? WHERE id=?", (name, member))
                    db.execute("""INSERT INTO account_privacy(member_id,discoverable,revision) VALUES(?,?,?)
                               ON CONFLICT(member_id) DO UPDATE SET discoverable=excluded.discoverable,
                               revision=excluded.revision""", (member, int(visible), revision + 1))
                    if has_avatar:
                        if avatar == "initials":
                            db.execute("DELETE FROM account_avatars WHERE member_id=?", (member,))
                        else:
                            db.execute("""INSERT INTO account_avatars(member_id,avatar) VALUES(?,?)
                                       ON CONFLICT(member_id) DO UPDATE SET avatar=excluded.avatar""", (member, avatar))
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
