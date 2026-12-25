package studio.handheld.sidebar.console

import android.view.KeyEvent as AK
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.*

val Ink = Color(0xfff2f7ff)
val Muted = Color(0xffbed0e6)
val Cyan = Color(0xffc7e7ff)
val Dim = Color(0xff899eb7)
val Glass = Brush.linearGradient(listOf(Color(0xbf233e5e), Color(0xcb102139)))
val Edge = Color.White.copy(alpha = .14f)
val LocalStore = staticCompositionLocalOf<UiStore> { error("UiStore missing") }
val LocalContentEntry = staticCompositionLocalOf<FocusRequester?> { null }

@Composable
fun Modifier.contentEntry(): Modifier =
    LocalContentEntry.current?.let { focusRequester(it) } ?: this

@Composable
fun TextLine(
    text: String,
    size: Int = 14,
    color: Color = Ink,
    modifier: Modifier = Modifier,
    bold: Boolean = false,
    mono: Boolean = false,
    exactSize: Boolean = false,
) {
    val readableSize =
        if (exactSize) size.coerceAtLeast(12)
        else
            when (size) {
                in 0..10 -> 12
                11 -> 13
                12 -> 15
                13 -> 15
                14 -> 16
                else -> size
            }
    Text(
        text,
        modifier,
        color,
        fontSize = readableSize.sp,
        lineHeight = (readableSize * 1.3f).sp,
        fontWeight =
            if (mono && readableSize >= 24) FontWeight.SemiBold
            else if (bold) FontWeight.SemiBold else FontWeight.Medium,
        fontFamily = FontFamily.SansSerif,
        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Glyph(name: String, modifier: Modifier = Modifier, size: Int = 22, color: Color = Muted) {
    val icon =
        when (name) {
            "home" -> Icons.Outlined.GridView
            "gear" -> Icons.Outlined.Settings
            "download" -> Icons.Outlined.FileDownload
            "expand" -> Icons.Outlined.Fullscreen
            "collapse" -> Icons.Outlined.FullscreenExit
            "usb" -> Icons.Outlined.Usb
            "pin" -> Icons.Outlined.PushPin
            "temp" -> Icons.Outlined.Thermostat
            "performance" -> Icons.Outlined.Speed
            "monitor",
            "hud" -> Icons.Outlined.ShowChart
            "peripherals",
            "input" -> Icons.Outlined.SportsEsports
            "enhancement" -> Icons.Outlined.AutoAwesome
            "plugins",
            "uu" -> Icons.Outlined.Extension
            "fan" -> Icons.Outlined.Cyclone
            "battery" -> Icons.Outlined.BatteryFull
            "settings",
            "common" -> Icons.Outlined.Tune
            "close" -> Icons.Outlined.Close
            "right" -> Icons.Outlined.ChevronRight
            "left" -> Icons.Outlined.ChevronLeft
            "music" -> Icons.Outlined.MusicNote
            "play" -> Icons.Outlined.PlayArrow
            "pause" -> Icons.Outlined.Pause
            "next" -> Icons.Outlined.SkipNext
            "previous" -> Icons.Outlined.SkipPrevious
            "record" -> Icons.Outlined.FiberManualRecord
            "cpu" -> Icons.Outlined.Memory
            "sun" -> Icons.Outlined.LightMode
            "sound" -> Icons.Outlined.VolumeUp
            "vibration" -> Icons.Outlined.Vibration
            "bluetooth" -> Icons.Outlined.Bluetooth
            "memory" -> Icons.Outlined.Storage
            "frames" -> Icons.Outlined.Layers
            "power" -> Icons.Outlined.Bolt
            "timer" -> Icons.Outlined.Timer
            "restore" -> Icons.Outlined.RestartAlt
            "brightness" -> Icons.Outlined.BrightnessMedium
            "network" -> Icons.Outlined.Language
            "app" -> Icons.Outlined.Apps
            "quiet" -> Icons.Outlined.VolumeOff
            "video" -> Icons.Outlined.Videocam
            "rgb" -> Icons.Outlined.Palette
            "screen" -> Icons.Outlined.Monitor
            "lock" -> Icons.Outlined.Lock
            "search" -> Icons.Outlined.Search
            "add" -> Icons.Outlined.Add
            "check" -> Icons.Outlined.Check
            "wifi" -> Icons.Outlined.Wifi
            "wifiOff" -> Icons.Outlined.WifiOff
            "wifiUnavailable" -> Icons.Outlined.SignalWifiStatusbarConnectedNoInternet4
            "sidebar" -> Icons.Outlined.ViewSidebar
            else -> Icons.Outlined.Widgets
        }
    Icon(icon, null, modifier.size(size.dp), tint = color)
}

@Composable
fun Badge(text: String, good: Boolean = false) {
    Box(
        Modifier.clip(RoundedCornerShape(3.dp))
            .background(if (good) Color(0xff16372d) else Color(0xff172430))
            .padding(horizontal = 6.dp, vertical = 3.dp)
    ) {
        TextLine(text, 10, if (good) Color(0xff91cdb3) else Muted)
    }
}

fun Modifier.glass() =
    clip(RoundedCornerShape(17.dp))
        .background(Glass)
        .border(1.dp, Edge, RoundedCornerShape(17.dp))
        .drawBehind {
            drawLine(
                Color.White.copy(.065f),
                Offset(10.dp.toPx(), .5.dp.toPx()),
                Offset(size.width - 10.dp.toPx(), .5.dp.toPx()),
                1.dp.toPx(),
            )
        }

@Composable
fun GlassPanel(
    title: String = "",
    icon: String = "",
    modifier: Modifier = Modifier,
    aside: @Composable RowScope.() -> Unit = {},
    navigationId:String=title,
    plain:Boolean=false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val navigation=rememberColumnNavigation(navigationId)
    CompositionLocalProvider(LocalColumnNavigation provides navigation) {
    Column(modifier.cardBounds(navigation).testTag("列:$title")
        .then(if(plain)Modifier else Modifier.glass())
        .padding(if(plain)12.dp else 18.dp).focusGroup()) {
        if (title.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().height(28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon.isNotEmpty()) {
                    Glyph(icon, size = 20)
                    Spacer(Modifier.width(10.dp))
                }
                TextLine(title, 20, bold = true)
                Spacer(Modifier.weight(1f))
                aside()
            }
            Spacer(Modifier.height(12.dp))
        }
        content()
    }
    }
}

@Composable
fun CButton(
    text: String = "",
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    icon: String? = null,
    tag: String = text,
    fontSize: Int = 15,
    padding: Int = 10,
    alignStart: Boolean = false,
    focusBorder: Boolean = true,
    textColor: Color? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg =
        when {
            focused -> Color(0xff38536c)
            selected -> Color(0xff354e67)
            else -> Color.Transparent
        }
    Row(
        modifier
            .columnNode(enabled,tag)
            .testTag(tag)
            .heightIn(min = 30.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(
                Brush.verticalGradient(
                    listOf(bg, if (focused || selected) Color(0xff172735) else bg)
                )
            )
            .then(
                if (focused && focusBorder)
                    Modifier.shadow(
                            7.dp,
                            RoundedCornerShape(5.dp),
                            ambientColor = Cyan.copy(.18f),
                            spotColor = Cyan.copy(.18f),
                        )
                        .border(1.5.dp, Cyan, RoundedCornerShape(5.dp))
                else Modifier
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = padding.dp, vertical = 3.dp),
        horizontalArrangement =
            if (alignStart || icon == "right") Arrangement.Start else Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null && icon != "right") {
            Glyph(icon, size = if(text.isEmpty())22 else 18, color = if (enabled) Cyan else Dim)
            if (text.isNotEmpty()) Spacer(Modifier.width(7.dp))
        }
        if (text.isNotEmpty())
            TextLine(
                text,
                fontSize,
                textColor ?: if (!enabled) Dim else if (selected || focused) Cyan else Muted,
            )
        if (icon == "right") {
            Spacer(if (modifier != Modifier) Modifier.weight(1f) else Modifier.width(7.dp))
            Glyph("right", size = 18, color = if (enabled) Cyan else Dim)
        }
    }
}

@Composable
fun Segments(
    label: String,
    options: List<String>,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    SegmentStrip(label,options,value,onChange,modifier.height(40.dp),enabled,false)
}

/** One stop per setting. Only confirmation or a deliberate tap can publish the candidate. */
@Composable fun SegmentStrip(label:String,options:List<String>,value:String,change:(String)->Unit,
    modifier:Modifier,enabled:Boolean,compact:Boolean){
    val session=LocalNavigation.current
    val owner=remember{Any()}
    val trigger=remember{FocusRequester()}
    var candidate by remember{mutableIntStateOf(-1)}
    var focused by remember{mutableStateOf(false)}
    val editing=candidate>=0
    val available=enabled && options.isNotEmpty()
    val shell=RoundedCornerShape(if(compact)10.dp else 24.dp)
    val showFocus=!compact || !LocalSidebarTouch.current
    fun finish(){session?.finish(owner);candidate=-1}
    DisposableEffect(session,options,available){onDispose{finish()}}
    Row(modifier.testTag(label).columnNode(available,label,"选择").focusRequester(trigger)
        .onFocusChanged{focused=it.isFocused;if(!focused)finish()}
        .onPreviewKeyEvent{event->
            val e=event.nativeKeyEvent
            if(!available || event.type!=KeyEventType.KeyDown)false
            else when{
                e.confirm()->{
                    if(e.repeatCount==0){
                        if(editing){
                            val next=options.getOrNull(candidate)
                            finish()
                            if(next!=null && next!=value)change(next)
                        }else{
                            session?.start(owner,Adjustment.Options){candidate=-1}
                            candidate=options.indexOf(value).coerceAtLeast(0)
                        }
                    }
                    true
                }
                editing && e.back()->{finish();true}
                editing && e.isDirection()->{
                    val step=when(e.keyCode){AK.KEYCODE_DPAD_LEFT->-1;AK.KEYCODE_DPAD_RIGHT->1;else->0}
                    candidate=(candidate+step).coerceIn(0,options.lastIndex);true
                }
                else->false
            }
        }.focusable(available).clip(shell).background(Color(0x80051529))
        .border(1.5.dp,if(showFocus&&focused&&!editing)Cyan else Edge,shell)
        .padding(if(compact)4.dp else 3.dp),
        horizontalArrangement=Arrangement.spacedBy(if(compact)1.dp else 3.dp)){
        options.forEachIndexed{i,v->
            val picked=v==value
            val pending=candidate==i
            val radius=RoundedCornerShape(if(compact)7.dp else 22.dp)
            Box(Modifier.weight(1f).fillMaxHeight().focusProperties{canFocus=false}
                .testTag(if(compact)"$label$v" else "$label $v").semantics{selected=picked}
                .clip(radius).background(when{
                    picked && compact && available -> Color(0xff83dbf7)
                    picked -> Color(0x474f8dbb)
                    pending && compact -> Color(0xff183644)
                    else -> Color.Transparent
                })
                .border(1.5.dp,if(pending && compact && picked)Ink else if(pending)Cyan else Color.Transparent,radius)
                .clickable(enabled=available){finish();trigger.requestFocus();if(v!=value)change(v)},
                contentAlignment=Alignment.Center){
                TextLine(if(label=="加速节点")v.substringBefore(" ") else v,if(compact && options.size<5)16 else 15,
                    if(!available)Dim else if(compact && picked)Color(0xff07222e) else if(picked||pending)Ink else Muted,bold=picked,exactSize=true)
            }
        }
    }
}

@Composable
fun Choice(
    key: String,
    options: List<String>,
    modifier: Modifier = Modifier,
    label: String = key,
    enabled: Boolean = true,
) {
    val s = LocalStore.current
    Segments(label, options, s.text(key), { s.set(key, it) }, modifier, enabled)
}

@Composable
fun ControlRow(
    label: String,
    modifier: Modifier = Modifier,
    height: Int = 48,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.fillMaxWidth().height(height.dp).drawBehind {
            drawLine(
                Color.White.copy(.035f),
                Offset(0f, size.height),
                Offset(size.width, size.height),
            )
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextLine(label, 13, Muted, Modifier.widthIn(min = 86.dp))
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
fun SwitchControl(
    label: String,
    value: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.columnNode(enabled,label,"切换").testTag(label)
            .size(49.dp, 32.dp)
            .clip(RoundedCornerShape(6.dp))
            .then(
                if (focused) Modifier.border(1.5.dp, Cyan, RoundedCornerShape(6.dp)) else Modifier
            )
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                role = Role.Switch
                stateDescription = if (value) "开启" else "关闭"
            }
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                onChange(!value)
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(38.dp, 21.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (value && enabled) Brush.linearGradient(listOf(Cyan, Color(0xff429bc2)))
                    else Brush.linearGradient(listOf(Color(0xff080e15), Color(0xff162331)))
                )
                .padding(3.dp)
        ) {
            Box(
                Modifier.align(if (value) Alignment.CenterEnd else Alignment.CenterStart)
                    .size(15.dp)
                    .background(if (enabled) Color(0xffe3f1f7) else Dim, RoundedCornerShape(10.dp))
            )
        }
    }
}

