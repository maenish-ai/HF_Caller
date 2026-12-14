# Local membership core — development only
Python 3.10+ standard library. Run from repository root:
```
python -m unittest discover -s backend -p 'test_*.py' -v
```
`membership.py` implements a transactionally single-use invitation, administrator approval, role enforcement, suspension/reinstatement/revocation and audit policy. A verified phone number is supplied only by a future trusted verification adapter; an actor ID must be derived from a validated server-side session, not an HTTP request body. The operator-only first administrator bootstrap must never become a public endpoint. HMAC lookup uses an owner-managed random secret of at least 32 bytes; no production key is committed. Membership and invitations store digests, not raw phone numbers or invitation tokens. Audit rows carry event and opaque member IDs only. This is a local foundation, not a deployed backend, SMS integration, complete account recovery or session system. No chat, audio, images or backups enter the membership service. Manual offline pairing remains separate and cannot prove server membership.
Next: authenticated provider-independent registration/session adapters, expiry and revocation checks on all service endpoints, device and selected-contact API contract, abuse limits, operator recovery, integration tests, then Android integration. No production deployment or paid provider authorized by this batch.
