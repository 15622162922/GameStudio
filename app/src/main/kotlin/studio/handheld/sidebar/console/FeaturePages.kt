package studio.handheld.sidebar.console

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import studio.handheld.sidebar.plugins.*
import androidx.compose.ui.platform.LocalContext

@Composable
fun ExtensionWorkspace(){
    val s=LocalStore.current
    val legacy=s.runtime.consolePages.none { it.def?.optString("category")=="enhancement" }
    Column(Modifier.fillMaxSize()){
        Tabs(listOf("插件卡片","屏幕录制"),s.extensionTab){s.extensionTab=it}
        Spacer(Modifier.height(14.dp))
        Box(Modifier.weight(1f)){
            if(s.extensionTab==1) RecordingWorkspace()
            else RegisteredCards(if(legacy)setOf("extensions","tools","enhancement")else setOf("extensions","tools"),excludeRecording=true)
        }
    }
}

@Composable
fun ContributedPage(page:PageSpec){
    val s=LocalStore.current
    val def=page.def?:return
    val r=s.runtime
    if(page.owner!=EnginePacks.VISUAL){
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
            GlassPanel(page.title,page.icon,Modifier.fillMaxWidth()){
                def.strings("items").forEachIndexed{index,id->
                    Box(if(index==0)Modifier.fillMaxWidth().contentEntry() else Modifier.fillMaxWidth()){
                        CompositionLocalProvider(LocalNodePrefix provides (page.key+"/"+id+"/")){
                            RegisteredControl(r,page.owner,r.control(page.owner,id))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
        return
    }
    Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(16.dp)){
        def.array("panels").objects().forEach { panel->
            GlassPanel(panel.getString("title"),panel.optString("icon","plugins"),
                Modifier.weight(1f).fillMaxHeight(),navigationId=page.key+"/"+panel.getString("id")){
                val fg=s.objectValue("framegen")
                val npu=s.objectValue("npu")
                val hasNpu=npu.optString("policy","NONE")!="NONE"
                val gpu=s.text("compute")=="GPU"
                panel.strings("items").forEach{ item->
                    key(item){when(item){
                        "upscale"->ControlRow("算法",height=52){
                            Choice("upscale",listOf("关闭","SGSR","FSR"),Modifier.weight(1f),"超分辨率",s.liveReady("upscale"))
                        }
                        "sharpen"->RangeRow("锐化","sharpen",enabled=s.liveReady("upscale"),height=50)
                        "inputMode"->{
                            ControlRow("输入模式",height=52){Choice("inputMode",upscaleModes.keys.toList(),Modifier.weight(1f),"超分输入",s.liveReady("upscale"))}
                            when(s.text("inputMode")){
                                "手动"->ControlRow("采集尺寸",height=48){Choice("manualHeight",manualSizes,Modifier.weight(1f),"超分采集尺寸")}
                                "系统降分"->ControlRow("质量档",height=48){Choice("quality",listOf("性能","均衡","画质"),Modifier.weight(1f),"超分质量")}
                            }
                        }
                        "upscaleStatus"->{
                            val up=s.objectValue("upscale")
                            val hint=when {
                                !up.isNull("lastError")->up.optString("status")
                                s.text("inputMode")=="系统降分"&&(!up.optBoolean("enabled")||up.optString("effectiveMode")=="downscalePendingRestart")->"系统降分需手动重开游戏"
                                up.optBoolean("enabled")->up.optString("status")
                                s.text("inputMode")=="手动"->"仅改变采集尺寸 · 游戏分辨率在游戏内调整"
                                else->"自动匹配游戏图层 · 同分辨率仅锐化"
                            }
                            Spacer(Modifier.height(12.dp))
                            TextLine(hint,14,Muted)
                            if(up.optBoolean("enabled")){
                            fun size(field:String)=up.optJSONObject(field)?.let{"${it.optInt("width")} × ${it.optInt("height")}"}?.takeIf{up.optBoolean("enabled")}?:"—"
                            Spacer(Modifier.height(18.dp))
                            ControlRow("采集尺寸",height=42){ TextLine(size("inputSize"),16,Ink) }
                            ControlRow("输出尺寸",height=42){ TextLine(size("outputSize"),16,Ink) }
                            ControlRow("GPU 耗时",height=42){ TextLine(measure(up,"gpuMs"),16,Cyan) }
                            }
                        }
                        "display"->{
                            Spacer(Modifier.weight(1f))
                            val d=s.objectValue("display")
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                                Glyph("screen")
                                TextLine("${d.optInt("widthPx")} × ${d.optInt("heightPx")} · ${d.optDouble("refreshRateHz",0.0).toInt()} Hz",14,Muted)
                            }
                        }
                        "framegen"->ToggleRow("插帧补帧","framegen",s.liveReady("framegen"),height=48)
                        "compute"->if(hasNpu)ControlRow("处理器",height=47){
                            Choice("compute",listOf("GPU","混合","NPU"),Modifier.weight(1f),"补帧处理器",s.on("npu"))
                        }
                        "engine"->if(gpu)ControlRow("引擎",height=47){Choice("engine",listOf("WFG","LSFG"),Modifier.weight(1f),"补帧引擎")}
                        "multiplier"->ControlRow("倍率",height=47){
                            if(gpu)Choice("multiplier",listOf("×2","×4"),Modifier.weight(1f),"补帧倍率")
                            else TextLine(if(s.text("compute")=="混合")"×2 · NPU 估计 / GPU 合成" else "×2 · NPU 估计与合成",15,Cyan)
                        }
                        "npu"->if(hasNpu)NpuControls()
                        "frameStats"->{
                            Spacer(Modifier.weight(1f))
                            val running=fg.optBoolean("running")&&fg.optBoolean("outputReady")&&!fg.optBoolean("paused")
                            val active=if(running&&!fg.isNull("activeCompute"))fg.optString("activeCompute").replace("HYBRID","混合") else "—"
                            val clients=fg.optJSONObject("capture")?.optJSONArray("clients")?.length()?:0
                            val text=when{
                                fg.optString("state")=="running"&&!running->"补帧预热中"
                                !running && fg.optBoolean("computeFallback")->"NPU 未就绪 · 暂用 GPU · 已保留偏好"
                                else->fg.optString("status","未启用")
                            }
                            TextLine(text+(if(clients>1)" · 共用采集 ×$clients" else ""),13,Muted)
                            Spacer(Modifier.height(7.dp))
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                                val metrics=mutableListOf("实际运行" to active,"输入 → 输出" to (measure(fg,"sourceFps","")+" → "+measure(fg,"outputFps","")),"补帧延迟" to measure(fg,"latencyMs"))
                                metrics+=if(gpu)"处理耗时" to measure(fg,"processingMs") else "NPU 推理" to measure(fg,"inferenceMs")
                                metrics.forEach{(label,v)->Column{ TextLine(label,12,Muted);TextLine(v,16,Cyan,bold=true) }}
                            }
                        }
                    }}
                }
            }
        }
    }
}

private fun measure(v:org.json.JSONObject,field:String,unit:String=" ms")=
    v.optDouble(field,Double.NaN).takeIf{it.isFinite() && it>=0}?.let{"%.1f".format(java.util.Locale.ROOT,it)+unit}?:"—"

@Composable
private fun NpuControls(){
    val s=LocalStore.current
    val n=s.objectValue("npu")
    val ctx=LocalContext.current
    val busy=n.optBoolean("probing")
    LaunchedEffect(Unit){studio.handheld.sidebar.FrameCompute.refresh(ctx,true)}
    val manual=n.optJSONObject("driver")?.optString("policy")=="manual"
    Spacer(Modifier.height(8.dp))
    Column(Modifier.fillMaxWidth().glass().padding(horizontal=14.dp,vertical=8.dp)){
        val request=s.on("npuRequest")
        val ready=s.on("npu")
        if(manual){
            ToggleRow("允许使用 NPU","npuRequest",height=39)
            if(request)ToggleRow("开机后恢复请求","restoreNpu",height=39)
        }else TextLine("NPU · 系统管理",15,Ink)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            val waiting=n.optJSONObject("driver")?.optString("presence")=="missing"
            TextLine(n.optString("status"),13,when{ready->Cyan;request&&waiting->Color(0xFFF6C27B);else->Muted},Modifier.weight(1f))
            if(!ready&&!busy)
                CButton("重新检测",Modifier.height(36.dp).glass(),fontSize=13){s.invoke("npu","probe")}
        }
    }
}

