package studio.handheld.sidebar.plugins

import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

val gestures = linkedMapOf("single" to "单击", "double" to "双击", "triple" to "三击", "long" to "长按")
val padCommands = linkedMapOf(
    "sidebar" to "呼出侧栏", "console" to "打开控制台", "hudStandard" to "标准监控", "hudOff" to "关闭监控",
    "recorderToggle" to "开始 / 停止录制", "fanFactory" to "原厂温控", "framegenStart" to "开启补帧",
    "framegenStop" to "停止补帧", "upscaleStart" to "开启超分", "upscaleStop" to "停止超分"
)
val padKeys get() = GamepadRuntime.codes.keys
data class PadStep(val op:String, val key:String="", val ms:Int=0) {
    fun json() = if(op=="wait") obj("op" to op,"ms" to ms) else obj("op" to op,"key" to key)
    companion object {
        const val MAX_STEPS=512
        const val MAX_TIME=180000
        fun read(j:JSONObject)=PadStep(j.getString("op"),j.optString("key"),j.optInt("ms"))
        fun validate(steps:List<PadStep>):String? {
            if(steps.size !in 1..MAX_STEPS)return "请添加事件，最多 $MAX_STEPS 个"
            val held=mutableSetOf<String>()
            var duration=0
            for(s in steps) when(s.op){
                "down" -> if(s.key !in padKeys || !held.add(s.key))return s.key+" 重复按下或无效"
                "up" -> if(!held.remove(s.key))return s.key+" 缺少按下"
                "wait" -> if(s.ms !in 1..60000)return "等待范围 1–60000 ms" else duration+=s.ms
                else -> return "未知事件"
            }
            if(held.isNotEmpty())return "尚未抬起 "+held.joinToString(" + ")
            if(steps.none{it.op=="down"})return "请添加按键"
            return if(duration>MAX_TIME)"宏最长 3 分钟" else null
        }
    }
}

