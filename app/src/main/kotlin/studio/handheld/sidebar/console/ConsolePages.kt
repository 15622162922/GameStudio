package studio.handheld.sidebar.console

import studio.handheld.sidebar.plugins.*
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
private fun QuickSlot(width:Dp) {
    val s=LocalStore.current
    val pin=s.pinnedCard
    val owner=pin?.substringBefore("/")
    val control=owner?.takeIf{s.runtime.get(it)?.enabled==true}?.let{ id->
        s.runtime.controls(id).firstOrNull{it.optString("controlId")==pin.substringAfter("/")}
    }
    if(owner!=null && control!=null){
        GlassPanel(s.runtime.get(owner)!!.name,"pin",Modifier.width(width).fillMaxHeight()){
            Spacer(Modifier.weight(1f))
            RegisteredControl(s.runtime,owner,control)
            Spacer(Modifier.weight(1f))
        }
    } else GlassPanel("媒体音量","sound",Modifier.width(width).fillMaxHeight()){
        BigNumber(s.text("volume"),"%",36)
        Spacer(Modifier.weight(1f))
        RangeControl("首页音量",s.number("volume"),{s.set("volume",it.toInt())},enabled=s.liveReady("volume"),showValue=false)
    }
}

@Composable
internal fun QuickChoices(){
    val s=LocalStore.current
    fun choose(id:String?) { s.pinCard(id);s.dialog=null }
    TextLine("选择总览第四个快捷项",15,Muted)
    Spacer(Modifier.height(12.dp))
    CButton("媒体音量", Modifier.fillMaxWidth().height(44.dp),selected=s.pinnedCard==null){choose(null)}
    s.runtime.packages.filter{it.enabled}.forEach { p ->
        val controls=s.runtime.controls(p.id).filter{it.has("controlId") && it.optString("label").isNotBlank()}
        if(controls.isNotEmpty()){
            TextLine(p.name,16,Muted,Modifier.padding(top=12.dp,bottom=5.dp))
            controls.forEach{c->
                val id=p.id+"/"+c.getString("controlId")
                CButton(c.getString("label"),Modifier.fillMaxWidth().height(43.dp),selected=s.pinnedCard==id,tag="固定$id"){choose(id)}
            }
        }
    }
}

@Composable
fun HomePage(openSidebar:()->Unit) {
    val s=LocalStore.current
    BoxWithConstraints(Modifier.fillMaxSize()){
        val cw=(maxWidth-42.dp)/4
        Column(Modifier.fillMaxSize().padding(bottom=16.dp)){
            Spacer(Modifier.weight(1.1f))
            Row(verticalAlignment=Alignment.CenterVertically){
                Glyph("input",size=23)
                TextLine(s.androidVersion,17,Ink,Modifier.padding(start=9.dp))
            }
            TextLine(s.deviceName,if(s.deviceName.length>21)39 else 57,bold=true)
            Spacer(Modifier.height(13.dp))
            Row(verticalAlignment=Alignment.CenterVertically){
                Segments("性能预设",listOf("省电","均衡","性能"),s.text("preset"),s::preset,Modifier.width(355.dp),enabled=s.liveReady("performance"))
                if(!s.liveReady("performance"))TextLine("原厂预设不可用",13,Muted,Modifier.padding(start=13.dp))
            }
            Spacer(Modifier.height(17.dp))
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Glyph("power",size=22);TextLine(s.powerLabel(),21,bold=true)
                TextLine("  |  ",16,Dim)
                Glyph("temp",size=22);TextLine(s.snapshot.temperature+"°C",21,bold=true)
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.height(57.dp),verticalAlignment=Alignment.CenterVertically){
                TextLine("常用控制",21,bold=true)
                Spacer(Modifier.weight(1f))
                CButton("呼出侧栏",icon="sidebar",onClick=openSidebar)
                CButton("管理",icon="right"){s.dialog="quick"}
            }
            Row(Modifier.height(211.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)){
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
                QuickSlot(cw)
            }
        }
    }
}

