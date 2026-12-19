package studio.handheld.sidebar.console

import android.content.Intent
import android.view.KeyEvent as AK
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import studio.handheld.sidebar.plugins.*

internal val PadAmber=Color(0xffffc07a)
internal val PadRed=Color(0xffff9898)
internal val PadMint=Color(0xff86dfbd)
internal fun Modifier.padSurface()=background(Color(0xff101923),RoundedCornerShape(7.dp)).border(1.dp,Edge,RoundedCornerShape(7.dp))
internal fun padLabel(key:String)=when(key){"UP"->"↑";"DOWN"->"↓";"LEFT"->"←";"RIGHT"->"→";"BACK"->"返回";else->key}

internal fun UiStore.pad(op:String,profile:String,a:JSONObject=obj(),ok:(JSONObject)->Unit={}){
    runtime.call("official.core","bus.invoke",obj("capability" to "official.core/gamepad","operation" to op,
        "arguments" to a.put("profileId",profile))){v,error->
        if(error!=null)Toast.makeText(runtime.context,error,Toast.LENGTH_SHORT).show()
        else ok((v as JSONObject).getJSONObject("reported"))
    }
}

@Composable
internal fun PadDialog(title:String,close:()->Unit,content:@Composable ColumnScope.()->Unit){
    val density=LocalDensity.current
    val store=LocalStore.current
    DisposableEffect(Unit){store.popupDepth++;onDispose{store.popupDepth--}}
    Dialog(close,properties=DialogProperties(usePlatformDefaultWidth=false)){
        val dialogSession=remember{NavigationSession()}
        CompositionLocalProvider(LocalDensity provides density,LocalColumnNavigation provides null,LocalColumnBoard provides null,LocalNavigation provides dialogSession){
            val view=LocalView.current
            DisposableEffect(view){val dispose=bindWindowAxes(view,dialogSession);onDispose{dialogSession.finish();dispose()}}
            Column(Modifier.width(568.dp).heightIn(max=610.dp).glass().padding(23.dp)
                .onPreviewKeyEvent{
                    val e=it.nativeKeyEvent
                    if(e.duplicateAction())true else when(e.keyCode){
                        AK.KEYCODE_BUTTON_B,AK.KEYCODE_ESCAPE,AK.KEYCODE_BACK->{
                            if(e.action==AK.ACTION_DOWN){
                                if(dialogSession.edit!=null)dialogSession.finish() else close()
                            }
                            true
                        }
                        AK.KEYCODE_BUTTON_A->{view.dispatchKeyEvent(AK(e.downTime,e.eventTime,e.action,AK.KEYCODE_DPAD_CENTER,e.repeatCount));true}
                        else->false
                    }
                }.verticalScroll(rememberScrollState()),Arrangement.spacedBy(16.dp)){
                TextLine(title,21,Ink,bold=true)
                content()
            }
        }
    }
}

@Composable
internal fun DialogButtons(close:()->Unit,label:String,enabled:Boolean=true,destructive:Boolean=false,apply:()->Unit){
    Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(12.dp)){
        CButton("取消",Modifier.weight(1f).height(42.dp).padSurface(),onClick=close)
        CButton(label,Modifier.weight(1f).height(42.dp).padSurface(),selected=!destructive,enabled=enabled,textColor=if(destructive)PadRed else null,onClick=apply)
    }
}

@Composable
fun ProfileSelect(modifier:Modifier){
    val s=LocalStore.current
    val p=s.objectValue("gamepad")
    val options=p.array("profiles").objects().associate{it.getString("name") to it.getString("id")}
    SelectControl("按键配置",options.keys.toList(),p.optString("name","默认配置"),{v->
        s.pad("selectProfile",p.optString("id"),obj("id" to options[v]))
    },modifier,options.size>1 && !PadRecorder.active)
}

