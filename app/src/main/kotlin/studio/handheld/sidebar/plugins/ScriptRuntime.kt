package studio.handheld.sidebar.plugins

import android.content.Context
import androidx.javascriptengine.JavaScriptSandbox
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.IsolateStartupParameters
import com.google.common.util.concurrent.ListenableFuture
import org.json.*
import java.io.File
import java.util.UUID
import java.util.concurrent.Executor

/** Headless isolates are event driven: no hidden WebView and no polling JS timer. */
class ScriptRuntime private constructor(private val context: Context) {
    private val runtime = PackageRuntime.get(context)
    private val executor = Executor { runtime.handler.post(it) }
    private var sandbox: JavaScriptSandbox? = null
    private var probing = false
    private val sessions = mutableMapOf<String, Session>()
    private val pending = mutableMapOf<String, (Any?, Exception?) -> Unit>()

    init { runtime.invalidators.add { id ->
        if(id=="@slot")return@add
        if(id == "*") sessions.keys.toList().forEach(::stop) else stop(id)
        runtime.handler.post { sync() }
    } }

    fun probeAndSync() {
        if(sandbox != null) { sync(); return }
        if(probing) return
        probing = true
        if(!JavaScriptSandbox.isSupported()) {
            report("JavaScriptEngine: unsupported · L1 未启动（L0/L2 可用）")
            return
        }
        listen(JavaScriptSandbox.createConnectedInstanceAsync(context), { engine ->
            sandbox = engine
            val features=listOf(JavaScriptSandbox.JS_FEATURE_MESSAGE_PORTS,JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION,JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)
            report("JavaScriptEngine 1.1.1 · sandbox connected · "+features.joinToString { "$it=${engine.isFeatureSupported(it)}" })
            sync()
        }, { report("JavaScriptEngine: ${it.message} · L1 不可用") })
    }

    private fun report(value:String) {
        runtime.engineReport=value
        File(context.getExternalFilesDir("diagnostics"),"l1-engine.txt").writeText("${System.currentTimeMillis()} $value\n")
    }

