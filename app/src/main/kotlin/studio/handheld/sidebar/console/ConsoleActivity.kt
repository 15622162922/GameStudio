package studio.handheld.sidebar.console

import android.content.Intent
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import studio.handheld.sidebar.R
import studio.handheld.sidebar.SidebarService
import studio.handheld.sidebar.plugins.*
import studio.handheld.sidebar.update.UpdateActivity
import studio.handheld.sidebar.update.UpdateController

// Calls the Activity event dispatch contract to normalize gamepad keys before Compose.
@android.annotation.SuppressLint("RestrictedApi")
class ConsoleActivity : ComponentActivity() {
    private lateinit var store: UiStore
    private lateinit var access:ConsoleAccess
    private var preview by mutableStateOf(false)
    private var returningFromSidebar=false
    private val axes = GamepadAxes()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = 5894
        window.insetsController?.apply {
            hide(WindowInsets.Type.systemBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        access=ConsoleAccess(this)
        store = UiStore.get(this)
        store.consoleNav.inputBarrier=axes::barrier
        store.consoleNav.crossing=axes::crossing
        if(savedInstanceState?.containsKey("consolePage")==true){
            store.page=store.pageIds.indexOf(savedInstanceState.getString("consolePage")).coerceAtLeast(0)
            store.periphTab=savedInstanceState.getInt("peripherals")
            store.extensionTab=savedInstanceState.getInt("enhancement")
            store.pluginTab=savedInstanceState.getInt("plugins")
            store.showRegisteredCards=savedInstanceState.getBoolean("cards")
            store.macroPage=savedInstanceState.getBoolean("macroPage")
            store.consoleNav.restore(savedInstanceState)
        }else handleIntent(intent)
        val restored=savedInstanceState?.getString("accessPrompt")?.let(AccessPrompt::valueOf)
        if(access.start(savedInstanceState==null && intent.getBooleanExtra("consoleLaunch",false),restored) &&
            (store.dialog==null || store.dialog=="service"))store.dialog="service"
        ScriptRuntime.get(this).probeAndSync()
        if (intent.getBooleanExtra("consoleLaunch", false)) UpdateController.get(this).onLaunch()
        setContent {
            ObsidianTheme {
                DesignSurface {
                    CompositionLocalProvider(LocalStore provides store) {
                        NavigationWindow(store.consoleNav){ConsoleApp(::requestSidebar, ::finish,access.state==AccessState.DISCONNECTED)}
                        if (preview) SidebarContent(onClose = { preview = false }, preview = true)
                        LaunchedEffect(store.serviceReady) { access.refresh() }
                        ConsoleDialogs({ preview = true },access,::requestSidebar)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState:Bundle){
        super.onSaveInstanceState(outState)
        if(store.dialog=="service")outState.putString("accessPrompt",access.prompt.name)
        outState.putString("consolePage",store.activeId)
        outState.putInt("peripherals",store.periphTab)
        outState.putInt("enhancement",store.extensionTab)
        outState.putInt("plugins",store.pluginTab)
        outState.putBoolean("cards",store.showRegisteredCards)
        outState.putBoolean("macroPage",store.macroPage)
        store.consoleNav.save(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        if (intent.getBooleanExtra("consoleLaunch", false)) UpdateController.get(this).onLaunch()
        if(store.dialog==null && access.start(intent.getBooleanExtra("consoleLaunch",false),null))
            store.dialog="service"
    }

    private fun handleIntent(intent: Intent) {
        if (intent.getBooleanExtra("safeMode", false)) store.runtime.safeMode()
        val tab=intent.getIntExtra("tab",0)
        if(intent.hasExtra("page")){
            val old=intent.getIntExtra("page",0)
            if(old==4 && tab==1){store.extensionTab=1;store.openPage("extensions")}
            else store.goTo(old)
        }
        if(intent.hasExtra("tab"))when(store.activeId){
            "peripherals"->store.periphTab=tab.coerceIn(0,3)
            "extensions"->store.extensionTab=tab.coerceIn(0,1)
            "plugins"->store.pluginTab=tab.coerceIn(0,1)
        }
        if (intent.getBooleanExtra("previewOverlay", false)) {
            val service = SidebarService.instance
            if (service != null) {
                window.decorView.postDelayed(
                    {
                        finish()
                        service.toggleConsole()
                    },
                    300,
                )
            } else preview = true
        }
    }

    override fun onResume() {
        super.onResume()
        access.returned()
        store.runtime.refreshHardware()
    }

    private fun requestSidebar() {
        val service = SidebarService.instance
        if (service != null) {returningFromSidebar=true;service.toggleConsole()} else store.dialog = "service"
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {store.inputEpoch++;store.consoleNav.touch()}
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if(PadRecorder.capture(event))return true
        if(event.duplicateAction() || axes.consumeDuplicate(event))return true
        if(event.action==KeyEvent.ACTION_DOWN)store.inputEpoch++
        if(!preview && store.shoulder(event))return true
        // A touch-opened plugin detail may have no focused Compose child to bubble Back.
        if(!preview && event.back() && !store.textEditing && store.dialog==null &&
            store.popupDepth==0 && store.consoleNav.edit==null && store.consoleNav.returnDetail!=null){
            if(event.action==KeyEvent.ACTION_DOWN)store.consoleNav.returnDetail?.invoke()
            return true
        }
        if (
            store.textEditing &&
                event.keyCode in listOf(KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_Y)
        )
            return super.dispatchKeyEvent(event)
        if (
            event.action == KeyEvent.ACTION_DOWN &&
                store.dialog == null &&
                !preview &&
                !store.textEditing
        ) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_Y,
                KeyEvent.KEYCODE_Y -> {
                    if(store.consoleNav.edit==null && store.popupDepth==0)requestSidebar()
                    return true
                }
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_A)
            return super.dispatchKeyEvent(
                KeyEvent(
                    event.downTime,
                    event.eventTime,
                    event.action,
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    event.repeatCount,
                    event.metaState,
                    event.deviceId,
                    event.scanCode,
                    event.flags,
                    InputDevice.SOURCE_KEYBOARD,
                )
            )
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_B)
            return super.dispatchKeyEvent(
                KeyEvent(
                    event.downTime,
                    event.eventTime,
                    event.action,
                    KeyEvent.KEYCODE_ESCAPE,
                    event.repeatCount,
                    event.metaState,
                    event.deviceId,
                    event.scanCode,
                    event.flags,
                    InputDevice.SOURCE_KEYBOARD,
                )
            )
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            if (::store.isInitialized && store.dialog==null && store.popupDepth==0 && !store.textEditing) returningFromSidebar=true
            axes.stop()
            PadRecorder.stop()
        }
        else if(::store.isInitialized && returningFromSidebar && store.popupDepth==0 && !store.textEditing && store.dialog==null){
            returningFromSidebar=false
            val epoch=store.inputEpoch
            val route=store.routeEpoch
            window.decorView.post {
                if(hasWindowFocus() && epoch==store.inputEpoch && route==store.routeEpoch){
                    window.decorView.requestFocusFromTouch()
                    window.decorView.post{
                        val current=hasWindowFocus() && epoch==store.inputEpoch && route==store.routeEpoch
                        navTrace{"return epoch=$epoch route="+store.routeKey+" accepted="+current}
                        if(current)store.restoreConsoleFocus?.invoke()
                    }
                }
            }
        }
    }

    override fun onStop() {
        PadRecorder.stop()
        axes.stop()
        if(::store.isInitialized)store.cancelVibration()
        super.onStop()
    }

    override fun onDestroy() {
        axes.stop()
        if(::store.isInitialized){store.consoleNav.inputBarrier={};store.consoleNav.crossing={}}
        super.onDestroy()
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if(PadRecorder.active && event.isFromSource(InputDevice.SOURCE_JOYSTICK)){axes.stop();return true}
        if (
            axes.dispatch(event) { key ->
                window.decorView.requestFocusFromTouch()
                dispatchKeyEvent(axes.keyEvent(key))
                dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            }
        )
            return true
        return super.dispatchGenericMotionEvent(event)
    }
}

@Composable
fun ObsidianTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme =
            darkColorScheme(
                primary = Cyan,
                background = Color(0xff070a0f),
                surface = Color(0xff111925),
                onSurface = Ink,
            ),
        content = content,
    )
}

@Composable
fun DesignSurface(transparent: Boolean = false, content: @Composable () -> Unit) {
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(if (transparent) Color.Transparent else Color(0xff070a0f)),
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val scale = with(density) { minOf(maxWidth.toPx() / 1280, maxHeight.toPx() / 720) }
        CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) {
            Box(Modifier.requiredSize(1280.dp, 720.dp), contentAlignment = Alignment.TopStart) {
                content()
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ConsoleApp(openSidebar: () -> Unit, leaveConsole: () -> Unit = {}, sidebarDisconnected:Boolean=false) {
    var navFocused by remember { mutableStateOf(false) }
    val s = LocalStore.current
    val routes=s.runtime.consolePages
    val keys=routes.map{it.key}
    val pages=routes.map{it.title}
    val icons=routes.map{it.icon}
    val active=routes[s.page]
    val categories=when(active.key){
        "performance"->setOf("performance","cooling")
        "monitor"->setOf("monitoring")
        "peripherals"->setOf("peripherals","input")
        else->active.def?.optString("category")?.takeIf { category ->
            active.owner==studio.handheld.sidebar.plugins.EnginePacks.VISUAL &&
                s.runtime.packages.any { pack -> pack.enabled && pack.id!=active.owner &&
                    pack.manifest.array("consoleCards").objects().any { it.optString("category")==category } }
        }?.let{ setOf(it) }
    }
    val navRequests = remember(keys) { keys.map{FocusRequester()} }
    LaunchedEffect(keys){s.reconcilePages()}
    val contentEntry = remember { FocusRequester() }
    val view=androidx.compose.ui.platform.LocalView.current
    val session=s.consoleNav
    val restoreInitial=remember{session.inContent}
    var focusedRail by remember{mutableIntStateOf(-1)}
    var scopeRequested by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val updates = remember(context) { UpdateController.get(context) }
    val toolbarRequests = remember { List(4) { FocusRequester() } }
    fun leaveToolbar() {
        if(view.isInTouchMode)view.requestFocusFromTouch()
        session.rail()
        scopeRequested = false
        navRequests[s.page].requestFocus()
    }
    fun toolbarItem(index: Int) = Modifier
        .focusRequester(toolbarRequests[index])
        .focusProperties {
            canFocus = scopeRequested
            left = if (index > 0) toolbarRequests[index - 1] else FocusRequester.Cancel
            right = if (index < toolbarRequests.lastIndex) toolbarRequests[index + 1] else FocusRequester.Cancel
            up = FocusRequester.Cancel
        }
    fun selectPage(next:Int){
        // Shoulders are handled before ViewRoot dispatch. Without this handoff Android can
        // consume the next d-pad press solely to leave touch mode.
        if(view.isInTouchMode)view.requestFocusFromTouch()
        scopeRequested=false
        session.rail()
        session.board?.cancel()
        s.showRegisteredCards=false
        if(next in keys.indices && keys==s.pageIds){
            s.page=next
            navRequests[next].requestFocus()
        }else if(next in s.pageIds.indices)s.page=next
    }
    val board=rememberBoard(session,s.routeKey){leaveToolbar()}
    val header=remember{FocusRequester()}
    SideEffect{board.header=header.takeIf{categories!=null}}
    DisposableEffect(session,keys){
        val navigate:(Int)->Unit={selectPage(it)}
        s.navigatePage=navigate
        s.restoreConsoleFocus={
            if(!scopeRequested && !(session.inContent && session.board?.restore()==true))leaveToolbar()
        }
        onDispose{if(s.navigatePage===navigate){s.navigatePage=null;s.restoreConsoleFocus=null}}
    }
    DisposableEffect(s.page){onDispose{s.cancelVibration()}}
    val glow =
        when (s.text("preset")) {
            "省电" -> Color(0x1934d399)
            "性能" -> Color(0x1ffb923c)
            else -> Color(0x1c38bdf8)
        }
    Column(
        Modifier.fillMaxSize()
            .padding(top = 16.dp)
            .onPreviewKeyEvent { e ->
                s.shoulder(e.nativeKeyEvent)
            }
            .onKeyEvent { e ->
                if (
                    e.type == KeyEventType.KeyDown &&
                        (e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ESCAPE ||
                            e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BACK)
                ) {
                    val back=session.returnDetail
                    if(back!=null)back() else if(s.showRegisteredCards){s.showRegisteredCards=false;header.requestFocus()}
                    else if(navFocused)leaveConsole() else leaveToolbar()
                    true
                } else false
            }
            .background(Brush.radialGradient(listOf(glow, Color.Transparent), radius = 1000f))
    ) {
        Row(Modifier.weight(1f)) {
            Column(
                Modifier.width(208.dp)
                    .fillMaxHeight()
                    .background(Color(0xff0a0e15))
                    .padding(horizontal = 14.dp)
            ) {
                Row(
                    Modifier.height(75.dp).padding(start = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Image(painterResource(R.drawable.gamestudio_mark), null, Modifier.size(34.dp))
                    TextLine(stringResource(R.string.app_name), 21, bold = true)
                }
                TextLine(if (s.deviceName.length > 18) s.androidVersion else s.deviceName.uppercase(),
                    10, Dim, Modifier.padding(start = 14.dp, bottom = 28.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())){
                pages.forEachIndexed { i, name ->
                    Row(
                        Modifier.fillMaxWidth().height(55.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (s.page == i) Box(Modifier.width(2.dp).height(27.dp).background(Cyan))
                        else Spacer(Modifier.width(2.dp))
                        CButton(
                            name,
                            Modifier.weight(1f)
                                .focusRequester(navRequests[i])
                                .onFocusChanged {
                                    if(it.isFocused){
                                        focusedRail=i
                                        navFocused=true
                                        if(i==s.page)scopeRequested=false
                                    }else if(focusedRail==i){focusedRail=-1;navFocused=false}
                                }
                                .onPreviewKeyEvent { e ->
                                    if (e.type != KeyEventType.KeyDown) false
                                    else
                                        when (e.nativeKeyEvent.keyCode) {
                                            KeyEvent.KEYCODE_DPAD_UP -> {
                                                if (s.page > 0) selectPage(s.page - 1)
                                                else if (e.nativeKeyEvent.repeatCount == 0) scopeRequested = true
                                                true
                                            }
                                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                                selectPage((s.page + 1).coerceAtMost(pages.lastIndex))
                                                true
                                            }
                                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                                board.enter(contentEntry)
                                                true
                                            }
                                            else -> false
                                        }
                                }
                                .height(48.dp),
                            s.page == i,
                            icon = icons[i],
                            tag = "导航$name",
                            alignStart = true,
                            focusBorder = false,
                            padding = 18,
                        ) {
                            if(navFocused && focusedRail==i && s.page==i && !view.isInTouchMode)board.enter(contentEntry) else selectPage(i)
                        }
                    }
                }
                }
                TextLine(
                    if (s.serviceReady) "●  侧栏服务已连接" else if(sidebarDisconnected) "●  侧栏连接中断" else "●  侧栏待启用",
                    11,
                    Dim,
                    Modifier.padding(12.dp, 20.dp),
                )
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 30.dp)) {
                Row(
                    Modifier.height(64.dp).fillMaxWidth().onPreviewKeyEvent { e ->
                        if (scopeRequested && s.dialog == null && e.type == KeyEventType.KeyDown &&
                            e.nativeKeyEvent.keyCode in listOf(KeyEvent.KEYCODE_DPAD_DOWN,
                                KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B)) {
                            leaveToolbar()
                            true
                        } else false
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SelectControl(
                        "配置作用域",
                        if(s.independent)listOf("全局", "当前应用", "恢复使用全局")else listOf("全局", "当前应用"),
                        if (s.independent) "当前应用" else "全局",
                        { if(it=="恢复使用全局")s.restoreProfile()else s.independent = it == "当前应用" },
                        toolbarItem(0).width(110.dp),
                        allowFocus = scopeRequested,
                    )
                    Spacer(Modifier.width(14.dp))
                    CButton(s.channelText,toolbarItem(1).glass(),fontSize=13,tag="顶部辅助"){s.dialog="channel"}
                    Spacer(Modifier.width(8.dp))
                    CButton("侧栏与权限",toolbarItem(2).glass(),icon="settings",fontSize=13,tag="顶部权限"){s.dialog="service"}
                    Spacer(Modifier.width(8.dp))
                    CButton(if (updates.badge) "● 有新版本" else "版本更新", toolbarItem(3).glass(),
                        selected = updates.badge, fontSize = 13, tag = "顶部更新") {
                        context.startActivity(Intent(context, UpdateActivity::class.java))
                    }
                    if(s.independent)TextLine(s.currentApp.take(22),12,Muted,Modifier.widthIn(max=235.dp).padding(start=8.dp))
                    Spacer(Modifier.weight(1f))
                    Glyph(if(!s.liveReady("wifi"))"wifiUnavailable"else if(!s.on("wifi"))"wifiOff"else"wifi", size = 18,color=if(s.wifiStatus !in listOf("通道不可用","已关闭","未连接","切换中"))Cyan else Dim)
                    Spacer(Modifier.width(15.dp))
                    TextLine("${s.battery.coerceAtLeast(0)}%", 12, Muted)
                    Spacer(Modifier.width(10.dp))
                    Glyph("battery", size = 23)
                }
                Row(Modifier.height(56.dp).fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    TextLine(pages[s.page], 28, bold = true)
                    if(active.key=="peripherals" && s.periphTab!=3 && !s.showRegisteredCards){Spacer(Modifier.width(12.dp));Badge("原厂外设")}
                    if (categories!=null) {
                        Spacer(Modifier.weight(1f))
                        CButton(if(s.showRegisteredCards) "工作台" else "插件卡片",
                            Modifier.focusRequester(header).onPreviewKeyEvent{e->
                                if(e.type!=KeyEventType.KeyDown)false else when(e.nativeKeyEvent.keyCode){
                                    KeyEvent.KEYCODE_DPAD_DOWN->{board.enter(contentEntry);true}
                                    KeyEvent.KEYCODE_DPAD_LEFT->{leaveToolbar();true}
                                    else->false
                                }
                            }) { s.showRegisteredCards = !s.showRegisteredCards }
                    }
                    if (active.key == "plugins") {
                        Spacer(Modifier.width(16.dp))
                        Badge("${s.runtime.packages.count{it.enabled}} 已启用")
                    }
                }
                Box(
                    Modifier.weight(1f)
                        .padding(bottom = 16.dp)
                        .focusProperties {
                            exit = { direction ->
                                if (direction == FocusDirection.Left) navRequests[s.page]
                                else FocusRequester.Default
                            }
                        }
                        .focusGroup()
                        .onKeyEvent { e ->
                            if (
                                e.type == KeyEventType.KeyDown &&
                                    e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                            ) {
                                leaveToolbar()
                                true
                            } else false
                        }
                ) {
                    CompositionLocalProvider(LocalContentEntry provides contentEntry, LocalColumnBoard provides board) {
                        if(s.showRegisteredCards && categories!=null) RegisteredCards(categories)
                        else key(active.key){when(active.key) {
                            "home" -> HomePage(openSidebar)
                            "performance" -> PerformancePage()
                            "monitor" -> MonitoringPage()
                            "peripherals" -> PeripheralsPage()
                            "extensions" -> ExtensionWorkspace()
                            "plugins" -> PackageCenter(openSidebar)
                            else -> ContributedPage(active)
                        }}
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth()
                .height(56.dp)
                .background(Color(0xff0a1019))
                .padding(horizontal = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if(PadRecorder.active){
                TextLine("●  正在录制手柄按键",15, Color(0xffff9292))
                Spacer(Modifier.weight(1f))
                TextLine("按 START + SELECT 或点停止录制",15,Ink)
            }else if(s.textEditing){
                Spacer(Modifier.weight(1f))
                PadHint("A","完成")
                PadHint("B","返回")
            }else{
                if(session.edit==null)PadHint("Y","侧栏")
                ControlHints(session,navFocused)
            }
        }
    }
    LaunchedEffect(Unit) {
        if(view.isInTouchMode)view.requestFocusFromTouch()
        if(restoreInitial)withFrameNanos{}
        if(!restoreInitial || !board.restore())navRequests[s.page].requestFocus()
    }
    LaunchedEffect(s.page,focusedRail){
        if(focusedRail>=0 && focusedRail!=s.page)navRequests[s.page].requestFocus()
    }
    LaunchedEffect(scopeRequested) { if (scopeRequested) toolbarRequests[0].requestFocus() }
}
