package studio.handheld.sidebar.console

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.*
import studio.handheld.sidebar.plugins.*

@Composable
internal fun ControlSection(modifier:Modifier){
    val s=LocalStore.current
    SidebarGroup {
        SideRange("亮度","brightness","sun",modifier=modifier)
        SideDivider()
        SideRange("音量","volume","sound")
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
        RadioTile("Wi-Fi","wifi","wifi",Modifier.weight(1f))
        RadioTile("蓝牙","bluetooth","bluetooth",Modifier.weight(1f))
    }
    SideSection("快捷操作")
    SidebarGroup {
        if(s.runtime.engineEnabled("framegen")){
        SideToggle("补帧","frames",s.on("framegen"),detail=generationBrief(s),enabled=s.liveReady("framegen")){
            s.set("framegen",it)
        }
        SideDivider()
        }
        SideRecord()
    }
}

private fun generationBrief(s:UiStore):String {
    val fg=s.objectValue("framegen")
    val mode=(if(s.text("compute")=="GPU")s.text("engine") else s.text("compute"))+"  "+s.text("multiplier")
    if(!s.liveReady("framegen"))return "暂不可用"
    if(!fg.optBoolean("enabled") && fg.optString("state")!="failed")return mode
    if(fg.optString("state")=="paused")return mode+" · "+standbyText(fg)
    return mode+" · "+fg.optString("status", "待命")
}

private fun standbyText(state:org.json.JSONObject):String{
    val reasons=state.strings("pauseReasons")
    return when{
        "console" in reasons || "background" in reasons -> "进游戏生效"
        "sidebar" in reasons -> "收起侧栏生效"
        else -> "已暂停"
    }
}

@Composable
internal fun PerformanceSection(modifier:Modifier,curve:()->Unit){
    val s=LocalStore.current
    val strategy=s.text("strategy")
    val fan=s.snapshot
    SidebarGroup {
        SideToggle("独立配置","app",s.independent,modifier=modifier,tag="应用独立配置"){s.independent=it}
        SideDivider()
        SideChoice("性能策略","strategy",listOf("限帧","限瓦","自定义"),detail="限瓦及写频为预览")
        SideChoice("帧率上限","fps",listOf("30","60","120","不限"),detail=if(s.independent)"当前应用 · FPS"else"全局默认 · FPS")
        if(strategy!="限帧")SideRange("功耗上限 · 预览","power","power",min=5f,max=25f,step=1f,unit="W")
    }
    SideSection("散热",if(fan.bridge)fan.temperature+"°C  ·  "+fan.rpm+" RPM" else "辅助未连接",fan.bridge)
    SidebarGroup {
        SideChoice("风扇模式","fan",listOf("原厂","手动","曲线"),wide=true)
        if(s.text("fan")=="手动")SideRange("风扇转速","fanSpeed","fan",min=30f,max=50f,step=1f)
        SideDivider()
        SideAction("风扇曲线","fan",value="编辑",enabled=s.liveReady("fan"),action=curve)
    }
}

@Composable
internal fun MonitorSection(modifier:Modifier,onMetrics:()->Unit){
    val s=LocalStore.current
    val metrics=s.metricValues
    val on=s.objectValue("hud").optBoolean("running")
    SideReadings("CPU" to metrics[2],"GPU" to metrics[4],"内存" to metrics[9])
    SidebarGroup {
        SideChoice("HUD 预设","hudPreset",listOf("关闭","极简","标准","详细","自定义"),modifier,
            if(on)"正在显示" else "未显示",tag="侧栏HUD")
        SideDivider()
        SideChoice("位置","hudPosition",CoreHardware.hudPositions)
        SideChoice("排布","hudLayout",listOf("横向条","纵向块"))
        SideChoice("缩放","hudScale",listOf("小","标准","大"))
        SideDivider()
        SideRange("透明度","hudOpacity","screen")
        SideChoice("字体颜色","hudColor",listOf("单色","彩色"))
    }
    SidebarGroup {
        SideAction("显示指标","monitor",value=s.metrics.size.toString()+" 项",action=onMetrics)
    }
}