    fun sync() {
        if(sandbox == null) { if(!probing)probeAndSync(); return }
        val wanted=runtime.packages.filter { it.enabled && it.manifest.optJSONObject("runtime")?.has("script")==true }
        sessions.keys.filter { key->wanted.none { it.id==key } }.toList().forEach(::stop)
        wanted.filter { it.id !in sessions }.forEach { p ->
            try {
                val options=IsolateStartupParameters()
                if(sandbox!!.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE))options.setMaxHeapSizeBytes(16L*1024*1024)
                options.setMaxEvaluationReturnSizeBytes(256*1024)
                val session=Session(p,sandbox!!.createIsolate(options))
                sessions[p.id]=session
                session.start()
            } catch(e:Exception) { runtime.notice="${p.name}：${e.message}" }
        }
    }

    fun stop(id:String) { sessions.remove(id)?.close() }
    fun invoke(caller:String,cap:String,op:String,args:JSONObject,done:(Any?,Exception?)->Unit) {
        try {
            if(pending.size>=64)throw BridgeError("busy","并发插件调用过多")
            runtime.permitted(caller,"bus.invoke")
            val owner=runtime.requireEnabled(cap.substringBefore('/'))
            val key=cap.substringAfter('/')
            val c=owner.manifest.array("capabilities").objects().firstOrNull { it.optString("capabilityId")==key }
                ?:throw BridgeError("notFound","未声明能力")
            if(op !in c.strings("operations"))throw BridgeError("unsupported","未声明操作")
            val session=sessions[owner.id] ?:throw BridgeError("unavailable","脚本未运行")
            if(key !in session.handlers)throw BridgeError("unavailable","处理器未注册")
            val request=UUID.randomUUID().toString()
            pending[request]=done
            session.requests.add(request)
            session.push(obj("event" to "invoke","requestId" to request,"capabilityId" to key,"operation" to op,"arguments" to args))
            runtime.handler.postDelayed({pending.remove(request)?.invoke(null,BridgeError("timeout","插件调用超时"));session.requests.remove(request)},5000)
        }catch(e:Exception){done(null,e)}
    }

    private inner class Session(val pkg:PluginPackage,val isolate:JavaScriptIsolate) {
        var alive=true
        val handlers=mutableSetOf<String>()
        val requests=mutableSetOf<String>()
        val subscriptions=mutableSetOf<String>()
        val listener:()->Unit={ subscriptions.toList().forEach { push(obj("event" to "state","capability" to it,"snapshot" to runtime.snapshot(it))) } }
        fun start() {
            runtime.listeners.add(listener)
            val sdk=context.assets.open("odin-sdk.js").bufferedReader().use { it.readText() }
            val script=File(pkg.directory!!,pkg.manifest.getJSONObject("runtime").getString("script")).readText()
            evaluate("var __outbox=[]; var __odin={postMessage:function(s){__outbox.push(s)}};\n$sdk\n$script\n; 'started'", { drain() })
        }
        fun evaluate(code:String,done:(String)->Unit={}) {
            if(!alive)return
            val future=isolate.evaluateJavaScriptAsync(code)
            var completed=false
            listen(future, { completed=true;if(alive)done(it) }, { completed=true;if(alive){runtime.notice="${pkg.name} 脚本退出：${it.message}";stop(pkg.id)} })
            runtime.handler.postDelayed({if(alive&&!completed){runtime.notice="${pkg.name} 脚本超时";stop(pkg.id)}},5000)
        }
        fun drain() {
            evaluate("JSON.stringify(__outbox.splice(0,64))") { raw ->
                runCatching { val a=JSONArray(raw);for(i in 0 until a.length())handle(JSONObject(a.getString(i))) }
                    .onFailure { runtime.notice="脚本消息无效：${it.message}";stop(pkg.id) }
            }
        }
        fun push(message:JSONObject) = evaluate("__odin.onmessage({data:${JSONObject.quote(message.toString())}}); 'delivered'", { drain() })
        fun handle(q:JSONObject) {
            val id=q.getLong("id");val method=q.getString("method");val p=q.optJSONObject("params")?:JSONObject()
            fun reply(result:Any?,error:Exception?) {
                push(if(error==null)obj("id" to id,"ok" to true,"result" to result)else obj("id" to id,"ok" to false,"error" to obj("code" to ((error as? BridgeError)?.code?:"failed"),"message" to error.message)))
            }
            try {
                when(method) {
                    "plugin.registerHandler"->{val key=p.getString("capabilityId");require(pkg.manifest.array("capabilities").objects().any{it.optString("capabilityId")==key});handlers.add(key);reply(obj("status" to "registered"),null)}
                    "plugin.handlerResult"->{val key=p.getString("requestId");if(requests.remove(key))pending.remove(key)?.invoke(p.opt("value"),if(p.has("error"))BridgeError("pluginError",p.getString("error"))else null);reply(JSONObject(),null)}
                    "bus.subscribe"->{runtime.permitted(pkg.id,"bus.read");subscriptions.add(p.getString("capability"));reply(runtime.snapshot(p.getString("capability")),null)}
                    "bus.unsubscribe"->{subscriptions.remove(p.getString("capability"));reply(JSONObject(),null)}
                    else->runtime.dispatchAsync(pkg.id,method,p,::reply)
                }
            }catch(e:Exception){reply(null,e)}
        }
        fun close(){runtime.core.ownerLost(pkg.id);alive=false;runtime.listeners.remove(listener);requests.forEach{pending.remove(it)?.invoke(null,BridgeError("disconnected","插件已停止"))};requests.clear();isolate.close();pkg.manifest.array("capabilities").objects().forEach{runtime.publish("${pkg.id}/${it.getString("capabilityId")}",null,"unavailable")}}
    }

    private fun <T> listen(future:ListenableFuture<T>,done:(T)->Unit,failed:(Exception)->Unit) {
        future.addListener({try{done(future.get())}catch(e:Exception){failed(e)}},executor)
    }
    companion object {
        private var instance:ScriptRuntime?=null
        fun get(context:Context):ScriptRuntime=instance?:ScriptRuntime(context.applicationContext).also{instance=it}
    }
}
