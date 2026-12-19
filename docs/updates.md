# 双渠道更新

从控制台顶部选择「版本更新」。使用手柄时，在左侧第一个导航项按上，再向右移动。更新入口与无障碍、辅助通道、画面强化插件相互独立。

## 首次使用

1. 从可信的维护者渠道取得与原安装签名一致的 `GameStudio.apk`。0.8.3 没有更新器，先手动覆盖安装一次。若系统报告签名冲突，请保留原安装并核对来源。
2. 在「版本更新」选择渠道。切换渠道会清除旧渠道的待安装文件。该操作只改变本机访问方式，不修改仓库可见性。
3. 选择「检查更新」。读完更新说明后选择「下载更新」。下载中可以取消，重新下载从头开始。
4. 校验通过后，按需选择「允许安装此来源」。从系统设置返回，再选择「安装更新」，在 Android 安装界面确认。未允许、取消或安装失败时，仍可在缓存存在期间重试。安装时请先停止录屏、补帧和超分。
5. 更新后重新打开应用，核对当前版本。只下载主程序。插件可继续本地导入。

| 渠道 | 适用范围 | 授权 |
| --- | --- | --- |
| 私有，默认 | 项目成员测试 | 仅向 GitHub API 发送本机令牌。未授权时不自动发起请求。 |
| 公开 | 仓库与对应发布均已公开 | 全程匿名。即使本机保存了私有令牌也不会使用。 |

两个渠道共用同一仓库的最新正式 Release。每次发布的签名清单只属于一个渠道。仓库转为公开后，维护者需提供公开渠道清单并通知用户切换。两个渠道不会自动互相回退。当前不支持在同一仓库分别跟踪两套并行的最新 Release。

### 设置私有授权

在 [GitHub 的令牌设置](https://github.com/settings/personal-access-tokens) 创建精细化个人访问令牌。选择仓库所有者，Repository access 选 **Only select repositories**，只勾选 GameStudio。Repository permissions 中 **Contents** 选 **Read-only**，保留默认的 Metadata 读取权限。不需要任何写权限。设置适当的到期时间。该权限也可读取仓库源码，只适合可信设备和有权访问项目的人。

在掌机「私有 → 设置令牌」粘贴并加密保存，再手动检查一次。保存成功只代表本机保存完成。不要通过聊天、截图、工单或构建参数传递令牌。使用剪贴板时留意跨设备同步，用完清除。更新器使用 Android Keystore 中的 AES 密钥和 GCM 加密本机令牌，输入对话框禁止截屏。更换令牌后需重新检查。移除本机授权不等于在 GitHub 撤销令牌。

### 更新策略

- 打开控制台时，每个渠道每 24 小时最多自动尝试一次，可关闭。手动检查不受该间隔限制。新版本在顶部提示，不弹出游戏内通知，不自动安装。
- 「跳过此版」只抑制该版本的提示。仍可以手动下载。若缓存被系统清理，请重新检查。
- 只使用 HTTPS。仓库由数字 ID 固定，Release 附件由 GitHub 的附件 ID 定位。跳转只允许指定的 GitHub 附件主机，凭据不随跳转传递。
- 优先验证清单签名，再核对渠道、仓库、包名、版本号、系统、ABI、标签和附件大小。只允许更高的整数版本号。下载后与交给系统安装前均检查 SHA-256、APK 身份、版本和安装签名。
- 访问受限时检查令牌有效期、所选仓库、权限与 GitHub 访问频率。仓库没有正式 Release、仅有草稿或预发布时，不提供更新。离线时已安装功能仍可使用。

## 维护者打包

对照 [GitHub 最新发布接口](https://docs.github.com/en/rest/releases/releases#get-the-latest-release) 和 [附件接口](https://docs.github.com/en/rest/releases/assets#get-a-release-asset)。客户端与[打包工具](../scripts/prepare_update.py)固定使用同一个仓库 ID。派生仓库应同时调整两个位置。

1. 在 [app 构建配置](../app/build.gradle.kts) 提高 versionCode，versionName 使用三段数字。更新[版本说明](releases/0.9.0.md)。运行贡献者检查，再执行 `./gradlew :app:assembleRelease`。
2. 在受控环境准备与当前安装一致的签名密钥。使用 JDK 21、Python 3 和 Android Build Tools 36.0.0。下例在 PowerShell 仓库根目录运行。变量 `GS_KEYSTORE` 和 `GS_ALIAS` 分别指向仓库外的密钥库及对应别名。工具默认交互读取密钥库密码。如果密钥另有密码，使用本地密钥管理器向打包进程注入 `GS_KEY_PASS`。无人值守打包可注入 `GS_STORE_PASS`，不要写入 Git 或普通 CI。

```powershell
python scripts/prepare_update.py --channel private --apk app/build/outputs/apk/release/app-release-unsigned.apk --build-tools "$env:ANDROID_HOME/build-tools/36.0.0" --keystore "$env:GS_KEYSTORE" --alias "$env:GS_ALIAS" --notes docs/releases/0.9.0.md --out build/distribution/0.9.0-private
```

3. 输出目录必须尚不存在。脚本调用 apksigner 签名并验证 APK，提取实际版本、最低系统、ABI 和证书摘要。再由[签名工具](../scripts/SignManifest.java)使用同一密钥为 UTF-8 清单原文签名。封装字段 `payload` 和 `signature` 均为 Base64，算法根据签名证书选择 SHA256withRSA 或 SHA256withECDSA。离线打包不会上传任何文件。
4. 人工核对证书摘要与分发范围。获得发布授权后，以对应提交创建标签 `v0.9.0`，上传同一输出目录中的 `GameStudio.apk` 和 `update.json` 到同一 Release。检查草稿后再发布为 Latest。私有测试使用私有仓库的正式 Release，标记为 prerelease 的条目会被 latest 接口排除。首次公开发布前确认正式签名、旧用户迁移与公开范围。
5. 对照本地摘要复核下载，使用上一版在隔离设备上验证检查、下载、取消及安装。发布有问题时停止分发，再用更高的版本号修复。切勿自动卸载用户现有应用。

## 隔离演练

[UpdateExerciseTest](../app/src/deviceTest/kotlin/studio/handheld/sidebar/update/UpdateExerciseTest.kt) 仅用于一次性模拟器。构建下一版本 x86_64 调试 APK，在两个独立目录中分别用 `--channel private` 和 `--channel public` 加 `--test-only --abi x86_64` 打包，使用和模拟器基线相同的开发密钥。两份清单必须描述相同 APK 与说明。测试产物禁止发布。

将两份清单和对应 APK 放入测试应用私有目录 `cache/update-exercise/`，分别名为 `private.json`、`public.json` 和 `GameStudio.apk`。按[测试说明](development.md)构建专用包，仅运行 `studio.handheld.sidebar.update.UpdateExerciseTest#stagedUpgrade`。用例模拟 GitHub 响应，使用实际签名文件，测试选错渠道、截断、取消和两个渠道的完整下载。最后保留已验证的测试安装包，供重启应用后手动演练系统安装。不要在个人设备上运行。
