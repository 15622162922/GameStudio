package studio.handheld.sidebar.plugins

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.input.key.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import studio.handheld.sidebar.console.*
import org.json.*

fun openPluginEntry(runtime:PackageRuntime,id:String,entryId:String) {
    val p=runtime.requireEnabled(id)
    val entry=p.manifest.array("entries").objects().firstOrNull{it.optString("entryId")==entryId}?:throw BridgeError("notFound","页面入口不存在")
    WebPluginSurface.closeAll()
    runtime.context.startActivity(Intent(runtime.context,PluginPageActivity::class.java).putExtra("pluginId",id).putExtra("entry",entry.getString("path")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable fun RegisteredControl(runtime:PackageRuntime,id:String,c:JSONObject, compact:Boolean=false) {
    val rev=runtime.revision
    val label=c.optString("label");val cap=c.optString("capability");val snapshot=runtime.snapshot(cap)
    val value=if(c.has("valueField"))snapshot.optJSONObject("value")?.optDouble(c.getString("valueField"),0.0)?:0.0 else snapshot.optDouble("value",0.0)
    DisposableEffect(cap){onDispose{if(cap=="official.core/haptics")runtime.call(id,"bus.invoke",obj("capability" to cap,"operation" to "cancel"))}}
    when(c.optString("kind")) {
        "slider" -> Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){TextLine(label,14);TextLine("${value.toInt()}${c.optString("unit")}",14,Cyan)}
            RangeControl(label,value.toFloat(),{runtime.call(id,"bus.invoke",obj("capability" to cap,"operation" to c.optString("operation","set"),"arguments" to obj(c.optString("argumentKey","value") to it.toInt())))},Modifier.fillMaxWidth(),c.optDouble("min",0.0).toFloat(),c.optDouble("max",100.0).toFloat(),1f,c.optString("unit","%"),enabled=snapshot.optString("availability")=="ready",showValue=false,panelTrack=compact)
        }
        "metric" -> ControlRow(label){TextLine(if(snapshot.isNull("value"))"—"else snapshot.opt("value").toString()+c.optString("unit"),22,Cyan)}
        "toggle" -> ControlRow(label){SwitchControl(label,snapshot.optBoolean("value"),{runtime.call(id,"bus.invoke",obj("capability" to cap,"operation" to "set","arguments" to obj("value" to it)))})}
        "segment" -> SegmentStrip(label,c.strings("options"),snapshot.optString("value"),{runtime.call(id,"bus.invoke",obj("capability" to cap,"operation" to "set","arguments" to obj("value" to it)))},Modifier.fillMaxWidth().height(if(compact)43.dp else 40.dp),true,compact)
        else -> CButton(label,Modifier.fillMaxWidth().height(if(compact)40.dp else 45.dp),icon="right",alignStart=true){
            runCatching{if(c.optString("kind")=="entry")openPluginEntry(runtime,id,c.getString("entryId"))else runtime.call(id,"plugin.executeControl",obj("controlId" to c.getString("controlId")))}.onFailure{runtime.notice=it.message?:"操作失败"}
        }
    }
}

@Composable fun RegisteredCards(categories:Set<String>?=null, pluginId:String?=null) {
    val r=PackageRuntime.get(LocalContext.current);val revision=r.revision
    val cards=r.packages.filter{it.enabled&&(pluginId==null||it.id==pluginId)}.flatMap{p->p.manifest.array("consoleCards").objects().filter{!(p.id=="official.core" && it.optString("cardId")=="recorder") && (categories==null||it.optString("category","extensions") in categories)}.map{p to it}}
    if(cards.isEmpty()){TextLine("暂无已启用插件卡片",16,Muted);return}
    val grid=rememberLazyGridState()
    val ids=cards.map{(p,c)->p.id+"/"+c.getString("cardId")}
    GridStops(grid,ids,2)
    LazyVerticalGrid(GridCells.Fixed(2),Modifier.fillMaxSize(),state=grid,horizontalArrangement=Arrangement.spacedBy(14.dp),verticalArrangement=Arrangement.spacedBy(14.dp),contentPadding=PaddingValues(3.dp)) {
        itemsIndexed(cards,key={_,v->v.first.id+"/"+v.second.getString("cardId")}){index,(p,c)->
            GlassPanel(c.getString("title"),"plugins",(if(index==0&&pluginId==null)Modifier.contentEntry()else Modifier).heightIn(min=180.dp),navigationId=ids[index],aside={Badge(if(p.id=="official.core")"真实" else "插件")}){
                c.strings("items").forEach{key->
                    CompositionLocalProvider(LocalNodePrefix provides "$key/"){RegisteredControl(r,p.id,r.control(p.id,key))}
                    Spacer(Modifier.height(8.dp))
                }
                if(c.has("detailEntry"))CButton("详情",icon="right"){openPluginEntry(r,p.id,c.getString("detailEntry"))}
            }
        }
    }
}

@Composable fun RegisteredSidebarItems(group:String,close:()->Unit) {
    val r=PackageRuntime.get(LocalContext.current)
    val revision=r.revision
    val items=r.contributions().objects().filter{
        (it.optString("group")==group || (group=="plugins" && it.optString("group")=="enhancement" && !r.engineEnabled("framegen"))) && it.optString("pluginId")!="official.core" && it.optBoolean("defaultVisible",true)
    }
    for(item in items){
        val id=item.getString("pluginId")
        val prefix=id+"/"+item.getString("itemId")+"/"
        val control=r.control(id,item.getString("controlId"))
        val kind=control.optString("kind")
        val title=control.optString("label")
        key(prefix){
            CompositionLocalProvider(LocalNodePrefix provides prefix){
                SidebarGroup {
                    when(kind){
                        "slider","segment","metric","toggle"->SideCard(if(kind=="slider")70 else 54){
                            Box(Modifier.fillMaxWidth().padding(horizontal=11.dp)){
                                RegisteredControl(r,id,control,true)
                            }
                        }
                        else->{
                            val icon=when(id){"community.media"->"music";"community.quick"->"quiet";else->"plugins"}
                            SideAction(title,icon,detail=item.optString("pluginName").takeUnless{it==title}.orEmpty()){
                                runCatching{
                                    if(kind=="entry"){
                                        close()
                                        openPluginEntry(r,id,control.getString("entryId"))
                                    }else r.call(id,"plugin.executeControl",obj("controlId" to control.getString("controlId")))
                                }.onFailure{r.notice=it.message?:"操作失败"}
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Crossing the filter bar must not give text input ownership of the d-pad. */
@Composable private fun PluginSearch(modifier:Modifier){
    val s=LocalStore.current
    val keyboard=LocalSoftwareKeyboardController.current
    val trigger=remember{FocusRequester()}
    val input=remember{FocusRequester()}
    var open by remember{mutableStateOf(false)}
    var restore by remember{mutableStateOf(false)}
    fun close(){
        keyboard?.hide()
        s.textEditing=false
        restore=true
        open=false
    }
    DisposableEffect(Unit){onDispose{s.textEditing=false}}
    LaunchedEffect(open){
        if(open){
            input.requestFocus()
            keyboard?.show()
        }else if(restore){
            restore=false
            trigger.requestFocus()
        }
    }
    if(!open){
        CButton(s.search.ifEmpty{"搜索插件"}, modifier.focusRequester(trigger),tag="插件搜索",
            alignStart=true,textColor=if(s.search.isEmpty())Dim else Ink,fontSize=14){open=true}
    }else{
        androidx.compose.foundation.text.BasicTextField(s.search,{s.search=it},
            modifier.focusRequester(input).onFocusChanged{
                if(!it.isFocused && s.textEditing)open=false
                s.textEditing=it.isFocused
            }.onPreviewKeyEvent{event->
                val key=event.nativeKeyEvent
                if(event.type==KeyEventType.KeyDown && (key.back() || key.confirm())){close();true}else false
            }.padding(8.dp),
            textStyle=androidx.compose.ui.text.TextStyle(color=Ink,fontSize=14.sp),singleLine=true,
            keyboardActions=androidx.compose.foundation.text.KeyboardActions(onDone={close()}),
            decorationBox={if(s.search.isEmpty())TextLine("搜索插件",13,Dim);it()})
    }
}

@Composable fun PackageCenter(openSidebar:()->Unit) {
    val context=LocalContext.current;val s=LocalStore.current;val r=s.runtime
    var detail by remember{mutableStateOf<String?>(null)}
    val board=LocalColumnBoard.current
    var returnToGrid by remember{mutableStateOf<FocusMark?>(null)}
    DisposableEffect(detail,board){
        if(detail!=null)s.consoleNav.returnDetail={detail=null}
        onDispose{s.consoleNav.returnDetail=null}
    }
    LaunchedEffect(detail,board){
        if(detail==null && returnToGrid!=null && board!=null){
            val mark=returnToGrid!!
            returnToGrid=null
            withFrameNanos{}
            if(s.consoleNav.board===board){
                s.consoleNav.remember(board.route,mark,"确认")
                if(!board.restore())board.rail()
            }
        }
    }
    var confirm by remember{mutableStateOf<String?>(null)}
    var removing by remember { mutableStateOf<String?>(null) }
    var replacement by remember{mutableStateOf<Pair<Uri,Boolean>?>(null)}
    fun import(uri:Uri,tree:Boolean){runCatching{
        runCatching { context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        if(tree)r.installTree(uri)else context.contentResolver.openInputStream(uri)!!.use{r.installZip(it,uri.toString())}
    }.onFailure{r.notice=it.message?:"导入失败"}}
    fun inspect(uri:Uri,tree:Boolean) {runCatching {
        val manifest=if(tree) {
            val root=android.provider.DocumentsContract.getTreeDocumentId(uri)
            val child=android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(uri,root)
            var found:Uri?=null
            context.contentResolver.query(child,arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME),null,null,null)?.use{c->while(c.moveToNext()){if(c.getString(1)=="manifest.json")found=android.provider.DocumentsContract.buildDocumentUriUsingTree(uri,c.getString(0))}}
            context.contentResolver.openInputStream(found?:throw BridgeError("invalidPackage","缺少 manifest.json"))!!.use{JSONObject(String(it.readLimited(4*1024*1024)))}
        } else context.contentResolver.openInputStream(uri)!!.use { input->
            java.util.zip.ZipInputStream(input).use { z->
                var result:JSONObject?=null;var count=0;var total=0
                while(count++<256) {val e=z.nextEntry?:break;if(e.name=="manifest.json"){result=JSONObject(String(z.readLimited(4*1024*1024)));break};if(!e.isDirectory){val n=z.readLimited(4*1024*1024+1).size;total+=n;if(n>4*1024*1024||total>16*1024*1024)throw BridgeError("invalidPackage","文件超限")}}
                result?:throw BridgeError("invalidPackage","缺少 manifest.json")
            }
        }
        val id=manifest.getString("pluginId")
        if(id in EnginePacks.legacyIds) throw BridgeError("legacy","旧版引擎已合并，请导入画面强化包")
        if(r.engines.known(id)){
            require(!tree){"官方引擎请使用 .hplugin 文件"}
            r.installEngine(uri,id)
        }else if(r.get(id)!=null)replacement=uri to tree else import(uri,tree)
    }.onFailure{r.notice=it.message?:"无法读取插件包"}}
    val file=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){if(it!=null)inspect(it,false)}
    val folder=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){if(it!=null)inspect(it,true)}
    removing?.let { id ->
        PackagePrompt("移除插件？","移除",{
            runCatching{ r.removeEngine(id); detail=null }.onFailure{ r.notice=it.message?:"移除失败" }
            removing=null
        },{removing=null}) { TextLine("保留原始分发包，可再次导入。",14) }
    }
    if(replacement!=null)PackagePrompt("替换已安装插件？","导入更新",{replacement?.let{import(it.first,it.second)};replacement=null},{replacement=null}) {TextLine("保留当前版本，支持回滚。",14);TextLine("新增权限需重新启用。",14,Muted)}
    if(confirm!=null){val p=r.get(confirm!!);if(p!=null)PackagePrompt("启用 ${p.name}","启用",{r.setEnabled(p.id,true);ScriptRuntime.get(context).sync();confirm=null},{confirm=null}) {
        Column(Modifier.heightIn(max=280.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            p.permissions.forEach{TextLine(permissionLabel(it),14)}
            val targets=p.manifest.optJSONObject("targets")?.strings("packages")?:emptyList()
            if(targets.isEmpty())TextLine("仅本地能力",13,Muted)else targets.forEach{TextLine(if(it=="*")"目标：全部可见应用"else it,13,Muted)}
        }
    }}
    Column(Modifier.fillMaxSize()) {
        Tabs(listOf("已安装","槽位绑定"),s.pluginTab){s.pluginTab=it;detail=null}
        Spacer(Modifier.height(14.dp))
        if(s.pluginTab==1){
            Row(horizontalArrangement=Arrangement.spacedBy(14.dp)){
                GlassPanel("侧栏","sidebar",Modifier.weight(1f).height(265.dp)){
                    TextLine(r.slotProviders().firstOrNull{it.first==r.slot}?.second?:"官方侧栏",24)
                    Spacer(Modifier.height(12.dp));Badge("● 已绑定")
                    Spacer(Modifier.height(20.dp))
                    val choices=r.slotProviders()
                    SelectControl("侧栏插件",choices.map{it.second},choices.firstOrNull{it.first==r.slot}?.second?:"官方侧栏",{name->r.bindSlot(choices.first{it.second==name}.first)},Modifier.fillMaxWidth().contentEntry())
                    Spacer(Modifier.weight(1f));CButton("呼出侧栏",Modifier.fillMaxWidth(),icon="right",onClick=openSidebar)
                }
                GlassPanel("HUD","monitor",Modifier.weight(1f).height(265.dp)){TextLine("官方 HUD",24);Badge(if(s.objectValue("hud").optBoolean("running"))"已运行"else"已关闭");Spacer(Modifier.weight(1f));CButton("监控设置",Modifier.fillMaxWidth(),icon="right"){s.goTo(2)}}
                GlassPanel("锁屏","lock",Modifier.weight(1f).height(265.dp)){TextLine("系统锁屏",24);Badge("未接管")}
            }
            Spacer(Modifier.height(18.dp));Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){CButton("恢复官方侧栏",Modifier.glass()){WebPluginSurface.closeAll();r.restoreSidebar();r.loadPackages()};CButton("安全模式",Modifier.glass()){r.safeMode()}}
            TextLine(if(r.engineReport.contains("connected"))"脚本引擎已连接"else "脚本引擎未就绪",13,Muted,Modifier.padding(top=16.dp));TextLine(r.notice,13,Cyan,Modifier.padding(top=10.dp))
            return@Column
        }
        if(detail!=null){
            val p=r.get(detail!!)
            if(p!=null){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    CButton("返回列表",Modifier.contentEntry().glass()){detail=null};TextLine(p.name,18,modifier=Modifier.weight(1f))
                    if(r.engines.known(p.id)){
                        CButton(if(p.enabled)"停用" else "启用",Modifier.glass()){r.setEnabled(p.id,!p.enabled)}
                        CButton("移除",Modifier.glass(),enabled=!p.enabled && !r.importing){ removing=p.id }
                    }
                    if(p.directory!=null){CButton("重载",Modifier.glass()){runCatching{r.reload(p.id);ScriptRuntime.get(context).sync()}.onFailure{r.notice=it.message?:"重载失败"}};CButton("回滚",Modifier.glass()){runCatching{r.rollback(p.id)}.onFailure{r.notice=it.message?:"没有上版"}}}
                }
                Spacer(Modifier.height(12.dp))
                TextLine(when(p.id){
                    EnginePacks.VISUAL -> "SGSR / FSR  ·  WFG / LSFG  ·  NPU 加速与自检"
                    else -> p.permissions.joinToString(" · ")
                },13,Muted);Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    if(p.id=="official.core")CButton("录制设置与录像库",enabled=p.enabled,icon="video"){s.openRecording()}
                    r.consolePages.filter{it.owner==p.id && p.id!=EnginePacks.VISUAL}.forEach{page->
                        CButton(page.title,icon="right"){s.openPage(page.key)}
                    }
                    p.manifest.array("entries").objects().forEach{e->CButton(e.optString("title","打开"),enabled=p.enabled){openPluginEntry(r,p.id,e.getString("entryId"))}}}
                Box(Modifier.weight(1f).padding(top=12.dp)){
                    if(!p.enabled)TextLine("插件已停用",15,Muted)
                    else if(r.engines.known(p.id)) Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
                        val enabled=r.engineEnabled("framegen")
                        val n=s.objectValue("npu")
                        val probe=n.optJSONObject("probe")
                        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            CButton("画面强化",Modifier.width(185.dp).glass(),enabled=enabled,icon="right"){s.openPage(p.id+"/visual")}
                            CButton("检查引擎加载",Modifier.width(185.dp).glass(),enabled=enabled&&!r.inspecting){r.inspectGpu()}
                            if(n.optString("policy","NONE")!="NONE")
                                CButton("验证 NPU 模型",Modifier.width(185.dp).glass(),enabled=enabled&&!n.optBoolean("probing")&&n.optJSONObject("driver")?.optBoolean("activating")!=true){s.invoke("npu","probe")}
                        }
                        if(!enabled)TextLine("需启用官方基础套件",14,Muted)
                        else{
                            TextLine("NPU · "+n.optString("adapter")+" · "+n.optString("status"),14,Muted)
                            if(probe!=null && !probe.isNull("verifiedAt")){
                                fun result(key:String)=if(probe.optBoolean(key))"通过" else "未通过"
                                TextLine("运动估计 "+result("motion")+"  ·  插帧合成 "+result("midpoint"),14,Muted)
                            }
                            if(n.optJSONObject("driver")?.optString("policy")=="manual"){
                                val recovery=n.optJSONObject("recovery")
                                val driver=n.optJSONObject("driver")
                                val managed=driver?.optBoolean("canActivate")==true
                                val resume=s.on("restoreNpu")
                                TextLine(if(managed)"设备可请求启动驱动" else "系统管理驱动 · 本机未提供直接启停接口",14,Muted)
                                TextLine(if(resume)"开机后恢复请求 · 驱动就绪后自动验证，不启动录屏" else "开机后恢复请求 · 关闭",14,if(resume)Cyan else Muted)
                                if(recovery!=null && recovery.has("lastCheck")){
                                    val source=if(recovery.optString("lastEvent")=="boot")"开机" else "更新"
                                    val time=java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.ROOT).format(java.util.Date(recovery.getLong("lastCheck")))
                                    val result=when(recovery.optString("lastDriver")){
                                        "MISSING"->"系统驱动未就绪"
                                        "PRESENT"->"已检测到驱动"
                                        else->"等待模型验证"
                                    }
                                    TextLine("上次"+source+"检查 · "+time+" · "+result,14,Muted)
                                }
                                if(recovery?.optBoolean("blocked")==true)TextLine("已暂停自动重试，请手动验证",14,Muted)
                            }
                        }
                    }
                    else RegisteredCards(pluginId=p.id)
                }
                TextLine(r.notice,13,Cyan)
            }
            return@Column
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
            Segments("插件筛选",listOf("全部","官方","社区","已启用"),s.pluginFilter,{s.pluginFilter=it},Modifier.width(300.dp))
            PluginSearch(Modifier.weight(1f).height(36.dp).glass())
            CButton(if(r.importing)"校验中" else "导入包",Modifier.contentEntry(),enabled=!r.importing,icon="add"){file.launch(arrayOf("*/*"))};CButton("目录"){folder.launch(null)}
        }
        Spacer(Modifier.height(14.dp))
        if(r.migrationPending)TextLine("旧引擎已合并 · 请导入画面强化包以迁移",13,Cyan)
        val installed=r.packages.filter{p->p.name.contains(s.search,true)&&when(s.pluginFilter){"官方"->p.id.startsWith("official.");"社区"->!p.id.startsWith("official.");"已启用"->p.enabled;else->true}}
        val grid=rememberLazyGridState()
        GridStops(grid,installed.map{it.id},3)
        LazyVerticalGrid(GridCells.Fixed(3),Modifier.weight(1f),state=grid,horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(2.dp)){
            items(installed,key={it.id}){p->
                val navigation=rememberColumnNavigation(p.id)
                CompositionLocalProvider(LocalColumnNavigation provides navigation){
                Column(Modifier.cardBounds(navigation).testTag("列:插件${p.id}").height(142.dp).glass()
                    .pointerInput(p.id){detectTapGestures{ returnToGrid=FocusMark(p.id,"设置",1);detail=p.id }}.padding(16.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){Glyph("plugins",size=24);Spacer(Modifier.width(8.dp));Column(Modifier.weight(1f)){TextLine(p.name,15);TextLine(if(p.id=="official.core")"官方 · 硬件调度" else if(r.engines.known(p.id))"官方 · 可选引擎" else"本地 · "+when(p.manifest.optJSONObject("runtime")?.optString("kind")){"web"->"界面扩展";"script"->"功能扩展";else->"快捷配置"},12,Dim)};SwitchControl(p.name,p.enabled,{if(it && r.requiresGrant(p.id))confirm=p.id else {r.setEnabled(p.id,it);ScriptRuntime.get(context).sync()}})}
                    Spacer(Modifier.weight(1f));Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){TextLine(p.version,12,Dim);Spacer(Modifier.weight(1f));CButton("设置",icon="right"){returnToGrid=FocusMark(p.id,"设置",1);detail=p.id}}
                }
                }
            }
        }
        TextLine(r.notice,13,Cyan,Modifier.heightIn(min=24.dp))
    }
}

private fun permissionLabel(key:String)=mapOf("bus.read" to "读取公开设备与插件状态","bus.invoke" to "执行公开控制操作","app.intent" to "查看并打开已声明的应用","app.media" to "读取及控制媒体会话","app.notification" to "读取及操作目标通知","app.accessibility" to "操作目标应用的可见界面","app.http" to "连接已声明的网络接口")[key]?:key

@Composable private fun PackagePrompt(title:String,confirm:String,accept:()->Unit,dismiss:()->Unit,content:@Composable ColumnScope.()->Unit) {
    val density=LocalDensity.current
    val store=LocalStore.current
    DisposableEffect(Unit){store.popupDepth++;onDispose{store.popupDepth--}}
    Dialog(dismiss,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        CompositionLocalProvider(LocalDensity provides density,LocalColumnBoard provides null,LocalColumnNavigation provides null) {
            val view=LocalView.current
            DisposableEffect(view){view.systemUiVisibility=5894;val dispose=bindWindowAxes(view);onDispose{dispose()}}
            Column(Modifier.width(520.dp).glass().padding(24.dp).onPreviewKeyEvent { event->
                val e=event.nativeKeyEvent
                if(e.keyCode==android.view.KeyEvent.KEYCODE_BUTTON_A){view.dispatchKeyEvent(android.view.KeyEvent(e.downTime,e.eventTime,e.action,android.view.KeyEvent.KEYCODE_DPAD_CENTER,e.repeatCount));true}else false
            }.onKeyEvent { e->
                if(e.type==KeyEventType.KeyDown && e.nativeKeyEvent.keyCode in listOf(4,97,111)){dismiss();true}else false
            },verticalArrangement=Arrangement.spacedBy(14.dp)) {
                TextLine(title,22)
                content()
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){CButton("取消",onClick=dismiss);Spacer(Modifier.width(18.dp));CButton(confirm,selected=true,onClick=accept)}
            }
        }
    }
}