@Composable
internal fun MetricSection(modifier:Modifier,back:()->Unit){
    val s=LocalStore.current
    val live=s.metricValues
    val ready=s.liveReady("hud")
    val selected=s.metrics
    SidebarGroup { SideAction("返回监控","left",value=if(ready)selected.size.toString()+" 项" else "只读",modifier=modifier,action=back) }
    s.metricIndices.chunked(2).forEach{pair->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
            for(i in pair){
                val reading=live.getOrNull(i)?:"—"
                val value=if(i==12 && reading=="—") {
                    if(s.on("framegen")) "收起侧栏后采样" else "开启补帧后采样"
                }else reading
                MetricTile(metricNames[i],value,i in selected,ready,Modifier.weight(1f)){s.toggleMetric(i)}
            }
        }
    }
}

@Composable
internal fun EnhancementSection(modifier:Modifier,items:List<String>){
    val s=LocalStore.current
    val up=s.objectValue("upscale")
    val active=up.optBoolean("enabled")
    val ms=up.optDouble("lastGpuMs",Double.NaN)
    val status=when{
        !active->if(up.optString("state")=="failed")"启动失败"else"未开启"
        up.optString("state")=="paused"->standbyText(up)
        up.optString("state")=="running"->"运行中"
        else->"待命"
    }
    val npu=s.objectValue("npu")
    val hasNpu=npu.optString("policy","NONE")!="NONE"
    val app=androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit){studio.handheld.sidebar.FrameCompute.refresh(app,true)}
    if("upscale" in items){
    val mode=when {
        !active || up.optJSONObject("inputSize")==null -> status
        up.optString("effectiveMode")=="manualCapture" -> s.text("manualHeight")+" 采集"
        up.optString("effectiveMode")=="downscalePendingRestart" -> "等待手动重开游戏"
        up.optString("effectiveMode")=="spatialReconstruction" -> "低分重构"
        else -> "同分锐化"
    }
    SideSection("空间超分",mode+if(active && ms.isFinite())" · 上次 %.2f ms".format(ms)else"",active)
    SidebarGroup {
        SideChoice("算法","upscale",listOf("关闭","SGSR","FSR"),tag="超分辨率",modifier=modifier)
        SideChoice("输入模式","inputMode",upscaleModes.keys.toList(),tag="超分输入")
        when(s.text("inputMode")){
            "手动"->SideChoice("采集尺寸","manualHeight",manualSizes,tag="超分采集尺寸")
            "系统降分"->SideChoice("需重开","quality",listOf("性能","均衡","画质"),tag="超分质量")
        }
        SideDivider()
        SideRange("锐化","sharpen","brightness",available=s.liveReady("upscale"))
    }
    }
    SideSection("帧生成",generationBrief(s),s.on("framegen"))
    SidebarGroup {
        items.forEach {id->when(id){
            "framegen"->SideToggle("插帧补帧","frames",s.on("framegen"),enabled=s.liveReady("framegen")){s.set("framegen",it)}
            "npu"->if(npu.optString("policy")=="SWITCH")
                SideToggle("允许使用 NPU","cpu",s.on("npuRequest"),
                    detail=when{
                        npu.optBoolean("probing")->"正在验证双模型"
                        npu.optJSONObject("driver")?.optString("presence")=="missing"->
                            if(s.on("npuRequest"))"等待 cDSP · GPU 可用" else "系统驱动未就绪"
                        npu.optJSONObject("recovery")?.optBoolean("blocked")==true->"需手动重新检测"
                        else->npu.optString("status")
                    }){s.set("npuRequest",it)}
            "compute"->if(hasNpu)SideChoice("处理器","compute",listOf("GPU","混合","NPU"),tag="补帧处理器",available=s.on("npu"))
            "engine"->if(s.text("compute")=="GPU")SideChoice("引擎","engine",listOf("WFG","LSFG"),tag="补帧引擎")
            "multiplier"->if(s.text("compute")=="GPU")SideChoice("倍率","multiplier",listOf("×2","×4"),tag="补帧倍率")
        }}
    }

}