@Composable
fun RecordingWorkspace() {
    val s = LocalStore.current
    if (s.enabled["recorder"] == false) {
        EmptyPlugin("屏幕录制")
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(72.dp).glass().padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(25.dp),
        ) {
            CButton(
                if (s.recordBusy) "停止录制" else "开始录制",
                Modifier.width(146.dp).height(42.dp),
                selected = true,
                icon = "record",
            ) {
                s.toggleRecording()
            }
            Column {
                TextLine(clockTime(s.recordSeconds), 24, mono = true)
                TextLine(s.recorder.optString("statusText","待机"), 10, Muted)
            }
            Spacer(Modifier.weight(1f))
            Column(Modifier.width(180.dp)) {
                TextLine("剩余 %.1f GB".format(s.recorder.optDouble("freeStorageGb",0.0)), 13, Muted)
                Spacer(Modifier.height(9.dp))
                Meter(s.recorder.optDouble("usedStorageRatio",0.0).toFloat())
            }
            CButton("录像库 ${s.recorder.optInt("fileCount")}", icon = "right",tag="录像库") { s.invoke("recorder","listFiles");s.dialog = "library" }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            GlassPanel("视频参数", "screen", Modifier.weight(1f).fillMaxHeight()) {
                listOf(
                        Triple("画面来源", "recordSource", if(s.runtime.core.enhancedSourceAvailable() || s.recorder.optString("source")=="强化后")listOf("原始","强化后") else listOf("原始")),
                        Triple("分辨率", "resolution", listOf("720p", "1080p", "原生")),
                        Triple("帧率 FPS", "recordFps", listOf("30", "60", "120")),
                        Triple("码率 Mbps", "bitrate", listOf("8", "16", "24", "40")),
                        Triple("编码", "codec", listOf("H.264", "H.265")),
                    )
                    .forEach { (label, key, options) ->
                        ControlRow(label, height = 48) {
                            Choice(key, options, Modifier.weight(1f), label, options.size>1 && (key=="recordSource" || !s.recordBusy))
                        }
                    }
                val capture = s.recorder.optJSONObject("capture")
                val tap = capture?.optString("recordingTap") ?: "等待首帧"
                TextLine("最高可选 ${s.recorder.optInt("maxSupportedFps").coerceAtMost(120)} FPS" +
                    if (s.recording) " · 正在录入 $tap" else " · 单次授权共享采集",12,Muted)
                TextLine(if (s.recorder.optString("source")=="强化后") "超分 → 补帧 · 暂停时录入原始画面" else "原始画面",12,Dim)
            }
            GlassPanel("音频与控制", "settings", Modifier.weight(1f).fillMaxHeight()) {
                ToggleRow("系统内音", "systemAudio", enabled = !s.recordBusy, height = 39)
                RangeRow("音量", "systemVolume", enabled = s.on("systemAudio"), height = 39)
                ToggleRow("麦克风", "microphone", enabled = !s.recordBusy, height = 39)
                RangeRow("增益", "micGain", enabled = s.on("microphone"), height = 39)
                ToggleRow("录制浮标", "recordFloat", height = 39)
                ControlRow("快捷热键", height = 39) {
                    SelectSetting(
                        "录制热键",
                        "hotkey",
                        listOf("L3 + R3", "SELECT + R3", "关闭"),
                        Modifier.weight(1f),
                    )
                }
                ControlRow("保存路径", height = 39) {
                    TextLine("Movies/Odin",13,Muted)
                }
            }
        }
    }
}

