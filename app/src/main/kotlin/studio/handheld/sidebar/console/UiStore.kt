package studio.handheld.sidebar.console

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import studio.handheld.sidebar.plugins.*

data class HardwareSnapshot(val battery:Int=-1,val temperature:String="—",val rpm:String="—",val bridge:Boolean=false)

data class PluginItem(
    val id: String,
    val name: String,
    val category: String,
    val page: Int,
    val official: Boolean = true,
)



data class RecordingItem(
    val name: String,
    val resolution: String,
    val fps: String,
    val seconds: Int,
)

val plugins =
    listOf(
        PluginItem("performance", "性能控制", "性能", 1),
        PluginItem("fan", "风扇控制", "散热", 1),
        PluginItem("hud", "性能监控", "监控", 2),
        PluginItem("peripherals", "外设与按键", "外设", 3),
        PluginItem("enhancement", "画面增强", "强化", 4),
        PluginItem("recorder", "屏幕录制", "录制", 4),
        PluginItem("sidebar", "官方侧栏", "界面", 6),
        PluginItem("uu", "UU 加速器", "网络", 5, false),
        PluginItem("music", "音乐控制", "媒体", 5, false),
        PluginItem("grid", "轻格侧栏", "界面", 6, false),
        PluginItem("lock", "三连击锁屏", "系统", 6, false),
    )
val upscaleModes = linkedMapOf("自动" to "auto","手动" to "manual","系统降分" to "system")
val manualSizes = listOf("540p","720p","900p")
val metricNames =
    listOf(
        "游戏帧率 FPS",
        "帧时间曲线",
        "CPU 占用",
        "CPU 频率",
        "GPU 占用",
        "GPU 频率",
        "芯片温度",
        "整机功耗",
        "风扇转速",
        "内存占用",
        "电池电量",
        "网络延迟",
        "补帧延迟",
        "NPU 推理",
    )
val rgbColors = listOf("#80DCF9", "#FFBC62", "#B988FF", "#7DE5B1", "#FA789F", "#FFFFFF")
val defaultValues =
    mapOf(
        "strategy" to "限帧",
        "fps" to "60",
        "power" to "15",
        "preset" to "均衡",
        "cpu0" to "自动",
        "cpu6" to "自动",
        "gpu" to "自动",
        "fan" to "原厂",
        "fanSpeed" to "45",
        "curve" to "30,35,40,45,50",
        "brightness" to "65",
        "volume" to "40",
        "vibration" to "70",
        "controllerVibration" to "100",
        "wifi" to "true",
        "bluetooth" to "true",
        "rgbMode" to "同步",
        "rgbZone" to "左摇杆",
        "rgbEffect" to "常亮",
        "rgbBrightness" to "80",
        "rgbSpeed" to "50",
        "rgbLeft" to "#80DCF9",
        "rgbRight" to "#80DCF9",
        "rgbStrip" to "#80DCF9",
        "colorPreset" to "原色",
        "temperature" to "6500",
        "saturation" to "100",
        "contrast" to "100",
        "red" to "100",
        "green" to "100",
        "blue" to "100",
        "deadzone" to "12",
        "trigger" to "90",
        "upscale" to "关闭",
        "sharpen" to "35",
        "quality" to "均衡",
        "framegen" to "false",
        "engine" to "WFG",
        "multiplier" to "×2",
        "npu" to "false",
        "recordSource" to "原始",
        "resolution" to "1080p",
        "recordFps" to "60",
        "bitrate" to "16",
        "codec" to "H.265",
        "systemAudio" to "true",
        "systemVolume" to "80",
        "microphone" to "false",
        "micGain" to "60",
        "recordFloat" to "true",
        "hotkey" to "L3 + R3",
        "savePath" to "/Movies/Odin",
        "uu" to "false",
        "node" to "上海 01",
        "accelMode" to "智能",
        "music" to "false",
        "hudPreset" to "标准",
        "hudPosition" to "左上",
        "hudLayout" to "横向条",
        "hudOpacity" to "65",
        "hudScale" to "标准",
        "sidebarSlot" to "官方侧栏",
        "lockSlot" to "关闭",
    )