@Composable
fun InputWorkspace(){
    val s=LocalStore.current
    val p=s.objectValue("gamepad")
    val id=p.optString("id")
    if(id.isEmpty()){TextLine("按键服务未就绪",15,Muted);return}
    var macros by s::macroPage
    var dialog by remember(id){mutableStateOf("")}
    val rec=PadRecorder.active
    DisposableEffect(id,macros){onDispose{PadRecorder.stop()}}
    Column(Modifier.fillMaxSize(),Arrangement.spacedBy(12.dp)){
        Row(Modifier.fillMaxWidth().height(46.dp),Arrangement.spacedBy(8.dp),Alignment.CenterVertically){
            Row(Modifier.width(218.dp).padSurface().padding(3.dp)){
                val buttons=remember{listOf(FocusRequester(),FocusRequester())}
                listOf("按键绑定","宏编辑器").forEachIndexed{i,text->
                    CButton(text,Modifier.weight(1f).focusRequester(buttons[i]).onPreviewKeyEvent{e->
                        val to=if(i==0)AK.KEYCODE_DPAD_RIGHT else AK.KEYCODE_DPAD_LEFT
                        if(e.type==KeyEventType.KeyDown && e.nativeKeyEvent.keyCode==to){
                            buttons[1-i].requestFocus()
                            macros=i==0
                            true
                        }else false
                    },selected=macros==(i==1),enabled=!rec){macros=i==1}
                }
            }
            Spacer(Modifier.width(6.dp))
            ProfileSelect(Modifier.weight(1f))
            CButton("新增",Modifier.height(38.dp).padSurface(),enabled=!rec,icon="add"){dialog="createProfile"}
            CButton("复制",Modifier.height(38.dp).padSurface(),enabled=!rec){dialog="duplicateProfile"}
            CButton("重命名",Modifier.height(38.dp).padSurface(),enabled=!rec){dialog="renameProfile"}
            CButton("删除",Modifier.height(38.dp).padSurface(),enabled=!rec&&p.array("profiles").length()>1,textColor=if(p.array("profiles").length()>1)PadRed else Dim){dialog="deleteProfile"}
            Spacer(Modifier.width(8.dp))
            TextLine("启用绑定",15,Muted)
            SwitchControl("启用按键绑定",p.optBoolean("enabled"),{s.pad("configure",id,obj("enabled" to it))},!rec)
        }
        key(id){if(macros)MacroStudio(p) else BindingDesk(p){macros=true}}
    }
    if(dialog!=""){
        val names=p.array("profiles").objects().map{it.getString("name")}
        val base=when(dialog){"renameProfile"->p.getString("name");"duplicateProfile"->p.getString("name").take(23)+" 副本";else->"配置 "+(names.size+1)}
        var name by remember{mutableStateOf(if(dialog=="renameProfile" || base !in names)base else generateSequence(2){it+1}.map{"$base $it"}.first{it !in names})}
        val del=dialog=="deleteProfile"
        val close={dialog=""}
        PadDialog(when(dialog){"createProfile"->"新增配置";"duplicateProfile"->"复制配置";"renameProfile"->"重命名配置";else->"删除此配置？"},close){
            if(del)TextLine(p.getString("name")+" 的绑定和宏将一并删除",16,PadRed)
            else EditField(name){name=it.take(32)}
            DialogButtons(close,if(del)"确认删除" else "确定",name.isNotBlank(),del){
                s.pad(dialog,id,obj("name" to name)){if(del)s.padDrafts.remove(id);close()}
            }
        }
    }
}

@Composable
private fun BindingDesk(p:JSONObject,editMacro:()->Unit){
    val s=LocalStore.current
    val id=p.getString("id")
    val bindings=p.getJSONObject("bindings")
    val library=p.array("macros").objects().associate{it.getString("id") to it.getString("name")}
    var key by remember(id){mutableStateOf(padKeys.firstOrNull(bindings::has)?:"A")}
    var dialog by remember{mutableStateOf("")}
    val row=bindings.optJSONObject(key)?:obj()
    val apps=remember{mutableStateMapOf<String,String>()}
    val context=LocalContext.current
    LaunchedEffect(context){
        apps.putAll(withContext(Dispatchers.IO){
            val pm=context.packageManager
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                .filter{it.activityInfo.exported && it.activityInfo.packageName!=context.packageName}
                .associate{it.activityInfo.packageName to it.loadLabel(pm).toString()}
        })
    }
    Row(Modifier.fillMaxSize(),Arrangement.spacedBy(14.dp)){
        GlassPanel("选择按键",modifier=Modifier.weight(.55f).fillMaxHeight(),aside={Badge("已绑定 "+bindings.length()+" / "+padKeys.size,bindings.length()>0)}){
            PadDiagram(key,bindings,Modifier.fillMaxWidth().weight(1f)){key=it}
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                TextLine(when{
                    key=="M1" && p.optInt("m1",98)!=98 || key=="M2" && p.optInt("m2",101)!=101 -> "请先在系统中恢复此背键"
                    !s.serviceReady->"侧栏服务未连接"
                    p.optString("error").isNotBlank()->p.optString("error")
                    !p.optBoolean("enabled")->"绑定已停用"
                    row.optJSONObject("long")?.let{it.optString("type")=="command" && it.optString("target")=="sidebar"}==true->"桌面和控制台也可长按呼出"
                    key=="HOME" && row.length()==0->"系统主页"
                    key=="BACK" && row.length()==0->"短按返回 · 长按呼出侧栏"
                    else->"游戏内生效"
                },14,Muted,Modifier.weight(1f))
                CButton("触发时长",Modifier.width(121.dp).padSurface(),icon="right"){dialog="timing"}
            }
        }
        GlassPanel(padLabel(key)+"   ·   触发动作",modifier=Modifier.weight(.45f).fillMaxHeight(),aside={
            CButton("宏编辑器",icon="right",padding=4,onClick=editMacro)
        }){
            gestures.forEach{(gesture,label)->
                val action=row.optJSONObject(gesture)
                val target=action?.optString("target").orEmpty()
                val text=when(action?.optString("type")){
                    "key"->"按键   "+padLabel(target)
                    "turbo"->"连发   "+padLabel(target)
                    "app"->"启动   "+(apps[target]?:target)
                    "command"->padCommands[target].orEmpty()
                    "macro"->"执行   "+library[target]
                    else->if(gesture=="single")"原键" else "未绑定"
                }
                Row(Modifier.fillMaxWidth().weight(1f),verticalAlignment=Alignment.CenterVertically){
                    TextLine(label,16,Ink,Modifier.width(78.dp),bold=true)
                    CButton(text,Modifier.weight(1f).height(48.dp).padSurface(),icon="right",textColor=if(action!=null)Cyan else Muted,tag="绑定 $label"){dialog=gesture}
                }
            }
            Row(Modifier.fillMaxWidth().height(44.dp),verticalAlignment=Alignment.CenterVertically){
                TextLine("连按间隔 "+p.getInt("gapMs")+" ms    ·    长按 "+p.getInt("holdMs")+" ms",14,Muted)
            }
        }
    }
    val close={dialog=""}
    if(dialog=="timing")PadDialog("触发时长",close){
        var gap by remember{mutableIntStateOf(p.getInt("gapMs"))}
        var hold by remember{mutableIntStateOf(p.getInt("holdMs"))}
        TextLine("连按间隔",15,Muted)
        SelectControl("连按间隔",(listOf(120,160,200,260,300,400,500,gap)).distinct().sorted().map{"$it ms"},"$gap ms",{gap=it.substringBefore(" ").toInt()},Modifier.fillMaxWidth())
        TextLine("长按时长",15,Muted)
        SelectControl("长按时长",listOf(250,350,450,600,800,1000,1500,hold).distinct().sorted().map{"$it ms"},"$hold ms",{hold=it.substringBefore(" ").toInt()},Modifier.fillMaxWidth())
        DialogButtons(close,"应用"){s.pad("configure",id,obj("gapMs" to gap,"holdMs" to hold)){close()}}
    }else if(dialog in gestures)BindAction(p,key,dialog,row.optJSONObject(dialog),library,apps,close){close();editMacro()}
}

