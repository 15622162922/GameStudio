<img src="app/src/main/res/drawable-nodpi/gamestudio_mark.png" width="76" alt="GameStudio icon">

# GameStudio

**A controller-first dashboard and in-game sidebar for Android handhelds.**

[Download the latest APK](https://github.com/15622162922/GameStudio/releases/latest/download/GameStudio.apk) · [Releases](https://github.com/15622162922/GameStudio/releases) · [Contribute](CONTRIBUTING.md) · [中文](README.md)

![GameStudio running on an Odin 3 Portal with frame cap, fan, brightness and volume controls](docs/images/overview.png)

*This handheld has an optional graphics plugin installed. The public APK includes the host and four community examples. The available controls depend on the device and enabled plugins.*

## Get started

1. Install [GameStudio.apk](https://github.com/15622162922/GameStudio/releases/latest/download/GameStudio.apk) on **Android 12 or newer, arm64-v8a**. The current interface is in Chinese.
2. Use **L1 / R1** for pages, the D-pad for focus, **A** to confirm and **B** to return. You can also use touch. Choose 管理 on the overview to pin a plugin control to the fourth slot.
3. To use the sidebar over a game, enable the GameStudio accessibility service from the permissions screen. Try 呼出侧栏 from the overview. On supported controllers, hold Back for about 0.6 seconds. Browsing the dashboard requires no accessibility grant.
4. Select the download icon and 检查更新 to check GitHub Releases. No account or token is required. Android asks before installation.

Coming from a preview build? Install the official APK manually once. If Android reports a signature conflict, keep your installation and data. See the [migration and verification guide](docs/updates.md).

## Features and limits

- Select a global or per-app frame cap. Fan modes and temperature curves depend on compatible hardware. The CPU, GPU and power-limit controls are previews.
- Choose monitoring metrics, six positions, three sizes and a transparent background. Missing measurements appear as a dash.
- Configure buttons, macros, lighting and vibration where supported. Open the recording controls from the sidebar and the video library from the toolbar. Screen sharing requires system confirmation.
- Import trusted plugins in the plugin center. The graphics engine, models and vendor drivers are separate and are excluded from the repository and official APK.

## Build and contribute

Use JDK 21, Android SDK Platform 37.0 and Build Tools 36.0.0. Set `ANDROID_HOME`, then run the following from the repository root. On Windows use `.\gradlew.bat` in place of `./gradlew`.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Install `app/build/outputs/apk/debug/app-debug.apk` on a disposable Android 15 x86_64 emulator. Debug builds use a separate signing key.

Issues and contributions are welcome in English or Chinese. Include the device, Android version, input method, expected result, observed behavior and what you tested. Redact personal information. For UI changes, show how focus moves and returns. For new dependencies, include source and license details.

[Development](docs/development.md) · [Build a plugin](docs/plugins.md) · [Device support](docs/design-and-devices.md) · [Roadmap](ROADMAP.md) · [Security](SECURITY.md) · [Apache-2.0](LICENSE) · [Third-party notices](THIRD_PARTY.md)
