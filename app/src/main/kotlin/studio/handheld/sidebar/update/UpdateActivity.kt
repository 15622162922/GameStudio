package studio.handheld.sidebar.update

import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import studio.handheld.sidebar.BuildConfig
import studio.handheld.sidebar.R
import studio.handheld.sidebar.console.*

class UpdateActivity : ComponentActivity() {
    private val axes = GamepadAxes()
    private val updates by lazy { UpdateController.get(this) }
    private var allowed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ObsidianTheme { DesignSurface { Screen() } } }
        window.insetsController?.apply {
            hide(WindowInsets.Type.systemBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onResume() {
        super.onResume()
        allowed = packageManager.canRequestPackageInstalls()
        updates.onInstallerReturn(allowed)
    }

    override fun onPause() {
        axes.stop()
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_B || event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (event.action == KeyEvent.ACTION_UP) finish()
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_A) {
            return super.dispatchKeyEvent(KeyEvent(event.action, KeyEvent.KEYCODE_DPAD_CENTER))
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (axes.dispatch(event) { key ->
            window.decorView.requestFocusFromTouch()
            dispatchKeyEvent(axes.keyEvent(key))
            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }) return true
        return super.dispatchGenericMotionEvent(event)
    }

    @Composable
    private fun Screen() {
        val state = updates
        var editing by remember { mutableStateOf(false) }
        val first = remember { FocusRequester() }
        val view = LocalView.current
        LaunchedEffect(Unit) {
            if (view.isInTouchMode) view.requestFocusFromTouch()
            first.requestFocus()
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 38.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.gamestudio_mark), null, Modifier.size(50.dp))
                Spacer(Modifier.width(16.dp))
                TextLine("版本更新", 30, bold = true)
                Spacer(Modifier.weight(1f))
                TextLine("GameStudio   v${BuildConfig.VERSION_NAME}", 16, Muted)
                Spacer(Modifier.width(22.dp))
                CButton("返回", Modifier.height(42.dp).width(96.dp).glass(), onClick = ::finish)
            }
            Spacer(Modifier.height(32.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.width(408.dp).fillMaxHeight().glass().padding(28.dp)) {
                    TextLine("更新渠道", 19, bold = true)
                    Spacer(Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Channel.entries.forEach { mode ->
                            val selected = state.channel == mode
                            val modifier = Modifier.weight(1f).height(48.dp).glass()
                            CButton(mode.title, if (mode == Channel.PRIVATE) modifier.focusRequester(first) else modifier,
                                selected = selected, enabled = !state.busy || selected, tag = "渠道${mode.id}") {
                                state.select(mode)
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    if (state.channel == Channel.PRIVATE) {
                        TextLine(if (state.authorized) "本机已保存令牌" else "等待本机授权", 16, Cyan)
                        Hint("仅授权 GameStudio 仓库的内容读取权限。令牌加密保存在本机，可随时移除。")
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CButton(if (state.authorized) "更换令牌" else "设置令牌",
                                Modifier.height(44.dp).glass(), enabled = !state.busy) { editing = true }
                            if (state.authorized) CButton("移除授权", Modifier.height(44.dp).glass(),
                                enabled = !state.busy) { state.setAuthorization(null) }
                        }
                    } else {
                        TextLine("匿名访问", 16, Cyan)
                        Hint("仅访问公开的 GitHub Releases。此渠道不会使用已保存的令牌。仓库仍为私有时，请切回私有渠道。")
                    }
                    Spacer(Modifier.weight(1f))
                    HorizontalDivider(color = Color(0xff283341))
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextLine("启动时检查", 16)
                        Spacer(Modifier.weight(1f))
                        CButton(if (state.automatic) "已开启" else "已关闭",
                            Modifier.width(92.dp).height(38.dp).glass(), selected = state.automatic, tag = "自动检查") {
                            state.setAutomaticCheck(!state.automatic)
                        }
                    }
                    Hint("每个渠道每 24 小时最多自动检查一次。发现新版本时在控制台提示。")
                }
                Column(Modifier.weight(1f).fillMaxHeight().glass().padding(32.dp)) {
                    val info = state.update
                    TextLine("GitHub Releases   /   ${state.channel.title}渠道", 15, Cyan)
                    Spacer(Modifier.height(18.dp))
                    TextLine(if (info == null) "当前版本  ${BuildConfig.VERSION_NAME}" else "新版本  ${info.versionName}",
                        28, bold = true)
                    val time = if (state.lastSuccess == 0L) "暂无记录"
                        else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(state.lastSuccess))
                    Hint("上次检查成功   $time")
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                        if (info != null) {
                            val size = String.format(Locale.ROOT, "%.2f MiB", info.bytes / 1048576.0)
                            TextLine("更新说明    ·    $size    ·    ${info.abi}", 16, bold = true)
                            Hint(info.notes.ifBlank { "此版本未提供详细说明。" })
                        } else {
                            Hint("检查更新后可查看版本说明和下载大小。安装前会验证来源与应用签名，并由 Android 请求确认。")
                        }
                    }
                    if (state.progress >= 0) {
                        LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                    }
                    val status = when {
                        state.progress >= 0 -> if (state.progress == 100) "正在校验安装包" else "正在下载  ${state.progress}%"
                        else -> state.message.ifBlank {
                            if (state.canCheck) "可手动检查新版本" else "请先设置只读令牌"
                        }
                    }
                    Text(status, color = Cyan, fontSize = 16.sp, lineHeight = 23.sp, modifier = Modifier.testTag("更新状态"))
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val button = Modifier.height(48.dp).glass()
                        CButton("检查更新", button, selected = info == null, enabled = state.canCheck && !state.busy,
                            onClick = state::check)
                        when {
                            state.progress >= 0 -> CButton("取消下载", button, onClick = state::cancel)
                            state.ready -> CButton(if (allowed) "安装更新" else "允许安装此来源", button,
                                selected = true, enabled = !state.busy) { state.install(this@UpdateActivity) }
                            info != null -> {
                                CButton("下载更新", button, selected = true, enabled = !state.busy, onClick = state::download)
                                CButton("跳过此版", button, enabled = !state.busy, onClick = state::skip)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            TextLine("A  选择      B  返回      方向键  移动焦点", 14, Muted)
        }
        if (editing) TokenDialog({ editing = false }) {
            state.setAuthorization(it)
            editing = false
        }
    }
}

@Composable
private fun Hint(value: String) {
    Text(value, color = Muted, fontSize = 16.sp, lineHeight = 24.sp,
        modifier = Modifier.padding(top = 10.dp, bottom = 18.dp))
}

@Composable
private fun TokenDialog(close: () -> Unit, save: (String) -> Unit) {
    // Deliberately excluded from saved instance state. No prefill from the credential vault.
    var input by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = close,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text("私有渠道授权") },
        text = {
            Column {
                Text("在 GitHub 创建仅限 GameStudio 的精细化令牌，Contents 选择 Read-only。", color = Muted)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = input, onValueChange = { input = it.take(256) },
                    singleLine = true, label = { Text("GitHub 只读令牌") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("更新令牌")
                )
            }
        },
        confirmButton = { TextButton(onClick = { save(input) }, enabled = input.isNotBlank()) { Text("加密保存") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } }
    )
}
