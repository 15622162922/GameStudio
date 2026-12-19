package studio.handheld.sidebar.console

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import org.json.JSONArray
import org.json.JSONObject
import studio.handheld.sidebar.plugins.*

/** Unsaved drafts survive leaving the tab or selecting a different profile in the sidebar. */
internal class MacroDraft {
    var id by mutableStateOf("")
    var name by mutableStateOf("")
    var steps by mutableStateOf(listOf<PadStep>())
    var cursor by mutableIntStateOf(-1)
    var dirty by mutableStateOf(false)
    private val undo=mutableStateListOf<Pair<List<PadStep>,Int>>()
    val undoable get()=undo.isNotEmpty()
    fun load(m:JSONObject?,newName:String=""){
        id=m?.getString("id").orEmpty()
        name=m?.getString("name")?:newName
        steps=m?.array("steps")?.objects()?.map(PadStep::read).orEmpty()
        cursor=if(steps.isEmpty())-1 else 0
        undo.clear();dirty=false
    }
    fun change(next:List<PadStep>,index:Int){
        if(next.size>PadStep.MAX_STEPS)return
        undo.add(steps to cursor)
        if(undo.size>60)undo.removeAt(0)
        steps=next;cursor=index.coerceIn(if(next.isEmpty())-1 else 0,next.lastIndex)
        dirty=true
    }
    fun undo(){
        if(undo.isEmpty())return
        val (prev,pos)=undo.removeAt(undo.lastIndex)
        steps=prev;cursor=pos;dirty=true
    }
    fun insert(items:List<PadStep>){
        change(steps.toMutableList().apply{addAll(cursor+1,items)},cursor+items.size)
    }
    fun move(delta:Int){
        val to=cursor+delta
        if(to in steps.indices)change(steps.toMutableList().apply{add(to,removeAt(cursor))},to)
    }
}

