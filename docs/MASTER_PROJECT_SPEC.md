# HF_Caller — Master Product Specification

## Mission

HF_Caller is a privacy-focused Android application for direct one-to-one messaging, image transfer and voice calls between paired Android devices. Account registration and discovery are optional coordination features; they must never become a content relay.

## Supported platform

- Android 8.0 / API 26 and newer.
- JDK 17, Android compile SDK 35.
- Application ID: `com.hfcaller`.

## Core communication model

- Direct TCP communication on port 41693.
- Mutual TLS with per-device Android Keystore identity and pinned public-key fingerprints.
- HFC1 invitation codes remain available for manual pairing and recovery.
- Text and image delivery use local queued messages and explicit acknowledgements.
- Voice audio is streamed directly between paired devices.
- No cloud message, image or audio relay is approved.

## Account and directory boundary

- Account API uses HTTPS only.
- Registration uses SMS verification only after the owner approves the countries, provider, cost and hosting.
- Directory lookup is user initiated for selected E.164 phone numbers; no full address-book upload, bulk export or prefix search.
- Device publication is opt-in. The user must enter a reachable host and explicitly publish or unpublish the current device.
- The device ID must equal the public-key fingerprint; the published port is fixed at 41693.
- Never guess a public IP, open router ports, or assume a private LAN address is reachable from the internet.
- The account service must never receive chat text, images, audio, backup files, recovery phrases, private keys or OAuth tokens.

## Backup and recovery

- Preserve authenticated encrypted backup format and existing compatibility.
- Local backup export/import remains supported.
- Google Drive backup is limited to the app's `drive.appdata` area and requires owner-controlled OAuth configuration.
- Device identity private keys are not exported in backups; restored users must re-pair the new device identity.

## Background behavior

- A foreground service may keep the direct listener alive when the user enables receiving.
- Incoming-call alerts are separate from the quiet service notification.
- The microphone foreground-service type is enabled only after a call is accepted.
- Message notifications show sender identity only, not message contents.
- Physical-device validation is required for background, screen-off, permission-revocation and battery-management behavior.

## Explicit non-goals without separate approval

- Live SMS provider configuration or paid SMS traffic.
- Paid hosting or production backend deployment.
- Cloud media/message relay, including TURN media relay.
- Automatic router configuration, port forwarding or public-IP discovery.
- Production release signing or publication without owner authorization.
