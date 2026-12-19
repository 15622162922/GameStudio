# 第一次修改插件

用[快捷预设](../samples/plugins/community.quick/manifest.json)做一次只改文字的练习。这个示例只有一份清单，不需要编译 Android 应用。准备已安装基础版的测试环境和 Python 3。

1. 在仓库根目录打开 `samples/plugins/community.quick/manifest.json`，将顶层的 `"name": "快捷预设"` 改为 `"name": "我的快捷预设"`。保留 `pluginId` 以测试原位替换，保存为 UTF-8。
2. 在仓库根目录运行下面的命令。Linux 或 macOS 可以用 `python3`。

```sh
python -m zipfile -c community.quick.hplugin samples/plugins/community.quick/manifest.json
python -m zipfile -l community.quick.hplugin
```

3. 清单应位于 ZIP 根目录。把生成的文件复制到测试系统，打开「插件中心 → 导入包」，选择文件。若提示替换，请核对插件 ID，确认后选择「导入更新」。
4. 在「社区」中找到「我的快捷预设」。启用后检查卡片，再停用，确认卡片消失。示例的「安静模式」会尝试把亮度设为 35%、音量设为 20%，本次无需执行。可以重新导入原始清单打成的包来恢复。

## 从示例到独立插件

| 字段 | 用途 |
| --- | --- |
| `pluginId` | 同 ID 导入会替换已有包。新建插件请使用自己的唯一 ID，例如 `community.demo_quick`。以小写字母开头，只用小写字母、数字、点、下划线和连字符，长度 3 至 81。保留 `official.` 前缀给宿主。 |
| `apiVersion` 与 `runtime.kind` | 示例使用协议 1 和声明式运行方式 `declarative`。 |
| `permissions` | 只声明实际使用的能力。宿主会检查调用权限，系统级操作仍需用户授权。 |
| `controls` | 定义控件 ID 和动作。示例的 `quiet` 引用两项系统能力。 |
| `consoleCards` 与 `sidebarItems` | 按控件 ID 将同一功能放到控制台和侧栏。检查全部引用与焦点顺序。 |

社区 ZIP 最多 256 个条目，解压后单文件最多 4 MiB，合计最多 16 MiB。不放入 DEX 或原生库。详见[运行时校验](../app/src/main/kotlin/studio/handheld/sidebar/plugins/PackageRuntime.kt)与[导入界面](../app/src/main/kotlin/studio/handheld/sidebar/plugins/PackageViews.kt)。

## 修改仓库内置的四个示例

在[示例目录](../samples/plugins/)修改源码，执行 `./gradlew :app:packageExamples`，Windows 用 `.\gradlew.bat :app:packageExamples`。产物位于 `app/build/generated/examples/plugins/`。带脚本或网页的插件要保留资源相对路径，不能只打包清单。执行 `./gradlew :app:assembleDebug` 后运行 `python scripts/verify.py --apk`，检查内置包与示例文件的一致性。提交源码即可。