private fun UiStore.powerLabel():String {
    val power=objectValue("batteryDetails").optDouble("batteryPowerW",Double.NaN)
    return if(power.isFinite())"%.1f W".format(java.util.Locale.ROOT,abs(power)) else "— W"
}

@Composable
private fun Readout(number:String,unit:String){
    Row(verticalAlignment=Alignment.CenterVertically) {
        TextLine(number,if(number.length>5)64 else 86, Ink, bold=true, mono=true)
        if(unit.isNotBlank())TextLine(unit,23,Muted,Modifier.padding(start=11.dp,top=39.dp),bold=true)
    }
}

@Composable
fun PerformancePage() {
    val s=LocalStore.current
    if(s.enabled["performance"]==false){ EmptyPlugin("性能控制");return }
    val power=s.text("strategy")=="限瓦"
    val fps=s.text("fps")
    val cap=if(fps=="0")"不限" else fps
    val frames=listOf("30","60","120","不限")
    val frequencies=listOf(
        Triple("CPU 小核簇","cpu0",listOf("自动","1.2 GHz","1.8 GHz","2.4 GHz")),
        Triple("CPU 大核簇","cpu6",listOf("自动","1.8 GHz","2.4 GHz","3.3 GHz")),
        Triple("GPU 频率","gpu",listOf("自动","400 MHz","700 MHz","900 MHz")))
    Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(32.dp),verticalAlignment=Alignment.CenterVertically) {
        GlassPanel(modifier=Modifier.weight(.91f).fillMaxHeight().padding(bottom=16.dp),navigationId="性能策略",plain=true) {
            Spacer(Modifier.weight(1f))
            Segments("性能策略",listOf("限帧","限瓦"),if(power)"限瓦" else "限帧",{s.set("strategy",it)},Modifier.width(188.dp).contentEntry())
            Readout(if(power)s.text("power") else cap,if(power)"W" else if(cap=="不限")"" else "FPS")
            TextLine(if(power)"功耗上限  ·  5 – 25 W  ·  预览" else cap.toIntOrNull()?.takeIf{it>0}?.let{"目标帧间隔    %.2f ms".format(java.util.Locale.ROOT,1000f/it)}?:"帧率上限已解除",16,Muted)
            Spacer(Modifier.height(20.dp))
            if(power)Segments("功耗快捷档",listOf("8 W","12 W","15 W","20 W"),s.text("power")+" W",
                {s.set("power",it.substringBefore(" ").toInt());s.set("customTuning",true)},Modifier.fillMaxWidth())
            else Choice("fps",frames,Modifier.fillMaxWidth(),"目标帧率")
            Spacer(Modifier.height(12.dp))
            TextLine(if(!s.independent)"全局配置  ·  进入游戏时应用帧率上限" else "当前应用  ·  实测 ${s.metricValues[0]}",13,Muted)
            Spacer(Modifier.height(17.dp))
            Row(verticalAlignment=Alignment.CenterVertically) {
                Glyph("temp",size=19)
                TextLine(s.snapshot.temperature+"°C",14)
                CButton(s.snapshot.rpm+" RPM",icon="fan",tag="前往散热控制"){s.openPage("cooling")}
                Glyph("power",size=18)
                TextLine(s.powerLabel(),14)
            }
        }
        GlassPanel("性能预设","settings",Modifier.weight(1.08f).height(499.dp),aside={Badge("频率与功耗预览")}) {
            val manual=s.on("customTuning") || s.text("strategy")=="自定义"
            val supported=s.liveReady("performance")
            Segments("性能预设",listOf("省电","均衡","性能","自定义"),if(manual)"自定义" else if(supported)s.text("preset") else "",{
                if(it=="自定义")s.set("customTuning",true)
                else if(supported)s.preset(it)
                else {android.widget.Toast.makeText(s.runtime.context,"此设备未开放性能模式",android.widget.Toast.LENGTH_SHORT).show()}
            },Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            if(!supported)TextLine("原厂预设不可用，可预览自定义参数",13,Muted)
            if(power)ControlRow("帧率上限",height=55){Choice("fps",frames,Modifier.weight(1f),"帧率上限")}
            Spacer(Modifier.height(15.dp))
            TextLine("功耗上限",17)
            RangeControl("功耗上限 · 预览",s.number("power"),{s.set("power",it.toInt());s.set("customTuning",true)},Modifier.fillMaxWidth(),5f,25f,1f,"W")
            Spacer(Modifier.height(10.dp))
            frequencies.forEach { (name,key,options) ->
                HorizontalDivider(color=Edge)
                Row(Modifier.weight(1f).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Glyph(if(key=="gpu")"screen" else "cpu",size=21)
                    TextLine(name,17,Ink,Modifier.weight(1f).padding(start=10.dp))
                    SelectControl(name,options,s.text(key),{s.set(key,it);s.set("customTuning",true)},Modifier.width(161.dp))
                }
            }
        }
    }
}

