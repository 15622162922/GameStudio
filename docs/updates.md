# 安装与版本更新

## 给掌机用户

[下载最新 GameStudio.apk](https://github.com/15622162922/GameStudio/releases/latest/download/GameStudio.apk) · [查看全部正式发布](https://github.com/15622162922/GameStudio/releases) · [1.0.0 更新说明](releases/1.0.0.md)

需要 Android 12 或以上版本和 arm64-v8a。只需安装 APK。另一份附件 `update.json` 供更新器验证来源与版本，用户无需打开。

| 当前安装 | 操作 |
| --- | --- |
| 第一次安装 | 在掌机浏览器下载 APK，按系统提示确认安装。 |
| 0.8.3 或本项目旧内测版 | 停止录屏、补帧和超分，先用浏览器下载正式 APK 并手动覆盖一次。升级前备份重要数据。 |
| 已安装公开正式版 | 打开控制台顶部下载图标，选择「检查更新」→「下载更新」。校验完成后按需允许此来源，再选择「安装更新」，在 Android 系统界面确认。 |
| 开发者自行签名的版本 | 使用原签名继续开发或在另一台设备测试官方安装包。遇到签名冲突时请保留原安装，避免丢失应用数据。 |

1.0.0 正式版内部版本号为 `100002`，高于同名的内部测试构建。正式版更换了签名证书，使用 Android 签名轮换记录关联项目旧测试证书。旧更新器只信任安装时的证书，首次迁移请走系统安装界面。完成迁移后，使用正式签名的后续更新可直接在应用内下载。不要强制降级。

公开版仅匿名访问 GitHub。旧内测版保存的更新凭据在首次初始化新版更新器时从本机移除。若曾创建专用令牌，请在 [GitHub 设置](https://github.com/settings/personal-access-tokens)撤销，删除本机副本不会撤销远端授权。

### 检查频率和异常处理

- 正式版默认开启启动检查，每 24 小时最多自动尝试一次。可随时关闭。手动检查没有此间隔。调试构建默认关闭自动检查。
- 只查最新的正式 Release。草稿、预发布、单独推送的提交和标签不会触发提示。跳过版本会关闭该版本的提示，仍可手动下载。
- 可取消下载，再次下载会从头开始。离线时仍可使用本地功能。访问受限时请稍后重试或通过浏览器进入发布页。
- 安装前会校验清单签名、仓库 ID、渠道、附件名称、版本、ABI、大小、哈希和 APK 签名。校验失败请停止安装，通过[安全反馈](../SECURITY.md)报告。更新只覆盖主程序，插件独立管理。

## 核对安装包

正式签名证书的 SHA-256 为 `6b1685e94067e99ced17d1acb23a7add2c3a98ce2057d1d210497bf75f2ae024`。它用于识别签名者。每次构建的 APK 文件另有一个 SHA-256，见对应 Release 正文。

```sh
apksigner verify --verbose --print-certs GameStudio.apk
```

使用 Android SDK Build Tools 36.0.0 的 `apksigner`，核对当前签名证书。查看轮换历史时可见旧的内测证书。有关轮换参数见 [Android apksigner 文档](https://developer.android.com/tools/apksigner)。

## 维护者发布流程

1. 在[构建配置](../app/build.gradle.kts)中使用三段数字版本名并提高 versionCode。版本号应超过上次正式版及计划支持迁移的测试构建。撰写 `docs/releases/<版本>.md`，控制在 4000 字符以内。
2. 执行[贡献检查](../CONTRIBUTING.md)和相应模拟器回归。核对依赖与第三方许可，确认用于发布的提交已通过 CI。使用干净的工作树构建 `./gradlew :app:assembleRelease :app:lintRelease`。保留该提交的哈希。
3. 在仓库之外保管专用私钥、密码和签名轮换记录。使用 JDK 21、Python 3.10+ 和 Android Build Tools 36.0.0。为 `GS_KEYSTORE`、`GS_ALIAS`、`GS_LINEAGE` 设置密钥库路径、别名和轮换文件路径。下面是 1.0.0 的 PowerShell 命令。工具从终端读取密码，或由受控的密钥管理器仅向打包进程注入 `GS_STORE_PASS` 和 `GS_KEY_PASS`。

```powershell
python scripts/prepare_update.py --apk app/build/outputs/apk/release/app-release-unsigned.apk --build-tools "$env:ANDROID_HOME/build-tools/36.0.0" --keystore "$env:GS_KEYSTORE" --alias "$env:GS_ALIAS" --lineage "$env:GS_LINEAGE" --notes docs/releases/1.0.0.md --out build/distribution/1.0.0
```

4. 输出目录必须尚不存在。[打包脚本](../scripts/prepare_update.py)验证 APK、正式证书和版本，并通过[签名工具](../scripts/SignManifest.java)为清单原文签名。只上传同一次输出的 `GameStudio.apk` 与 `update.json`。不要发布测试包、密钥库、签名配置或内部记录。
5. 为同一提交创建标签，例如 `v1.0.0`。先建 Release 草稿，附版本说明、兼容条件和 APK 文件哈希。上传两个附件并复核名称、长度与摘要。发布为正式 Latest，随后匿名检查[最新发布接口](https://docs.github.com/en/rest/releases/releases#get-the-latest-release)与[附件下载](https://docs.github.com/en/rest/releases/assets#get-a-release-asset)。核对下载结果和本地产物。
6. 在隔离设备验证升级、用户数据保留和取消安装。失败时保留已安装版本，停止有问题的分发，以新的标签和更高版本号发布修复。不要覆盖已发布的附件。

### 派生项目和离线测试

派生项目应使用自己的应用标识、仓库、签名和下载链接，同步修改 [UpdatePolicy](../app/src/main/kotlin/studio/handheld/sidebar/update/UpdatePolicy.kt) 和打包脚本里的仓库 ID、包名与证书摘要。首次建立独立签名时不继承本项目的签名历史。

[UpdateExerciseTest](../app/src/deviceTest/kotlin/studio/handheld/sidebar/update/UpdateExerciseTest.kt) 只用于隔离模拟器。用开发密钥给高版本 x86_64 测试 APK 打包，使用 `--test-only --abi x86_64`，省略正式轮换文件。把同一次生成的两个附件放入应用缓存的 `update-exercise/`，按[测试指南](development.md)构建专用测试包并单独运行该用例。它模拟 GitHub 响应，验证错误标签、截断、取消、重新下载和本机安装前校验。