/** One committed document. Old configuration is retained as migration backup, never written back. */
internal class PadLibrary(private val prefs:SharedPreferences) {
    private fun fresh(name:String) = obj("id" to UUID.randomUUID().toString(),"name" to name,
        "enabled" to false,"gapMs" to 260,"holdMs" to 450,"bindings" to obj(),"macros" to JSONArray())
    private fun current(doc:JSONObject) = doc.getJSONArray("profiles").objects().first{it.getString("id")==doc.getString("activeId")}
    private var root = prefs.getString("profiles_v2",null)?.let(::JSONObject) ?: run {
        val p=fresh("默认配置")
        val old=runCatching{JSONObject(prefs.getString("configuration","{}")!!)}.getOrElse{obj()}
        p.put("enabled",old.optBoolean("enabled"))
        legacy(p,old)
        obj("activeId" to p.getString("id"),"profiles" to JSONArray().put(p)).also(::persist)
    }
    val active get()=current(root)
    private fun persist(doc:JSONObject){prefs.edit{putString("profiles_v2",doc.toString())}}
    fun snapshot():JSONObject {
        val list=root.getJSONArray("profiles").objects().map{obj("id" to it.getString("id"),"name" to it.getString("name"),"enabled" to it.getBoolean("enabled"))}
        val mapping=obj();val turbo=obj()
        val bindings=active.getJSONObject("bindings")
        for(k in padKeys){
            val a=bindings.optJSONObject(k)?.optJSONObject("single")?:continue
            if(a.getString("type") in listOf("key","turbo")){
                mapping.put(k,a.getString("target"))
                turbo.put(k,a.getString("type")=="turbo")
            }
        }
        return JSONObject(active.toString()).put("mapping",mapping).put("turbo",turbo).put("profiles",JSONArray(list)).put("activeId",root.getString("activeId"))
            .put("gestures",JSONArray(gestures.keys)).put("commands",JSONObject(padCommands))
    }
    private fun put(p:JSONObject,key:String,gesture:String,a:JSONObject?){
        require(key in padKeys && gesture in gestures){"无效的按键或手势"}
        val b=p.getJSONObject("bindings")
        val row=b.optJSONObject(key)?:obj()
        row.put(gesture,a)
        b.put(key,row.takeIf{it.length()!=0})
    }
    private fun legacy(p:JSONObject,old:JSONObject) {
        val map=old.optJSONObject("mapping")?:obj()
        val turbo=old.optJSONObject("turbo")?:obj()
        for(key in padKeys){
            val dest=map.optString(key,key)
            if(dest in padKeys && (key!=dest || turbo.optBoolean(key)))
                put(p,key,"single",obj("type" to if(turbo.optBoolean(key))"turbo" else "key","target" to dest))
        }
        for((index,m) in old.array("macros").objects().withIndex()){
            val steps=mutableListOf<PadStep>()
            m.array("steps").objects().forEach {
                val key=it.optString("key")
                steps+=listOf(PadStep("down",key),PadStep("wait",ms=55),PadStep("up",key),PadStep("wait",ms=it.optInt("delay")-55))
            }
            if(PadStep.validate(steps)!=null)continue
            val id="legacy-$index"
            val label=m.optString("name").ifBlank{"宏 "+(index+1)}
            val names=p.array("macros").objects().map{it.optString("name")}
            val name=if(label !in names)label else generateSequence(2){it+1}.map{"$label · $it"}.first{it !in names}
            p.getJSONArray("macros").put(obj("id" to id,"name" to name,"steps" to JSONArray(steps.map{it.json()})))
            val key=m.optString("trigger")
            if(key in padKeys)put(p,key,"single",obj("type" to "macro","target" to id))
        }
    }
    /** Compatibility patches affect the single tap only. Never erase gestures or newer macros. */
    private fun patchKeys(p:JSONObject,args:JSONObject){
        val map=args.optJSONObject("mapping")?:obj()
        val turbo=args.optJSONObject("turbo")?:obj()
        for(key in map.keys().asSequence().toSet()+turbo.keys().asSequence().toSet()){
            val row=p.getJSONObject("bindings").optJSONObject(key)
            val old=row?.optJSONObject("single")
            val prev=old?.takeIf{it.optString("type") in listOf("key","turbo")}
            if(!map.has(key) && !turbo.getBoolean(key) && prev==null)continue
            val dest=map.optString(key,prev?.optString("target")?:key)
            val burst=turbo.optBoolean(key,prev?.optString("type")=="turbo")
            require(!burst || row==null || row.length()==0 || row.length()==1 && row.has("single")){"连发与其他手势冲突"}
            val a=obj("type" to if(burst)"turbo" else "key","target" to dest)
            put(p,key,"single",if(!burst && dest==key)null else action(p,a,"single"))
        }
    }
    private fun action(p:JSONObject,a:JSONObject,gesture:String):JSONObject {
        val type=a.getString("type")
        val target=a.getString("target")
        val result=obj("type" to type,"target" to target)
        when(type){
            "key","turbo" -> {
                require(target in padKeys)
                if(type=="turbo"){
                    require(target!="HOME" && target!="BACK"){"系统导航键不能连发"}
                    require(gesture=="long" || gesture=="single"){"连发需要持续按住"}
                    val ms=a.optInt("intervalMs",120)
                    require(ms in 60..1000)
                    result.put("intervalMs",ms)
                }
            }
            "macro" -> require(p.array("macros").objects().any{it.getString("id")==target}){"宏已删除"}
            "command" -> require(target in padCommands)
            "app" -> require(target.length<=255 && target.matches(Regex("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+"))){"无效的应用包名"}
            else -> error("不支持的动作")
        }
        return result
    }
    fun update(op:String,a:JSONObject){
        val doc=JSONObject(root.toString())
        val list=doc.getJSONArray("profiles")
        val p=current(doc)
        val profiles=list.objects()
        val id=p.getString("id")
        val macros=p.getJSONArray("macros")
        if(a.has("profileId"))require(a.getString("profileId")==id){"配置已切换，请重新打开"}
        fun name(rows:List<JSONObject>,except:String?=null):String{
            val n=a.getString("name").trim()
            require(n.length in 1..32 && n.none{it.isISOControl()}){"名称需要 1–32 个字符"}
            require(rows.none{it.getString("name")==n && it.getString("id")!=except}){"名称已存在"}
            return n
        }
        when(op){
            "createProfile","duplicateProfile" -> {
                val n=name(profiles)
                val next=if(op=="createProfile")fresh(n) else JSONObject(p.toString()).put("id",UUID.randomUUID().toString()).put("name",n)
                list.put(next);doc.put("activeId",next.getString("id"))
            }
            "renameProfile" -> p.put("name",name(profiles,id))
            "selectProfile" -> {
                val selected=a.getString("id")
                require(profiles.any{it.optString("id")==selected}){"配置不存在"}
                doc.put("activeId",selected)
            }
            "deleteProfile" -> {
                require(profiles.size>1){"请至少保留一份配置"}
                list.remove(profiles.indexOf(p));doc.put("activeId",list.getJSONObject(0).getString("id"))
            }
            "reset" -> list.put(profiles.indexOf(p),fresh(p.getString("name")).put("id",id))
            "configure","set" -> {
                require(a.keys().asSequence().all{it in listOf("profileId","enabled","gapMs","holdMs","mapping","turbo")}){"请使用 bind 和 saveMacro 编辑配置"}
                if(a.has("mapping") || a.has("turbo"))patchKeys(p,a)
                if(a.has("enabled"))p.put("enabled",a.getBoolean("enabled"))
                if(a.has("gapMs"))p.put("gapMs",a.getInt("gapMs").also{require(it in 120..500)})
                if(a.has("holdMs"))p.put("holdMs",a.getInt("holdMs").also{require(it in 250..1500)})
            }
            "bind" -> {
                val key=a.getString("key");val g=a.getString("gesture")
                require(a.has("action"))
                put(p,key,g,if(a.isNull("action"))null else action(p,a.getJSONObject("action"),g))
                val row=p.getJSONObject("bindings").optJSONObject(key)
                require(row?.optJSONObject("single")?.optString("type")!="turbo" || row.length()==1){"按住连发请单独使用，或改绑到长按"}
            }
            "saveMacro","deleteMacro" -> {
                val mid=a.optString("id").ifBlank{UUID.randomUUID().toString()}
                val index=macros.objects().indexOfFirst{it.getString("id")==mid}
                if(op=="deleteMacro"){
                    require(index>=0)
                    macros.remove(index)
                    for(key in padKeys)for(g in gestures.keys){
                        val v=p.getJSONObject("bindings").optJSONObject(key)?.optJSONObject(g)?:continue
                        if(v.optString("type")=="macro" && v.optString("target")==mid)put(p,key,g,null)
                    }
                }else{
                    require(index>=0 || a.optString("id").isEmpty()){"宏已删除"}
                    val raw=a.getJSONArray("steps")
                    require(raw.length() in 1..PadStep.MAX_STEPS)
                    val steps=(0 until raw.length()).map{PadStep.read(raw.getJSONObject(it))}
                    PadStep.validate(steps)?.let{error(it)}
                    val m=obj("id" to mid,"name" to name(macros.objects(),mid),"steps" to JSONArray(steps.map{it.json()}))
                    macros.put(if(index<0)macros.length() else index,m)
                }
            }
            else -> error("未知按键操作")
        }
        persist(doc);root=doc
    }
}
