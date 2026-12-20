<p align="center"><img src="screens/lockbox-icon.svg" width="96" height="96" alt="LockBox icon"></p>

<h1 align="center">LockBox</h1>

<p align="center"><b>An encrypted private folder.</b><br>A free Android app. No adverts, no tracking, no internet access.</p>

<p align="center"><a href="https://torusapps.com/lockbox/"><b>Download LockBox APK</b></a> &nbsp;·&nbsp; <a href="https://torusapps.com/apps/">All Torus apps</a> &nbsp;·&nbsp; <a href="https://torusapps.com/lockbox/privacy/">Privacy policy</a></p>

<p align="center"><img src="screens/lockbox-1.webp" width="220" alt="LockBox screen 1"> <img src="screens/lockbox-2.webp" width="220" alt="LockBox screen 2"> <img src="screens/lockbox-3.webp" width="220" alt="LockBox screen 3"></p>

## Open source

LockBox is free and open source under the [GNU GPL version 3](LICENSE), with the additional terms in [NOTICE](NOTICE). Anyone can read the code, check what it does and build it themselves.

- **Source code:** the [`LockBox/`](LockBox/) folder.
- **How it is secured:** [SECURITY.md](SECURITY.md) explains what it protects against and how.
- **Every release is checked:** the [Verify release](../../actions/workflows/verify.yml) workflow builds LockBox from this code and confirms the published APK matches it file for file (apart from its signature).
- **Forks are welcome,** but they must keep the credit "Based on LockBox by Jonathan Jackson – torusapps.com" in their About screen, use their own name and icon, and stay under GPL-3.0.
- **Questions and ideas:** [Torus Apps community](https://github.com/CustomGPTer/torus-community/discussions).

### Build it yourself

JDK 21 and the Android SDK:

```
cd LockBox
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:assembleRelease
python3 ../.github/verify_apk.py LockBox.apk app/build/outputs/apk/release/app-release-unsigned.apk
```

Without the signing files the build is left unsigned. The last line compares your build with an APK downloaded from torusapps.com or the Releases page.

## About LockBox

LockBox keeps photos, videos, documents, notes and card details in a folder encrypted on your phone. It has no internet permission, so nothing in it can be sent anywhere.

### Keeping

- **Photos, videos, audio and documents:** Any kind of file, each encrypted with AES-256-GCM and its own key. Names, folders, tags and previews are encrypted too.
- **Notes and cards:** Encrypted notes, and cards for logins, bank cards, ID details and Wi-Fi passwords, with hidden values and a clipboard that clears itself.
- **Viewers built in:** Photos, videos, audio, PDFs and text open inside LockBox, decrypted only as you look.
- **Folders, tags and search:** Folders inside folders, tags, favourites, sorting, search, and a recycle bin that keeps deleted files for 30 days.

### Locking

- **Unlock your way:** A PIN of 6 to 12 digits or a password, with fingerprint on top if you want it. LockBox tells you plainly which is strongest.
- **Locks itself:** When the screen turns off and after a chosen time without a touch. A quick-panel tile, a home-screen button, face down or a shake lock it too.
- **Wrong tries are slowed and logged:** After three wrong tries the waits begin and grow, up to 3 hours between tries, and changing the phone's clock or restarting it does not shorten them. Every wrong try is logged with the time. A front-camera photo and delete-everything are optional, and off until you turn them on.
- **Calculator disguise:** LockBox can sit on your home screen as a real, working calculator. Type your PIN and press = to open the vault.

### Read this first

- **Uninstalling LockBox deletes everything in it:** Your files live inside the app and nowhere else. Updating is safe: install the new version over the old one and never uninstall first.
- **Keep a backup file off the phone:** Settings, Back up and restore makes one encrypted file with its own password. The phone's own backup leaves LockBox out on purpose.
- **Nobody can reset your PIN or password:** There is no account and no email reset. Write the 20-character recovery code on paper. Without it, a forgotten PIN means the contents are gone for good.
- **Other copies are not touched:** Copies already in a cloud photo service or the gallery's recycle bin stay there until you delete them yourself.

## Download the LockBox APK

- **Official download:** [torusapps.com/lockbox](https://torusapps.com/lockbox/), with the app's screens, release notes and privacy X-ray.
- **From GitHub:** the APK is attached to each release on the [Releases page](https://github.com/CustomGPTer/lockbox/releases).
- **Needs:** Android 10 or later. **Works on:** phones, tablets, foldables.
- **Updates:** the free [Torus Apps](https://torusapps.com/torusapps/) app installs every Torus app and keeps them up to date.

## Privacy

| Adverts | Trackers | Internet access |
| :---: | :---: | :---: |
| None | None | No |

Full details: [privacy policy](https://torusapps.com/lockbox/privacy/) and [terms of use](https://torusapps.com/lockbox/terms/).

---

LockBox is developed by Jonathan Jackson and is one of the free Android apps at [Torus Apps](https://torusapps.com/), all with no adverts and no tracking. Questions: [hello@torusapps.com](mailto:hello@torusapps.com).

If it's useful to you, you can [buy me a coffee](https://torusapps.com/coffee?from=github). Even one helps, and nothing is ever locked.
