<img src="app/src/main/res/drawable-nodpi/gamestudio_mark.png" width="76" alt="GameStudio 图标">

# GameStudio

**用手柄管理 Android 掌机，在游戏中随时呼出侧栏。**

[下载最新 APK](https://github.com/15622162922/GameStudio/releases/latest/download/GameStudio.apk) · [版本记录](https://github.com/15622162922/GameStudio/releases) · [参与开发](CONTRIBUTING.md) · [插件入门](docs/plugins.md) · [English](README.en.md)

![Odin 3 Portal 上的 GameStudio 总览，显示帧率上限、风扇、亮度和音量](docs/images/overview.png)

*Odin 3 Portal 实机界面。截图设备另装了画面强化插件。公开安装包包含控制台、侧栏和四个社区示例，页面会随设备能力和已启用插件变化。*

## 安装与第一次使用

1. 在 **Android 12 或以上的 arm64-v8a 设备** 上下载 [GameStudio.apk](https://github.com/15622162922/GameStudio/releases/latest/download/GameStudio.apk)，按系统提示安装。需要时只为实际使用的安装来源授权。
2. 打开总览。用 **L1 / R1** 切换页面，方向键移动焦点，**A** 确认，**B** 返回。触屏也可以直接操作。选择「管理」即可把第四个快捷项换成插件控件。
3. 要在游戏中使用侧栏，打开顶部权限入口，按引导开启 GameStudio 无障碍服务。看到「侧栏已连接」后，先在总览点「呼出侧栏」。适配的手柄可长按返回键约 0.6 秒。只浏览控制台可以跳过授权。
4. 后续更新点顶部下载图标，选择「检查更新」。直接从 GitHub Releases 下载，无需 GitHub 账号或令牌。安装由 Android 确认。

从内测版迁移时，先看[安装、签名与更新说明](docs/updates.md)。旧版用户需手动安装一次正式 APK。出现签名冲突时请保留现有安装和数据。

## 玩游戏时能做什么

| 想做的事 | 操作入口 | 使用条件 |
| --- | --- | --- |
| 调整游戏配置 | 顶部作用域选择全局或当前应用，在性能调节页配置帧率上限 | 实际限帧依赖设备通道。CPU、GPU 频率与功耗上限为预览 |
| 减少风扇噪声 | 在散热控制里选择原厂、手动或曲线 | 需要兼容的风扇控制接口 |
| 查看帧时间和温度 | 在性能监控里选指标和位置，点「查看效果」 | 支持六个位置、全透明背景和三档缩放。缺少数据时显示横线 |
| 配置按键与灯效 | 打开外设与按键，按需设置映射、宏、灯效和震动 | 依赖机型、固件和权限 |
| 录一段游戏 | 侧栏启停录制，顶部录像按钮打开参数和录像库 | 开始屏幕共享前需系统确认 |
| 扩展侧栏 | 在插件中心导入插件，管理卡片和槽位 | 只安装可信来源的插件，启用前检查它能执行的动作 |

画面强化需要单独的兼容引擎。仓库与官方 APK 均不分发该引擎、模型或厂商驱动。基础功能可独立构建。设备差异与验证方法见[机型适配指南](docs/design-and-devices.md)。

## 和我们一起开发

| 你想参与的方向 | 可以从这里开始 |
| --- | --- |
| 交互设计 | 画出一个侧栏操作的焦点顺序，标出触控切回手柄和按 B 返回的位置。[提交设计](https://github.com/15622162922/GameStudio/issues/new?template=design.md) |
| 插件 | 跟着[第一个插件练习](docs/plugins.md)修改快捷预设。仅需 Python，无需编译 Android。 |
| 机型适配 | 提交[设备报告](https://github.com/15622162922/GameStudio/issues/new?template=device.md)，分别记录能显示、能执行、能读回的功能。 |
| Android 开发 | 从[代码地图与测试](docs/development.md)定位入口，按[贡献规范](CONTRIBUTING.md)准备改动。 |

### 从源码运行

准备 JDK 21、Android SDK Platform 37.0 和 Build Tools 36.0.0，配置 `ANDROID_HOME`。在克隆后的仓库根目录执行以下命令。Windows 使用 `.\gradlew.bat` 替代 `./gradlew`。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

产物在 `app/build/outputs/apk/debug/app-debug.apk`。建议安装到独立的 Android 15 x86_64 模拟器。调试包使用开发签名，不能直接覆盖正式版。

[开发路线](ROADMAP.md) · [报告问题](https://github.com/15622162922/GameStudio/issues/new?template=bug.md) · [安全反馈](SECURITY.md) · [Apache-2.0](LICENSE) · [第三方许可](THIRD_PARTY.md)
