package studio.handheld.sidebar.console

import android.content.Intent
import android.view.KeyEvent as AK
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import studio.handheld.sidebar.plugins.RegisteredSidebarItems

import studio.handheld.sidebar.plugins.*

@Composable
fun SidebarContent(
    onClose:()->Unit,
    preview:Boolean=false,
    registerFocus:(((() -> Unit)?) -> Unit)?=null,
    session:NavigationSession=remember{NavigationSession()},
){
    NavigationWindow(session){
        CompositionLocalProvider(LocalSidebarTouch provides session.touchActive){
            SidebarBody(onClose,preview,registerFocus,session)
        }
    }
}

/** A tab is selected only by the current page. Android may briefly focus a different view
 * during a pointer/keyboard handoff. That must never select or illuminate another tab. */
@Composable
private fun RailItem(item:PageSpec,selected:Boolean,ring:Boolean,modifier:Modifier,onTap:()->Unit){
    val color=if(selected)Cyan else Color(0xff8597aa)
    val shape=RoundedCornerShape(14.dp)
    Box(Modifier.fillMaxWidth().height(76.dp),contentAlignment=Alignment.Center){
        if(selected)Box(Modifier.align(Alignment.CenterStart).width(3.dp).height(40.dp).background(Cyan,CircleShape))
        Column(modifier.fillMaxHeight().width(54.dp)
            .testTag("侧栏"+item.title)
            .clip(shape).background(if(selected)Color(0xff183344)else Color.Transparent)
            .border(1.5.dp,if(selected && ring)Cyan else Color.Transparent,shape)
            .selectable(selected=selected,interactionSource=null,indication=null,role=Role.Tab,onClick=onTap),
            horizontalAlignment=Alignment.CenterHorizontally,
            verticalArrangement=Arrangement.spacedBy(4.dp,Alignment.CenterVertically)){
            Glyph(item.icon,size=27,color=color)
            TextLine(item.title,14,color,bold=selected,exactSize=true)
        }
    }
}

@Composable
private fun SideHeader(title:String,metrics:Boolean,close:()->Unit){
    val s=LocalStore.current
    val snapshot=s.snapshot
    Row(Modifier.fillMaxWidth().height(65.dp),verticalAlignment=Alignment.CenterVertically){
        TextLine(title,24,bold=true)
        if(!metrics){
            Spacer(Modifier.width(9.dp))
            Box(Modifier.background(Color(0xff1c3040),RoundedCornerShape(8.dp)).padding(8.dp,4.dp)){
                TextLine(if(s.independent)"独立" else "全局",14,Color(0xffb1d8ed),exactSize=true)
            }
        }
        Spacer(Modifier.weight(1f))
        if(snapshot.temperature!="—"){
            TextLine(snapshot.temperature+"°C",15,Muted)
            Spacer(Modifier.width(12.dp))
        }
        Glyph("battery",size=18,color=Muted)
        TextLine(if(snapshot.battery<0)"—"else snapshot.battery.toString()+"%",15,Ink)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(41.dp).clip(CircleShape).background(Color.White.copy(.07f))
            .focusProperties{canFocus=false}.testTag("关闭侧栏").clickable(onClick=close),contentAlignment=Alignment.Center){
            Glyph("close",size=24,color=Ink)
        }
    }
}

