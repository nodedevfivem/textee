# TEXTEE

A texting app for Android by NODE Development. It replaces the default messages app: new SMS and MMS arrive in TEXTEE.

- Tabs for Personal, OTP, Banks, Promos and Spam, sorted on the phone
- One-tap OTP copy, scam warnings with dead links, dual SIM, delivery status, quick reply
- No internet permission, no account, no ads

APKs are built by GitHub Actions and posted under Releases. Versions starting with 0 are test builds.

One-time setup: add a repository secret named `KEYSTORE_PASSWORD`. The first build creates the permanent signing key, locked with that password. Without it, builds use a temporary key and cannot update each other.
