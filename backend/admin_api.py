"""Local authenticated membership administration. No public HTTP listener."""
from __future__ import annotations

import json
import re
import secrets

from device_api import BadRequest, DeviceApi, Response, _object
from directory import DeviceDirectory
from membership import MembershipError


class AdminApi:
    """Resolve session and role inside the same transaction as each operation."""

    def __init__(self, store: DeviceDirectory):
        self.store = store

    def handle(self, method: str, path: str, authorization: str | None,
               body: bytes = b"") -> Response:
        routes = {"/v1/admin/invitations", "/v1/admin/members/pending",
                  "/v1/admin/members/action", "/v1/admin/members/list", "/v1/admin/me"}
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
                actor_id = self.store._actor(db, token)["member_id"]
                if path.endswith("/me"):
                    DeviceApi._fields(data)
                    actor = self.store._require_actor(db, actor_id, ("admin", "moderator", "member"))
                    return Response(200, {"memberId": actor_id, "role": actor["role"]})
                roles = ("admin", "moderator") if path.endswith("/invitations") else ("admin",)
                self.store._require_actor(db, actor_id, roles)
                if path.endswith("/invitations"):
                    DeviceApi._fields(data, "ttlSeconds")
                    ttl = data["ttlSeconds"]
                    if type(ttl) is not int or not 60 <= ttl <= 7 * 86400:
                        raise BadRequest("Invalid lifetime")
                    invite = secrets.token_urlsafe(32)
                    db.execute("INSERT INTO invites(token_key,issuer,expires) VALUES(?,?,?)",
                               (self.store._digest(b"invite-v1", invite), actor_id,
                                self.store._now() + ttl))
                    self.store._audit(db, "invite_issued", actor_id, None)
                    return Response(201, {"invitation": invite, "expiresInSeconds": ttl})
                if path.endswith("/pending"):
                    DeviceApi._fields(data, "after", "limit")
                    after, limit = data["after"], data["limit"]
                    if (not isinstance(after, str) or (after and not re.fullmatch(r"[0-9a-f]{32}", after))
                            or type(limit) is not int or not 1 <= limit <= 50):
                        raise BadRequest("Invalid page")
                    rows = db.execute("""SELECT id,display_name FROM members
                                        WHERE state='pending' AND id>? ORDER BY id LIMIT ?""",
                                      (after, limit + 1)).fetchall()
                    page = [{"memberId": row["id"], "displayName": row["display_name"]}
                            for row in rows[:limit]]
                    return Response(200, {"members": page,
                                          "nextAfter": page[-1]["memberId"] if len(rows) > limit else None})
                if path.endswith("/list"):
                    DeviceApi._fields(data, "state", "after", "limit")
                    state, after, limit = data["state"], data["after"], data["limit"]
                    if (state not in ("pending", "active", "suspended", "revoked")
                            or not isinstance(after, str)
                            or (after and not re.fullmatch(r"[0-9a-f]{32}", after))
                            or type(limit) is not int or not 1 <= limit <= 50):
                        raise BadRequest("Invalid page")
                    rows = db.execute("""SELECT id,display_name,state,role FROM members
                                        WHERE state=? AND id>? ORDER BY id LIMIT ?""",
                                      (state, after, limit + 1)).fetchall()
                    page = [{"memberId": row["id"], "displayName": row["display_name"],
                             "state": row["state"], "role": row["role"]} for row in rows[:limit]]
                    return Response(200, {"members": page,
                                          "nextAfter": page[-1]["memberId"] if len(rows) > limit else None})
                DeviceApi._fields(data, "memberId", "action")
                member, action = data["memberId"], data["action"]
                if not isinstance(member, str) or not re.fullmatch(r"[0-9a-f]{32}", member):
                    raise BadRequest("Invalid member")
                transitions = {"approve": ("pending", "active"), "suspend": ("active", "suspended"),
                               "reinstate": ("suspended", "active")}
                if not isinstance(action, str):
                    raise BadRequest("Invalid action")
                if action in transitions:
                    before, after = transitions[action]
                    changed = db.execute("""UPDATE members SET state=? WHERE id=? AND state=?
                                            AND role!='admin'""", (after, member, before))
                elif action == "revoke":
                    changed = db.execute("""UPDATE members SET state='revoked' WHERE id=?
                                            AND state!='revoked' AND role!='admin'""", (member,))
                elif action in ("promoteModerator", "demoteMember"):
                    role = "moderator" if action == "promoteModerator" else "member"
                    changed = db.execute("""UPDATE members SET role=? WHERE id=? AND state='active'
                                            AND role!='admin' AND role!=?""", (role, member, role))
                else:
                    raise BadRequest("Invalid action")
                if changed.rowcount != 1:
                    raise MembershipError("Invalid transition")
                if action in ("suspend", "revoke"):
                    db.execute("UPDATE sessions SET revoked=1 WHERE member_id=?", (member,))
                    # DeviceDirectory's schema trigger also clears publication and proof challenges.
                self.store._audit(db, "admin_" + action, actor_id, member)
                return Response(204)
        except (ValueError, RecursionError):
            return Response(400, {"error": "Invalid request"})
        except MembershipError:
            return Response(403, {"error": "Request unavailable"})
