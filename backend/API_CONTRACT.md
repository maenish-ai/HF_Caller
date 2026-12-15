# HF_Caller account-service API contract

This service is deliberately separate from chat transport. It may handle phone verification, account discovery, device rendezvous and call-signalling metadata. It MUST NOT receive, store, proxy, inspect or log message bodies, images, audio, backup files, recovery phrases, private keys or OAuth tokens.

The Android client accepts only an HTTPS base URL, disables redirects, bounds JSON responses to 64 KiB and never sends contact batches larger than ten numbers. The UI performs discovery only after the user taps the lookup action for a specific contact.

## Required endpoints

### 1. Start SMS verification

POST /v1/phone/verification/start

Request:

    { "phoneNumber": "+962791234567" }

Response:

    {
      "challengeId": "opaque-random-id",
      "expiresInSeconds": 300,
      "resendAfterSeconds": 60
    }

The server validates E.164 numbers, applies per-IP and per-number rate limits, sends the code through the owner-approved SMS verification provider, and stores only challenge metadata needed to verify it. Never log the code. Return generic responses that do not reveal whether an account already exists.

### 2. Confirm SMS verification and register the display name

POST /v1/phone/verification/confirm

Request:

    {
      "challengeId": "opaque-random-id",
      "code": "123456",
      "displayName": "Contact"
    }

Response:

    {
      "phoneNumber": "+962791234567",
      "accessToken": "opaque-short-lived-token",
      "refreshToken": "opaque-rotating-refresh-token",
      "expiresInSeconds": 3600
    }

The server binds the verified phone number to the challenge. First-time registration requires an additional invitation field containing a single-use invitation token. It returns HTTP 202 with {"state":"pending","phoneNumber":"..."} and no tokens until an administrator approves membership. Approved members verify again without an invitation to receive a session. The submitted display name cannot override an existing approved member name. Never accept a phone number supplied separately during confirmation. Tokens must be random, scoped to this app, stored server-side as hashes where practical, rotated on refresh and revocable.

### 3. Refresh session

POST /v1/session/refresh

Request:

    { "refreshToken": "opaque-rotating-refresh-token", "phoneNumber": "+962791234567" }

Return the same session response shape. Match the supplied previously verified phone number against the session member's keyed phone digest before rotation; never accept it as a new identity. This avoids reversible phone storage. Rotate refresh tokens and reject replayed or revoked tokens. POST /v1/session/logout with a valid bearer and empty JSON object revokes that exact still-active session atomically (204). An expired, revoked or rotated access token is rejected; a stale logout never revokes a newer session.

### 4. Discover one or a small number of accounts

POST /v1/directory/lookup

Headers: Authorization: Bearer <accessToken>

Request:

    { "phoneNumbers": ["+962791234567"] }

Response:

    {
      "matches": [
        {
          "phoneNumber": "+962791234567",
          "displayName": "Contact",
          "host": "203.0.113.10",
          "publicKeySha256": "64-lowercase-hex-character-device-key-fingerprint"
        }
      ]
    }

Only return matches for requested numbers. The server must enforce limits independently of the Android client: maximum ten distinct numbers per request, per-account and per-IP rate limits, a daily discovery budget, abuse monitoring and generic empty results. Do not provide unrestricted prefix search, wildcard search, pagination over the phone directory or bulk export. Do not expose whether a number is registered through different status codes or verbose errors.

Use an HMAC with a server-only secret or another reviewed privacy-preserving lookup design for indexed phone numbers. A plain unsalted hash of a phone number is not adequate protection against enumeration. Store only verified account data and currently published device metadata.

### 4a. Prove ownership of the current device

POST /v1/devices/registration/start

Headers: Authorization: Bearer <accessToken>

Request: { "publicKeySpki": "base64url-unpadded-DER-SPKI" }

Response: { "deviceId": "sha256-hex-of-SPKI", "challenge": "base64url-unpadded-challenge", "expiresInSeconds": 120 }

POST /v1/devices/registration/confirm

Headers: Authorization: Bearer <accessToken>