@Composable
fun ToggleRow(label: String, key: String, enabled: Boolean = true, height: Int = 48) {
    val s = LocalStore.current
    ControlRow(label, height = height) {
        SwitchControl(label, s.on(key), { s.set(key, it) }, enabled)
    }
}

@Composable
fun RangeControl(
    label: String,
    value: Float,
    change: (Float) -> Unit,
    modifier: Modifier = Modifier,
    min: Float = 0f,
    max: Float = 100f,
    step: Float = 5f,
    unit: String = "%",
    enabled: Boolean = true,
    showValue: Boolean = true,
    panelTrack: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val pointerFocus = remember { FocusRequester() }
    val store=LocalStore.current
    val session=LocalNavigation.current
    val owner=remember{Any()}
    var dirty by remember{mutableStateOf(false)}
    fun flush(){if(dirty){dirty=false;store.runtime.core.flushFan()}}
    fun finish(){session?.finish(owner);editing=false;flush()}
    DisposableEffect(session,label,enabled){onDispose{finish()}}
    val currentChange by rememberUpdatedState(change)
    val ratio = ((value - min) / (max - min)).coerceIn(0f, 1f)
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(
            Modifier.weight(1f)
                .height(32.dp)
                .testTag(label)
                .columnNode(enabled,label,"调节")
                .focusRequester(pointerFocus)
                .focusProperties { canFocus = enabled }
                .onFocusChanged {
                    focused = it.isFocused
                    if (!it.isFocused) finish()
                }
                .semantics {
                    contentDescription = label
                    stateDescription = "${value.toInt()} $unit"
                    progressBarRangeInfo = ProgressBarRangeInfo(value, min..max)
                    setProgress {
                        if (enabled) {
                            currentChange(it.coerceIn(min, max))
                            true
                        } else false
                    }
                }
                .onPreviewKeyEvent { e ->
                    val key=e.nativeKeyEvent
                    when{
                        !enabled->false
                        e.type==KeyEventType.KeyUp->{if(key.isDirection())flush();false}
                        key.confirm()->{
                            if(key.repeatCount==0){
                                if(editing)finish() else{
                                    session?.start(owner,Adjustment.Slider){editing=false;flush()}
                                    editing=true
                                }
                            }
                            true
                        }
                        editing && key.back()->{finish();true}
                        editing && key.isDirection()->{
                            val delta=when(key.keyCode){AK.KEYCODE_DPAD_RIGHT->step;AK.KEYCODE_DPAD_LEFT->-step;else->0f}
                            val next=(value+delta).coerceIn(min,max)
                            if(next!=value){dirty=true;currentChange(next)}
                            true
                        }
                        else->false
                    }
                }
                .focusable(enabled)
                .pointerInput(min, max, step, enabled) {
                    detectTapGestures { p ->
                        if (enabled) {
                            finish();pointerFocus.requestFocus()
                            currentChange(
                                (min +
                                        round(
                                            ((p.x / size.width).coerceIn(0f, 1f) * (max - min)) /
                                                step
                                        ) * step)
                                    .coerceIn(min, max)
                            )
                        }
                    }
                }
                .pointerInput(min, max, step, enabled) {
                    detectDragGestures(onDragEnd={store.runtime.core.flushFan()},onDragCancel={store.runtime.core.flushFan()}) { c, _ ->
                        if (enabled) {
                            finish();pointerFocus.requestFocus()
                            currentChange(
                                (min +
                                        round(
                                            ((c.position.x / size.width).coerceIn(0f, 1f) *
                                                (max - min)) / step
                                        ) * step)
                                    .coerceIn(min, max)
                            )
                            c.consume()
                        }
                    }
                }
        ) {
            val y = size.height / 2
            val start = 8.dp.toPx()
            val end = size.width - start
            if(panelTrack){
                val x=start+(end-start)*ratio
                val thick=9.dp.toPx()
                val r=CornerRadius(thick/2)
                val y0=y-thick/2
                drawRoundRect(Color(0xff070d14),Offset(start-4.dp.toPx(),y0),Size(end-start+8.dp.toPx(),thick),r)
                if(enabled){
                    drawRoundRect(Brush.horizontalGradient(listOf(Color(0xff3699c7),Cyan),start,x+1f),
                        Offset(start-4.dp.toPx(),y0),Size(x-start+8.dp.toPx(),thick),r)
                    if(editing)drawCircle(Cyan.copy(.25f),14.dp.toPx(),Offset(x,y))
                    drawLine(Color.Black.copy(.32f),Offset(x,y-7.dp.toPx()),Offset(x,y+7.dp.toPx()),10.dp.toPx(),StrokeCap.Round)
                    drawLine(if(editing)Cyan else Ink,Offset(x,y-7.dp.toPx()),Offset(x,y+7.dp.toPx()),7.dp.toPx(),StrokeCap.Round)
                }
                return@Canvas
            }
            drawLine(
                Color(0xff546981),
                Offset(start, y),
                Offset(end, y),
                4.dp.toPx(),
                StrokeCap.Round,
            )
            drawLine(
                if (enabled) Cyan else Dim,
                Offset(start, y),
                Offset(start + (end - start) * ratio, y),
                3.dp.toPx(),
                StrokeCap.Round,
            )
            val x = start + (end - start) * ratio
            if(focused)drawCircle(Cyan.copy(if(editing).31f else .18f),14.dp.toPx(),Offset(x,y))
            drawCircle(if(enabled) Ink else Dim, (if(editing)10.dp else if(focused)9.dp else 7.dp).toPx(),Offset(x,y))
        }
        if (showValue)
            TextLine("${value.toInt()}$unit", 13, Muted, Modifier.widthIn(min = 43.dp), mono = true)
    }
}

