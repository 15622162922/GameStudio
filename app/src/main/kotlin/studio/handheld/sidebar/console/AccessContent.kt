package studio.handheld.sidebar.console

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import studio.handheld.sidebar.R

@Composable
internal fun AccessContent(access:ConsoleAccess, dismiss:()->Unit, preview:()->Unit, showPanel:()->Unit) {
    val appName=stringResource(R.string.app_name)
    val state=access.state
    val ready=state==AccessState.CONNECTED
    val repair=access.prompt==AccessPrompt.REPAIR
    val focus=remember { FocusRequester() }
    val view=LocalView.current
    LaunchedEffect(Unit) {
        access.refresh()
        withFrameNanos { }
        if(view.isInTouchMode)view.requestFocusFromTouch()
        focus.requestFocus()
    }
    Row(Modifier.fillMaxWidth().height(370.dp),horizontalArrangement=Arrangement.spacedBy(24.dp)){
        Column(Modifier.width(310.dp).fillMaxHeight()
            .background(Color(0xff122432),RoundedCornerShape(10.dp)).padding(20.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Glyph("sidebar",size=28,color=Cyan)
                Spacer(Modifier.weight(1f))
                Badge(when(state){
                    AccessState.CONNECTED->"服务已连接"
                    AccessState.DISCONNECTED->"已开启 · 未连接"
                    AccessState.OFF->"无障碍未开启"
                },ready)
            }
            Spacer(Modifier.height(20.dp))
            TextLine(when {
                ready -> "侧栏已就绪"
                repair || state==AccessState.DISCONNECTED -> "恢复游戏内侧栏"
                else -> "在游戏中呼出侧栏"
            },22,bold=true)
            Spacer(Modifier.height(10.dp))
            Text(when(state){
                AccessState.CONNECTED -> "长按手柄返回键 0.6 秒呼出侧栏。按 Home 回到桌面即可，无需保持控制台页面打开。"
                AccessState.DISCONNECTED -> "系统开关已打开，侧栏尚未连接。稍等片刻，仍未连接时请在无障碍设置中关闭再开启「$appName」。"
                AccessState.OFF -> if(repair) "侧栏连接已断开。请在系统无障碍设置中重新开启「$appName」，再返回这里确认。"
                    else "在无障碍设置中开启「$appName」，回到这里确认连接。长按手柄返回键 0.6 秒即可呼出。"
            },color=Ink,fontSize=15.sp,lineHeight=22.sp)
            Spacer(Modifier.height(12.dp))
            Text("服务接收按键并识别前台应用，用于快捷键和游戏配置。不读取窗口内容，可在系统设置中停用。",
                color=Muted,fontSize=14.sp,lineHeight=20.sp)
            Spacer(Modifier.weight(1f))
            CButton(if(ready)"试用侧栏" else if(state==AccessState.DISCONNECTED)"检查无障碍设置" else "前往启用",
                Modifier.fillMaxWidth().height(42.dp).focusRequester(focus),selected=true,tag="侧栏主操作"){
                if(ready){dismiss();showPanel()}else access.accessibility()
            }
            Spacer(Modifier.height(4.dp))
            CButton(if(ready)"管理或停用服务" else "仅在界面内预览",Modifier.fillMaxWidth().height(36.dp),tag="侧栏次操作"){
                if(ready)access.accessibility() else {dismiss();preview()}
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(),verticalArrangement=Arrangement.SpaceBetween) {
            TextLine("按需设置",16,bold=true)
            AccessRow("app","隐藏最近任务卡片","避免误划强停，从桌面图标可重新进入。",
                if(access.hidden)"已隐藏" else "显示中",access.hidden,if(access.hidden)"恢复显示" else "隐藏"){
                access.applyHidden(!access.hidden)
            }
            AccessRow("battery","电池优化","所有应用 → $appName → 不优化",
                if(access.exempt)"不优化" else "系统管理",access.exempt,"管理",access::battery)
            AccessRow("brightness","修改系统设置","允许控制台和侧栏调节屏幕亮度。",
                if(access.write)"已允许" else "未允许",access.write,if(access.write)"管理" else "去授权",access::brightness)
            AccessRow("video","发送通知","在通知栏显示录屏、补帧和超分的停止按钮。",
                if(access.notify)"已开启" else "未开启",access.notify,if(access.notify)"管理" else "开启",access::notification)
            AccessRow("music","通知使用权","仅供媒体插件控制播放，可读取通知。",
                if(access.media)"已允许" else "未允许",access.media,if(access.media)"管理" else "去授权",access::mediaControl)
        }
    }
    Spacer(Modifier.height(16.dp))
    TextLine(access.message.ifEmpty { "录音和屏幕采集在使用时单独请求。划掉任务可能强停侧栏。" },
        13,if(access.message.isEmpty())Muted else Cyan)
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        CButton(if(!ready && access.prompt!=AccessPrompt.NONE)"稍后设置" else "完成",
            Modifier.width(114.dp).height(40.dp).glass(),selected=ready,tag="权限完成",onClick=dismiss)
        Spacer(Modifier.width(14.dp))
        CButton("重新检测",Modifier.height(40.dp),tag="权限重新检测"){
            access.refresh()
            access.reportCheck()
        }
        Spacer(Modifier.width(25.dp))
        TextLine("A 选择    B 返回",13,Muted)
    }
}

@Composable
private fun AccessRow(icon:String,label:String,hint:String,status:String,ok:Boolean,action:String,click:()->Unit){
    var focused by remember { mutableStateOf(false) }
    val corners=RoundedCornerShape(7.dp)
    Row(Modifier.fillMaxWidth().height(63.dp).testTag("权限$label")
        .background(if(focused)Color(0xff1b3343) else Color.Transparent,corners)
        .border(1.dp,if(focused)Cyan else Color.Transparent,corners)
        .onFocusChanged { focused=it.isFocused }.clickable(onClick=click).padding(horizontal=7.dp),
        verticalAlignment=Alignment.CenterVertically){
        Glyph(icon,size=21,color=if(ok)Cyan else Muted)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)){
            TextLine(label,16,bold=true)
            Spacer(Modifier.height(4.dp))
            TextLine(hint,13,Muted,exactSize=true)
        }
        Badge(status,ok)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.width(82.dp).height(36.dp).glass(),contentAlignment=Alignment.Center) {
            TextLine(action,14,if(focused)Cyan else Ink)
        }
    }
}