@Composable
internal fun MacroStudio(profile:JSONObject){
    val s=LocalStore.current
    val id=profile.getString("id")
    val macros=profile.array("macros").objects()
    fun freshName():String=generateSequence(1){it+1}.map{"宏 $it"}.first{n->macros.none{it.getString("name")==n}}
    val d=remember(id){s.padDrafts.getOrPut(id){MacroDraft().apply{load(macros.firstOrNull(),freshName())}}}
    LaunchedEffect(profile){
        if(!d.dirty && d.id.isNotEmpty()){
            val stored=macros.firstOrNull{it.optString("id")==d.id}
            if(stored==null)d.load(macros.firstOrNull(),freshName())
            else if(stored.getString("name")!=d.name || stored.array("steps").objects().map(PadStep::read)!=d.steps)d.load(stored)
        }
    }
    val rec=PadRecorder.active
    val events=if(rec)PadRecorder.preview else d.steps
    val pos=if(rec)events.lastIndex else d.cursor
    val current=events.getOrNull(pos)
    val problem=remember(events){PadStep.validate(events)}
    var dialog by remember{mutableStateOf("")}
    var pending by remember{mutableStateOf<JSONObject?>(null)}
    val close={dialog=""}
    fun choose(m:JSONObject?){
        if(d.dirty){pending=m;dialog="discard"}else d.load(m,freshName())
    }
    fun record(){PadRecorder.start{steps->d.change(steps,steps.lastIndex)}}
    Row(Modifier.fillMaxSize(),Arrangement.spacedBy(14.dp)){
        val library=rememberColumnNavigation("macro-library")
        val editor=rememberColumnNavigation("macro-editor")
        CompositionLocalProvider(LocalColumnNavigation provides library){
        Column(Modifier.cardBounds(library).width(207.dp).fillMaxHeight().glass().padding(14.dp),Arrangement.spacedBy(10.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                TextLine("宏库",18,bold=true)
                Spacer(Modifier.weight(1f))
                Badge(""+macros.size)
            }
            CButton("新建宏",Modifier.fillMaxWidth().height(39.dp).padSurface(),icon="add",enabled=!rec){choose(null)}
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),Arrangement.spacedBy(5.dp)){
                if(d.id=="")CButton(d.name+"  ·  草稿",Modifier.fillMaxWidth().height(40.dp),selected=true,enabled=!rec,alignStart=true){}
                macros.forEach{m->
                    val mid=m.getString("id")
                    CButton(m.getString("name"),Modifier.fillMaxWidth().height(40.dp).padSurface(),selected=mid==d.id,enabled=!rec,alignStart=true){
                        if(mid!=d.id)choose(m)
                    }
                }
            }
            if(d.id.isNotEmpty())CButton("删除此宏",Modifier.fillMaxWidth().padSurface(),enabled=!rec,textColor=PadRed){dialog="delete"}
        }
        }
        CompositionLocalProvider(LocalColumnNavigation provides editor){
        Column(Modifier.cardBounds(editor).weight(1f).fillMaxHeight().glass().padding(16.dp),Arrangement.spacedBy(10.dp)){
            Row(Modifier.fillMaxWidth().height(42.dp),Arrangement.spacedBy(8.dp),Alignment.CenterVertically){
                CButton(d.name,Modifier.weight(1f).padSurface().height(40.dp),icon="right",tag="宏名称",enabled=!rec){dialog="name"}
                if(d.dirty&&!rec)Badge("未保存")
                CButton(if(rec)"停止录制" else "录制宏",Modifier.height(40.dp).padSurface(),icon="record",textColor=PadRed){
                    when{rec->PadRecorder.stop();d.steps.isNotEmpty()->dialog="record";else->record()}
                }
                CButton(if(!d.dirty&&d.id.isNotBlank())"已保存" else "保存宏",Modifier.height(40.dp).padSurface(),selected=true,enabled=!rec&&d.dirty&&problem==null&&d.name.isNotBlank()){
                    s.pad("saveMacro",id,obj("id" to d.id,"name" to d.name,"steps" to JSONArray(d.steps.map{it.json()}))){response->
                        d.load(response.array("macros").objects().first{it.getString("name")==d.name.trim()})
                        s.runtime.notice="宏已保存"
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                TextLine(if(rec)"●  录制中" else "事件时间线",15,if(rec)PadRed else Ink,bold=true)
                Spacer(Modifier.width(14.dp))
                if(!rec && problem!=null && events.isNotEmpty())TextLine(problem,13,PadAmber)
                Spacer(Modifier.weight(1f))
                TextLine(""+events.size+" 个事件    /    "+events.sumOf{it.ms}+" ms",14,Muted)
            }
            Timeline(events,pos,rec,Modifier.fillMaxWidth().weight(1f)){i,edit->
                d.cursor=i
                if(edit)dialog="edit"
            }
            if(rec){
                TextLine("按 START + SELECT 结束   ·   自动补齐未抬起的按键",14,PadRed,Modifier.height(42.dp))
            }else{
                Row(Modifier.fillMaxWidth().height(39.dp),Arrangement.spacedBy(7.dp),Alignment.CenterVertically){
                    TextLine("插入",14,Muted)
                    for((op,label) in listOf("tap" to "按一下","down" to "↓  按下","up" to "↑  抬起","wait" to "等待")){
                        CButton(label,Modifier.weight(1f).fillMaxHeight().padSurface(),padding=2,enabled=events.size+(if(op=="tap")3 else 1)<=PadStep.MAX_STEPS,
                            textColor=when(op){"down"->Cyan;"up"->PadAmber;else->Ink}){dialog=op}
                    }
                    CButton("撤销",Modifier.width(64.dp).fillMaxHeight().padSurface(),enabled=d.undoable,padding=2){d.undo()}
                }
                Row(Modifier.fillMaxWidth().height(40.dp),Arrangement.spacedBy(7.dp),Alignment.CenterVertically){
                    TextLine(if(current==null)"选择事件后编辑" else "第 "+(pos+1)+" 项   ·   "+events.take(pos).sumOf{it.ms}+" ms",14,Muted,Modifier.weight(1f))
                    CButton("编辑",Modifier.padSurface(),enabled=current!=null){dialog="edit"}
                    CButton("前移",Modifier.padSurface(),enabled=pos>0){d.move(-1)}
                    CButton("后移",Modifier.padSurface(),enabled=pos in 0 until events.lastIndex){d.move(1)}
                    CButton("移除",Modifier.padSurface(),enabled=current!=null,textColor=PadRed){
                        d.change(events.toMutableList().apply{removeAt(pos)},pos)
                    }
                }
            }
        }
    }}
    when(dialog){
        "discard"->PadDialog("放弃尚未保存的修改？",close){
            DialogButtons(close,"放弃修改",destructive=true){d.load(pending,freshName());close()}
        }
        "record"->PadDialog("重新录制此宏？",close){
            TextLine("录制结束后可撤销并恢复原时间线",15,Muted)
            DialogButtons(close,"继续录制"){close();record()}
        }
        "name"->PadDialog("宏名称",close){
            var name by remember{mutableStateOf(d.name)}
            EditField(name){name=it.take(32)}
            DialogButtons(close,"确定",name.isNotBlank()){d.name=name.trim();d.dirty=true;close()}
        }
        "delete"->PadDialog("删除「"+d.name+"」？",close){
            TextLine("关联的按键绑定将一并清除",15,Muted)
            DialogButtons(close,"确认删除",destructive=true){
                s.pad("deleteMacro",id,obj("id" to d.id)){d.load(it.array("macros").optJSONObject(0),freshName());close()}
            }
        }
        "tap","down","up","wait","edit"->StepEditor(dialog,d,close)
    }
}

