package studio.handheld.sidebar.plugins

import android.content.*
import android.database.ContentObserver
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.compose.runtime.*
import org.json.*
import java.io.*
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipInputStream

/** Bounded stream read compatible with minSdk 31 (InputStream.readNBytes is API 33). */
fun InputStream.readLimited(limit:Int):ByteArray {val out=ByteArrayOutputStream();val buffer=ByteArray(minOf(8192,limit));while(out.size()<limit){val n=read(buffer,0,minOf(buffer.size,limit-out.size()));if(n<0)break;if(n>0)out.write(buffer,0,n)};return out.toByteArray()}

fun obj(vararg pairs: Pair<String, Any?>) = JSONObject().apply { pairs.forEach { put(it.first, it.second ?: JSONObject.NULL) } }
fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONObject.array(key: String) = optJSONArray(key) ?: JSONArray()
fun JSONObject.strings(key: String) = array(key).let { a -> (0 until a.length()).map { a.optString(it) } }
class BridgeError(val code: String, override val message: String) : RuntimeException(message)
data class PluginPackage(val manifest: JSONObject, val directory: File?, val enabled: Boolean) {
    val id get() = manifest.getString("pluginId")
    val name get() = manifest.getString("name")
    val version get() = manifest.getString("version")
    val permissions get() = manifest.strings("permissions")
}

/** One native authority for package identity, public capabilities and installation state. */
class PackageRuntime private constructor(val context: Context) {
    val engines=EnginePacks.get(context)
    private val importer=java.util.concurrent.Executors.newSingleThreadExecutor()
    var importing by mutableStateOf(false); private set
    fun engineEnabled(key:String):Boolean = get("official.core")?.enabled==true &&
        EnginePacks.owner(key)?.let { get(it)?.enabled }==true
    fun installEngine(uri:Uri,id:String) {
        if(importing)return
        importing=true
        notice="正在校验官方插件…"
        importer.execute {
            val result=runCatching {
                context.contentResolver.openInputStream(uri)!!.use { engines.install(id,it) }
            }
            handler.post {
                importing=false
                result.onFailure { notice=it.message?:"导入失败" }.onSuccess {
                    registerEngine(id)
                    notice="已校验 · "+get(id)?.name+if(get(id)?.enabled==true)" 已启用" else " · 打开开关启用"
                }
            }
        }
    }
    var inspecting by mutableStateOf(false);private set
    fun inspectGpu() {
        if(inspecting || !engineEnabled("framegen"))return
        inspecting=true
        notice="正在校验引擎与编译着色器…"
        importer.execute {
            val result=runCatching {studio.handheld.sidebar.EngineLoader.checkGraphics(context)}
            handler.post {
                inspecting=false
                if(engineEnabled("framegen"))notice=result.fold(
                    onSuccess={ "WFG / LSFG 已加载 · SGSR / FSR 编译通过 · 未启动采集" },
                    onFailure={ "加载失败 · "+(it.cause?.message?:it.message?:it.javaClass.simpleName) })
            }
        }
    }
    fun registerEngine(id:String) {
        check(engines.known(id) && engines.installed(id))
        if(get(id)==null)prefs.edit().putBoolean("enabled.$id",false).putBoolean("legacyMigrated",true).apply()
        loadPackages()
        changed()
    }
    fun removeEngine(id:String) {
        require(engines.known(id) && !importing && !inspecting && get(id)?.enabled==false) { "请先停用插件" }
        check(studio.handheld.sidebar.FrameGeneration.instance==null && !studio.handheld.sidebar.FrameCompute.isBusy()) { "引擎释放中，请稍后再试" }
        check(prefs.edit().remove("enabled.$id").remove("grant.$id").commit())
        engines.remove(id)
        loadPackages()
        changed()
        notice="插件已移除"
    }
    val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("package_registry_v1", 0)
    private val root = File(context.filesDir, "plugins-v1").apply { mkdirs() }
    val packages = mutableStateListOf<PluginPackage>()
    val consolePages by derivedStateOf { PageRegistry.pages(packages,false) }
    val sidebarPages by derivedStateOf { PageRegistry.pages(packages,true) }
    val migrationPending get()=get(EnginePacks.VISUAL)==null && engines.hasLegacy() && !prefs.getBoolean("legacyMigrated",false)
    fun hasContribution(field:String,id:String):Boolean =
        packages.any { it.id==EnginePacks.VISUAL && engineEnabled("framegen") &&
            (if(field=="commands") id in it.manifest.strings(field) else it.manifest.array(field).objects().any{v->v.optString("id")==id}) }
    var revision by mutableLongStateOf(0L); private set
    var notice by mutableStateOf("")
    var engineReport by mutableStateOf("待探测")
    var slot by mutableStateOf(prefs.getString("slot", "official.core/official.sidebar")!!); private set
    val listeners = mutableSetOf<() -> Unit>()
    val invalidators = mutableSetOf<(String) -> Unit>()
    private val state = mutableMapOf<String, JSONObject>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private var coreInitialized=false
    val core: CoreHardware by lazy { CoreHardware(this).also { coreInitialized=true } }
    private var installed = false

