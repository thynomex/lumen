# Lumen Next

Lumen Next is the development branch for Lumen 2.0, an Android music player for local libraries and online sources. The `next` branch is based on the public SpatialFlow 1.8.4 source; `master` remains on Lumen 1.x. Lumen Next is not an official SpatialFlow build.

The public build includes local playback, a unified queue, synchronized lyrics, artwork-based themes, and audio effects. Optional online integrations depend on their provider and configuration. Private Muzo modules and credentials are not required to build the app.

## Build From Source

Use JetBrains JDK 21 and the Gradle wrapper. Install Android SDK Platform 37.0, Build Tools 37.0.0, NDK 30.0.15729638, and CMake 3.22.1 through the Android SDK Manager. The app supports Android 7.1 (API 25) and newer.

```powershell
git clone --branch next https://github.com/thynomex/lumen.git
cd lumen
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

On Linux or macOS, use `bash ./gradlew` with the same tasks. Set `ANDROID_HOME` or let Android Studio write `sdk.dir` to the ignored `local.properties` file. Keep optional provider configuration and signing credentials out of version control.

Open the repository root in Android Studio, select the `debug` variant for `app`, and run on an emulator. APKs are in `app/build/outputs/apk/debug/`. The debug package, `com.lumen.audio.debug`, installs separately from production `com.lumen.audio` and does not test a Lumen 1.x upgrade. The Kotlin namespace remains `com.codetrio.spatialflow`.

With a test device or emulator connected, run `.\gradlew.bat :app:connectedDebugAndroidTest` to check Room migration and local playback. The [release checklist](RELEASE_TEMPLATE.md) covers what must be verified separately before distributing a signed upgrade.

## Contributing

Target `next` for Lumen 2 changes. Report bugs in Lumen's issue tracker and use the [security policy](SECURITY.md) for private reports. The Android workflow on `next` builds debug APKs, runs JVM tests, and checks lint without release signing or publishing.

## Credits And License

Based on [SpatialFlow](https://github.com/MythicalSHUB/SpatialFlow) by Shubham Karande, using the public 1.8.4 source at commit 660f61e. The upstream project credits [ArchiveTune](https://github.com/4nx3b/ArchiveTune), [InnerTune](https://github.com/z-huang/InnerTune), [OuterTune](https://github.com/OuterTune/OuterTune), [PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer), and [Material Design 3](https://m3.material.io/).

Source code is licensed under the [Apache License 2.0](LICENSE). See [NOTICE](NOTICE) for upstream attribution and branding terms.
