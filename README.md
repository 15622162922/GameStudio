<img src="app/src/main/res/drawable-nodpi/gamestudio_mark.png" width="84" alt="GameStudio">

# GameStudio

[English](README.en.md) · [开发指南](docs/development.md) · [版本更新](docs/updates.md) · [插件入门](docs/plugins.md) · [贡献指南](CONTRIBUTING.md) · [路线图](ROADMAP.md)

GameStudio 是面向 Android 掌机的游戏控制台和侧栏。用手柄浏览设备状态、调整可用的系统选项、管理按键和插件。侧栏能在游戏中显示常用操作，插件还可以贡献卡片或替换侧栏界面。

## 目前能用什么

| 功能 | 条件 |
| --- | --- |
| 控制台、手柄导航、侧栏预览、社区示例 | Android 12 及以上。系统和手柄差异会影响按键映射。 |
| 跨应用呼出侧栏 | 从「侧栏与权限」开启 GameStudio 无障碍服务。确认服务已连接后，在已适配手柄上长按返回键约 0.6 秒。可以随时停用。 |
| 亮度、媒体控制、录屏 | 分别按需授权。录屏需要系统确认屏幕共享。 |
| 风扇、灯效等硬件操作 | 取决于机型适配和可用的设备通道。无需这些能力也能开发通用界面和插件。 |
| 补帧、超分、NPU | 依赖单独的官方画面强化包及兼容硬件。当前仓库不提供该包。 |

**0.9.0 开发预览**。从控制台顶部进入「版本更新」。私有渠道需要本机单独设置 GitHub 只读令牌，公开渠道匿名检查。当前项目处于开发阶段，公开渠道需要仓库及对应 Release 公开后才能使用。首次从 0.8.3 更新需手动安装一次同签名 APK。参见[设置方法与发布流程](docs/updates.md)和[本版说明](docs/releases/0.9.0.md)。

## 测试范围

0.8.3 原工程曾在 Odin 3 Portal 上验证控制台和部分硬件功能。本仓的基础版使用 Android 15 x86_64 模拟器做通用功能回归。真实手柄、跨应用侧栏、硬件控制和可选引擎仍需按机型与固件分别验证。

## 首次构建

准备 JDK 21、Android SDK Platform 37.0、Build Tools 36.0.0。设置 `ANDROID_HOME`，或使用 Android Studio 指定 SDK。首次构建需要网络。以下命令在仓库根目录运行。

**Windows PowerShell**

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

**Linux 或 macOS**

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。建议使用全新的 Android 15 x86_64 模拟器，或独立的 arm64 测试机。首次打开可选择「稍后设置」，不授权也能查看控制台。

## 选一个入口参与

- **交互设计**：画一张侧栏草图，标出手柄从哪个控件开始、按 B 回到哪里。参见[设计与机型适配](docs/design-and-devices.md)。
- **插件**：修改[快捷预设](samples/plugins/community.quick/manifest.json)的标题，重新打包后从插件中心导入。插件开发不要求编译整个 Android 项目。
- **设备适配**：先确认通用功能及不可用项，再提交单项适配和实测结果。不要上传整份设备日志。
- **Android 开发**：从[代码地图与测试方法](docs/development.md)开始，提交小范围改动。

自有代码采用 [Apache-2.0](LICENSE)。第三方组件详见[来源与许可](THIRD_PARTY.md)。涉及安全问题请参阅[安全反馈](SECURITY.md)。
