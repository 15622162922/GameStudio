# GameStudio

[中文](README.md) · [Contributing](CONTRIBUTING.md) · [Architecture and tests](docs/development.md)

GameStudio is a controller-friendly console and in-game sidebar for Android handhelds. It includes per-game controls, hardware monitoring, recording and a plugin system. Hardware features vary by device and available system services. Four editable sample plugins are included.

The 0.9.0 development preview adds [private and public updates](docs/updates.md) via GitHub Releases. The private channel requires a repository-scoped token on your device. The public channel is anonymous and requires a public release. Users on 0.8.3 need one manual upgrade signed by the original developer. The optional frame generation, upscaling and NPU engine package is **not included**.

## Build

Use JDK 21, Android SDK Platform 37.0, Build Tools 36.0.0 and a network connection for the first build. Set `ANDROID_HOME` or configure the SDK location in Android Studio.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

On Windows run `.\gradlew.bat` with the same tasks. The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. Use a disposable Android 15 x86_64 emulator or an arm64 test device. A local debug build cannot replace an installation signed by a different developer.

You can skip the initial permission guide. The in-game shortcut requires the accessibility service to receive key events and identify the foreground app. Recording asks for screen sharing separately.

## First contribution

Try a controller navigation improvement, a [sample plugin](docs/plugins.md), or a [device report](docs/design-and-devices.md). Include test steps, observed behavior and any hardware limits. English and Chinese contributions are welcome.

Project code uses [Apache-2.0](LICENSE). See [third-party notices](THIRD_PARTY.md) and [security reporting](SECURITY.md).
