package studio.handheld.sidebar.console

import android.view.KeyEvent as AK
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlin.math.*

@Composable
fun SelectControl(
    label: String,
    options: List<String>,
    value: String,
    change: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    allowFocus: Boolean = true,
    onOpened: () -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var anchorWidth by remember { mutableIntStateOf(0) }
    val trigger = remember { FocusRequester() }
    val density = LocalDensity.current
    val parentView = LocalView.current
    val parentFocus = LocalFocusManager.current
    var restoreTrigger by remember { mutableStateOf(false) }
    val store = LocalStore.current
    DisposableEffect(expanded){if(expanded)store.popupDepth++;onDispose{if(expanded)store.popupDepth--}}
    DisposableEffect(expanded, restoreTrigger) {
        val epoch = store.inputEpoch
        val observer = parentView.viewTreeObserver
        val restore = Runnable {
            if (restoreTrigger && epoch == store.inputEpoch) {
                parentView.requestFocusFromTouch()
                trigger.requestFocus()
            }
            restoreTrigger = false
        }
        val listener =
            android.view.ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                if (hasFocus) parentView.post(restore)
            }
        if (!expanded && restoreTrigger) {
            observer.addOnWindowFocusChangeListener(listener)
            if (parentView.hasWindowFocus()) parentView.post(restore)
        }
        onDispose {
            parentView.removeCallbacks(restore)
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener)
        }
    }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth()
                .height(40.dp)
                .onGloballyPositioned { anchorWidth = it.size.width }
                .testTag(label)
                .columnNode(enabled && allowFocus,label,"展开")
                .focusRequester(trigger)
                .focusProperties { canFocus = allowFocus }
                .onFocusChanged { focused = it.isFocused }
                .clip(RoundedCornerShape(7.dp))
                .background(Color(0xff080c12))
                .border(
                    if (focused) 1.5.dp else 1.dp,
                    if (focused) Cyan else Edge,
                    RoundedCornerShape(7.dp),
                )
                .clickable(enabled = enabled) {
                    onOpened()
                    restoreTrigger = !parentView.isInTouchMode
                    if (restoreTrigger) trigger.requestFocus()
                    else parentFocus.clearFocus(force = true)
                    expanded = true
                }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextLine(value, 15, if (enabled) Ink else Dim, Modifier.weight(1f))
            TextLine("▾", 15, if (focused) Cyan else Muted)
        }
        if (expanded) {
            val menuFocus = remember { FocusRequester() }
            var cursor by remember { mutableIntStateOf(options.indexOf(value).coerceAtLeast(0)) }
            fun close() {
                expanded = false
            }
            val positioner =
                remember(density) {
                    object : PopupPositionProvider {
                        override fun calculatePosition(
                            anchorBounds: IntRect,
                            windowSize: IntSize,
                            layoutDirection: LayoutDirection,
                            popupContentSize: IntSize,
                        ): IntOffset {
                            val gap = with(density) { 6.dp.roundToPx() }
                            val y =
                                if (
                                    anchorBounds.bottom + gap + popupContentSize.height <
                                        windowSize.height
                                )
                                    anchorBounds.bottom + gap
                                else anchorBounds.top - gap - popupContentSize.height
                            return IntOffset(
                                anchorBounds.left.coerceIn(
                                    0,
                                    (windowSize.width - popupContentSize.width).coerceAtLeast(0),
                                ),
                                y.coerceIn(
                                    0,
                                    (windowSize.height - popupContentSize.height).coerceAtLeast(0),
                                ),
                            )
                        }
                    }
                }
            Popup(
                popupPositionProvider = positioner,
                onDismissRequest = {
                    restoreTrigger = false
                    close()
                },
                properties = PopupProperties(focusable = true),
            ) {
                CompositionLocalProvider(LocalDensity provides density) {
                    val view = LocalView.current
                    DisposableEffect(view) {
                        val dispose = bindWindowAxes(view)
                        onDispose { dispose() }
                    }
                    val menuScroll=rememberScrollState()
                    LaunchedEffect(cursor,menuScroll.viewportSize){
                        if(menuScroll.viewportSize==0)return@LaunchedEffect
                        val top=with(density){(44*cursor).dp.roundToPx()}
                        val bottom=top+with(density){44.dp.roundToPx()}
                        if(top<menuScroll.value)menuScroll.scrollTo(top)
                        else if(bottom>menuScroll.value+menuScroll.viewportSize)menuScroll.scrollTo(bottom-menuScroll.viewportSize)
                    }
                    Column(
                        Modifier.width(
                                with(density) { anchorWidth.toDp() }.coerceIn(180.dp, 360.dp)
                            )
                            .heightIn(max = 330.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xff0e1520))
                            .border(1.dp, Color.White.copy(.15f), RoundedCornerShape(12.dp))
                            .padding(6.dp)
                            .testTag("$label 菜单")
                            .focusRequester(menuFocus)
                            .onPreviewKeyEvent { e ->
                                if (e.type == KeyEventType.KeyDown) restoreTrigger = true
                                if (e.type != KeyEventType.KeyDown) false
                                else
                                    when (e.nativeKeyEvent.keyCode) {
                                        AK.KEYCODE_DPAD_UP -> {
                                            cursor = (cursor - 1).coerceAtLeast(0)
                                            true
                                        }
                                        AK.KEYCODE_DPAD_DOWN -> {
                                            cursor = (cursor + 1).coerceAtMost(options.lastIndex)
                                            true
                                        }
                                        AK.KEYCODE_BUTTON_A,
                                        AK.KEYCODE_DPAD_CENTER,
                                        AK.KEYCODE_ENTER -> {
                                            change(options[cursor])
                                            close()
                                            true
                                        }
                                        AK.KEYCODE_BUTTON_B,
                                        AK.KEYCODE_ESCAPE,
                                        AK.KEYCODE_BACK -> {
                                            close()
                                            true
                                        }
                                        else -> false
                                    }
                            }
                            .focusable()
                            .verticalScroll(menuScroll)
                    ) {
                        options.forEachIndexed { index, option ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .height(44.dp)
                                    .testTag("$label 选项 $option")
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(
                                        if (index == cursor) Color(0xff203747)
                                        else Color.Transparent
                                    )
                                    .border(
                                        1.dp,
                                        if (index == cursor) Cyan.copy(.6f) else Color.Transparent,
                                        RoundedCornerShape(7.dp),
                                    )
                                    .focusProperties { canFocus = false }
                                    .clickable {
                                        restoreTrigger = false
                                        change(option)
                                        close()
                                    }
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextLine(
                                    option,
                                    15,
                                    if (option == value) Cyan else Ink,
                                    Modifier.weight(1f),
                                )
                                if (option == value) Glyph("check", size = 19, color = Cyan)
                            }
                        }
                    }
                    LaunchedEffect(Unit) {
                        if (restoreTrigger) view.requestFocusFromTouch()
                        menuFocus.requestFocus()
                    }
                }
            }
        }
    }
}