Request: { "publicKeySpki": "base64url-unpadded-DER-SPKI", "signature": "base64url-unpadded-DER-ECDSA-signature" }

Response: { "deviceId": "sha256-hex-of-SPKI", "registered": true }

The signed message is UTF-8 `HF_Caller device registration v1` followed by one zero byte, 32-byte SHA-256 of canonical DER SPKI, and 32-byte random nonce. Use ECDSA P-256 with SHA-256; signature is standard DER. The challenge is single-use, expires, and is bound to authenticated session and member. Rotation or revocation of that session invalidates any outstanding proof; the client must start a fresh challenge. The client must validate the prefix and own fingerprint before signing with its existing Android Keystore identity. Never send a private key. Register before publishing; no automatic endpoint publication.

### 5. Publish the current device

POST /v1/devices/publish

Headers: Authorization: Bearer <accessToken>

Request:

    {
      "deviceId": "64-lowercase-hex-character-device-key-fingerprint",
      "displayName": "My phone",
      "host": "203.0.113.10",
      "port": 41693,
      "publicKeySha256": "64-lowercase-hex-character-device-key-fingerprint"
    }

Response:

    {
      "deviceId": "64-lowercase-hex-character-device-key-fingerprint",
      "published": true,
      "expiresInSeconds": 3600
    }

The authenticated account may publish only a device identifier derived from its public-key fingerprint, a sanitized display name, a user-confirmed reachable host, the fixed HF_Caller TCP port and the public-key fingerprint. Require `deviceId == publicKeySha256`; reject any port other than 41693. Publication requires prior proof registration and is idempotent for the same account/device pair. For compatibility with the current single-match client, one explicit publication per member is discoverable at a time; publishing a new device clears the member's previous publication. The directory returns the approved member display name; the submitted display name is validated but is not a directory identity override. Do not infer that a private LAN address is reachable from the public internet. The app must clearly explain that users may need a reachable address or network port forwarding; it must not silently publish a guessed public endpoint.

### 6. Unpublish a device

DELETE /v1/devices/{deviceId}

Headers: Authorization: Bearer <accessToken>

Successful response: `204 No Content`. The operation is idempotent for a device owned by the authenticated account; repeating the request after removal also returns 204. The server verifies ownership before deleting and never deletes another account's device. Revoking the account session remains a separate operation.

The Android client exposes explicit publish and unpublish actions. It never publishes automatically. The user must enter and confirm a reachable host; the app must not guess a public IP, open a router port, or assume a private LAN address is reachable from the internet. A publication lease is displayed locally using the server-returned expiry, and the user must publish again after it expires.

### 7. Call coordination metadata

Call coordination may exchange short-lived call IDs, expiry, caller/callee device IDs and signalling metadata required to establish a direct encrypted connection. The service must not proxy media or chat traffic.

If direct peer-to-peer connectivity across NATs is required, add a reviewed ICE/STUN design and decide explicitly whether a TURN relay is permitted; TURN would relay media and therefore changes the privacy and infrastructure contract. The current Android transport is direct TCP with mutual TLS and requires a reachable peer address.

## Suggested initial abuse limits

These are server-side starting defaults to validate with the SMS vendor and expected user base:

- At most 3 SMS challenges per phone number per hour.
- At most 5 code attempts per challenge.
- At most 10 distinct directory numbers per request.
- At most 30 distinct directory lookups per account per hour.
- Apply additional IP/device throttling and temporary cooldowns after repeated failures.

Do not rely on client-side throttling as a security boundary.

## Deployment inputs required from the owner

1. Approved SMS verification provider and accepted per-message / per-verification cost for Jordan and other target countries.
2. HTTPS service hostname and hosting account/project. Keep provider credentials in server-side secret storage, never in the Android APK or Git.
3. Google Cloud project, Android OAuth client for package com.hfcaller, and SHA-1 fingerprints for the actual signing certificate. Drive scope remains https://www.googleapis.com/auth/drive.appdata only.
4. Release signing keystore supplied through a secure channel or owner-managed GitHub Actions secrets. Never commit the keystore or passwords.
5. Two physical Android phones and access to one Wi-Fi network plus two separate networks for end-to-end call/message tests.