@Composable
private fun StepEditor(mode:String,d:MacroDraft,close:()->Unit){
    val old=if(mode=="edit")d.steps.getOrNull(d.cursor) else null
    val op=old?.op?:mode
    val label=when(op){"tap"->"按一下";"down"->"按下";"up"->"抬起";else->"等待"}
    var key by remember{mutableStateOf(old?.key?:d.steps.take(d.cursor+1).lastOrNull{it.op=="down"}?.key?:"A")}
    var time by remember{mutableStateOf((old?.ms?:if(op=="tap")55 else 100).toString())}
    val timed=op=="wait" || op=="tap"
    PadDialog((if(old!=null)"编辑" else "插入")+"  ·  "+label,close){
        if(op!="wait")PadKeyPicker(key){key=it}
        if(timed){
            TextLine(if(op=="wait")"等待时间  ·  ms" else "按住时长  ·  ms",14,Muted)
            Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(6.dp),Alignment.CenterVertically){
                for(delta in listOf(-10,-1,0,1,10)){
                    if(delta==0)Box(Modifier.weight(1f)){EditField(time){time=it.filter(Char::isDigit).take(5)}}
                    else CButton(if(delta>0)"+$delta" else "$delta",Modifier.width(74.dp).height(40.dp).padSurface()){
                        time=((time.toIntOrNull()?:0)+delta).coerceIn(1,60000).toString()
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),Arrangement.spacedBy(7.dp)){
                for(ms in listOf(16,33,50,100,250,500))CButton("$ms",Modifier.weight(1f).padSurface(),selected="$ms"==time){time="$ms"}
            }
        }
        DialogButtons(close,if(old==null)"插入" else "应用",!timed||(time.toIntOrNull()?:0) in 1..60000){
            val events=when(op){
                "tap"->listOf(PadStep("down",key),PadStep("wait",ms=time.toInt()),PadStep("up",key))
                "wait"->listOf(PadStep("wait",ms=time.toInt()))
                else->listOf(PadStep(op,key))
            }
            if(old==null)d.insert(events) else d.change(d.steps.toMutableList().apply{set(d.cursor,events.first())},d.cursor)
            close()
        }
    }
}