@Composable
fun CoolingPage(){
    val s=LocalStore.current
    if(s.enabled["fan"]==false){EmptyPlugin("风扇控制");return}
    val mode=s.text("fan")
    val ready=s.liveReady("fan")
    Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(32.dp),verticalAlignment=Alignment.CenterVertically){
        GlassPanel(modifier=Modifier.weight(.91f).fillMaxHeight().padding(bottom=22.dp),plain=true,navigationId="风扇读数"){
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment=Alignment.CenterVertically){
                FanRotor(fanPreviewRpm(s),Modifier.size(32.dp));Spacer(Modifier.width(9.dp))
                TextLine("风扇转速",19)
            }
            Readout(s.snapshot.rpm,"RPM")
            TextLine("芯片温度    "+s.snapshot.temperature+"°C",18,Muted)
            Spacer(Modifier.height(32.dp))
            Row(verticalAlignment=Alignment.CenterVertically){
                CButton(s.text("fps")+" FPS",icon="performance",tag="前往性能调节"){s.openPage("performance")}
                Glyph("power",size=18);TextLine(s.powerLabel(),15)
            }
        }
        GlassPanel("风扇模式","settings",Modifier.weight(1.08f).height(500.dp),aside={if(!ready)CButton("连接指引",Modifier.contentEntry()){s.dialog="channel"}}){
            Choice("fan",listOf("原厂","手动","曲线"),if(ready)Modifier.fillMaxWidth().contentEntry() else Modifier.fillMaxWidth(),"风扇模式",ready)
            Spacer(Modifier.height(24.dp))
            when(mode){
                "曲线" -> CurveEditor()
                "手动" -> {
                    Spacer(Modifier.weight(1f))
                    TextLine("目标转速",17,Muted)
                    BigNumber(s.text("fanSpeed"),"%",54)
                    RangeControl("手动风扇",s.number("fanSpeed"),{s.set("fanSpeed",it.toInt())},Modifier.fillMaxWidth(),30f,50f,5f,enabled=ready,showValue=false)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){TextLine("30%",14,Muted);TextLine("50%",14,Muted)}
                    Spacer(Modifier.weight(1f))
                }
                else -> {
                    Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                        FanRotor(fanPreviewRpm(s),Modifier.size(98.dp))
                        Spacer(Modifier.height(14.dp))
                        TextLine(if(ready)"原厂自动温控" else "风扇控制不可用",22,bold=true)
                        Spacer(Modifier.height(10.dp))
                        TextLine(if(ready)"由系统根据芯片温度自动调节转速" else "请检查硬件辅助通道",16,Muted)
                    }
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
    Canvas(Modifier.fillMaxWidth().height(if(onDone==null)155.dp else 116.dp).testTag("五点风扇曲线")) {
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
        val area=Path().apply{
            moveTo(left,size.height)
            draft.indices.forEach{lineTo(point(it).x,point(it).y)}
            lineTo(size.width-left,size.height);close()
        }
        drawPath(area,Brush.verticalGradient(listOf(Cyan.copy(.25f),Color.Transparent)))
        drawLine(Cyan.copy(.35f),point(index),Offset(point(index).x,size.height))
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
                    "大" -> 24
                    else -> 16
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
                                    Row {
                                val short=when(i){0->"FPS";1->"帧时";6->"芯片 T";else->metricNames[i].substringBefore(" ")}
                                TextLine("$short ",f,Color.White,exactSize=true)
                                TextLine(s.metricValues[i], f, metricTint(i,s),exactSize=true)
                            }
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
                            TextLine(s.metricValues[i], f, metricTint(i,s),exactSize=true)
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
    val s=LocalStore.current
    if (s.enabled["hud"] == false) {EmptyPlugin("性能监控");return}
    val current=s.text("hudPosition")
    val metrics=s.metrics
    val values=s.metricValues
    Row(Modifier.fillMaxSize().padding(vertical=14.dp),horizontalArrangement=Arrangement.spacedBy(20.dp)){
        GlassPanel("悬浮显示","monitor",Modifier.weight(1f).fillMaxHeight(),plain=true,
            aside={CButton("查看效果",icon="screen",tag="预览监控"){s.dialog="hudPreview"}}){
            Segments("HUD预设",listOf("关闭","极简","标准","详细","自定义"),s.text("hudPreset"),s::hudPreset,
                Modifier.fillMaxWidth().contentEntry())
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().height(90.dp),verticalAlignment=Alignment.CenterVertically){
                TextLine("显示位置",16,Ink,Modifier.width(94.dp))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    CoreHardware.hudPositions.chunked(3).forEach{line->
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            line.forEach{pos->
                                val name=when(pos){"顶部"->"正上";"底部"->"正下";else->pos}
                                CButton(name,Modifier.weight(1f).height(38.dp),selected=pos==current,
                                    tag="HUD位置 $pos"){s.set("hudPosition",pos)}
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color=Edge)
            ControlRow("排布",height=68){Choice("hudLayout",listOf("横向条","纵向块"),Modifier.weight(1f),"HUD排布")}
            HorizontalDivider(color=Edge)
            ControlRow("缩放",height=68){
                val scales=listOf("小","标准","大")
                val names=listOf("小 75%","标准 100%","大 150%")
                Segments("HUD缩放",names,names[scales.indexOf(s.text("hudScale")).coerceAtLeast(0)],
                    {s.set("hudScale",scales[names.indexOf(it)])},Modifier.weight(1f))
            }
            HorizontalDivider(color=Edge)
            ControlRow("透明度",height=62){RangeControl("HUD透明度",s.number("hudOpacity"),{s.set("hudOpacity",it.toInt())},Modifier.weight(1f),0f,100f,5f)}
            HorizontalDivider(color=Edge)
            ControlRow("字体颜色",height=64){Choice("hudColor",listOf("单色","彩色"),Modifier.weight(1f),"HUD字体颜色")}
        }
        GlassPanel("显示指标","settings",Modifier.weight(1.04f).fillMaxHeight(),aside={
            TextLine("${metrics.size} / ${s.metricIndices.size}",14,Muted)
            CButton("全选"){s.hudPreset("详细")};CButton("清空"){s.clearMetrics()}
        }){
            val indices=s.metricIndices
            for((n,pair) in indices.chunked(2).withIndex()){
                if(n>0)HorizontalDivider(color=Edge)
                Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(24.dp)){
                    for(i in pair){
                        Row(Modifier.weight(1f).fillMaxHeight(),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){
                                TextLine(metricNames[i].replace("游戏帧率 FPS","游戏帧率").replace("帧时间曲线","帧时间"),15,Ink)
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    TextLine(values[i],16,if(i in metrics)metricTint(i,s) else Muted,bold=true)
                                    if(i==1)FrameTimeTrace(Modifier.width(55.dp).height(16.dp))
                                }
                            }
                            SwitchControl("显示 ${metricNames[i]}",i in metrics,{s.toggleMetric(i)})
                        }
                    }
                    if(pair.size==1)Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

private fun metricTint(index:Int,s:UiStore)=Color(studio.handheld.sidebar.HudOverlay.readingColor(index,s.text("hudColor")=="彩色"))

fun nodeLatency(node: String) =
    when (node) {
        "香港 02" -> 42
        "东京 01" -> 58
        else -> 28
    }