@Composable
fun RgbIndicators(modifier: Modifier = Modifier, interactive: Boolean = false) {
    val s = LocalStore.current
    val off = s.text("rgbEffect") == "关闭" || s.enabled["peripherals"] == false
    val animated = !off && s.text("rgbEffect") in listOf("呼吸", "流光")
    val phase =
        if (animated)
            rememberInfiniteTransition(label = "RGB")
                .animateFloat(
                    0f,
                    1f,
                    infiniteRepeatable(
                        tween((4500 - s.number("rgbSpeed") * 35).toInt(), easing = LinearEasing)
                    ),
                    label = "RGB phase",
                )
                .value
        else 0f
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(if (interactive) 12.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val zones =
            if (interactive) listOf("左摇杆" to "rgbLeft", "右摇杆" to "rgbRight")
            else listOf("L" to "rgbLeft", "R" to "rgbRight")
        zones.forEach { (zone, key) ->
            val raw = parseColor(s.text(key))
            val color =
                if (off) Dim
                else if (s.text("rgbEffect") == "流光") {
                    val hsv = FloatArray(3)
                    android.graphics.Color.colorToHSV(raw.toArgb(), hsv)
                    hsv[0] = (hsv[0] + phase * 360) % 360
                    Color(android.graphics.Color.HSVToColor(hsv))
                } else raw
            val strength =
                if (off) .2f
                else
                    s.number("rgbBrightness") / 100 *
                        (if (s.text("rgbEffect") == "呼吸") .3f + .7f * abs(sin(phase * PI)).toFloat()
                        else 1f)
            val selected = interactive && s.text("rgbZone") == zone
            val shape = RoundedCornerShape(10.dp)
            var focused by remember { mutableStateOf(false) }
            val m =
                if (interactive) Modifier.weight(1f).fillMaxHeight()
                else Modifier.width(104.dp).height(44.dp)
            Column(
                m.clip(shape)
                    .background(Color(0xff080e16))
                    .border(
                        if (selected || focused) 1.5.dp else 1.dp,
                        if (selected || focused) Cyan else Edge,
                        shape,
                    )
                    .then(
                        if (interactive)
                            Modifier.columnNode(id="RGB分区 $zone").testTag("RGB分区 $zone")
                                .onFocusChanged { focused = it.isFocused }
                                .clickable { s.set("rgbZone", zone) }
                        else Modifier
                    )
                    .semantics { contentDescription = "$zone 灯效 ${s.text(key)}" },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (interactive) {
                    Canvas(Modifier.fillMaxWidth().height(82.dp).padding(12.dp)) {
                        if (key == "rgbStrip") {
                            val a = Offset(size.width * .15f, center.y)
                            val b = Offset(size.width * .85f, center.y)
                            drawLine(
                                color.copy(strength * .1f),
                                a,
                                b,
                                16.dp.toPx(),
                                StrokeCap.Round,
                            )
                            drawLine(color.copy(strength), a, b, 4.dp.toPx(), StrokeCap.Round)
                        } else drawRgbRing(color, strength)
                    }
                    TextLine(zone, 15, if (selected) Ink else Muted)
                } else
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TextLine(zone, 15, Muted)
                        Canvas(Modifier.size(29.dp)) { drawRgbRing(color, strength) }
                    }
            }
        }
        if (!interactive) {
            Spacer(Modifier.weight(1f))
            Badge(if (off) "灯效关闭" else s.text("rgbEffect"))
        }
    }
}

