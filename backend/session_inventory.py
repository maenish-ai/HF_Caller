"""Owner-scoped session inventory; no credentials or device metadata returned."""
import re

PAGE_SIZE = 20
MAX_REFRESH_SECONDS = 30 * 86400


def valid_id(value):
    return isinstance(value, str) and re.fullmatch(r"[0-9a-f]{32}", value) is not None


def page(db, member, current, now, after, limit):
    if (not isinstance(after, str) or (after and not valid_id(after))
            or type(limit) is not int or not 1 <= limit <= PAGE_SIZE):
        raise ValueError("Invalid page")
    rows = db.execute("""SELECT id,access_expires,refresh_expires FROM sessions
                         WHERE member_id=? AND revoked=0 AND refresh_expires>? AND id>?
                         ORDER BY id LIMIT ?""", (member, now, after, limit + 1)).fetchall()
    result = [{"sessionId": row["id"], "current": row["id"] == current,
               "accessExpiresInSeconds": max(0, min(row["access_expires"] - now, 3600)),
               "refreshExpiresInSeconds": min(row["refresh_expires"] - now, MAX_REFRESH_SECONDS)}
              for row in rows[:limit]]
    return {"sessions": result, "nextAfter": result[-1]["sessionId"] if len(rows) > limit else None}


def revoke(db, member, current, now, target):
    if not valid_id(target) or target == current:
        raise ValueError("Invalid session")
    changed = db.execute("""UPDATE sessions SET revoked=1
                            WHERE member_id=? AND id=? AND revoked=0 AND refresh_expires>?""",
                         (member, target, now))
    if changed.rowcount != 1:
        return False
    db.execute("DELETE FROM device_challenges WHERE member_id=? AND session_id=?", (member, target))
    # Publication leases currently lack a session owner; clear conservatively.
    db.execute("UPDATE devices SET host=NULL,published_until=0 WHERE member_id=?", (member,))
    return True
