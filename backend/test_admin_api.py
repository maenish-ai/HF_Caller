import json
import tempfile
import unittest
from pathlib import Path

from admin_api import AdminApi
from device_crypto import P256SignatureVerifier
from directory import DeviceDirectory
from membership import MembershipError


class AdminApiTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.store = DeviceDirectory(Path(tmp.name) / "local.sqlite", b"t" * 32, P256SignatureVerifier())
        self.admin = self.store.bootstrap_admin("+12025550100", "Admin")
        self.token = self.store.issue_verified("+12025550100").access_token
        self.api = AdminApi(self.store)

    def post(self, path, body, token=None):
        return self.api.handle("POST", "/v1/admin/" + path, "Bearer " + (token or self.token),
                               json.dumps(body).encode())

    def invite(self, phone, name):
        response = self.post("invitations", {"ttlSeconds": 3600})
        self.assertEqual(response.status, 201)
        return self.store.redeem_invite(phone, name, response.body["invitation"])

    def action(self, member, action, token=None):
        return self.post("members/action", {"memberId": member, "action": action}, token)

    def test_pending_pagination_and_approval(self):
        one = self.invite("+12025550101", "One")
        two = self.invite("+12025550102", "Two")
        first = self.post("members/pending", {"after": "", "limit": 1}).body
        second = self.post("members/pending", {"after": first["nextAfter"], "limit": 1}).body
        self.assertEqual({first["members"][0]["memberId"], second["members"][0]["memberId"]}, {one, two})
        self.assertIsNone(second["nextAfter"])
        self.assertEqual(set(first["members"][0]), {"memberId", "displayName"})
        self.assertFalse(self.store.can_access(one))
        self.assertEqual(self.action(one, "approve").status, 204)
        self.assertTrue(self.store.can_access(one))
        self.assertEqual(self.action(one, "approve").status, 403)

    def test_role_restrictions_and_revocation(self):
        member = self.invite("+12025550101", "Member")
        self.assertEqual(self.action(member, "approve").status, 204)
        session = self.store.issue_verified("+12025550101")
        token = session.access_token
        self.assertEqual(self.post("invitations", {"ttlSeconds": 60}, token).status, 403)
        self.assertEqual(self.action(member, "promoteModerator", token).status, 403)
        self.assertEqual(self.action(member, "promoteModerator").status, 204)
        self.assertEqual(self.post("invitations", {"ttlSeconds": 60}, token).status, 201)
        self.assertEqual(self.post("members/pending", {"after": "", "limit": 5}, token).status, 403)
        self.assertEqual(self.action(member, "suspend").status, 204)
        self.assertEqual(self.post("invitations", {"ttlSeconds": 60}, token).status, 403)
        with self.assertRaises(MembershipError):
            self.store.refresh(session.refresh_token)
        self.assertEqual(self.action(member, "reinstate").status, 204)
        self.assertEqual(self.post("invitations", {"ttlSeconds": 60}, token).status, 403)
        new = self.store.issue_verified("+12025550101").access_token
        self.assertEqual(self.action(member, "demoteMember").status, 204)
        self.assertEqual(self.post("invitations", {"ttlSeconds": 60}, new).status, 403)
        self.assertEqual(self.action(member, "revoke").status, 204)
        self.assertEqual(self.action(member, "reinstate").status, 403)
        self.assertEqual(self.action(self.admin, "revoke").status, 403)

    def test_invalid_requests_and_no_bootstrap(self):
        self.assertEqual(self.api.handle("POST", "/v1/admin/invitations", None, b"{}").status, 401)
        self.assertEqual(self.post("invitations", {"ttlSeconds": True}).status, 400)
        self.assertEqual(self.post("members/pending", {"after": "", "limit": 51}).status, 400)
        self.assertEqual(self.action(self.admin, "invalid").status, 400)
        self.assertEqual(self.post("bootstrap", {}).status, 404)
        self.store.logout(self.token)
        self.assertEqual(self.post("members/pending", {"after": "", "limit": 1}).status, 403)

    def test_self_role_and_state_filtered_members_are_authorized(self):
        member = self.invite("+12025550101", "Member")
        self.assertEqual(self.post("me", {}).body, {"memberId": self.admin, "role": "admin"})
        self.assertEqual(self.action(member, "approve").status, 204)
        token = self.store.issue_verified("+12025550101").access_token
        self.assertEqual(self.post("me", {}, token).body, {"memberId": member, "role": "member"})
        request = {"state": "active", "after": "", "limit": 50}
        self.assertEqual(self.post("members/list", request, token).status, 403)
        rows = self.post("members/list", request).body["members"]
        self.assertEqual({row["memberId"] for row in rows}, {self.admin, member})
        self.assertTrue(all(set(row) == {"memberId", "displayName", "state", "role"} for row in rows))
        request["limit"] = 1
        first = self.post("members/list", request).body
        request["after"] = first["nextAfter"]
        second = self.post("members/list", request).body
        self.assertNotEqual(first["members"][0]["memberId"], second["members"][0]["memberId"])
        self.assertIsNone(second["nextAfter"])
        self.assertEqual(self.action(member, "promoteModerator").status, 204)
        self.assertEqual(self.post("me", {}, token).body["role"], "moderator")
        self.assertEqual(self.post("members/list", request, token).status, 403)
        self.assertEqual(self.action(member, "suspend").status, 204)
        self.assertEqual(self.post("me", {}, token).status, 403)
        self.assertEqual(self.post("members/list", {"state":"suspended", "after":"", "limit":50}).body["members"][0]["memberId"], member)
        self.assertEqual(self.post("members/list", {"state":"all", "after":"", "limit":50}).status, 400)

    def test_invitation_budget_shared_by_policy_and_api(self):
        for _ in range(self.store.INVITE_HOURLY_LIMIT - 1):
            self.store.issue_invite(self.admin, 60)
        self.assertEqual(self.post("invitations", {"ttlSeconds": 60}).status, 201)
        self.assertEqual(self.post("invitations", {"ttlSeconds": 60}).status, 403)
        with self.assertRaises(MembershipError):
            self.store.issue_invite(self.admin, 60)
