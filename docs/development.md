# Android 开发规范与测试

## 先找到改动入口

| 任务 | 从这里读起 | 主要约定 |
| --- | --- | --- |
| 启动、授权、手柄焦点 | [ConsoleActivity](../app/src/main/kotlin/studio/handheld/sidebar/console/ConsoleActivity.kt)、[导航状态](../app/src/main/kotlin/studio/handheld/sidebar/console/NavigationSession.kt)、[权限状态](../app/src/main/kotlin/studio/handheld/sidebar/console/ConsoleAccess.kt) | 从系统设置返回后复查，区分已开启与已连接。 |
| 游戏内侧栏 | [SidebarService](../app/src/main/java/studio/handheld/sidebar/SidebarService.java)、[侧栏 UI](../app/src/main/kotlin/studio/handheld/sidebar/console/SidebarContent.kt) | 预览不需要启用系统服务。侧栏关闭时归还焦点。 |
| 设备能力 | [DeviceAdapter](../app/src/main/java/studio/handheld/sidebar/DeviceAdapter.java)、[CoreHardware](../app/src/main/kotlin/studio/handheld/sidebar/plugins/CoreHardware.kt) | 分清能力、授权、连接和实测读回。 |
| 插件 | [PackageRuntime](../app/src/main/kotlin/studio/handheld/sidebar/plugins/PackageRuntime.kt)、[EnginePacks](../app/src/main/kotlin/studio/handheld/sidebar/plugins/EnginePacks.kt) | 社区包与允许的官方原生包分开校验。 |
| 录屏及画面共享 | [SharedCapture](../app/src/main/java/studio/handheld/sidebar/SharedCapture.java)、[RecorderService](../app/src/main/java/studio/handheld/sidebar/RecorderService.java) | 新会话需要用户确认，停止一个消费者不能误停其他消费者。 |
| 主程序更新 | [更新状态](../app/src/main/kotlin/studio/handheld/sidebar/update/UpdateController.kt)、[下载](../app/src/main/kotlin/studio/handheld/sidebar/update/GitHubUpdates.kt)、[校验](../app/src/main/kotlin/studio/handheld/sidebar/update/VerifiedUpdate.kt) | 匿名访问正式 Release。清单和 APK 校验均需通过后才进入安装流程。 |

## 代码约定

- 使用 UTF-8、四个空格缩进和仓库的换行规则。新 Compose 页面使用 Kotlin。改动既有 Java 模块时沿用本文件结构。避免在功能 PR 中批量重排其他文件。
- Compose 负责显示状态与派发操作。设备读写、下载和文件校验放到对应控制器或能力实现，阻塞工作移出主线程。离开界面时释放监听、计时器与临时输入状态。
- 页面注册见 [PageRegistry](../app/src/main/kotlin/studio/handheld/sidebar/plugins/PageRegistry.kt)。通过稳定 ID 导航，旧数字路由仅供兼容。新增入口需定义首个焦点、B 返回位置、肩键切换和弹层行为。检查服务未连接与插件缺失两种状态。
- 修改控制台与侧栏共用设置时，使用相同的配置键和取值范围。预览值、请求值、实测结果分别标明。能力不可用时给出明确原因并禁止误触发。
- 设备差异集中到适配层，测试通用设备的降级行为。可选引擎或私有文件缺失时，基础工程仍应能从干净的克隆构建。不要把硬件操作、安装或发布作为普通构建的副作用。
- 纯逻辑测试放在 [test](../app/src/test/)，界面与进程交互测试放在 [androidTest](../app/src/androidTest/)，需要改变系统设置的测试放在 [deviceTest](../app/src/deviceTest/)。用例恢复自己改过的状态，避免依赖执行顺序。

## 构建

从[首页](../README.md)准备开发环境。使用 JDK 21、Python 3.10+、Git 和 Android SDK。命令行安装 SDK 时选择 `platforms;android-37.0` 与 `build-tools;36.0.0`。项目使用 Gradle Wrapper 9.8.2 和单一 app 模块。首次构建会从 Google Maven、Maven Central 和 Gradle 仓库取依赖。代理设置留在用户环境。无需复制其他人的 SDK、密钥或引擎包。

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