@Composable
private fun Timeline(events:List<PadStep>,cursor:Int,recording:Boolean,modifier:Modifier,pick:(Int,Boolean)->Unit){
    val scroll=rememberScrollState()
    val density=LocalDensity.current
    val shape=RoundedCornerShape(8.dp)
    BoxWithConstraints(modifier.background(Color(0xff080e16),shape).border(1.dp,Edge,shape).padding(10.dp),contentAlignment=Alignment.CenterStart){
        val width=maxWidth
        if(events.isEmpty()){
            Column(Modifier.padding(12.dp),Arrangement.spacedBy(10.dp)){
                TextLine(if(recording)"等待按键…" else "按手柄录制，或从下方插入事件",16,Ink,bold=true)
                TextLine("↓ 按下    ───    等待 55 ms    ───    ↑ 抬起",14,Muted)
            }
        }else{
            // Draw spans and scroll using the same per-item rounding as Row.
            val widths=remember(events){events.map{if(it.op!="wait")92.dp else if(it.ms<1000)66.dp else 82.dp}}
            val edges=remember(widths,density){widths.runningFold(0){x,w->x+with(density){w.roundToPx()}}}
            LaunchedEffect(cursor,edges,width){
                val i=cursor.coerceIn(events.indices)
                val start=edges[i]
                val end=edges[i+1]-with(density){width.roundToPx()}
                if(start<scroll.value)scroll.scrollTo(start) else if(end>scroll.value)scroll.scrollTo(end)
            }
            val tracks=remember(events){events.filter{it.op=="down"}.map{it.key}.distinct()}
            val height=maxHeight
            Column(Modifier.horizontalScroll(scroll)){
                Row(Modifier.height((height-26.dp).coerceIn(70.dp,112.dp)),verticalAlignment=Alignment.CenterVertically){
                    events.forEachIndexed{i,step->
                        val tint=when(step.op){"down"->Cyan;"up"->PadAmber;else->Muted}
                        val selected=i==cursor
                        var focus by remember{mutableStateOf(false)}
                        val input=Modifier.columnNode(!recording,"event/$i","编辑")
                            .onFocusChanged{focus=it.isFocused;if(focus&&!recording)pick(i,false)}
                        Box(Modifier.width(widths[i]).fillMaxHeight(),contentAlignment=Alignment.Center){
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xff394958)))
                            if(step.op=="wait"){
                                val capsule=RoundedCornerShape(14.dp)
                                Box(Modifier.fillMaxWidth().height(48.dp).then(input)
                                    .clickable(enabled=!recording){pick(i,selected)},contentAlignment=Alignment.Center){
                                    Box(Modifier.background(if(selected)Color(0xff142738) else Color(0xff080e16),capsule)
                                        .border(1.dp,if(focus)Cyan else if(selected)Edge else Color.Transparent,capsule)
                                        .padding(horizontal=6.dp,vertical=4.dp)){
                                        TextLine(step.ms.toString()+" ms",12,if(selected||focus)Cyan else Muted,mono=true,exactSize=true)
                                    }
                                }
                            }else{
                                Column(Modifier.width(80.dp).fillMaxHeight().then(input)
                                    .clip(shape).background(if(selected)Color(0xff183043) else Color(0xff121e2a))
                                    .border(if(focus)2.dp else 1.dp,if(focus||selected)Cyan else Edge,shape)
                                    .clickable(enabled=!recording){pick(i,selected)},Arrangement.Center,Alignment.CenterHorizontally){
                                    TextLine(padLabel(step.key),if(step.key.length>3)15 else 19,Ink,bold=true)
                                    Spacer(Modifier.height(5.dp))
                                    TextLine(if(step.op=="up")"↑ 抬起" else "↓ 按下",13,tint,exactSize=true)
                                }
                            }
                        }
                    }
                }
                // The coloured hold spans below the event cards reveal overlapping button presses.
                Canvas(Modifier.width(with(density){edges.last().toDp()}).height(26.dp)){
                    val starts=mutableMapOf<String,Int>()
                    val dy=size.height/tracks.size.coerceAtLeast(1)
                    fun center(i:Int)=(edges[i]+edges[i+1])*.5f
                    fun span(k:String,from:Int,to:Float){
                        val n=tracks.indexOf(k)
                        val y=dy*(n+.5f)
                        val c=listOf(Cyan,PadAmber,PadMint,Color(0xffb39bff))[n%4]
                        drawLine(c,Offset(center(from),y),Offset(to,y),minOf(3.dp.toPx(),dy*.7f))
                        drawCircle(c,minOf(3.dp.toPx(),dy*.45f),Offset(center(from),y))
                    }
                    events.forEachIndexed{i,e->
                        if(e.op=="down")starts[e.key]=i
                        if(e.op=="up")starts.remove(e.key)?.let{span(e.key,it,center(i))}
                    }
                    starts.forEach{(k,start)->span(k,start,size.width)}
                }
            }
        }
    }
}