@Composable
private fun SidebarBody(onClose:()->Unit,preview:Boolean,
    registerFocus:(((() -> Unit)?) -> Unit)?,session:NavigationSession){
    val s=LocalStore.current
    val context=LocalContext.current
    val view=LocalView.current
    val routes=s.runtime.sidebarPages
    val groups=routes.map{it.key}
    var selected by remember{mutableStateOf(routes.firstOrNull{it.title==s.text("sideDefault")}?.key?:"common")}
    val page=groups.indexOf(selected).coerceAtLeast(0)
    LaunchedEffect(groups){if(selected !in groups)selected="common"}
    var curve by remember{mutableStateOf(false)}
    var metrics by remember{mutableStateOf(false)}
    val railRequests=remember(groups){groups.map{FocusRequester()}}
    val entry=remember{FocusRequester()}
    var focusedIcon by remember{mutableIntStateOf(-1)}
    val navFocused=focusedIcon>=0
    var sidebarFocused by remember{mutableStateOf(false)}
    val group=routes[page].group
    fun rail(){
        session.rail()
        if(!session.touchActive)railRequests[page].requestFocus()
    }
    val board=rememberBoard(session,"sidebar/"+group+if(metrics)"/metrics" else ""){rail()}
    val ensureFocus by rememberUpdatedState<()->Unit>{
        if(!curve && s.popupDepth==0 && (!sidebarFocused || (navFocused && focusedIcon!=page) || (!session.inContent && !navFocused))){
            if(view.isInTouchMode)view.requestFocusFromTouch()
            if(!session.inContent || !board.restore())rail()
        }
    }
    DisposableEffect(groups,page){
        registerFocus?.invoke {session.touchActive=false;ensureFocus()}
        onDispose{registerFocus?.invoke(null)}
    }
    fun selectPage(next:Int){
        if(!session.canTurn)return
        session.rail()
        board.cancel()
        metrics=false
        selected=groups[next]
        if(!session.touchActive)railRequests[next].requestFocus()
    }
    fun backMetrics(){
        board.cancel()
        metrics=false
        session.inContent=true
    }
    val scrolls=remember(groups){List(groups.size){ScrollState(0)}}
    val metricScroll=rememberScrollState()
    LaunchedEffect(focusedIcon,page,session.touchActive){
        if(!session.touchActive && navFocused && focusedIcon!=page && !curve && s.popupDepth==0)
            railRequests[page].requestFocus()
    }
    LaunchedEffect(board,curve){
        if(!curve && !session.touchActive){
            if(view.isInTouchMode)view.requestFocusFromTouch()
            if(metrics)board.enter(entry)
            else if(!session.inContent || !board.restore())rail()
        }
    }
    DisposableEffect(page){onDispose{s.cancelVibration()}}
    BoxWithConstraints(
        Modifier.fillMaxSize().onFocusChanged{sidebarFocused=it.hasFocus}.focusGroup()
            .pointerInput(session){
                awaitPointerEventScope{
                    while(true){
                        if(awaitPointerEvent(PointerEventPass.Initial).type==PointerEventType.Press && !session.touchActive)
                            session.touch()
                    }
                }
            }
            .onPreviewKeyEvent{e->
                val native=e.nativeKeyEvent
                if(native.duplicateAction())return@onPreviewKeyEvent true
                if(e.type!=KeyEventType.KeyDown)return@onPreviewKeyEvent false
                session.touchActive=false
                val delta=when(native.keyCode){
                    AK.KEYCODE_BUTTON_L1,AK.KEYCODE_Q-> -1
                    AK.KEYCODE_BUTTON_R1,AK.KEYCODE_E-> 1
                    else->0
                }
                if(delta==0)false else{
                    if(!curve && session.canTurn){
                        session.inputBarrier()
                        selectPage((page+delta+groups.size)%groups.size)
                    }
                    true
                }
            }
            .onKeyEvent{e->
                if(e.type!=KeyEventType.KeyDown || !e.nativeKeyEvent.back())false else{
                    when{
                        curve->curve=false
                        metrics->backMetrics()
                        navFocused->onClose()
                        else->rail()
                    }
                    true
                }
            }
    ){
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=if(preview).8f else .08f))
            .focusProperties{canFocus=false}.clickable(onClick=onClose))
        if(preview)TextLine("侧栏界面预览",13,Dim,Modifier.align(Alignment.TopStart).padding(20.dp))
        Row(Modifier.align(Alignment.CenterEnd).width(maxWidth/3).fillMaxHeight()
            .background(Brush.verticalGradient(listOf(Color(0xfc111b28),Color(0xfc080c12))))
            .border(1.dp,Edge)
            // Keep touches in the gaps within the drawer, not on the dismiss layer.
            .pointerInput(Unit){awaitPointerEventScope{while(true)awaitPointerEvent()}}){
            Column(Modifier.width(68.dp).fillMaxHeight().background(Color(0xff080e16)).then(if(groups.size>7)Modifier.verticalScroll(rememberScrollState())else Modifier),
                verticalArrangement=Arrangement.spacedBy(12.dp,Alignment.CenterVertically)){
                groups.indices.forEach{i->
                    RailItem(routes[i],i==page,focusedIcon==i && !session.touchActive,
                        Modifier.focusRequester(railRequests[i])
                            .onFocusChanged{
                                if(it.isFocused)focusedIcon=i
                                else if(focusedIcon==i)focusedIcon=-1
                            }
                            .onPreviewKeyEvent{e->
                                val key=e.nativeKeyEvent
                                when{
                                    e.type!=KeyEventType.KeyDown->false
                                    key.keyCode==AK.KEYCODE_DPAD_UP->{selectPage((page-1).coerceAtLeast(0));true}
                                    key.keyCode==AK.KEYCODE_DPAD_DOWN->{selectPage((page+1).coerceAtMost(groups.lastIndex));true}
                                    key.keyCode==AK.KEYCODE_DPAD_RIGHT || key.confirm()->{board.enter(entry);true}
                                    key.keyCode==AK.KEYCODE_DPAD_LEFT->true
                                    else->false
                                }
                            }
                    ){selectPage(i)}
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(Edge))
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal=12.dp)){
                SideHeader(if(metrics)"显示指标" else routes[page].title,metrics,onClose)
                CompositionLocalProvider(LocalColumnBoard provides board){
                    key(group,metrics){
                        Column(Modifier.weight(1f).fillMaxWidth().focusGroup()
                            .verticalScroll(if(metrics)metricScroll else scrolls[page])
                            .padding(bottom=12.dp),verticalArrangement=Arrangement.spacedBy(if(metrics)7.dp else 11.dp)){
                            val first=Modifier.focusRequester(entry)
                            when(group){
                                "common"->ControlSection(first)
                                "performance"->PerformanceSection(first){curve=true}
                                "monitor"->if(metrics)MetricSection(first,::backMetrics) else MonitorSection(first){
                                    session.inContent=true
                                    metrics=true
                                }
                                "peripherals"->PeripheralSection(first)
                                "plugins"->PluginSection(first,onClose){
                                    onClose()
                                    context.startActivity(Intent(context,ConsoleActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                        .putExtra("page",6).putExtra("tab",0))
                                }
                                else -> {
                                    val pageSpec=routes[page]
                                    if(pageSpec.owner==EnginePacks.VISUAL)EnhancementSection(first,pageSpec.def!!.strings("items"))
                                    else pageSpec.def?.strings("items")?.forEachIndexed { index,id->
                                        SidebarGroup {
                                            Box(if(index==0)first.fillMaxWidth().padding(10.dp) else Modifier.fillMaxWidth().padding(10.dp)){
                                                RegisteredControl(s.runtime,pageSpec.owner,s.runtime.control(pageSpec.owner,id),true)
                                            }
                                        }
                                    }
                                }
                            }
                            if(group!="plugins" && !metrics)RegisteredSidebarItems(group,onClose)
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Edge))
                Row(Modifier.fillMaxWidth().height(49.dp),horizontalArrangement=Arrangement.SpaceBetween,
                    verticalAlignment=Alignment.CenterVertically){
                    val onRail=if(session.touchActive)!session.inContent else navFocused
                    ControlHints(session,onRail && !metrics,true)
                }
            }
        }
        if(curve)Box(Modifier.fillMaxSize().background(Color.Black.copy(.72f))
            .pointerInput(Unit){awaitPointerEventScope{while(true)awaitPointerEvent()}},contentAlignment=Alignment.Center){
            Column(Modifier.width(450.dp).glass().padding(20.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    TextLine("风扇曲线",20)
                    Spacer(Modifier.weight(1f))
                    CButton(icon="close"){curve=false}
                }
                Spacer(Modifier.height(10.dp))
                CurveEditor{curve=false}
            }
        }
    }
}
