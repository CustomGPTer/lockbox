# LockBox security

This page explains how LockBox protects your private photos, videos and files, in plain terms, with pointers to the code so anyone can check it.

## What LockBox protects against

- **Someone picking up your phone.** LockBox opens only with your PIN or password, with optional fingerprint unlock, and can delete everything after a number of wrong tries that you choose.
- **Someone copying the app's files.** Everything in the vault is encrypted, and is useless without your password.
- **Leaks through the system.** Screens are hidden from screenshots and the recent-apps preview, and Android backup is switched off.

It does not protect against a phone that is already compromised, or against someone who knows your password.

## How the vault is encrypted

1. **Your password is stretched with Argon2id** (up to 64 MiB of memory and 3 passes, with a random salt), so every guess is slow (`crypto/Crypto.kt`).
2. **Files are encrypted with AES-256-GCM in streaming chunks** (Google Tink), so large videos play without being decrypted in full first (`crypto/Crypto.kt`, `vault/Store.kt`).
3. **A second lock in the phone's security chip.** The vault key is wrapped again by a key in Android Keystore (StrongBox where the phone has one), so copied files can't be attacked away from your phone (`sec/Security.kt`).

## Permissions and internet

Camera and microphone are used only by LockBox's own camera, and fingerprint is optional. LockBox has internet permission for one thing only: checking torusapps.com's signed catalogue for a newer version. The catalogue's Ed25519 signature is checked before it is trusted, and nothing about you or your vault is sent (`TorusLinks.kt`, `Ed25519Verify.java`). No adverts, trackers or analytics.

## Check the APK matches this code

Every release is checked automatically: the **Verify release** workflow builds LockBox from this source and compares every file inside the published APK with its own build. The only files allowed to differ are the signature files, which only the original signing key can make, and Android's start-up speed hints in `assets/dexopt/`, which the build tools write slightly differently on each machine. You can run the same check yourself with `.github/verify_apk.py`.

## Reporting a problem

If you find a security problem, please email **hello@torusapps.com** with "LockBox security" in the subject, rather than opening a public issue. Reports are read by the developer, and confirmed issues are fixed and credited (with your permission) on torusapps.com.