@Composable
fun RangeRow(
    label: String,
    key: String,
    min: Float = 0f,
    max: Float = 100f,
    step: Float = 5f,
    unit: String = "%",
    enabled: Boolean = true,
    height: Int = 48,
) {
    val s = LocalStore.current
    ControlRow(label, height = height) {
        RangeControl(
            label,
            s.number(key),
            { s.set(key, it.toInt()) },
            Modifier.weight(1f),
            min,
            max,
            step,
            unit,
            enabled && s.liveReady(key),
        )
    }
}

@Composable
fun Meter(value: Float, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(3.dp).background(Color(0xff050a10), RoundedCornerShape(3.dp))
    ) {
        Box(
            Modifier.fillMaxHeight()
                .fillMaxWidth(value.coerceIn(0f, 1f))
                .background(
                    Brush.horizontalGradient(listOf(Color(0xff367e9b), Cyan)),
                    RoundedCornerShape(3.dp),
                )
        )
    }
}

@Composable
fun Tabs(options: List<String>, selected: Int, change: (Int) -> Unit) {
    val view=androidx.compose.ui.platform.LocalView.current
    val requests=remember(options){options.map{FocusRequester()}}
    Row(Modifier.height(36.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, v ->
            CButton(v, Modifier.height(36.dp).then(if(i==selected)Modifier.contentEntry() else Modifier).onPreviewKeyEvent{event->
                if(event.type!=KeyEventType.KeyDown)false else{
                    val delta=when(event.nativeKeyEvent.keyCode){AK.KEYCODE_DPAD_LEFT->-1;AK.KEYCODE_DPAD_RIGHT->1;else->0}
                    val next=i+delta
                    if(delta!=0 && next in options.indices){requests[next].requestFocus();change(next);true}
                    else false
                }
            }.focusRequester(requests[i]), i == selected) {
                if(view.isInTouchMode)view.requestFocusFromTouch()
                requests[i].requestFocus()
                change(i)
            }
        }
    }
}