@Composable
fun ExtensionsPage() {
    val s = LocalStore.current
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        GlassPanel(modifier = Modifier.width(236.dp).fillMaxHeight()) {
            listOf("uu" to "UU 加速器", "music" to "音乐控制").forEach { (id, name) ->
                CButton(
                    name,
                    Modifier.fillMaxWidth()
                        .height(75.dp)
                        .then(if (id == "uu") Modifier.contentEntry() else Modifier),
                    s.extension == id,
                    alignStart = true,
                    icon = if (id == "uu") "plugins" else "music",
                ) {
                    s.extension = id
                }
                Spacer(Modifier.height(9.dp))
            }
            Spacer(Modifier.weight(1f))
            CButton("添加插件", Modifier.fillMaxWidth(), icon = "add") { s.goTo(6) }
        }
        if (s.enabled[s.extension] == false)
            Box(Modifier.weight(1f)) { EmptyPlugin(if (s.extension == "uu") "UU 加速器" else "音乐控制") }
        else if (s.extension == "uu") {
            GlassPanel(
                "UU 加速器",
                "plugins",
                Modifier.weight(1f).fillMaxHeight(),
                aside = { Badge("示例") },
            ) {
                TextLine(if (s.on("uu")) "加速中" else "未加速", 13, Muted)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    BigNumber(
                        if (s.on("uu")) nodeLatency(s.text("node")).toString() else "--",
                        "ms",
                        61,
                    )
                    Spacer(Modifier.weight(1f))
                    SwitchControl("UU 加速", s.on("uu"), { s.set("uu", it) })
                }
                Spacer(Modifier.height(22.dp))
                TextLine("加速节点", 11, Dim)
                Spacer(Modifier.height(9.dp))
                listOf("上海 01", "香港 02", "东京 01").forEach { node ->
                    Row(
                        Modifier.fillMaxWidth().height(55.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CButton(
                            node,
                            Modifier.weight(1f).height(49.dp),
                            s.text("node") == node,
                            alignStart = true,
                            icon = "plugins",
                        ) {
                            s.set("node", node)
                        }
                        TextLine(
                            "${nodeLatency(node)} ms",
                            14,
                            Muted,
                            Modifier.width(80.dp).padding(start = 13.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                ControlRow("加速模式") {
                    Choice("accelMode", listOf("智能", "低延迟", "稳定"), Modifier.weight(1f), "加速模式")
                }
            }
        } else {
            val titles = listOf("Dirtmouth", "Greenpath", "City of Tears")
            val durations = listOf(116, 219, 357)
            LaunchedEffect(s.on("music"), s.track) {
                while (s.on("music")) {
                    delay(1000)
                    s.musicPosition = (s.musicPosition + 1) % (durations[s.track] + 1)
                }
            }
            GlassPanel(
                "音乐控制",
                "music",
                Modifier.weight(1f).fillMaxHeight(),
                aside = { Badge("示例") },
            ) {
                Spacer(Modifier.height(25.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(25.dp),
                ) {
                    Box(Modifier.size(110.dp).glass(), contentAlignment = Alignment.Center) {
                        Glyph("music", size = 52, color = Cyan)
                    }
                    Column {
                        TextLine(if (s.on("music")) "正在播放" else "已暂停", 12, Muted)
                        Spacer(Modifier.height(10.dp))
                        TextLine(titles[s.track], 30)
                        Spacer(Modifier.height(9.dp))
                        TextLine("Christopher Larkin", 13, Dim)
                    }
                }
                Spacer(Modifier.height(28.dp))
                RangeControl(
                    "播放进度",
                    s.musicPosition.toFloat(),
                    { s.musicPosition = it.toInt() },
                    Modifier.fillMaxWidth(),
                    0f,
                    durations[s.track].toFloat(),
                    1f,
                    "s",
                    showValue = false,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextLine(clockTime(s.musicPosition), 11, Dim)
                    TextLine(clockTime(durations[s.track]), 11, Dim)
                }
                Spacer(Modifier.height(24.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CButton(icon = "previous", tag = "上一首") {
                        s.track = (s.track + 2) % 3
                        s.musicPosition = 0
                    }
                    Spacer(Modifier.width(26.dp))
                    CButton(
                        icon = if (s.on("music")) "pause" else "play",
                        modifier = Modifier.size(60.dp),
                        selected = true,
                        tag = "播放暂停",
                    ) {
                        s.set("music", !s.on("music"))
                    }
                    Spacer(Modifier.width(26.dp))
                    CButton(icon = "next", tag = "下一首") {
                        s.track = (s.track + 1) % 3
                        s.musicPosition = 0
                    }
                }
                Spacer(Modifier.weight(1f))
                RangeRow("音量", "volume")
            }
        }
    }
}

@Composable
fun PluginsPage(openSidebar: () -> Unit) {
    val s = LocalStore.current
    DisposableEffect(Unit) { onDispose { s.textEditing = false } }
    Column(Modifier.fillMaxSize()) {
        Tabs(listOf("已安装", "槽位绑定"), s.pluginTab) { s.pluginTab = it }
        Spacer(Modifier.height(14.dp))
        if (s.pluginTab == 1) {
            SlotsWorkspace(openSidebar)
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().height(35.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Segments(
                "插件筛选",
                listOf("全部", "官方", "社区", "已启用"),
                s.pluginFilter,
                { s.pluginFilter = it },
                Modifier.width(300.dp),
            )
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.width(200.dp)
                    .height(33.dp)
                    .background(Color(0xff0b1420), RoundedCornerShape(5.dp))
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph("search", size = 17, color = Dim)
                Spacer(Modifier.width(6.dp))
                BasicTextField(
                    s.search,
                    { s.search = it },
                    Modifier.weight(1f).testTag("搜索插件").onFocusChanged {
                        s.textEditing = it.isFocused
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = Ink, fontSize = 15.sp),
                    decorationBox = { inner ->
                        if (s.search.isEmpty()) TextLine("搜索插件", 12, Dim)
                        inner()
                    },
                )
            }
            CButton("本地导入", icon = "add") { s.dialog = "import" }
        }
        Spacer(Modifier.height(14.dp))
        val filtered = plugins.filter {
            (s.search.isEmpty() || it.name.contains(s.search, true)) &&
                when (s.pluginFilter) {
                    "官方" -> it.official
                    "社区" -> !it.official
                    "已启用" -> s.enabled[it.id] == true
                    else -> true
                }
        }
        LazyVerticalGrid(
            GridCells.Fixed(3),
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(2.dp),
        ) {
            items(filtered, key = { it.id }) { item ->
                Column(Modifier.height(127.dp).glass().padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Glyph(if (item.id == "recorder") "record" else item.id, size = 25)
                        Column(Modifier.weight(1f)) {
                            TextLine(item.name, 14)
                            TextLine(
                                "${if(item.official) "官方"else "社区示例"} · ${item.category}",
                                10,
                                Dim,
                            )
                        }
                        SwitchControl(
                            "插件 ${item.name}",
                            s.enabled[item.id] == true,
                            { s.togglePlugin(item.id, it) },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextLine("v0.5.3", 10, Dim)
                        Spacer(Modifier.weight(1f))
                        CButton("设置", icon = "right") { s.pluginPage(item) }
                    }
                }
            }
        }
    }
}

@Composable
fun SlotsWorkspace(openSidebar: () -> Unit) {
    val s = LocalStore.current
    Column(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            GlassPanel("侧栏", "sidebar", Modifier.weight(1f).height(265.dp)) {
                TextLine(s.text("sidebarSlot"), 24, bold = true)
                Spacer(Modifier.height(8.dp))
                TextLine(if (s.text("sidebarSlot") == "未绑定") "○  未绑定" else "●  已选用", 13, Cyan)
                Spacer(Modifier.height(18.dp))
                SelectControl(
                    "侧栏插件",
                    listOf("官方侧栏", "轻格侧栏", "未绑定"),
                    s.text("sidebarSlot"),
                    {
                        s.set("sidebarSlot", it)
                        if (it != "未绑定") s.enabled[if (it == "官方侧栏") "sidebar" else "grid"] = true
                    },
                    Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.weight(1f))
                CButton(
                    "预览侧栏",
                    Modifier.fillMaxWidth().height(40.dp).background(Color(0xff080c12)),
                    icon = "right",
                    onClick = openSidebar,
                )
            }
            GlassPanel("HUD", "monitor", Modifier.weight(1f).height(265.dp)) {
                TextLine(
                    if (s.text("hudPreset") == "关闭") "HUD 已关闭" else s.text("hudPreset") + " HUD",
                    24,
                    bold = true,
                )
                Spacer(Modifier.height(8.dp))
                TextLine(if (s.text("hudPreset") == "关闭") "○  已关闭" else "●  已选用", 13, Cyan)
                Spacer(Modifier.height(18.dp))
                SelectControl(
                    "HUD 槽位",
                    listOf("关闭", "极简", "标准", "详细", "自定义"),
                    s.text("hudPreset"),
                    s::hudPreset,
                    Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.weight(1f))
                CButton(
                    "预览与编辑",
                    Modifier.fillMaxWidth().height(40.dp).background(Color(0xff080c12)),
                    icon = "right",
                ) {
                    s.goTo(2)
                }
            }
            GlassPanel("锁屏", "lock", Modifier.weight(1f).height(265.dp)) {
                TextLine(if (s.text("lockSlot") == "关闭") "系统锁屏" else "三连击", 24, bold = true)
                Spacer(Modifier.height(8.dp))
                TextLine(if (s.text("lockSlot") == "关闭") "○  未接管" else "●  界面示例", 13, Muted)
                Spacer(Modifier.height(18.dp))
                SelectSetting("锁屏插件", "lockSlot", listOf("关闭", "三连击"), Modifier.fillMaxWidth())
                Spacer(Modifier.weight(1f))
                CButton(
                    "预览锁屏",
                    Modifier.fillMaxWidth().height(40.dp).background(Color(0xff080c12)),
                    enabled = s.text("lockSlot") != "关闭",
                    icon = "right",
                ) {
                    s.dialog = "lock"
                }
            }
        }
        Spacer(Modifier.height(17.dp))
        Row(
            Modifier.fillMaxWidth().height(82.dp).glass().padding(horizontal = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Glyph("rgb", size = 25)
            Column {
                TextLine("黑曜石精密", 16)
                TextLine("官方侧栏", 11, Dim)
            }
            Spacer(Modifier.weight(1f))
            CButton("自定义", icon = "right") { s.dialog = "appearance" }
        }
        Spacer(Modifier.height(16.dp))
        CButton("恢复默认组合", Modifier.align(Alignment.End)) { s.dialog = "restore" }
    }
}
