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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        setContent { ObsidianTheme { DesignSurface { StudioSky(); Screen() } } }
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

    // Activity's public dispatch hook. AndroidX marks its compatibility override as restricted.
    @android.annotation.SuppressLint("RestrictedApi")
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
                    TextLine("公开发行版", 21, bold = true)
                    Spacer(Modifier.height(20.dp))
                    TextLine("GitHub Releases", 17, Cyan)
                    Hint("直接获取 GameStudio 的最新正式版，无需登录 GitHub。")
                    HorizontalDivider(color = Color(0xff344660))
                    Spacer(Modifier.height(20.dp))
                    TextLine("安装前检查", 17, bold = true)
                    Hint("请先停止录屏、超分和补帧。安装前会校验清单签名、安装包摘要和应用签名。")
                    Spacer(Modifier.weight(1f))
                    HorizontalDivider(color = Color(0xff283341))
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextLine("启动时检查", 16)
                        Spacer(Modifier.weight(1f))
                        CButton(if (state.automatic) "已开启" else "已关闭",
                            Modifier.width(92.dp).height(38.dp).glass().focusRequester(first), selected = state.automatic, tag = "自动检查") {
                            state.setAutomaticCheck(!state.automatic)
                        }
                    }
                    Hint("每 24 小时最多自动检查一次。发现新版本时在控制台提示。")
                }
                Column(Modifier.weight(1f).fillMaxHeight().glass().padding(32.dp)) {
                    val info = state.update
                    TextLine("GameStudio   /   正式版", 15, Cyan)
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
                            Hint("检查更新后可以查看版本说明和下载大小。下载完成后，由你在 Android 安装页面确认。")
                        }
                    }
                    if (state.progress >= 0) {
                        LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                    }
                    val status = when {
                        state.progress >= 0 -> if (state.progress == 100) "正在校验安装包" else "正在下载  ${state.progress}%"
                        else -> state.message.ifBlank {
                            "可手动检查新版本"
                        }
                    }
                    Text(status, color = Cyan, fontSize = 16.sp, lineHeight = 23.sp, modifier = Modifier.testTag("更新状态"))
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val button = Modifier.height(48.dp).glass()
                        CButton("检查更新", button, selected = info == null, enabled = !state.busy,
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
    }
}

@Composable
private fun Hint(value: String) {
    Text(value, color = Muted, fontSize = 16.sp, lineHeight = 24.sp,
        modifier = Modifier.padding(top = 10.dp, bottom = 18.dp))
}
