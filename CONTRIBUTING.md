# 参与 GameStudio

欢迎用中文或英文提交设计、插件、设备报告或代码。先从[路线图](ROADMAP.md)选一个能独立验证的小问题。涉及公开接口、权限、机型行为或大规模重构时，先描述使用场景和兼容影响。

## 三种不需要改宿主的贡献

- **设计**。按[提案示例](docs/design-and-devices.md)提交一个场景的草图和焦点顺序，包含触控、手柄与无权限状态。
- **插件**。跟随[入门练习](docs/plugins.md)修改示例。在测试设备上确认导入、启用和停用。只提交源码，说明新增权限的原因。
- **新机型**。按[能力表](docs/design-and-devices.md)记录实测结果。没有条件验证的功能标记为未测。

## 准备代码变更

1. 从最新 `main` 建分支。一次 PR 解决一个问题。格式化、文件移动和功能变化尽量分开提交。
2. 阅读[代码地图](docs/development.md)，补充能复现问题的测试。避免在构建脚本中写入本机路径、设备序列号、代理或签名配置。
3. 在本地执行以下检查。Windows 下用 `.\gradlew.bat`。只暂存准备提交的文件，脚本会读取 Git 索引。

```sh
git diff --cached --check
python scripts/verify.py
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest
python scripts/verify.py --apk
```

4. 在 PR 中给出复现步骤、改前改后差异、已执行命令与未验证范围。界面变更附去除私人信息的截图或焦点图。构建测试 APK 和实际在设备上运行测试要分别填写。
5. 新增依赖和素材时附来源、版本、许可证与署名要求，更新[第三方清单](THIRD_PARTY.md)。请确认有权按[项目许可证](LICENSE)贡献自有改动。请勿上传调试包、密钥、设备转储或未经许可的厂商文件。

发现安全问题请先读[反馈说明](SECURITY.md)。普通贡献无需发布凭据。
