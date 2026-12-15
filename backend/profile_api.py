"""Authenticated, account-scoped profile/privacy and session recovery operations."""
from __future__ import annotations

from identity_policy import display_name

from device_api import DeviceApi, Response
from request_json import BadRequest, MAX_BODY, decode_object
from membership import MembershipError
import session_inventory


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
        return display_name(value)

    def handle(self, method, path, authorization, body):
        routes = {"/v1/profile/me", "/v1/profile/update", "/v1/profile/revoke-other-sessions",
                  "/v1/profile/sessions/list", "/v1/profile/sessions/revoke"}
        if method != "POST" or path not in routes:
            return Response(404, {"error": "Unavailable"})
        token = DeviceApi._token(authorization)
        if token is None:
            return Response(401, {"error": "Not authorized"})
        if not isinstance(body, bytes) or len(body) > MAX_BODY:
            return Response(400, {"error": "Invalid request"})
        try:
            data = decode_object(body)
            with self.store._tx() as db:
                actor = self.store._actor(db, token)
                member = actor["member_id"]
                if path == "/v1/profile/sessions/list":
                    DeviceApi._fields(data, "after", "limit")
                    return Response(200, session_inventory.page(
                        db, member, actor["session_id"], self.store._now(),
                        data["after"], data["limit"]))
                if path == "/v1/profile/sessions/revoke":
                    DeviceApi._fields(data, "sessionId")
                    if not session_inventory.revoke(db, member, actor["session_id"],
                                                    self.store._now(), data["sessionId"]):
                        raise MembershipError("Request unavailable")
                    self.store._audit(db, "session_revoked", member, None)
                    return Response(204)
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