class UiStore private constructor(context: Context) {
    val deviceName = android.os.Build.MODEL.trim()
        .let { if (it.replace('_', ' ').equals("Odin3 Portal", ignoreCase = true)) "Odin 3 Portal" else it }
        .ifBlank { "Android" }
    val androidVersion = "Android ${android.os.Build.VERSION.RELEASE}"
    val runtime = PackageRuntime.get(context)
    var showRegisteredCards by mutableStateOf(false)
    val battery: Int get() { val revision=runtime.revision; return runtime.snapshot("official.core/battery").optInt("value",-1) }
    private val prefs = context.getSharedPreferences("console_ui_preview", Context.MODE_PRIVATE)
    private val values = mutableStateMapOf<String, String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recorderKeys=mapOf("recordSource" to "source","resolution" to "resolution","recordFps" to "fps","bitrate" to "bitrateMbps","codec" to "codec","systemAudio" to "systemAudio","systemVolume" to "systemAudioVolume","microphone" to "mic","micGain" to "micGain","recordFloat" to "floatingTimer","hotkey" to "hotkey")
    val snapshot:HardwareSnapshot get() {
        val revision=runtime.revision
        val temp=stateValue("temperature") as? Number;val rpm=stateValue("fanRpm") as? Number
        return HardwareSnapshot(battery,temp?.let{"%.1f".format(it.toDouble())}?:"—",rpm?.toInt()?.toString()?:"—",objectValue("channel").optBoolean("connected"))
    }
    fun stateValue(id:String):Any? {val revision=runtime.revision;return runtime.snapshot("official.core/$id").opt("value").takeUnless{it==org.json.JSONObject.NULL}}
    fun objectValue(id:String)=stateValue(id) as? org.json.JSONObject ?: org.json.JSONObject()
    val channelText:String get()=objectValue("channel").optString("message","检测辅助通道")
    val serviceReady:Boolean get()=objectValue("foreground").optBoolean("serviceConnected")
    val currentApp:String get()=objectValue("foreground").optString("package").takeUnless{it=="null"||it.isEmpty()}?:"未识别应用"
    val metricValues:List<String> get(){val revision=runtime.revision;return runtime.core.metricValues()}
    fun invoke(id:String,operation:String="set",arguments:org.json.JSONObject=org.json.JSONObject()) {
        runtime.call("official.core","bus.invoke",obj("capability" to "official.core/$id","operation" to operation,"arguments" to arguments)){result,error->
            val out=result as? org.json.JSONObject
            message=error?:when(out?.optString("status")){"pending"->"正在检测";"needsDriver"->"未检测到系统 cDSP 驱动";"partialFailure"->"部分项目未应用："+out.optJSONArray("failures").toString();"saved"->"配置已保存";"savedDefault"->"全局默认已保存";"superseded"->"目标已更新";"requested"->"震动请求已发出";"cancelled"->"已停止";else->"已应用"}
            runtime.notice=message
            if(error!=null||id=="profiles")android.widget.Toast.makeText(runtime.context,message,android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    fun applyCurve(points:List<Int>){invoke("fan",arguments=obj("mode" to "曲线","points" to org.json.JSONArray(points)))}
    fun saveProfile(){invoke("profiles","save")}
    fun restoreProfile(){invoke("profiles","restore")}
    fun cancelVibration(){invoke("haptics","cancel")}
    val wifiStatus:String get(){val state=objectValue("wifi");if(!liveReady("wifi"))return "通道不可用";if(state.optBoolean("pending"))return "切换中";if(!state.optBoolean("enabled"))return "已关闭";val rows=state.optJSONArray("rows");return (0 until (rows?.length()?:0)).mapNotNull{rows?.optJSONObject(it)}.firstOrNull{it.optBoolean("connected")}?.optString("name")?:"未连接"}
    var navigatePage:((Int)->Unit)?=null
    var restoreConsoleFocus:(()->Unit)?=null
    val consoleNav=NavigationSession()
    var routeEpoch by mutableLongStateOf(0L)
        private set
    val pageIds get()=runtime.consolePages.map { it.key }
    val sidePages get()=runtime.sidebarPages.map { it.title }
    var recordingSettings by mutableStateOf(false)
    var pinnedCard by mutableStateOf(prefs.getString("homeCard", null))
        private set
    fun pinCard(key: String?) {
        pinnedCard = key
        prefs.edit().putString("homeCard", key).apply()
    }
    fun openRecording() {
        consoleNav.finish()
        showRegisteredCards = false
        recordingSettings = true
        consoleNav.inContent = false
        routeEpoch++
    }
    private var currentId by mutableStateOf("home")
    private var previousId by mutableStateOf("home")
    val activeId get()=if(currentId in pageIds)currentId else previousId.takeIf{it in pageIds}?:"home"
    fun reconcilePages(){
        if(activeId!=currentId)page=pageIds.indexOf(activeId)
    }
    var page:Int
        get()=pageIds.indexOf(activeId)
        set(value){
            val id=pageIds.getOrNull(value)?:return
            recordingSettings=false
            if(id==currentId)return
            consoleNav.finish()
            previousId=activeId
            currentId=id
            showRegisteredCards=false
            routeEpoch++
            consoleNav.inContent=false
        }
    val routeKey:String get()=if(recordingSettings)"recorder" else activeId+"/"+when(activeId){
        "peripherals"->if(periphTab==2 && macroPage)"macros" else "$periphTab";"plugins"->"$pluginTab";else->"main"
    }+if(showRegisteredCards)"/cards" else ""
    fun openPage(id:String) {
        val pos=pageIds.indexOf(if(id=="extensions")"plugins" else id)
        if(pos<0){runtime.notice="页面未启用";return}
        navigatePage?.invoke(pos)?:run{page=pos}
    }
    // Integer routes are retained only for old links and saved bindings.
    fun goTo(next:Int){ PageRegistry.legacy.getOrNull(next)?.let(::openPage) }

    var popupDepth=0
    val editDepth get()=if(consoleNav.edit!=null)1 else 0
    private var lastShoulder:Pair<Long,Int>?=null
    fun shoulder(event:android.view.KeyEvent):Boolean {
        if(textEditing||dialog!=null||popupDepth>0)return false
        val delta=when(event.keyCode){android.view.KeyEvent.KEYCODE_BUTTON_L1,android.view.KeyEvent.KEYCODE_Q->-1;android.view.KeyEvent.KEYCODE_BUTTON_R1,android.view.KeyEvent.KEYCODE_E->1;else->return false}
        if(event.action==android.view.KeyEvent.ACTION_DOWN && event.repeatCount==0){
            val token=event.downTime to event.keyCode
            if(lastShoulder!=token){
                lastShoulder=token
                if(consoleNav.canTurn){
                    consoleNav.inputBarrier()
                    val next=(page+pageIds.size+delta)%pageIds.size
                    navTrace{"shoulder from=$routeKey next="+pageIds[next]+" time="+event.downTime}
                    openPage(pageIds[next])
                }
            }
        }
        return true
    }


    var macroPage by mutableStateOf(false)
    var periphTab by mutableIntStateOf(0)
    var pluginTab by mutableIntStateOf(0)
    var pluginFilter by mutableStateOf("全部")
    var search by mutableStateOf("")
    var textEditing by mutableStateOf(false)
    var inputEpoch = 0L
    var extension by mutableStateOf("uu")
    var independent:Boolean
        get()=objectValue("scope").optString("scope","global")!="global"
        set(value){invoke("scope","select",obj("scope" to if(value)"current"else"global"))}
    var dialog by mutableStateOf<String?>(null)
    var message by mutableStateOf("")
    val recorder:org.json.JSONObject get()=objectValue("recorder")
    val recording:Boolean get()=recorder.optBoolean("recording")
    val recordBusy:Boolean get()=recorder.optString("state","idle") !in listOf("idle","error")
    val recordSeconds:Int get()=recorder.optInt("elapsedSec")

    internal val padDrafts=mutableMapOf<String,MacroDraft>()
    var musicPosition by mutableIntStateOf(36)
    var track by mutableIntStateOf(0)
    val recordings:List<org.json.JSONObject> get(){val a=recorder.optJSONArray("files")?:org.json.JSONArray();return (0 until a.length()).map{a.getJSONObject(it)}}
    val metricIndices get()=metricNames.indices.filter { when(it){12->runtime.hasContribution("hudMetrics","fgLatency");13->runtime.hasContribution("hudMetrics","htpMs");else->true} }
    val metrics:List<Int> get(){val a=objectValue("hud").optJSONArray("metrics")?:org.json.JSONArray();return (0 until a.length()).map{a.getInt(it)}.filter{it in metricIndices}}
    val enabled =
        mutableStateMapOf<String, Boolean>().apply {
            plugins.forEach { put(it.id, it.id != "lock") }
        }

    init {
        runtime.bootstrap()
        prefs.all.forEach { (k, v) -> if (v is String) values[k] = v }
        refresh()
    }

    private fun key(k: String) =
        if (k.startsWith("hud") || k.endsWith("Slot")) k
        else "${if(independent) "game" else "global"}.$k"

    fun text(k: String): String {
        val revision = runtime.revision
        if(k=="recordFps")return recorder.optInt("requestedFps",60).toString()
        if(k=="savePath")return "Movies/Odin"
        recorderKeys[k]?.let{return recorder.opt(it)?.takeUnless{v->v==org.json.JSONObject.NULL}?.toString()?:defaultValues[k].orEmpty()}
        val rgb=objectValue("rgb");val color=objectValue("displayColor");val gamepad=objectValue("gamepad")
        return when(k) {
            "rgbLeft" -> rgb.optString("left","#2BE0D8")
            "rgbRight" -> rgb.optString("right","#2BE0D8")
            "rgbMode" -> if(rgb.optBoolean("sync",true))"同步"else"独立分区"
            "rgbBrightness" -> rgb.optInt("brightness",50).toString()
            "rgbEffect" -> rgb.optString("effect","关闭")
            "temperature" -> color.optInt("temperature",3335).toString()
            "saturation" -> color.optInt("saturation",100).toString()
            "nightActive","muraFilter" -> color.optBoolean(k).toString()
            "colorPreset" -> color.optString("preset","自定义")
            "mappingEnabled" -> gamepad.optBoolean("enabled").toString()

            "upscale" -> if(objectValue("upscale").optBoolean("enabled"))objectValue("upscale").optString("algorithm","SGSR")else"关闭"
            "sharpen" -> objectValue("upscale").optInt("sharpen",35).toString()
            "lowResolution" -> objectValue("upscale").optBoolean("lowResolution").toString()
            "inputMode" -> upscaleModes.entries.firstOrNull { it.value==objectValue("upscale").optString("inputMode") }?.key?:"自动"
            "manualHeight" -> objectValue("upscale").optInt("manualHeight",720).toString()+"p"
            "quality" -> objectValue("upscale").optString("quality","均衡")
            "restoreNpu" -> (objectValue("npu").optJSONObject("desired")?.optBoolean("restoreOnBoot")==true).toString()
            "npuRequest" -> (objectValue("npu").optJSONObject("desired")?.optBoolean("enabled")==true).toString()
            "npu" -> objectValue("npu").optBoolean("enabled").toString()
            "compute" -> when(objectValue("framegen").optString("compute")){"HYBRID"->"混合";"NPU"->"NPU";else->"GPU"}
            "framegen" -> objectValue("framegen").optBoolean("enabled").toString()
            "engine" -> objectValue("framegen").optString("backend","WFG")
            "multiplier" -> "×"+objectValue("framegen").optInt("multiplier",2)
            "brightness", "volume" -> runtime.snapshot("official.core/$k").let{if(it.isNull("value"))"—"else it.optInt("value").toString()}
            "fps" -> objectValue("scope").optInt("fpsDefault",objectValue("fps").optInt("requested",0)).let{if(it==0)"不限"else it.toString()}
            "fan" -> objectValue("fan").optString("mode","原厂")
            "fanSpeed" -> objectValue("fan").optInt("manualPercent",35).toString()
            "curve" -> (objectValue("fan").optJSONArray("points")?:org.json.JSONArray(listOf(30,35,40,45,50))).let{a->(0..4).joinToString(","){a.optInt(it,30).toString()}}
            "wifi","bluetooth" -> objectValue(k).optBoolean("enabled",false).toString()
            "hudPreset","hudPosition","hudLayout","hudOpacity","hudScale","hudColor" -> objectValue("hud").optString(k.removePrefix("hud").replaceFirstChar{it.lowercase()},CoreHardware.defaultHud().optString(k.removePrefix("hud").replaceFirstChar{it.lowercase()}))
            "sideDefault" -> runtime.sidebarPages.firstOrNull{it.key==values[key(k)]||it.title==values[key(k)]}?.title ?: sidePages.first()
            "sidebarSlot" -> runtime.slotProviders().firstOrNull { it.first == runtime.slot }?.second ?: "官方侧栏"
            else -> values[key(k)] ?: defaultValues[k] ?: ""
        }
    }

    fun number(k: String) = text(k).toFloatOrNull() ?: 0f
    fun liveReady(key:String):Boolean {val k=if(key=="fanSpeed")"fan"else if(key.startsWith("hud"))"hud"else key;val revision=runtime.revision;return k !in listOf("brightness","volume","fan","wifi","bluetooth","hud","framegen","upscale","rgb","displayColor","gamepad","performance") || runtime.snapshot("official.core/$k").optString("availability")=="ready"}

    fun on(k: String) = text(k) == "true"

    fun set(k: String, v: Any) {
        recorderKeys[k]?.let{field->val value:Any=if(field in listOf("systemAudio","mic","floatingTimer"))v.toString()=="true" else if(field in listOf("fps","bitrateMbps","systemAudioVolume","micGain"))v.toString().toFloat().toInt()else v.toString();invoke("recorder","configure",obj(field to value));return}
        if(k=="savePath")return
        when(k) {
            "preset"->{invoke("performance",arguments=obj("mode" to v.toString()));return}
            "rgbLeft","rgbRight"->{invoke("rgb",arguments=obj((if(k=="rgbLeft")"left"else"right") to v.toString()));return}
            "rgbMode"->{invoke("rgb",arguments=obj("sync" to (v.toString()=="同步")));return}
            "rgbEffect"->{invoke("rgb",arguments=obj("effect" to v.toString()));return}
            "rgbBrightness"->{invoke("rgb",arguments=obj("brightness" to v.toString().toFloat().toInt()));return}
            "temperature","saturation"->{invoke("displayColor",arguments=if(k=="temperature")obj(k to v.toString().toFloat().toInt(),"nightActive" to true)else obj(k to v.toString().toFloat().toInt()));return}
            "nightActive","muraFilter"->{invoke("displayColor",arguments=obj(k to (v.toString()=="true")));return}
            "colorPreset"->{invoke("displayColor",arguments=obj("preset" to v.toString()));return}
            "mappingEnabled"->{invoke("gamepad","configure",obj("enabled" to (v.toString()=="true")));return}
            "sideDefault"->{values[key(k)]=runtime.sidebarPages.firstOrNull{it.title==v}?.key?:v.toString();return}
            "upscale"->{val a=v.toString();invoke("upscale",if(a=="关闭")"stop"else if(objectValue("upscale").optBoolean("enabled"))"configure"else"start",if(a=="关闭")obj()else obj("algorithm" to a));return}
            "sharpen"->{invoke("upscale","configure",obj("sharpen" to v.toString().toInt()));return}
            "lowResolution"->{invoke("upscale","configure",obj("lowResolution" to (v.toString()=="true")));return}
            "inputMode"->{invoke("upscale","configure",obj("inputMode" to upscaleModes.getValue(v.toString())));return}
            "manualHeight"->{invoke("upscale","configure",obj("manualHeight" to v.toString().removeSuffix("p").toInt()));return}
            "quality"->{invoke("upscale","configure",obj("quality" to v.toString()));return}
            "restoreNpu"->{invoke("npu","setRestoreOnBoot",obj("enabled" to (v.toString()=="true")));return}
            "npu","npuRequest"->{invoke("npu","set",obj("enabled" to (v.toString()=="true")));return}
            "compute"->{invoke("framegen","configure",obj("compute" to if(v=="混合")"HYBRID" else v.toString()));return}
            "framegen"->{invoke("framegen",if(v.toString()=="true")"start"else"stop");return}
            "engine"->{invoke("framegen","configure",obj("backend" to v.toString()));return}
            "multiplier"->{invoke("framegen","configure",obj("multiplier" to v.toString().removePrefix("×").toInt()));return}
            "vibration"->{val n=v.toString().toFloat().toInt().coerceIn(0,100);values[key(k)]=n.toString();prefs.edit().putString(key(k),n.toString()).apply();invoke("haptics","preview",obj("amplitude" to (n*2.55).toInt()));return}
            "fan"->{invoke("fan",arguments=obj("mode" to v.toString()));return}
            "fanSpeed"->{invoke("fan",arguments=obj("mode" to "手动","manualPercent" to v.toString().toFloat().toInt()));return}
            "curve"->{applyCurve(v.toString().split(',').map{it.toInt()});return}
            "fps"->{invoke("fps",arguments=obj("value" to (v.toString().toIntOrNull()?:0)));return}
            "wifi","bluetooth"->{invoke(k,arguments=obj("enabled" to (v.toString()=="true")));return}
            "hudPreset","hudPosition","hudLayout","hudOpacity","hudScale","hudColor"->{invoke("hud",arguments=obj(k.removePrefix("hud").replaceFirstChar{it.lowercase()} to if(k=="hudOpacity")v.toString().toFloat().toInt()else v.toString()));return}
        }
        if(k in listOf("brightness", "volume")) {
            val value=v.toString().toFloat().coerceIn(if(k=="brightness")2f else 0f,100f)
            runtime.call("official.core", "bus.invoke", obj("capability" to "official.core/$k", "operation" to "set", "arguments" to obj("value" to value)))
            return
        }
        if(k == "sidebarSlot") {
            runtime.slotProviders().firstOrNull { it.second == v.toString() }?.let { runtime.bindSlot(it.first) } ?: runtime.restoreSidebar()
            return
        }
        val str = v.toString()
        values[key(k)] = str
        prefs.edit().putString(key(k), str).apply()
    }

    fun preset(value: String) {
        if (!liveReady("performance")) return
        set("customTuning", false)
        if (text("strategy") == "自定义") set("strategy", "限帧")
        set("preset", value)
    }
    fun rgbColor(color:String){invoke("rgb",arguments=if(text("rgbMode")=="同步")obj("left" to color,"right" to color)else obj((if(rgbKey()=="rgbRight")"right"else"left") to color))}

    fun rgbKey() =
        when (text("rgbZone")) {
            "右摇杆" -> "rgbRight"
            "侧边灯带" -> "rgbStrip"
            else -> "rgbLeft"
        }

    fun hudPreset(value:String) {
        val selected=when(value){"极简"->listOf(0);"标准"->listOf(0,1,6,10);"详细"->metricNames.indices.toList();else->metrics}
        invoke("hud",arguments=obj("preset" to value,"metrics" to org.json.JSONArray(selected)))
    }
    fun toggleMetric(i:Int){val next=metrics.toMutableList();if(i in next)next.remove(i)else next.add(i);invoke("hud",arguments=obj("preset" to "自定义","metrics" to org.json.JSONArray(next)))}
    fun clearMetrics(){invoke("hud",arguments=obj("preset" to "自定义","metrics" to org.json.JSONArray()))}

    fun calibration(value:String){if(value=="原色")invoke("displayColor","reset")else invoke("displayColor",arguments=obj("preset" to value))}

    fun togglePlugin(id: String, value: Boolean) {
        enabled[id] = value
        if (!value) {
            when (id) {
                "hud" -> set("hudPreset", "关闭")
                "grid" ->
                    if (text("sidebarSlot") == "轻格侧栏") {
                        set("sidebarSlot", "官方侧栏")
                        enabled["sidebar"] = true
                    }
                "sidebar" -> set("sidebarSlot", "未绑定")
                "lock" -> set("lockSlot", "关闭")
                "recorder" -> if (recording) toggleRecording()
                "uu",
                "music" -> set(id, false)
                "enhancement" -> {
                    if(runtime.engineEnabled("framegen"))set("framegen", false)
                    if(on("npuRequest") && objectValue("npu").optString("policy")=="SWITCH")set("npu", false)
                    set("upscale", "关闭")
                }
            }
        }
    }

    fun pluginPage(item: PluginItem) {
        when(item.id){ "recorder" -> openRecording(); "fan" -> openPage("cooling"); else -> goTo(item.page) }
        if (item.id == "uu" || item.id == "music") extension = item.id
        if (item.id in listOf("sidebar", "grid", "lock")) pluginTab = 1
    }

    fun restore() {
        runtime.restoreSidebar()
        set("sidebarSlot", "官方侧栏")
        set("lockSlot", "关闭")
        enabled["sidebar"] = true
        hudPreset("标准")
        dialog = null
    }

    fun toggleRecording() { invoke("recorder","toggle") }

    fun refresh() {
        invoke("channel","refresh")
    }

    companion object {
        @Volatile private var instance: UiStore? = null

        fun blocksPadShortcut()=instance?.let{it.popupDepth>0 || it.dialog!=null || it.textEditing || it.editDepth>0}==true
        fun get(context: Context): UiStore =
            instance
                ?: synchronized(this) {
                    instance ?: UiStore(context.applicationContext).also { instance = it }
                }
    }
}

fun clockTime(seconds: Int) = "%02d:%02d".format(seconds / 60, seconds % 60)
