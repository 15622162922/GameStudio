package studio.handheld.sidebar.console

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun ConsoleDialogs(openSidebar: () -> Unit, access: ConsoleAccess, showPanel: () -> Unit) {
    val s = LocalStore.current
    val d = s.dialog ?: return
    fun dismiss(){
        if(d=="service")access.dismiss()
        s.dialog=null
    }
    val title =
        when (d) {
            "quick" -> "常用控制"
            "hudPreview" -> "监控预览"
            "channel" -> "USB 辅助通道"
            "curve" -> "风扇曲线"
            "restore" -> "恢复默认组合？"
            "path" -> "保存路径"
            "library" -> "录像库"
            "import" -> "导入示例插件"
            "lock" -> "三连击解锁"
            "service" -> "侧栏与权限"
            else -> "侧栏外观"
        }
    val canvasDensity = LocalDensity.current
    Dialog(::dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val session=remember{NavigationSession()}
        CompositionLocalProvider(LocalDensity provides canvasDensity,LocalNavigation provides session) {
            val dialogView = LocalView.current
            DisposableEffect(dialogView) {
                val dispose = bindWindowAxes(dialogView,session)
                onDispose { session.finish();dispose() }
            }
            Column(
                Modifier.onPreviewKeyEvent { e ->
                        if(e.nativeKeyEvent.duplicateAction())true else if (e.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BUTTON_A) {
                            val key = e.nativeKeyEvent
                            dialogView.dispatchKeyEvent(
                                android.view.KeyEvent(
                                    key.downTime,
                                    key.eventTime,
                                    key.action,
                                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                                    key.repeatCount,
                                )
                            )
                            true
                        } else false
                    }
                    .onKeyEvent { e ->
                        if (
                            e.type == KeyEventType.KeyDown &&
                                e.nativeKeyEvent.keyCode in
                                    listOf(
                                        android.view.KeyEvent.KEYCODE_ESCAPE,
                                        android.view.KeyEvent.KEYCODE_BACK,
                                        android.view.KeyEvent.KEYCODE_BUTTON_B,
                                    )
                        ) {
                            dismiss()
                            true
                        } else false
                    }
                    .width(if(d=="hudPreview")1200.dp else if(d=="service") 930.dp else if(d=="library") 700.dp else if (d == "curve") 590.dp else 505.dp)
                    .heightIn(max = 650.dp)
                    .glass()
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextLine(title, 22)
                    Spacer(Modifier.weight(1f))
                    CButton(icon = "close", tag = "关闭弹窗",onClick=::dismiss)
                }
                Spacer(Modifier.height(20.dp))
                when (d) {
                    "quick" -> QuickChoices()
                    "hudPreview" -> HudPreview(Modifier.fillMaxWidth().height(485.dp))
                    "channel" -> {
                        TextLine(s.channelText,18,Cyan)
                        TextLine("通过 USB 连接掌机，在电脑工程目录运行：",14,Muted)
                        TextLine("./activate-usb.ps1",16)
                        TextLine("重启后需重新激活。未连接时不执行风扇、限帧和网络切换。",14,Muted)
                        TextLine(s.currentApp,14,Muted)
                        CButton("重新检测",Modifier.fillMaxWidth().glass()){s.refresh()}
                        TextLine(s.message,13,Muted)
                    }
                    "curve" -> CurveEditor { s.dialog = null }
                    "restore" -> {
                        ControlRow("侧栏") { TextLine("官方侧栏") }
                        ControlRow("HUD") { TextLine("标准") }
                        ControlRow("锁屏") { TextLine("关闭") }
                        Spacer(Modifier.height(20.dp))
                        CButton("恢复默认", Modifier.align(Alignment.End), selected = true) {
                            s.restore()
                        }
                    }
                    "path" -> {
                        var draft by remember { mutableStateOf(s.text("savePath")) }
                        EditField(draft, { draft = it })
                        Spacer(Modifier.height(20.dp))
                        CButton(
                            "保存",
                            Modifier.align(Alignment.End),
                            selected = true,
                            enabled = draft.isNotBlank(),
                        ) {
                            s.set("savePath", draft)
                            s.dialog = null
                        }
                    }
                    "library" -> {
                        var deleteUri by remember { mutableStateOf<String?>(null) }
                        if(s.recordings.isEmpty())TextLine("暂无录像",16,Muted)
                        s.recordings.forEach { r ->
                            Column(Modifier.fillMaxWidth().glass().padding(14.dp)) {
                                TextLine(r.optString("name"),16)
                                TextLine("${r.optInt("width")} × ${r.optInt("height")} · ${clockTime((r.optLong("durationMs")/1000).toInt())} · ${"%.1f".format(r.optLong("sizeBytes")/1e6)} MB",13,Muted)
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                    CButton("播放",Modifier.weight(1f).height(40.dp).glass(),icon="play",tag="播放 ${r.optString("name")}"){s.invoke("recorder","openFile",studio.handheld.sidebar.plugins.obj("uri" to r.optString("uri")))}
                                    if(deleteUri==r.optString("uri")){
                                        CButton("确认删除",Modifier.weight(1f).height(40.dp).glass()){s.invoke("recorder","deleteFile",studio.handheld.sidebar.plugins.obj("uri" to deleteUri));deleteUri=null}
                                        CButton("取消",Modifier.height(40.dp).glass()){deleteUri=null}
                                    }else CButton("删除",Modifier.weight(1f).height(40.dp).glass(),tag="删除 ${r.optString("name")}"){deleteUri=r.optString("uri")}
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                    "import" -> {
                        TextLine("轻格侧栏 · 本地演示包", 18)
                        Spacer(Modifier.height(24.dp))
                        CButton("导入示例", Modifier.align(Alignment.End), selected = true) {
                            s.enabled["grid"] = true
                            s.dialog = null
                        }
                    }
                    "lock" -> {
                        var count by remember { mutableIntStateOf(0) }
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            Glyph("lock", size = 47)
                            TextLine("$count / 3", 36)
                            CButton("按 A 解锁", selected = true) {
                                if (count == 2) s.dialog = null else count++
                            }
                        }
                    }
                    "service" -> AccessContent(access,::dismiss,openSidebar,showPanel)
                    else -> {
                        Row(
                            Modifier.fillMaxWidth().height(70.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Glyph("sidebar", size = 30)
                            TextLine("黑曜石精密", 18)
                            Badge("官方")
                        }
                        ControlRow("默认页") {
                            SelectSetting("侧栏默认页", "sideDefault", s.sidePages, Modifier.weight(1f))
                        }
                        ControlRow("行高") {
                            SelectSetting(
                                "侧栏行高",
                                "sideDensity",
                                listOf("标准", "紧凑"),
                                Modifier.weight(1f),
                            )
                        }
                        CButton("预览", Modifier.align(Alignment.End), selected = true) {
                            s.dialog = null
                            openSidebar()
                        }
                    }
                }
                if(d!="service"){
                    Spacer(Modifier.height(18.dp))
                    TextLine("A / Enter 选择     B / Esc 返回",11,Dim,Modifier.align(Alignment.CenterHorizontally))
                }
            }
        }
    }
}

@Composable
fun EditField(value: String, change: (String) -> Unit) {
    val store = LocalStore.current
    DisposableEffect(Unit) { onDispose { store.textEditing = false } }
    BasicTextField(
        value,
        change,
        Modifier.fillMaxWidth()
            .onFocusChanged { store.textEditing = it.isFocused }
            .background(Color(0xff091320))
            .padding(12.dp),
        singleLine = true,
        textStyle = TextStyle(color = Ink, fontSize = 14.sp),
    )
}