private fun DrawScope.drawRgbRing(color: Color, strength: Float) {
    val r = min(size.width, size.height) * .31f
    drawCircle(color.copy(strength * .05f), r * 1.5f)
    drawCircle(color.copy(strength * .12f), r, style = Stroke(9.dp.toPx()))
    drawCircle(color.copy(strength), r, style = Stroke(2.5.dp.toPx()))
    drawCircle(Color.White.copy(.12f), r * .65f, style = Stroke(.7.dp.toPx()))
}

fun fanPreviewRpm(s:UiStore):Int = s.snapshot.rpm.toIntOrNull() ?: 0

@Composable
fun FanRotor(rpm: Int, modifier: Modifier = Modifier) {
    val angle =
        if (rpm > 0)
            rememberInfiniteTransition(label = "Fan")
                .animateFloat(
                    0f,
                    360f,
                    infiniteRepeatable(
                        tween(
                            (2400000 / rpm.coerceAtLeast(100)).coerceIn(350, 2400),
                            easing = LinearEasing,
                        )
                    ),
                    label = "Fan rotation",
                )
                .value
        else 0f
    Canvas(modifier.semantics { contentDescription = "风扇转动 $rpm RPM" }) {
        val r = min(size.width, size.height) * .43f
        drawCircle(Cyan.copy(.06f), r * 1.14f)
        drawCircle(Muted.copy(.45f), r, style = Stroke(1.dp.toPx()))
        rotate(angle) {
            repeat(7) { n ->
                rotate(n * 360f / 7) {
                    val blade =
                        Path().apply {
                            moveTo(center.x + r * .15f, center.y)
                            cubicTo(
                                center.x + r * .37f,
                                center.y - r * .62f,
                                center.x + r * .86f,
                                center.y - r * .57f,
                                center.x + r * .82f,
                                center.y - r * .18f,
                            )
                            cubicTo(
                                center.x + r * .62f,
                                center.y + r * .12f,
                                center.x + r * .31f,
                                center.y + r * .19f,
                                center.x + r * .15f,
                                center.y,
                            )
                            close()
                        }
                    drawPath(blade, Brush.linearGradient(listOf(Cyan.copy(.9f), Color(0xff2c5366))))
                }
            }
        }
        drawCircle(Color(0xff101923), r * .23f)
        drawCircle(Cyan, r * .12f)
    }
}

@Composable
fun PadHint(key: String, label: String, compact: Boolean = false) {
    val color =
        when (key) {
            "A" -> Color(0xff34d399)
            "B" -> Color(0xfff87171)
            "X" -> Color(0xff38bdf8)
            "Y" -> Color(0xfffbbf24)
            else -> Muted
        }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 7.dp),
    ) {
        if (key == "方向")
            Canvas(Modifier.size(if (compact) 20.dp else 23.dp)) {
                val w = size.width
                val p =
                    Path().apply {
                        moveTo(w * .34f, 0f)
                        lineTo(w * .66f, 0f)
                        lineTo(w * .66f, w * .34f)
                        lineTo(w, w * .34f)
                        lineTo(w, w * .66f)
                        lineTo(w * .66f, w * .66f)
                        lineTo(w * .66f, w)
                        lineTo(w * .34f, w)
                        lineTo(w * .34f, w * .66f)
                        lineTo(0f, w * .66f)
                        lineTo(0f, w * .34f)
                        lineTo(w * .34f, w * .34f)
                        close()
                    }
                drawPath(p, Color(0xff223342))
                drawPath(p, Muted, style = Stroke(1.dp.toPx()))
            }
        else
            Box(
                Modifier.height(if (compact) 20.dp else 24.dp)
                    .width(
                        if (key.length == 1) (if (compact) 20.dp else 24.dp)
                        else if (compact) 29.dp else 32.dp
                    )
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                if (key.length == 1) color.copy(.3f) else Color(0xff33404b),
                                Color(0xff101923),
                            )
                        ),
                        RoundedCornerShape(if (key.length == 1) 50 else 5),
                    )
                    .border(
                        1.dp,
                        color.copy(.6f),
                        RoundedCornerShape(if (key.length == 1) 50 else 5),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                TextLine(key, 13, color, bold = true, exactSize = true)
            }
        if (label.isNotEmpty()) TextLine(label, if (compact) 14 else 13, Muted, exactSize = true)
    }
}

@Composable
fun ShoulderHints(label: String = "", compact: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PadHint("L1", "", compact)
        PadHint("R1", "", compact)
        if (label.isNotEmpty()) TextLine(label, if (compact) 14 else 13, Muted, exactSize = true)
    }
}