@Composable
internal fun PeripheralSection(modifier:Modifier){
    val s=LocalStore.current
    val pad=s.objectValue("gamepad")
    val profileCount=pad.optJSONArray("profiles")?.length()?:0
    SidebarGroup{
        SideToggle("启用绑定","input",s.on("mappingEnabled"),enabled=s.liveReady("gamepad"),modifier=modifier){
            s.set("mappingEnabled",it)
        }
        SideDivider()
        SideCard(57){
            Row(Modifier.fillMaxSize().padding(horizontal=11.dp),verticalAlignment=Alignment.CenterVertically){
                TextLine("按键配置",16,Ink,Modifier.width(93.dp))
                if(profileCount>1)ProfileSelect(Modifier.weight(1f))
                else TextLine(pad.optString("name","暂无配置"),16,Muted,Modifier.weight(1f))
            }
        }
        SideDivider()
        SideRange("震动强度 · 预览","vibration","vibration")
    }
    val lit=s.text("rgbEffect")!="关闭"
    SidebarGroup {
        SideCard(60) {
            Row(Modifier.fillMaxSize().padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)){
                TextLine("摇杆灯",16,Ink)
                for(zone in listOf("rgbLeft","rgbRight")){
                    Box(Modifier.size(18.dp).border(3.dp,if(lit)parseColor(s.text(zone))else Dim,CircleShape))
                }
                Spacer(Modifier.weight(1f))
                SegmentStrip("RGB灯效",listOf("常亮","关闭"),s.text("rgbEffect"),{s.set("rgbEffect",it)},
                    Modifier.width(161.dp).height(43.dp),s.liveReady("rgb"),true)
            }
        }
        SideDivider()
        SideRange("灯光亮度","rgbBrightness","rgb",available=s.liveReady("rgb"))
    }
    val modes=s.objectValue("displayColor").optJSONArray("supportedColorModes")
    val presets=buildList{
        add("标准")
        if((0 until (modes?.length()?:0)).any{modes?.optInt(it)==1})add("鲜艳")
        add("护眼");add("自定义")
    }
    SidebarGroup {
        SideChoice("屏幕调色","colorPreset",presets,wide=true)
        SideRange("饱和度","saturation","brightness",available=s.liveReady("displayColor"))
    }
}

@Composable
internal fun PluginSection(modifier:Modifier,close:()->Unit,manage:()->Unit){
    val s=LocalStore.current
    val runtime=s.runtime
    val packages=runtime.packages.filter{it.id!="official.core" && it.enabled}
    SidebarGroup{
        SideAction("插件中心","plugins",detail=packages.size.toString()+" 个拓展已启用",modifier=modifier,action=manage)
    }
    // Only expose entry controls already published by the plugin on a console card.
    val controls=packages.flatMap{p->
        val exclusions=p.manifest.array("sidebarItems").objects().map{it.optString("controlId")}.toSet()
        val visible=p.manifest.array("consoleCards").objects().flatMap{it.strings("items")}.toSet()
        runtime.controls(p.id).filter{it.optString("kind")=="entry" && it.optString("controlId") in visible-exclusions}
            .map{p.id to it}
    }
    if(controls.isNotEmpty() || runtime.contributions().objects().any{it.optString("group")=="plugins" && it.optBoolean("defaultVisible",true)})
        SideSection("快捷入口")
    controls.forEach{(pluginId,control)->
        key(pluginId,control.optString("controlId")){
            CompositionLocalProvider(LocalNodePrefix provides "$pluginId/"){
                SidebarGroup{
                    SideAction(control.optString("label"),"app"){
                        close()
                        runCatching{openPluginEntry(runtime,pluginId,control.getString("entryId"))}
                            .onFailure{runtime.notice=it.message?:"无法打开插件"}
                    }
                }
            }
        }
    }
    RegisteredSidebarItems("plugins",close)
    if(s.enabled["uu"]!=false){
        SideSection("UU 加速器","示例 · 未接入服务")
        SidebarGroup {
            SideToggle("UU 加速","network",s.on("uu")){s.set("uu",it)}
            SideChoice("加速节点","node",listOf("上海 01","香港 02","东京 01"))
        }
    }
}
