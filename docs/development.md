# 代码地图与测试

## 先找到改动入口

| 任务 | 从这里读起 | 主要约定 |
| --- | --- | --- |
| 启动、授权、手柄焦点 | [ConsoleActivity](../app/src/main/kotlin/studio/handheld/sidebar/console/ConsoleActivity.kt)、[导航状态](../app/src/main/kotlin/studio/handheld/sidebar/console/NavigationSession.kt)、[权限状态](../app/src/main/kotlin/studio/handheld/sidebar/console/ConsoleAccess.kt) | 从系统设置返回后复查，区分已开启与已连接。 |
| 游戏内侧栏 | [SidebarService](../app/src/main/java/studio/handheld/sidebar/SidebarService.java)、[侧栏 UI](../app/src/main/kotlin/studio/handheld/sidebar/console/SidebarContent.kt) | 预览不需要启用系统服务。侧栏关闭时归还焦点。 |
| 设备能力 | [DeviceAdapter](../app/src/main/java/studio/handheld/sidebar/DeviceAdapter.java)、[CoreHardware](../app/src/main/kotlin/studio/handheld/sidebar/plugins/CoreHardware.kt) | 分清能力、授权、连接和实测读回。 |
| 插件 | [PackageRuntime](../app/src/main/kotlin/studio/handheld/sidebar/plugins/PackageRuntime.kt)、[EnginePacks](../app/src/main/kotlin/studio/handheld/sidebar/plugins/EnginePacks.kt) | 社区包与允许的官方原生包分开校验。 |
| 录屏及画面共享 | [SharedCapture](../app/src/main/java/studio/handheld/sidebar/SharedCapture.java)、[RecorderService](../app/src/main/java/studio/handheld/sidebar/RecorderService.java) | 新会话需要用户确认，停止一个消费者不能误停其他消费者。 |

## 构建

从[首页](../README.md)准备开发环境。项目使用 Gradle Wrapper 9.8.2 和单一 app 模块。首次构建会从 Google Maven、Maven Central 和 Gradle 仓库取依赖。代理设置留在用户环境。无需复制其他人的 SDK、密钥或引擎包。

1. 运行 `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest`。在 Windows 用 `.\gradlew.bat` 替换 `./gradlew`。
2. 运行 `python scripts/verify.py --apk`，需要 Git 和 Python 3.10 或更高版本。脚本检验 Git 暂存区和构建产物。未暂存的新文件不会进入索引检查。
3. 检查 `app/build/outputs/apk/debug/` 和 `app/build/reports/tests/testDebugUnitTest/`。依赖已缓存后可用 `--offline --rerun-tasks` 强制离线复构。

如果下载中断，检查代理与网络后重跑原命令。若 ONNX 校验失败，核对 Maven 坐标和上游来源，再用 `--refresh-dependencies` 重试。不要为通过检查而替换摘要。调试版使用本机生成的开发签名。Release 构建输出未签名 APK，发布凭据由维护者在仓库之外保管。

## 在模拟器上测试

建议为测试新建无私人数据的 Android 15 x86_64 AVD。初次运行先打开一次 GameStudio，阅读并关闭系统全屏提示。无需开启无障碍、共享屏幕或调整设备电源状态。以下示例中的 `emulator-5554` 请替换为测试实例的序列号。

```sh
adb -s emulator-5554 install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w -e class studio.handheld.sidebar.console.CommunityHostTest,studio.handheld.sidebar.console.AccessFlowTest,studio.handheld.sidebar.console.Stage2AUiTest#toolbarIsGatedAndEveryItemExitsWithDownOrBack studio.handheld.sidebar.test/androidx.test.runner.AndroidJUnitRunner
```

上述选定回归集覆盖插件导入、错误包拒绝、无引擎状态、权限页和方向键。省略 `-e class` 及测试名单可运行默认测试包的全部测试。运行 UI 测试会改变测试应用中的偏好和示例插件状态。

硬件专项用例放在 [deviceTest](../app/src/deviceTest/kotlin/studio/handheld/sidebar/console/)。其中包含系统设置、录屏、输入、停止应用及测试媒体清理等操作，只适合逐项审阅后在专用测试环境运行。需要编译它们时显式传入 `-PwithDeviceTests=true`。输出位于 `app/build/device-tests/`，与日常构建隔离。贡献检查不会自动执行这些用例。