Until these inputs are supplied and the service is deployed, SMS verification and server-backed discovery are integration-ready but not live. Debug builds may use the explicitly labelled local-only test path; release builds must not silently treat an unverified number as verified.

## Local administrative API (not deployed)
All requests require an active bearer session and transactionally checked role. POST /v1/admin/invitations with {"ttlSeconds":3600} returns 201 and a single-use invitation (admin or moderator). POST /v1/admin/members/pending with {"after":"","limit":25} returns pending opaque IDs and display names only, with bounded cursor pagination (admin only). POST /v1/admin/members/action with {"memberId":"opaque-id","action":"approve"} returns 204 on success (admin only); allowed actions are approve, suspend, reinstate, revoke, promoteModerator and demoteMember. No public bootstrap, raw phone directory, private content or private keys. Suspension/revocation invalidates sessions and device publications. Admin UI and deployment remain separate.

POST /v1/admin/me with an empty JSON object returns only the active authenticated member's opaque ID and current role. POST /v1/admin/members/list with {"state":"active","after":"","limit":25} lists opaque IDs, display names, roles and state (admin only); state must be one of pending, active, suspended or revoked. Limit 1–50; cursor from previous response. No phone numbers or content are returned. Role in the client is for display only; every operation independently enforces authorization.

## Local integration boundary
`LocalAccountService` dispatches only defined account/device/admin routes. It requires an injected verification provider, independent secrets and a trusted client IP; it has no network listener, bootstrap endpoint or content routes. The local operator bootstrap remains outside the dispatcher. Never log request or response bodies, including tokens or invitations.

## Account-owned device administration and issuance budgets
- `POST /v1/devices/list` bearer + empty JSON object: 200 `{"devices":[{"deviceId":"<64 lowercase hex>","published":true,"expiresInSeconds":3600}]}`, at most five, own account only, no endpoint/SPKI disclosure.
- `POST /v1/devices/remove` bearer + exact `{"deviceId":"<pin>"}`: 204 idempotent owner-scoped revocation; a removed registered pin cannot be re-registered, and its directory publication is removed. Existing separately paired direct peers are unaffected until local unlink/block; device removal does not revoke all account sessions. Recovery and operator review of permanent revocation cap remain required.
- Invitation issuance uses one transactional policy for both local and API callers: 20/hour, 100/day, 20 active unconsumed per issuer. Registration challenge starts are limited to 30/hour and 100/day per active member; existing challenge cap applies. No distributed or edge/IP rate-limit claim. Local/mock service only.

### Invitation privilege changes
Unused invitations issued by a moderator are permanently invalidated when that issuer loses invitation privilege, is suspended or is revoked. Reinstatement or later promotion does not reactivate those tokens. Consumed invitation records remain for history. This policy applies to future privilege transitions on the existing database as well as newly created databases.


### Own session inventory and targeted revocation (local service)
POST /v1/profile/sessions/list with bearer and `{ "after": "", "limit": 20 }` returns `{ "sessions": [...], "nextAfter": null }`. Each row contains only `sessionId` (opaque 32-character lowercase hex identifier), `current`, `accessExpiresInSeconds` (0–3600), and `refreshExpiresInSeconds` (1–2592000). Only non-revoked, refreshable sessions belonging to the authenticated member are returned, ordered by ID; use the returned cursor for the next page. No credentials, IPs or direct-device identity are returned. This is a live inventory, not a snapshot.

POST /v1/profile/sessions/revoke with bearer and `{ "sessionId": "..." }` revokes one other active/refreshable session in the same account (204). The current session is protected (400); unknown, foreign, expired or already revoked identifiers return generic 403. The operation clears targeted device proofs and all publication leases for the account because leases are not session-owned. It does not unlink directly paired peers, delete messages or perform remote device wipe. Re-list after an ambiguous failure.