@Composable
private fun BindAction(p:JSONObject,key:String,g:String,old:JSONObject?,library:Map<String,String>,apps:Map<String,String>,close:()->Unit,edit:()->Unit){
    val s=LocalStore.current
    val kinds=linkedMapOf("none" to "清除","key" to "按键","app" to "应用","command" to "命令","macro" to "宏")
    if(g in listOf("single","long"))kinds["turbo"]="连发"
    var kind by remember{mutableStateOf(old?.getString("type")?:"key")}
    val targets=when(kind){
        "app" -> {
            val counts=apps.values.groupingBy{it}.eachCount()
            apps.toList().sortedBy{it.second}.associate{(pkg,name)->pkg to if(counts[name]!=1)"$name · $pkg" else name}
        }
        "command"->padCommands.filterKeys { (!it.startsWith("framegen") && !it.startsWith("upscale")) || s.runtime.hasContribution("commands",it) }
        "macro"->library
        "none"->emptyMap()
        else->padKeys.filterNot{kind=="turbo" && it in listOf("HOME","BACK")}.associateWith(::padLabel)
    }
    var target by remember(kind,targets.isEmpty()){mutableStateOf(if(kind==old?.getString("type"))old.getString("target") else targets.keys.firstOrNull().orEmpty())}
    var interval by remember{mutableIntStateOf(old?.optInt("intervalMs",120)?:120)}
    PadDialog(padLabel(key)+"    /    "+gestures[g],close){
        Segments("动作类型",kinds.values.toList(),kinds.getValue(kind),{v->kind=kinds.entries.first{it.value==v}.key},Modifier.fillMaxWidth())
        when {
            kind=="none" -> TextLine(if(g=="single")"保留原键功能" else "移除此动作",15,Muted)
            kind=="macro" && library.isEmpty() -> CButton("先创建宏",Modifier.fillMaxWidth().padSurface(),icon="right",onClick=edit)
            kind=="app" && apps.isEmpty() -> TextLine("未找到可启动应用",15,Muted)
            kind=="key" || kind=="turbo" -> {
                PadKeyPicker(target,kind!="turbo"){target=it}
                if(kind=="turbo"){
                    TextLine("连发间隔",15,Muted)
                    SelectControl("连发间隔",listOf(60,90,120,180,250,500,1000,interval).distinct().sorted().map{"$it ms"},"$interval ms",{interval=it.substringBefore(" ").toInt()},Modifier.fillMaxWidth())
                }
            }
            else -> {
                SelectControl("绑定目标",targets.values.toList(),targets[target]?:"选择目标",{v->target=targets.entries.first{it.value==v}.key},Modifier.fillMaxWidth())
                if(kind=="app")TextLine(target,13,Muted)
            }
        }
        DialogButtons(close,"应用",kind=="none" || target in targets){
            val a=if(kind=="none")null else obj("type" to kind,"target" to target,"intervalMs" to interval)
            s.pad("bind",p.getString("id"),obj("key" to key,"gesture" to g,"action" to a)){close()}
        }
    }
}

@Composable
internal fun PadKeyPicker(key:String,navigation:Boolean=true,onChange:(String)->Unit){
    PadDiagram(key,remember{JSONObject()},Modifier.fillMaxWidth().height(268.dp),navigation,onChange)
}
