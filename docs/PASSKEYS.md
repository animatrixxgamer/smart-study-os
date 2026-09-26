# Passkeys — why they aren't wired yet, and how to add them

**Status: not implemented (deliberately).** Firebase Authentication has **no passkey
sign-in for Android** as of this writing — its native providers are Google, email/password,
phone, and federated OIDC/SAML. Real passkey support therefore needs two things the app
does not yet have:

1. **A WebAuthn backend.** A passkey ceremony is: server issues a challenge → device signs
   it with the private key → server verifies the signature and stores the public key.
   That means new Ktor endpoints (`POST /v1/auth/passkey/options`,
   `POST /v1/auth/passkey/verify`), credential storage (one row per device-bound key) and
   session-token issuance on success.
2. **A real relying-party domain.** Passkeys are bound to an RP ID (a domain you own, e.g.
   `smartstudy.app`), with a `/.well-known/assetlinks.json` on that domain declaring the
   app's signing certificate. Since Play's app signing key is managed by Google, the
   statement must list the **Play App Signing key**, not the upload key.

## Android client steps (when the backend exists)

- Keep Credential Manager (already integrated for Google): add a
  `CreatePublicKeyCredential` request for registration and a
  `GetPublicKeyCredential` request for sign-in.
- Device support: passkeys work on Android 9+ via Google Play Services; the JSON builders
  are AndroidX (`androidx.credentials:credentials`), already a dependency.
- On successful sign-in, trade the WebAuthn assertion for the app's own session tokens via
  the same `AuthTokenStore` the Google exchange already populates — no downstream changes.

## What was shipped instead, and why it matters more

The actual reported pain — **"rotating the screen logs me out"** — was a real bug in the
auth gate, now fixed: the gate used to mirror Firebase's in-memory session, which briefly
reports `currentUser == null` while the activity is being recreated. It is now driven by
the persisted profile (`AccountStore`), so rotation, process death and restore never sign
the student out; only an explicit sign-out or account deletion does.
