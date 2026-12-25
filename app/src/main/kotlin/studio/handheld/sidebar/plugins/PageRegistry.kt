package studio.handheld.sidebar.plugins

import org.json.JSONObject

/** Route identity survives insertion, reordering, and the loss of another package. */
data class PageSpec(
    val key:String, val title:String, val icon:String, val owner:String="",
    val def:JSONObject?=null, val group:String=key
)

object PageRegistry {
    private val main=listOf(
        PageSpec("home","总览","home"),PageSpec("performance","性能调节","performance"),
        PageSpec("cooling","散热控制","fan"),
        PageSpec("monitor","性能监控","monitor"),PageSpec("peripherals","外设与按键","peripherals"),
        PageSpec("plugins","插件中心","plugins"))
    private val quick=listOf(
        PageSpec("common","控制","common"),PageSpec("performance","性能","performance"),
        PageSpec("monitor","监控","monitor"),PageSpec("peripherals","外设","peripherals"),
        PageSpec("plugins","插件","plugins"))
    val legacy=listOf("home","performance","monitor","peripherals",EnginePacks.VISUAL+"/visual","plugins","plugins")

    fun pages(packs:List<PluginPackage>,sidebar:Boolean):List<PageSpec> {
        val base=if(sidebar)quick else main
        val field=if(sidebar)"sidebarPages" else "consolePages"
        val core=packs.any { it.id=="official.core" && it.enabled }
        val extra=packs.filter{it.enabled && (core || it.id!=EnginePacks.VISUAL)}.flatMap { pack->
            pack.manifest.array(field).objects().map { m->
                val key=pack.id+"/"+m.getString("id")
                val visual = !sidebar && pack.id == EnginePacks.VISUAL && m.getString("id")=="visual"
                PageSpec(key,if(visual)"画面强化" else m.getString("title"),if(visual)"enhancement" else m.optString("icon","plugins"),pack.id,m,
                    if(pack.id==EnginePacks.VISUAL)m.optString("group",key) else key)
            }
        }.sortedBy { it.key }.groupBy { page->
            val after=page.def!!.optString("after").removePrefix("core.")
            base.dropLast(1).find{it.key==after}?.key ?: base[base.lastIndex-1].key
        }
        return base.flatMap{listOf(it)+extra[it.key].orEmpty()}
    }

    fun validate(manifest:JSONObject, controls:List<String>) {
        for(field in listOf("consolePages","sidebarPages")){
            val ids=mutableSetOf<String>()
            val defs=manifest.array(field)
            require(defs.length()<=8 && defs.objects().size==defs.length()){"页面数量或格式有误"}
            for(page in defs.objects()){
                val key=page.getString("id")
                require(key.matches(Regex("[a-zA-Z0-9_.-]{1,64}")) && ids.add(key)){"页面 ID 无效或重复"}
                require(page.getString("title").trim().length in 1..32){"页面标题无效"}
                val items=page.strings("items")
                require(items.size in 1..32 && items.distinct()==items && items.all{it in controls}){"页面必须引用有效控件"}
            }
        }
    }
}
