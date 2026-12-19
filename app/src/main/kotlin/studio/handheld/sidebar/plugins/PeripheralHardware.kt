package studio.handheld.sidebar.plugins

import org.json.JSONArray
import org.json.JSONObject
import studio.handheld.sidebar.*
import java.util.concurrent.Executors

/** OEM devices are bus providers, never owned by a particular page. */
class PeripheralHardware(private val r:PackageRuntime){
    val gamepad=GamepadRuntime(r)
    private val worker=Executors.newSingleThreadExecutor()
    private val pending=mutableMapOf<String,JSONObject>()
    private val revisions=mutableMapOf<String,Int>()
    private val timers=mutableMapOf<String,Runnable>()
    private val callbacks=mutableMapOf<String,(Any?,Exception?)->Unit>()
    private var sampling=false
    private val lastSubmit=mutableMapOf<String,Long>()
    private val prefs=r.context.getSharedPreferences("peripheral_config",0)
    fun sample(){
        if(sampling)return;sampling=true
        val versions=revisions.toMap()
        worker.execute{
            val result=listOf("rgb","displayColor","performance").associateWith {id->runCatching{request(obj("op" to "$id-status"))}}
            r.handler.post{sampling=false;result.forEach{(id,value)->if(id !in pending&&versions[id]==revisions[id])value.fold({publish(id,it)},{r.publish("official.core/$id",obj("error" to it.message),"unavailable","OEM channel")})}}
        }
    }
    private fun request(args:JSONObject):JSONObject{val reply=ShellBridge.request(args);if(!reply.optBoolean("ok"))throw BridgeError("deviceError",reply.optString("error"));return reply}
    private fun publish(id:String,value:JSONObject){
        if(id=="rgb")value.put("sync",prefs.getBoolean("rgbSync",true))
        if(id=="displayColor")value.put("preset",prefs.getString("colorPreset","自定义"))
        r.publish("official.core/$id",value,if(id=="performance")"unsupported"else"ready","OEM settings + device channel")
    }
    fun invoke(id:String,operation:String,args:JSONObject,done:(Any?,Exception?)->Unit){
        if(id=="gamepad"){gamepad.operation(operation,args,done);return}
        require(operation in listOf("set","configure","reset"))
        if(id=="performance")throw BridgeError("unsupported","原厂性能模式接口未实现；不伪造模式写入")
        val next=JSONObject((pending[id]?:JSONObject()).toString());args.keys().forEach{next.put(it,args.get(it))}
        if(operation=="reset"){
            when(id){"displayColor"->{next.put("saturation",100).put("nightActive",false).put("temperature",3335).put("muraFilter",false).put("colorMode",0).put("preset","标准")}
                "rgb"->next.put("left","#2BE0D8").put("right","#2BE0D8").put("brightness",50).put("effect","常亮")
            }
        }
        if(id=="rgb"&&args.has("sync"))prefs.edit().putBoolean("rgbSync",args.getBoolean("sync")).apply()
        if(id=="displayColor"&&operation!="reset"&&!args.has("preset"))next.put("preset","自定义")
        if(id=="displayColor"&&next.has("preset")){
            val preset=next.getString("preset");prefs.edit().putString("colorPreset",preset).apply()
            when(preset){"标准"->next.put("nightActive",false).put("saturation",100).put("colorMode",0)
                "鲜艳"->{val modes=r.snapshot("official.core/displayColor").optJSONObject("value")?.optJSONArray("supportedColorModes");if((0 until (modes?.length()?:0)).none{modes?.optInt(it)==1})throw BridgeError("unsupported","本机没有鲜艳色彩模式");next.put("nightActive",false).put("saturation",100).put("colorMode",1)}
                "护眼"->next.put("nightActive",true).put("temperature",3335)}
        }
        pending[id]=next;val version=(revisions[id]?:0)+1;revisions[id]=version
        callbacks.remove(id)?.invoke(obj("status" to "superseded"),null);callbacks[id]=done
        val current=r.snapshot("official.core/$id").optJSONObject("value")?:JSONObject()
        // Keep one confirmed snapshot; rapid color-wheel events must not nest reported recursively.
        val before=current.optJSONObject("reported")?:current
        val desired=JSONObject(before.toString());next.keys().forEach{desired.put(it,next.get(it))};desired.put("pending",true).put("reported",before)
        r.publish("official.core/$id",desired,"ready","desired; awaiting OEM")
        timers.remove(id)?.let{r.handler.removeCallbacks(it)}
        val send=Runnable{lastSubmit[id]=android.os.SystemClock.uptimeMillis();worker.execute{val result=runCatching{request(JSONObject(next.toString()).put("op","$id-set"))};r.handler.post{if(revisions[id]==version){pending.remove(id);timers.remove(id);val callback=callbacks.remove(id);result.fold({publish(id,it);callback?.invoke(obj("status" to "succeeded","reported" to it),null)},{publish(id,before);callback?.invoke(null,it as? Exception?:Exception(it))})}}}}
        timers[id]=send;r.handler.postDelayed(send,(110-(android.os.SystemClock.uptimeMillis()-(lastSubmit[id]?:0))).coerceAtLeast(0))
    }
    fun cancel(){gamepad.cancel()}
}