@Composable
fun BigNumber(value: String, unit: String = "", size: Int = 38) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextLine(value, size, mono = true)
        TextLine(unit, 12, Muted, Modifier.padding(bottom = 6.dp))
    }
}

@Composable
fun EmptyPlugin(name: String) {
    val s = LocalStore.current
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Glyph("plugins", size = 38)
        Spacer(Modifier.height(18.dp))
        TextLine("$name 已停用", 18)
        CButton("插件中心", Modifier.contentEntry()) { s.goTo(6) }
    }
}

fun parseColor(hex: String) = runCatching {
    Color(android.graphics.Color.parseColor(hex))
}
    .getOrDefault(Cyan)

@Composable
fun ColorWheel(modifier: Modifier = Modifier) {
    val s = LocalStore.current
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(android.graphics.Color.parseColor(s.text(s.rgbKey())), hsv)
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val session=LocalNavigation.current
    val owner=remember{Any()}
    fun stop(){session?.finish(owner);editing=false}
    DisposableEffect(session){onDispose{stop()}}
    fun setHsv(h: Float, sat: Float, v: Float = hsv[2]) {
        val argb =
            android.graphics.Color.HSVToColor(
                floatArrayOf((h + 360) % 360, sat.coerceIn(0f, 1f), v)
            )
        s.rgbColor("#%06X".format(argb and 0xffffff))
    }
    Canvas(
        modifier
            .columnNode(id="色轮",hint="调色")
            .testTag("RGB 色轮")
            .onFocusChanged { focused = it.isFocused;if(!it.isFocused)stop() }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) false
                else if(e.nativeKeyEvent.keyCode in listOf(AK.KEYCODE_ENTER,AK.KEYCODE_DPAD_CENTER,AK.KEYCODE_BUTTON_A)){
                    if(e.nativeKeyEvent.repeatCount==0){
                        if(editing)stop() else{session?.start(owner,Adjustment.Colour){editing=false};editing=true}
                    }
                    true
                }
                else if(editing && e.nativeKeyEvent.keyCode in listOf(AK.KEYCODE_ESCAPE,AK.KEYCODE_BACK,AK.KEYCODE_BUTTON_B)){stop();true}
                else if(!editing)false
                else
                    when (e.nativeKeyEvent.keyCode) {
                        AK.KEYCODE_DPAD_LEFT -> {
                            setHsv(hsv[0] - 3, hsv[1])
                            true
                        }
                        AK.KEYCODE_DPAD_RIGHT -> {
                            setHsv(hsv[0] + 3, hsv[1])
                            true
                        }
                        AK.KEYCODE_DPAD_UP -> {
                            setHsv(hsv[0], hsv[1] + .02f)
                            true
                        }
                        AK.KEYCODE_DPAD_DOWN -> {
                            setHsv(hsv[0], hsv[1] - .02f)
                            true
                        }
                        else -> false
                    }
            }
            .focusable()
            .pointerInput(s.text("rgbZone"), s.text("rgbMode"), hsv[2]) {
                fun update(pos: Offset) {
                    val d = pos - Offset(size.width / 2f, size.height / 2f)
                    setHsv(
                        Math.toDegrees(atan2(d.y.toDouble(), d.x.toDouble())).toFloat(),
                        (d.getDistance() / (size.width / 2)).coerceIn(0f, 1f),
                    )
                }
                detectTapGestures { update(it) }
            }
            .pointerInput(s.text("rgbZone"), s.text("rgbMode"), hsv[2]) {
                detectDragGestures { c, _ ->
                    val d = c.position - Offset(size.width / 2f, size.height / 2f)
                    setHsv(
                        Math.toDegrees(atan2(d.y.toDouble(), d.x.toDouble())).toFloat(),
                        (d.getDistance() / (size.width / 2)).coerceIn(0f, 1f),
                    )
                    c.consume()
                }
            }
    ) {
        val r = min(size.width, size.height) / 2
        drawCircle(
            Brush.sweepGradient(
                listOf(
                    Color.Red,
                    Color.Yellow,
                    Color.Green,
                    Color.Cyan,
                    Color.Blue,
                    Color.Magenta,
                    Color.Red,
                )
            )
        )
        drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), radius = r))
        drawCircle(Color.Black.copy(1 - hsv[2]))
        val angle = Math.toRadians(hsv[0].toDouble())
        val at =
            center +
                Offset((cos(angle) * r * hsv[1]).toFloat(), (sin(angle) * r * hsv[1]).toFloat())
        drawCircle(Color.Black.copy(.7f), 7.dp.toPx(), at)
        drawCircle(Color.White, 5.dp.toPx(), at, style = Stroke(2.dp.toPx()))
        if (focused) drawCircle(Cyan, r - 1, style = Stroke((if(editing)4.dp else 1.5.dp).toPx()))
    }
}

@Composable
fun SelectSetting(
    label: String,
    key: String,
    options: List<String>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val s = LocalStore.current
    SelectControl(label, options, s.text(key), { s.set(key, it) }, modifier, enabled)
}