    init {
        handler.post { core.start() }
        File(root,"previous").listFiles()?.forEach { old->
            val active=File(root,"active/${old.name}")
            if(!active.exists()){active.parentFile!!.mkdirs();Files.move(old.toPath(),active.toPath())}
        }
        loadPackages()
        refreshHardware()
        context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true,
            object : ContentObserver(handler) { override fun onChange(selfChange: Boolean) { refreshHardware() } })
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { refreshHardware() }
        }, IntentFilter().apply { addAction(Intent.ACTION_BATTERY_CHANGED); addAction("android.media.VOLUME_CHANGED_ACTION") }, Context.RECEIVER_NOT_EXPORTED)
    }

    fun bootstrap() {
        if (installed) return
        installed = true
        // Packaged examples use the same importer as user files; no fake registry rows.
        context.assets.list("plugins")?.filter { it.endsWith(".hplugin") }?.forEach { name ->
            if (!prefs.getBoolean("seed.$name", false)) {
                runCatching { context.assets.open("plugins/$name").use { installZip(it, "asset:$name") } }
                    .onSuccess { prefs.edit().putBoolean("seed.$name", true).apply() }
                    .onFailure { notice = it.message ?: "示例导入失败" }
            }
        }
    }

    private fun core() = JSONObject(context.assets.open("official-core.json").bufferedReader().use { it.readText() })
    fun loadPackages() {
        val next=mutableListOf<PluginPackage>()
        next.add(PluginPackage(core(), null, prefs.getBoolean("enabled.official.core", true)))
        next.addAll(engines.packages { prefs.getBoolean("enabled.$it",false) })
        File(root, "active").listFiles()?.sortedBy { it.name }?.forEach { d ->
            runCatching { validate(d) }.onSuccess { m -> next.add(PluginPackage(m, d, prefs.getBoolean("enabled.${m.getString("pluginId")}", false))) }
        }
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            packages.clear()
            packages.addAll(next)
        }
        if (slot != "official.core/official.sidebar" && slotProviders().none { it.first == slot }) restoreSidebar()
        revision++
        if(coreInitialized)core.syncEngines()
    }

    fun get(id: String) = packages.firstOrNull { it.id == id }
    fun requireEnabled(id: String): PluginPackage = get(id)?.takeIf { it.enabled } ?: throw BridgeError("disabled", "插件未启用")
    fun permitted(id: String, permission: String) {
        val p = requireEnabled(id)
        if (id != "official.core" && permission !in p.permissions) throw BridgeError("permissionDenied", "插件未声明 $permission")
    }
    fun setEnabled(id: String, enabled: Boolean) {
        if(enabled){val p=get(id)?:throw BridgeError("notFound","插件不存在");prefs.edit().putString("grant.$id",obj("permissions" to p.manifest.array("permissions"),"targets" to p.manifest.optJSONObject("targets")).toString()).apply()}
        invalidators.toList().forEach { it(id) }
        prefs.edit().putBoolean("enabled.$id", enabled).apply()
        if (!enabled && slot.startsWith("$id/")) restoreSidebar()
        loadPackages()
        changed()
    }
    fun requiresGrant(id:String):Boolean {
        if(id=="official.core" || engines.known(id))return false
        val p=get(id)?:return true
        val granted=runCatching{JSONObject(prefs.getString("grant.$id",null)?:return true)}.getOrNull()?:return true
        if(!granted.strings("permissions").containsAll(p.permissions))return true
        return listOf("packages","hosts").any { key->
            val old=granted.optJSONObject("targets")?.strings(key)?:emptyList()
            "*" !in old && !old.containsAll(p.manifest.optJSONObject("targets")?.strings(key)?:emptyList())
        }
    }
    fun slotProviders(): List<Pair<String, String>> = packages.filter { it.enabled }.flatMap { p ->
        p.manifest.array("slotProviders").objects().filter { it.optString("slot") == "slot.sidebar" }.map { "${p.id}/${it.getString("providerId")}" to it.getString("title") }
    }
    fun bindSlot(value: String) {
        if (slotProviders().none { it.first == value }) throw BridgeError("unavailable", "侧栏提供者不可用")
        invalidators.toList().forEach { it("@slot") }
        slot = value; prefs.edit().putString("slot", value).apply(); revision++
    }
    fun restoreSidebar() {
        invalidators.toList().forEach { it("@slot") }
        slot = "official.core/official.sidebar"
        prefs.edit().putString("slot", slot).putBoolean("enabled.official.core", true).apply()
        revision++
        if(coreInitialized)core.syncEngines()
    }
    fun safeMode() {
        packages.filter { it.id != "official.core" }.forEach { prefs.edit().putBoolean("enabled.${it.id}", false).apply() }
        invalidators.toList().forEach { it("*") }; restoreSidebar(); loadPackages(); notice = "安全模式 · 已恢复官方侧栏"
    }
    fun contributions(): JSONArray = JSONArray().apply { packages.filter { it.enabled && (it.id!=EnginePacks.VISUAL || engineEnabled("framegen")) }.forEach { p ->
        p.manifest.array("sidebarItems").objects().forEach { item -> put(JSONObject(item.toString()).put("pluginId", p.id).put("pluginName", p.name)) }
    } }
    fun controls(id: String) = get(id)?.manifest?.array("controls")?.objects() ?: emptyList()
    fun control(id:String,control:String):JSONObject {
        val owner=if(id in EnginePacks.legacyIds || (id=="official.core" && control in setOf("framegenStart","framegenStop","upscaleStart","upscaleStop"))) EnginePacks.VISUAL else id
        if(owner!=id)requireEnabled(owner)
        return controls(owner).firstOrNull { it.optString("controlId")==control } ?: throw BridgeError("notFound","控制项不存在")
    }
    fun capabilities() = JSONArray().apply { packages.filter { it.enabled && (it.id!=EnginePacks.VISUAL || engineEnabled("framegen")) }.forEach { p ->
        p.manifest.array("capabilities").objects().forEach { c -> put(JSONObject(c.toString()).put("capability", "${p.id}/${c.getString("capabilityId")}").put("availability", snapshot("${p.id}/${c.getString("capabilityId")}").optString("availability"))) }
    } }
    fun snapshot(cap: String): JSONObject {
        val feature=EnginePacks.key(cap)
        if(feature!=null) {
            val provider=EnginePacks.owner(feature)!!
            if(!engineEnabled(feature)) return obj("capability" to cap,"availability" to if(get(provider)==null)"notInstalled" else "disabled","value" to null)
            if(!cap.startsWith("$provider/")) {
                val actual=state["$provider/$feature"] ?: return obj("availability" to "unavailable","value" to null)
                return JSONObject(actual.toString()).put("capability",cap)
            }
        }
        if (get(cap.substringBefore('/'))?.enabled != true) return obj("availability" to "disabled", "value" to null)
        return state[cap] ?: obj("availability" to "unavailable", "value" to null)
    }
    fun refreshHardware() {
        val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 99)
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        publish("official.core/brightness", kotlin.math.round(raw * 100f / 255).toInt(), if (Settings.System.canWrite(context)) "ready" else "permissionRequired", "Settings.System")
        publish("official.core/volume", kotlin.math.round(audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)).toInt(), "ready", "AudioManager")
        publish("official.core/battery", if (level < 0) null else level * 100 / scale.coerceAtLeast(1), if (level < 0) "unavailable" else "ready", "BatteryManager")
    }
    fun publish(cap: String, value: Any?, availability: String = "ready", source: String = "plugin") {
        val previous = state[cap]
        val stable=when(value){is JSONObject->JSONObject(value.toString());is JSONArray->JSONArray(value.toString());else->value}
        if (previous?.opt("value")?.toString() == (stable ?: JSONObject.NULL).toString() && previous?.optString("availability") == availability) return
        state[cap] = obj("capability" to cap, "value" to stable, "availability" to availability, "source" to source, "timestamp" to System.currentTimeMillis(), "revision" to ++revision)
        changed()
    }
    private var notificationQueued=false
    private fun changed() {
        if(notificationQueued)return
        notificationQueued=true
        handler.post{notificationQueued=false;listeners.toList().forEach{it()}}
    }
    fun invoke(id: String, cap: String, operation: String, args: JSONObject): JSONObject {
        permitted(id, "bus.invoke")
        requireEnabled(cap.substringBefore('/'))
        if (operation != "set") throw BridgeError("unsupported", "不支持的操作")
        val value = args.optDouble("value", Double.NaN)
        if (!value.isFinite()) throw BridgeError("invalidArgument", "需要有效数值")
        when (cap) {
            "official.core/brightness" -> {
                if (value !in 2.0..100.0) throw BridgeError("invalidArgument", "亮度范围 2–100%")
                if (!Settings.System.canWrite(context)) throw BridgeError("permissionDenied", "请授予修改系统设置权限")
                Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                val target = kotlin.math.round(value * 255 / 100).toInt()
                if (!Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, target) || Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) != target) throw BridgeError("readbackMismatch", "亮度回读不一致")
            }
            "official.core/volume" -> {
                if (value !in 0.0..100.0) throw BridgeError("invalidArgument", "音量范围 0–100%")
                val target = kotlin.math.round(value * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 100).toInt()
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) != target) throw BridgeError("readbackMismatch", "音量回读不一致")
            }
            else -> throw BridgeError("unavailable", "能力尚未接入")
        }
        refreshHardware()
        if(!args.optBoolean("transient"))core.rememberChange(core.selectedScope(),cap.substringAfter('/'),args)
        return obj("status" to "succeeded", "snapshot" to snapshot(cap))
    }
    fun executeControl(id: String, controlId: String): JSONObject {
        val c = control(id, controlId); requireEnabled(id)
        if(c.optString("kind")=="entry") { openPluginEntry(this,id,c.getString("entryId"));return obj("status" to "requested") }
        if(c.optString("kind")!="action")throw BridgeError("invalidArgument","请通过能力接口调整该控件")
        val results = JSONArray()
        val actions = c.array("actions").objects()
        if (actions.size > 16) throw BridgeError("invalidArgument", "动作过多")
        actions.forEach { a ->
            try { results.put(dispatch(id, a.getString("method"), a.optJSONObject("params") ?: JSONObject())) }
            catch (e: Exception) { throw BridgeError("partialFailure", "已完成 ${results.length()} 步：${e.message}") }
        }
        return obj("status" to "succeeded", "results" to results)
    }
    fun dispatch(id: String, method: String, p: JSONObject): Any = when(method) {
        "bus.listCapabilities" -> { permitted(id,"bus.read"); capabilities() }
        "bus.getSnapshot" -> { permitted(id,"bus.read"); refreshHardware(); snapshot(p.getString("capability")) }
        "bus.listContributions" -> { permitted(id,"bus.read"); contributions() }
        "bus.getDescriptor" -> { permitted(id,"bus.read"); requireEnabled(p.getString("pluginId")).manifest }
        "bus.invoke" -> invoke(id, p.getString("capability"), p.optString("operation", "set"), p.optJSONObject("arguments") ?: JSONObject())
        "plugin.executeControl" -> executeControl(id, p.getString("controlId"))
        "bus.executeContribution" -> { permitted(id,"bus.invoke"); val owner=p.getString("pluginId"); val item=p.getString("itemId"); if (!contributions().objects().any{it.optString("pluginId")==owner && it.optString("itemId")==item}) throw BridgeError("notFound","快捷项不存在"); val row=contributions().objects().first{it.optString("pluginId")==owner && it.optString("itemId")==item}; executeControl(owner,row.getString("controlId")) }
        "plugin.publishState" -> { val key=p.getString("capabilityId"); if (requireEnabled(id).manifest.array("capabilities").objects().none{it.optString("capabilityId")==key}) throw BridgeError("notFound","未声明能力"); publish("$id/$key",p.opt("value")); obj("status" to "succeeded") }
        "storage.get" -> context.getSharedPreferences("plugin_data_$id",0).getString(p.getString("key"),null)?.let { JSONTokener(it).nextValue() } ?: JSONObject.NULL
        "storage.set" -> { requireEnabled(id); val value=JSONArray().put(p.opt("value")).toString().let{it.substring(1,it.length-1)}; if(value.length>65536)throw BridgeError("invalidArgument","存储值过大"); context.getSharedPreferences("plugin_data_$id",0).edit().putString(p.getString("key"),value).apply(); obj("status" to "succeeded") }
        else -> if(method.startsWith("app.")) AppBridge(this).call(id,method,p) else throw BridgeError("notImplemented","接口尚未实现：$method")
    }
    fun dispatchAsync(id:String,method:String,p:JSONObject,done:(Any?,Exception?)->Unit) {
        try {
            requireEnabled(id)
            if(method=="plugin.executeControl")executeControlAsync(id,p.getString("controlId"),done)
            else if(method=="bus.executeContribution") {
                permitted(id,"bus.invoke")
                val owner=p.getString("pluginId")
                val item=contributions().objects().firstOrNull{it.getString("pluginId")==owner&&it.getString("itemId")==p.getString("itemId")}?:throw BridgeError("notFound","快捷项不存在")
                executeControlAsync(owner,item.getString("controlId"),done,id)
            }
            else if(method=="bus.invoke" && (EnginePacks.key(p.getString("capability"))!=null || (p.getString("capability").startsWith("official.core/") && p.getString("capability").substringAfter('/') in core.ids)))
                core.invoke(id,p.getString("capability").substringAfter('/'),p.optString("operation","set"),p.optJSONObject("arguments")?:JSONObject(),done)
            else if(method=="bus.invoke" && !p.getString("capability").startsWith("official.core/"))
                ScriptRuntime.get(context).invoke(id,p.getString("capability"),p.optString("operation","set"),p.optJSONObject("arguments")?:JSONObject(),done)
            else done(dispatch(id,method,p),null)
        }catch(e:Exception){done(null,e)}
    }
    private fun executeControlAsync(id:String,key:String,done:(Any?,Exception?)->Unit,initiator:String=id) {
        val c=control(id,key)
        if(c.optString("kind")=="entry"){openPluginEntry(this,id,c.getString("entryId"));done(obj("status" to "requested"),null);return}
        if(c.optString("kind")!="action")throw BridgeError("invalidArgument","请通过能力接口调整该控件")
        val actions=c.array("actions").objects();val results=JSONArray()
        fun next(i:Int) {
            if(i==actions.size){done(obj("status" to "succeeded","results" to results),null);return}
            val a=actions[i]
            // Delegating a built-in recorder button must retain the requesting plugin.
            val params=a.optJSONObject("params")?:JSONObject()
            val caller=if(params.optString("capability")=="official.core/recorder")initiator else id
            dispatchAsync(caller,a.getString("method"),params){v,e->
                if(e!=null)done(null,BridgeError("partialFailure","已完成 $i 步：${e.message}"))else{results.put(v);next(i+1)}
            }
        }
        next(0)
    }
    fun call(id: String, method: String, p: JSONObject = JSONObject(), done: (Any?, String?) -> Unit = { _, error -> if(error!=null)notice=error }) {
        if(method=="bus.invoke")studio.handheld.sidebar.console.navTrace{
            "invoke capability="+p.optString("capability")+" op="+p.optString("operation")
        }
        val invoke=Runnable { dispatchAsync(id,method,p){value,error->done(value,error?.message)} };if(android.os.Looper.myLooper()==handler.looper)invoke.run()else handler.post(invoke)
    }

    private fun validate(dir: File): JSONObject {
        val m=JSONObject(File(dir,"manifest.json").readText())
        val id=m.getString("pluginId")
        require(id.matches(Regex("[a-z][a-z0-9_.-]{2,80}")) && !id.startsWith("official.")) { "无效插件 ID" }
        require(m.getInt("apiVersion")==1 && m.optInt("minHostApi",1)<=2) { "不兼容的插件协议" }
        require(m.getString("name").length in 1..60 && m.getString("version").length in 1..30)
        val known=setOf("bus.read","bus.invoke","app.intent","app.media","app.notification","app.accessibility","app.http")
        require(m.strings("permissions").all{it in known}) { "未知权限" }
        for(key in listOf("capabilities","controls","consoleCards","sidebarItems","entries","slotProviders")) require(m.array(key).length()<=64) { "注册项过多" }
        val ids=m.array("controls").objects().map{it.getString("controlId")}; require(ids.size==ids.toSet().size) { "控制项 ID 重复" }
        for((array,key) in listOf("capabilities" to "capabilityId","controls" to "controlId","consoleCards" to "cardId","sidebarItems" to "itemId","entries" to "entryId","slotProviders" to "providerId")) {
            val keys=m.array(array).objects().map{it.getString(key)}
            require(keys.size==keys.toSet().size && keys.all{it.matches(Regex("[a-zA-Z0-9_.-]{1,80}"))}){"无效或重复的 $key"}
        }
        PageRegistry.validate(m,ids)
        fun local(path:String) {
            require(path.isNotBlank()&&!path.startsWith('/')&&!path.contains(':')&&!path.contains('\\')&&path.split('/').none{it==".."}){"无效入口路径"}
            val file=File(dir,path).canonicalFile
            require(file.path.startsWith(dir.canonicalPath+File.separator)&&file.isFile){"入口文件不存在"}
        }
        val run=m.getJSONObject("runtime")
        require(run.getString("kind") in setOf("declarative","script","web")){"未知运行方式"}
        if(run.has("script"))local(run.getString("script"))
        if(run.getString("kind")=="script")require(run.has("script"))
        if(run.has("ui"))local(run.getString("ui"))
        val entries=m.array("entries").objects().map{it.getString("entryId")}
        m.array("entries").objects().forEach{local(it.getString("path"))}
        m.array("slotProviders").objects().forEach{require(it.getString("slot") in setOf("slot.sidebar","slot.hud","slot.lockscreen"));local(it.getString("entry"))}
        m.array("controls").objects().forEach { c->
            require(c.optString("kind") in setOf("slider","toggle","segment","action","metric","entry")){"未知控件类型"}
            if(c.optString("kind")=="slider")require(c.getDouble("min").isFinite()&&c.getDouble("max").isFinite()&&c.getDouble("min")<c.getDouble("max"))
            if(c.optString("kind")=="entry")require(c.getString("entryId") in entries)
            require(c.array("actions").length()<=16)
            require(c.array("actions").objects().all{it.optString("method") in setOf("bus.invoke","app.launch","app.media.command","app.broadcast","app.notification","app.accessibility","app.http")}){"不支持的组合动作"}
        }
        m.array("consoleCards").objects().forEach { c -> require(c.optString("layoutType") in setOf("standard_controls","metric_grid","custom_entry")); require(c.strings("items").all{it in ids}) }
        m.array("sidebarItems").objects().forEach { require(it.getString("controlId") in ids) }
        return m
    }
    private fun staging() = File(root,"staging/${UUID.randomUUID()}").apply{mkdirs()}
    fun installZip(input: InputStream, source: String): String {
        val stage=staging(); var total=0L; var count=0;val paths=mutableSetOf<String>()
        try {
            ZipInputStream(input).use { zip -> while(true) {
                val e=zip.nextEntry ?: break
                require(++count<=256) { "文件数量超限" }
                val path=e.name.replace('\\','/')
                require(paths.add(path)){"包内路径重复"}
                require(!path.startsWith('/') && !path.contains(':') && path.split('/').none{it==".."}) { "无效包路径" }
                val file=File(stage,path).canonicalFile
                require(file.path.startsWith(stage.canonicalPath+File.separator))
                require(!path.endsWith(".dex") && !path.endsWith(".so")) { "仅支持免编译插件" }
                if(e.isDirectory){file.mkdirs();continue}
                file.parentFile!!.mkdirs(); var size=0
                file.outputStream().use { out -> val b=ByteArray(8192); while(true){val n=zip.read(b);if(n<0)break;size+=n;total+=n;require(size<=4*1024*1024 && total<=16*1024*1024){"插件包过大"};out.write(b,0,n)} }
            } }
            return commit(stage,source)
        } finally { stage.deleteRecursively() }
    }
    fun installTree(uri: Uri): String {
        val stage=staging(); var total=0L; var count=0
        fun copy(parentId:String, dest:File) {
            val children=DocumentsContract.buildChildDocumentsUriUsingTree(uri,parentId)
            context.contentResolver.query(children,arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE),null,null,null)?.use { cur ->
                while(cur.moveToNext()) {
                    require(++count<=256);val name=cur.getString(1);require(!name.contains('/')&&!name.contains('\\')&&name!="..")
                    val f=File(dest,name);if(cur.getString(2)==DocumentsContract.Document.MIME_TYPE_DIR){f.mkdirs();copy(cur.getString(0),f)}else{
                        require(!name.endsWith(".so")&&!name.endsWith(".dex"));val data=context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(uri,cur.getString(0)))!!.use{it.readLimited(4*1024*1024+1)};total+=data.size;require(data.size<=4*1024*1024&&total<=16*1024*1024);f.writeBytes(data)
                    }
                }
            }
        }
        try{copy(DocumentsContract.getTreeDocumentId(uri),stage);return commit(stage,uri.toString())}finally{stage.deleteRecursively()}
    }
    private fun commit(stage:File,source:String):String {
        val m=validate(stage);val id=m.getString("pluginId");val old=get(id)
        val active=File(root,"active/$id");val previous=File(root,"previous/$id");active.parentFile!!.mkdirs();previous.parentFile!!.mkdirs()
        invalidators.toList().forEach{it(id)}
        if(previous.exists())previous.deleteRecursively()
        if(active.exists())Files.move(active.toPath(),previous.toPath())
        try{Files.move(stage.toPath(),active.toPath())}catch(e:Exception){if(previous.exists())Files.move(previous.toPath(),active.toPath());throw e}
        val fresh=m.strings("permissions")
        val targetExpansion=listOf("packages","hosts").any { key->
            val existing=old?.manifest?.optJSONObject("targets")?.strings(key)?:emptyList()
            val requested=m.optJSONObject("targets")?.strings(key)?:emptyList()
            !existing.containsAll(requested)
        }
        if(old==null || !old.permissions.containsAll(fresh) || targetExpansion)prefs.edit().putBoolean("enabled.$id",false).apply()
        prefs.edit().putString("previousSource.$id",prefs.getString("source.$id",null)).apply()
        prefs.edit().putString("source.$id",source).apply();loadPackages();notice="已导入 ${m.getString("name")}"
        return id
    }
    fun reload(id:String) {
        val source=prefs.getString("source.$id",null)?:throw BridgeError("notFound","无导入来源")
        when { source.startsWith("asset:") -> context.assets.open("plugins/${source.substringAfter(':')}").use{installZip(it,source)}
            DocumentsContract.isTreeUri(Uri.parse(source)) -> installTree(Uri.parse(source))
            else -> context.contentResolver.openInputStream(Uri.parse(source))!!.use{installZip(it,source)} }
    }
    fun rollback(id:String) {
        require(id.matches(Regex("[a-z][a-z0-9_.-]{2,80}"))&&!id.startsWith("official."))
        val active=File(root,"active/$id");val previous=File(root,"previous/$id");require(previous.exists()){ "没有上一版" }
        invalidators.toList().forEach{it(id)};val temp=File(root,"swap-${UUID.randomUUID()}")
        Files.move(active.toPath(),temp.toPath())
        try { Files.move(previous.toPath(),active.toPath());Files.move(temp.toPath(),previous.toPath()) }
        catch(e:Exception){if(!active.exists()&&temp.exists())Files.move(temp.toPath(),active.toPath());throw e}
        val source=prefs.getString("source.$id",null)
        prefs.edit().putString("source.$id",prefs.getString("previousSource.$id",null)).putString("previousSource.$id",source).putBoolean("enabled.$id",false).apply()
        loadPackages();notice="已回滚，请核对权限后启用"
    }
    companion object {
        @Volatile private var instance:PackageRuntime?=null
        @JvmStatic fun get(c:Context):PackageRuntime = instance ?: synchronized(this){instance ?: PackageRuntime(c.applicationContext).also{instance=it}}
    }
}
