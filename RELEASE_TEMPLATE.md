# Lumen 2.0 Release Checklist

Lumen 2.0.0 uses version code 16. Publish the universal APK and the arm64-v8a, armeabi-v7a, x86_64 and x86 APKs with their Gradle filenames and a SHA-256 `checksum.txt`. This checklist is for a maintainer-approved release, not an automated publishing workflow. Keep Lumen 1.x on `master`.

## Build And Signing

- [ ] Record the commit, version name, and version code. Run the debug build, JVM tests, Android Lint, and connected instrumentation tests; report their results separately.
- [ ] Verify that the production APK uses `com.lumen.audio` and a version code greater than every deployed 1.x build it is expected to replace. Debug APKs use `com.lumen.audio.debug` and are not upgrades.
- [ ] Build `:app:assembleRelease` with the existing production signing key. Use the ignored `local.properties` keys `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`, or the environment variables `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_ALIAS_PASSWORD`. Never commit the key or credentials.
- [ ] Use `apksigner verify --print-certs` on every intended APK. Compare its signer with a distributed Lumen 1.x APK. Verify the per-ABI and universal outputs and record SHA-256 checksums.

## Upgrade And Playback

- [ ] With explicit approval, install the matching production APK over a populated Lumen 1.x installation on a disposable test device, without clearing storage or uninstalling. The same package ID, compatible signing identity, and higher version code are required.
- [ ] Check the v9 library database upgrade, including saved tracks, playlists, favorites, listening history, and the existing download folders. Check settings and restored queue position. A passing Room migration test alone does not establish in-place upgrade compatibility.
- [ ] Verify local playback, rapid skips and transport controls, lyrics, artwork, and downloads. Verify supported online playback separately with authorized fixtures. Check audio output and haptics on a physical device.
- [ ] Record known limitations, device and Android versions, and any unverified checks in the release notes. Do not publish or enable updates until explicitly approved.
