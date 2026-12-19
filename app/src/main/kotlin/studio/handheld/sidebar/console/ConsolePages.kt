package studio.handheld.sidebar.console

import studio.handheld.sidebar.plugins.CoreHardware
import android.view.KeyEvent as AK
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.*
import kotlin.math.*

@Composable
fun HomePage(openSidebar: () -> Unit) {
    val s = LocalStore.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cw = (maxWidth - 42.dp) / 4
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.height(196.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                GlassPanel(modifier = Modifier.width(cw * 2 + 14.dp).fillMaxHeight()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextLine(s.deviceName, if (s.deviceName.length > 18) 18 else 26,
                            modifier = Modifier.weight(1f).padding(end = 8.dp), bold = true)
                        Badge("性能模式未开放")
                    }
                    TextLine(
                        s.androidVersion + " · " +
                            if (s.serviceReady) "服务就绪"
                            else "服务待连接",
                        13,
                        Muted,
                    )
                    Spacer(Modifier.weight(1f))
                    RgbIndicators(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(14.dp))
                    Segments(
                        "性能预设",
                        listOf("省电", "均衡", "性能"),
                        s.text("preset"),
                        s::preset,
                        enabled = s.liveReady("performance"),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                GlassPanel("电量与功耗", "battery", Modifier.width(cw).fillMaxHeight()) {
                    Spacer(Modifier.height(17.dp))
                    BigNumber(
                        if (s.battery >= 0) s.battery.toString() else "—",
                        "%",
                    )
                    Spacer(Modifier.weight(1f))
                    val power=s.objectValue("batteryDetails").optDouble("batteryPowerW",Double.NaN)
                    TextLine(if(power.isFinite())"%+.1f W · 电池".format(java.util.Locale.ROOT,power)else"— W · 电池", 17, Muted)
                    Spacer(Modifier.height(17.dp))
                    Meter(s.battery.coerceAtLeast(0) / 100f)
                }
                GlassPanel("温控与散热", "fan", Modifier.width(cw).fillMaxHeight()) {
                    Spacer(Modifier.height(17.dp))
                    BigNumber(s.snapshot.temperature, "°C")
                    Spacer(Modifier.weight(1f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextLine(s.snapshot.rpm + " RPM", 17, Muted)
                        Spacer(Modifier.weight(1f))
                        Badge(if (s.snapshot.bridge) "已连接" else "未连接")
                    }
                    Spacer(Modifier.height(17.dp))
                    Meter((s.snapshot.temperature.toFloatOrNull() ?: 0f) / 80)
                }
            }
            Row(Modifier.height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                TextLine("常用控制", 13, Muted)
                Spacer(Modifier.weight(1f))
                CButton("管理", icon = "right") { s.goTo(6) }
            }
            Row(Modifier.height(210.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                GlassPanel("帧率上限", "performance", Modifier.width(cw).fillMaxHeight()) {
                    BigNumber(s.text("fps"), "FPS", 36)
                    Spacer(Modifier.weight(1f))
                    Choice(
                        "fps",
                        listOf("30", "60", "120", "不限"),
                        Modifier.fillMaxWidth().contentEntry(),
                        "首页帧率",
                        s.enabled["performance"] != false,
                    )
                }
                GlassPanel(
                    "风扇",
                    "fan",
                    Modifier.width(cw).fillMaxHeight(),
                    aside = { Badge(if (s.liveReady("fan")) "实时" else "不可用") },
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FanRotor(fanPreviewRpm(s), Modifier.size(43.dp))
                        Column {
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                TextLine(s.snapshot.rpm, 34)
                                TextLine("RPM", 12, Muted)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    SelectSetting(
                        "首页风扇",
                        "fan",
                        listOf("原厂", "手动", "曲线"),
                        Modifier.fillMaxWidth(),
                        s.liveReady("fan"),
                    )
                    Spacer(Modifier.weight(1f))
                    if(s.text("fan")=="手动")RangeControl("首页风扇转速",s.number("fanSpeed"),{s.set("fanSpeed",it.toInt())},Modifier.fillMaxWidth(),30f,50f,1f,enabled=s.liveReady("fan"))
                    else if(s.text("fan")=="曲线")CButton("编辑曲线",Modifier.fillMaxWidth(),icon="right",enabled=s.liveReady("fan")){s.dialog="curve"}
                    else TextLine(when {
                        !s.liveReady("fan") -> "风扇控制不可用"
                        s.objectValue("fan").optBoolean("pending") -> "正在交还原厂"
                        else -> "原厂自动温控"
                    },13,Muted)

                }
                GlassPanel("亮度", "sun", Modifier.width(cw).fillMaxHeight()) {
                    BigNumber(s.text("brightness"), "%", 36)
                    Spacer(Modifier.weight(1f))
                    if(!s.liveReady("brightness") && s.runtime.snapshot("official.core/brightness").optString("availability")=="permissionRequired")
                        CButton("授权调节亮度", Modifier.fillMaxWidth().glass(),icon="brightness",tag="首页亮度"){s.dialog="service"}
                    else RangeControl(
                        "首页亮度",
                        s.number("brightness"),
                        { s.set("brightness", it.toInt()) },
                        enabled = s.liveReady("brightness"),
                        showValue = false,
                    )
                }
                GlassPanel(
                    "UU 加速",
                    "plugins",
                    Modifier.width(cw).fillMaxHeight(),
                    aside = { Badge("示例") },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextLine(if (s.on("uu")) "${nodeLatency(s.text("node"))} ms" else "未加速", 24)
                        Spacer(Modifier.weight(1f))
                        SwitchControl(
                            "首页 UU 加速",
                            s.on("uu"),
                            { s.set("uu", it) },
                            s.enabled["uu"] != false,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextLine(s.text("node"), 12, Muted)
                }
            }
            Spacer(Modifier.height(15.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Glyph("sidebar", size = 18)
                Spacer(Modifier.width(9.dp))
                TextLine("${s.text("sidebarSlot")}  ·  ${s.text("hudPreset")} HUD", 12, Muted)
                Spacer(Modifier.weight(1f))
                CButton("呼出侧栏", icon = "right", onClick = openSidebar)
            }
        }
    }
}

@Composable
fun PerformancePage() {
    val s = LocalStore.current
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        GlassPanel("性能策略", "performance", Modifier.weight(1f).fillMaxHeight()) {
            if (s.enabled["performance"] == false) EmptyPlugin("性能控制")
            else {
                Choice(
                    "strategy",
                    listOf("限帧", "限瓦", "自定义"),
                    Modifier.fillMaxWidth().contentEntry(),
                    "性能策略",
                )
                Spacer(Modifier.height(20.dp))
                when (s.text("strategy")) {
                    "限帧" -> {
                        TextLine("配置上限 · 非实测帧率", 14, Muted)
                        Spacer(Modifier.height(18.dp))
                        BigNumber(s.text("fps"), "FPS", 66)
                        Spacer(Modifier.height(22.dp))
                        Choice(
                            "fps",
                            listOf("30", "60", "120", "不限"),
                            Modifier.fillMaxWidth(),
                            "目标帧率",
                        )
                        Spacer(Modifier.height(32.dp))
                        TextLine("性能模式 · 原厂接口未开放", 13, Muted)
                        Spacer(Modifier.height(12.dp))
                        Segments(
                            "性能预设",
                            listOf("省电", "均衡", "性能"),
                            s.text("preset"),
                            s::preset,
                        enabled = s.liveReady("performance"),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.weight(1f))
                        TextLine(if(!s.independent)"全局默认 ${s.text("fps")}${if(s.text("fps")=="不限")""else" FPS"} · 进入游戏自动应用"else if(s.objectValue("fps").optString("status")=="configurationReadback")"配置已回读 · 实测 ${s.metricValues[0]}"else s.objectValue("fps").optString("error","等待配置下发"),12,Muted)
                    }
                    "限瓦" -> {
                        TextLine("功耗上限 · 预览", 14, Muted)
                        Spacer(Modifier.height(16.dp))
                        BigNumber(s.text("power"), "W", 66)
                        RangeControl(
                            "功耗上限 · 预览",
                            s.number("power"),
                            { s.set("power", it.toInt()) },
                            Modifier.fillMaxWidth(),
                            5f,
                            25f,
                            1f,
                            "W",
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(8, 12, 15, 20).forEach { n ->
                                CButton(
                                    "${n}W",
                                    Modifier.weight(1f),
                                    s.number("power").toInt() == n,
                                ) {
                                    s.set("power", n)
                                }
                            }
                        }
                        Spacer(Modifier.height(32.dp))
                        TextLine("帧率上限", 13, Muted)
                        Spacer(Modifier.height(12.dp))
                        Choice(
                            "fps",
                            listOf("30", "60", "120", "不限"),
                            Modifier.fillMaxWidth(),
                            "帧率上限",
                        )
                    }
                    else -> {
                        ControlRow("帧率上限", height = 65) {
                            Choice(
                                "fps",
                                listOf("30", "60", "120", "不限"),
                                Modifier.weight(1f),
                                "帧率上限",
                            )
                        }
                        RangeRow("功耗 · 预览", "power", 5f, 25f, 1f, "W", height = 65)
                        ControlRow("CPU 小核 · 预览", height = 65) {
                            SelectSetting(
                                "CPU 小核簇",
                                "cpu0",
                                listOf("自动", "1.2 GHz", "1.8 GHz", "2.4 GHz"),
                                Modifier.weight(1f),
                            )
                        }
                        ControlRow("CPU 大核 · 预览", height = 65) {
                            SelectSetting(
                                "CPU 大核簇",
                                "cpu6",
                                listOf("自动", "1.8 GHz", "2.4 GHz", "3.3 GHz"),
                                Modifier.weight(1f),
                            )
                        }
                        ControlRow("GPU 频率 · 预览", height = 65) {
                            SelectSetting(
                                "GPU 频率",
                                "gpu",
                                listOf("自动", "400 MHz", "700 MHz", "900 MHz"),
                                Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
        GlassPanel("散热与风扇", "fan", Modifier.weight(1f).fillMaxHeight(), aside = { Badge(if(s.liveReady("fan")) "可调 · 30–50%" else "不可用") }) {
            if (s.enabled["fan"] == false) EmptyPlugin("风扇控制")
            else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    FanRotor(fanPreviewRpm(s), Modifier.size(62.dp))
                    Column(Modifier.weight(1f)) {
                        BigNumber(s.snapshot.rpm, "RPM", 34)
                        TextLine("芯片 ${s.snapshot.temperature}°C", 13, Muted)
                    }
                    if (!s.snapshot.bridge) CButton("连接指引"){s.dialog="channel"}
                }
                Spacer(Modifier.height(12.dp))
                Choice("fan", listOf("原厂", "手动", "曲线"), Modifier.fillMaxWidth(), "风扇模式",s.liveReady("fan"))
                Spacer(Modifier.height(14.dp))
                when (s.text("fan")) {
                    "原厂" -> {
                        Column(
                            Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.Start,
                        ) {
                            FanRotor(fanPreviewRpm(s), Modifier.size(90.dp))
                            Spacer(Modifier.height(17.dp))
                            TextLine("原厂控制", 23)
                            Spacer(Modifier.height(20.dp))
                            TextLine("芯片温度 ${s.snapshot.temperature}°C", 13, Muted)
                        }
                        Meter((s.snapshot.temperature.toFloatOrNull() ?: 0f) / 80)
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TextLine("30°", 11, Dim)
                            TextLine("80°", 11, Dim)
                        }
                    }
                    "手动" -> {
                        Spacer(Modifier.height(35.dp))
                        BigNumber(s.text("fanSpeed"), "%", 64)
                        Spacer(Modifier.height(28.dp))
                        RangeControl(
                            "手动风扇",
                            s.number("fanSpeed"),
                            { s.set("fanSpeed", it.toInt()) },
                            Modifier.fillMaxWidth(),
                            30f,
                            50f,
                            5f,
                        )
                    }
                    else -> CurveEditor()
                }
            }
        }
    }
}

@Composable
fun CurveEditor(onDone: (() -> Unit)? = null) {
    val s = LocalStore.current
    val original =
        s.text("curve").split(',').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 5 }
            ?: listOf(30, 35, 40, 45, 50)
    var draft by remember(s.text("curve")) { mutableStateOf(original) }
    var index by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(onDone!=null) }
    val session=LocalNavigation.current
    val owner=remember{Any()}
    DisposableEffect(session,editing){
        if(editing)session?.start(owner,Adjustment.Curve){editing=false;draft=original}
        onDispose{session?.finish(owner)}
    }
    val requests = remember { List(5) { FocusRequester() } }
    LaunchedEffect(Unit) { if (onDone != null) requests[0].requestFocus() }
    fun apply() {
        s.applyCurve(draft)
        editing=false
        onDone?.invoke()
    }
    fun change(delta: Int) {
        draft = draft.mapIndexed { i, v ->
            if (i == index)
                (v + delta).coerceIn(draft.getOrElse(i - 1) { 30 }, draft.getOrElse(i + 1) { 50 })
            else v
        }
    }
    Canvas(Modifier.fillMaxWidth().height(116.dp).testTag("五点风扇曲线")) {
        val left = 15.dp.toPx()
        val width = size.width - 2 * left
        fun point(i: Int) =
            Offset(
                left + width * i / 4,
                size.height - 12.dp.toPx() - (size.height - 24.dp.toPx()) * (draft[i]-25) / 30,
            )
        (0..2).forEach {
            drawLine(
                Edge,
                Offset(left, size.height * it / 2),
                Offset(size.width - left, size.height * it / 2),
            )
        }
        for (i in 0..3) drawLine(Cyan, point(i), point(i + 1), 2.dp.toPx())
        draft.forEachIndexed { i, _ ->
            if (i == index) drawCircle(Cyan.copy(.14f), 12.dp.toPx(), point(i))
            drawCircle(Cyan, if (i == index) 5.dp.toPx() else 3.dp.toPx(), point(i))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        draft.forEachIndexed { i, v ->
            Column(
                Modifier.weight(1f)
                    .columnNode(id="曲线点$i",hint="编辑")
                    .focusRequester(requests[i])
                    .onFocusChanged { if (it.isFocused) index = i }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) false
                        else if(!editing && e.nativeKeyEvent.keyCode in listOf(AK.KEYCODE_ENTER,AK.KEYCODE_DPAD_CENTER,AK.KEYCODE_BUTTON_A)){editing=true;true}
                        else if(!editing)false
                        else
                            when (e.nativeKeyEvent.keyCode) {
                                AK.KEYCODE_DPAD_LEFT -> {
                                    requests[(i - 1).coerceAtLeast(0)].requestFocus()
                                    true
                                }
                                AK.KEYCODE_DPAD_RIGHT -> {
                                    requests[(i + 1).coerceAtMost(4)].requestFocus()
                                    true
                                }
                                AK.KEYCODE_BUTTON_X -> {
                                    draft = listOf(30, 35, 40, 45, 50)
                                    true
                                }
                                AK.KEYCODE_DPAD_UP -> {
                                    change(5)
                                    true
                                }
                                AK.KEYCODE_DPAD_DOWN -> {
                                    change(-5)
                                    true
                                }
                                AK.KEYCODE_ENTER,
                                AK.KEYCODE_BUTTON_A,
                                AK.KEYCODE_DPAD_CENTER -> {
                                    apply()
                                    true
                                }
                                AK.KEYCODE_BACK,
                                AK.KEYCODE_BUTTON_B,
                                AK.KEYCODE_ESCAPE -> {
                                    draft = original
                                    editing=false
                                    onDone?.invoke()
                                    true
                                }
                                else -> false
                            }
                    }
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .height(59.dp)
                        .testTag("曲线点$i")
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (index == i) Color(0xff203747) else Color(0xff080c12))
                        .border(
                            if (index == i) 1.5.dp else 1.dp,
                            if (index == i) Cyan else Edge,
                            RoundedCornerShape(7.dp),
                        )
                        .clickable {
                            index = i
                            requests[i].requestFocus()
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    TextLine("${40+i*10}°C", 13, Muted)
                    TextLine("$v%", 16, Ink, bold = true)
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CButton("−") { change(-5) }
        CButton("+") { change(5) }
        Spacer(Modifier.weight(1f))
        CButton("重置") { draft = listOf(30, 35, 40, 45, 50) }
        CButton("应用", selected = true, enabled=s.liveReady("fan"), onClick = ::apply)
    }
    Spacer(Modifier.height(7.dp))
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PadHint("方向", "选点 / 调速", true)
        PadHint("X", "重置", true)
        if (draft != original) Badge("未应用")
    }
}

@Composable
fun HudPreview(modifier: Modifier = Modifier) {
    val s = LocalStore.current
    Box(
        modifier
            .clip(RoundedCornerShape(7.dp))
            .background(Color(0xff080f17))
            .border(1.dp, Edge, RoundedCornerShape(7.dp))
    ) {
        Canvas(Modifier.fillMaxSize()) {
            for (x in 0..20) drawLine(
                Edge.copy(.025f),
                Offset(size.width * x / 20, 0f),
                Offset(size.width * x / 20, size.height),
            )
            for (y in 0..12) drawLine(
                Edge.copy(.025f),
                Offset(0f, size.height * y / 12),
                Offset(size.width, size.height * y / 12),
            )
        }
        if (s.text("hudPreset") == "关闭" || s.metrics.isEmpty())
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Glyph("screen", size = 38, color = Dim)
                TextLine("1920 × 1080", 11, Dim)
            }
        if (s.text("hudPreset") != "关闭" && s.metrics.isNotEmpty()) {
            val alignment =
                when (s.text("hudPosition")) {
                    "顶部" -> Alignment.TopCenter
                    "底部" -> Alignment.BottomCenter
                    "右上" -> Alignment.TopEnd
                    "左下" -> Alignment.BottomStart
                    "右下" -> Alignment.BottomEnd
                    else -> Alignment.TopStart
                }
            val f =
                when (s.text("hudScale")) {
                    "小" -> 12
                    "大" -> 16
                    else -> 15
                }
            val box =
                Modifier.align(alignment)
                    .background(
                        Color(0xff050b10).copy(s.number("hudOpacity") / 100),
                        RoundedCornerShape(4.dp),
                    )
                    .padding(horizontal=4.dp,vertical=2.dp)
            if (s.text("hudLayout") == "纵向块")
                Row(box, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    s.metrics.sorted().chunked(7).forEach { group ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            group.forEach { i ->
                                Row(
                                    Modifier.width(205.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    TextLine(
                                        metricNames[i]
                                            .replace("游戏帧率 FPS", "FPS")
                                            .replace("帧时间曲线", "帧时间"),
                                        f,
                                        Muted,
                                    )
                                    TextLine(s.metricValues[i], f, Cyan)
                                }
                                if (i == 1) FrameTimeTrace(Modifier.width(205.dp).height(15.dp))
                            }
                        }
                    }
                }
            else
                Row(
                    box.horizontalScroll(rememberScrollState()).testTag("HUD 横向单行"),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    s.metrics.sorted().forEach { i ->
                        Column(Modifier.testTag("HUD指标$i")) {
                            TextLine(s.metricValues[i], f, Cyan)
                            if (i == 1) FrameTimeTrace(Modifier.width(65.dp).height(12.dp))
                        }
                    }
                }
        } else TextLine("HUD 已关闭", 13, Muted, Modifier.align(Alignment.TopStart).padding(15.dp))
    }
}

/** Actual presentation intervals from the shared bus; no synthetic curve. */
@Composable private fun FrameTimeTrace(modifier:Modifier) {
    val s=LocalStore.current
    val trace=s.objectValue("frames").optJSONArray("intervalsMs")
    Canvas(modifier){
        if(trace==null||trace.length()<2)return@Canvas
        val n=minOf(90,trace.length());val path=Path()
        repeat(n){i->val value=trace.optDouble(trace.length()-n+i,0.0).coerceIn(0.0,50.0);val x=size.width*i/(n-1);val y=size.height*(1-value.toFloat()/50);if(i==0)path.moveTo(x,y)else path.lineTo(x,y)}
        drawPath(path,Cyan,style=Stroke(1.2.dp.toPx()))
    }
}

@Composable
fun MonitoringPage() {
    val s = LocalStore.current
    if (s.enabled["hud"] == false) {
        EmptyPlugin("性能监控")
        return
    }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        GlassPanel(
            "实时 HUD",
            "monitor",
            Modifier.weight(1.22f).fillMaxHeight(),
            aside = { Badge(if(s.objectValue("hud").optBoolean("running"))"已显示"else"已关闭") },
        ) {
            Segments(
                "HUD预设",
                listOf("关闭", "极简", "标准", "详细", "自定义"),
                s.text("hudPreset"),
                s::hudPreset,
                Modifier.fillMaxWidth().contentEntry(),
            )
            Spacer(Modifier.height(14.dp))
            HudPreview(Modifier.fillMaxWidth().weight(1f))
            Spacer(Modifier.height(10.dp))
            ControlRow("位置", height = 40) {
                Choice("hudPosition", CoreHardware.hudPositions, Modifier.weight(1f), "HUD位置")
            }
            ControlRow("排布", height = 40) {
                Choice("hudLayout", listOf("横向条", "纵向块"), Modifier.weight(1f), "HUD排布")
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RangeControl(
                    "HUD透明度",
                    s.number("hudOpacity"),
                    { s.set("hudOpacity", it.toInt()) },
                    Modifier.weight(1f),
                    0f,
                    100f,
                )
                Choice("hudScale", listOf("小", "标准", "大"), Modifier.width(180.dp), "HUD缩放")
            }
        }
        GlassPanel(
            "显示指标",
            "settings",
            Modifier.weight(1f).fillMaxHeight(),
            aside = { Badge("${s.metrics.size} / ${s.metricIndices.size}") },
        ) {
            for (pair in s.metricIndices.chunked(2)) {
                Row(
                    Modifier.fillMaxWidth().height(49.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (i in pair) {
                        Row(
                            Modifier.weight(1f).fillMaxHeight(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextLine(
                                metricNames[i]
                                    .replace("游戏帧率 FPS", "帧率 FPS")
                                    .replace("帧时间曲线", "帧时间"),
                                15,
                                Muted,
                                Modifier.weight(1f),
                            )
                            SwitchControl(
                                "显示 ${metricNames[i]}",
                                i in s.metrics,
                                { s.toggleMetric(i) },
                            )
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                CButton("全选") { s.hudPreset("详细") }
                CButton("清空") {
                    s.clearMetrics()
                }
            }
        }
    }
}

fun nodeLatency(node: String) =
    when (node) {
        "香港 02" -> 42
        "东京 01" -> 58
        else -> 28
    }
