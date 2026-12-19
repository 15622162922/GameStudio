package studio.handheld.sidebar.console

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*

@Composable
fun PeripheralsPage() {
    val s = LocalStore.current
    if (s.enabled["peripherals"] == false) {
        EmptyPlugin("外设与按键")
        return
    }
    Column(Modifier.fillMaxSize()) {
        Tabs(listOf("灯效 RGB", "屏幕调色", "按键与宏", "基础与震动"), s.periphTab) { s.periphTab = it }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.weight(1f)) {
            when (s.periphTab) {
                0 -> RgbWorkspace()
                1 -> CalibrationWorkspace()
                2 -> InputWorkspace()
                else -> BasicsWorkspace()
            }
        }
    }
}

@Composable
fun RgbWorkspace() {
    val s = LocalStore.current
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        GlassPanel("灯效分区", "rgb", Modifier.weight(1.06f).fillMaxHeight()) {
            Segments(
                "RGB控制方式",
                listOf("同步", "独立分区"),
                s.text("rgbMode"),
                {
                    s.set("rgbMode", it)
                    if (it == "同步") s.rgbColor(s.text(s.rgbKey()))
                },
                Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            RgbIndicators(Modifier.fillMaxWidth().height(142.dp), interactive = true)
            Spacer(Modifier.height(8.dp))
            Spacer(Modifier.height(10.dp))
            ControlRow("灯效", height = 43) {
                SelectSetting(
                    "RGB灯效",
                    "rgbEffect",
                    listOf("常亮", "关闭"),
                    Modifier.weight(1f),
                )
            }
            RangeRow("亮度", "rgbBrightness", height = 43)
            TextLine("左右摇杆 · 原厂驱动",13,Muted)
            TextLine(if(s.objectValue("rgb").optBoolean("pending"))"正在应用"else"配置已同步 · 无光学回读",12,Muted)

        }
        GlassPanel(
            "颜色",
            "rgb",
            Modifier.weight(1f).fillMaxHeight(),
            aside = { Badge(if (s.text("rgbMode") == "同步") "全部分区" else s.text("rgbZone")) },
        ) {
            ColorWheel(Modifier.size(226.dp).align(Alignment.CenterHorizontally))
            Spacer(Modifier.height(9.dp))
            TextLine(
                s.text(s.rgbKey()),
                20,
                Ink,
                Modifier.align(Alignment.CenterHorizontally),
                mono = true,
            )
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(
                android.graphics.Color.parseColor(s.text(s.rgbKey())),
                hsv,
            )
            ControlRow("明度", height = 43) {
                RangeControl(
                    "RGB明度",
                    hsv[2] * 100,
                    { v ->
                        hsv[2] = v / 100
                        s.rgbColor(
                            "#%06X".format(android.graphics.Color.HSVToColor(hsv) and 0xffffff)
                        )
                    },
                    Modifier.weight(1f),
                    1f,
                    100f,
                    1f,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                rgbColors.forEach { hex ->
                    CButton(
                        "●",
                        Modifier.width(48.dp),
                        selected = s.text(s.rgbKey()) == hex,
                        tag = "RGB颜色 $hex",
                        fontSize = 23,
                        padding = 3,
                        textColor = parseColor(hex),
                    ) {
                        s.rgbColor(hex)
                    }
                }
            }
        }
    }
}

@Composable
fun CalibrationChart(modifier: Modifier = Modifier) {
    val s = LocalStore.current
    fun tint(c:Color)=c
    Canvas(modifier) {
        val gap = 5.dp.toPx()
        val sw = (size.width - gap * 11) / 12
        for (i in 0..11) drawRect(
            tint(Color(i / 11f, i / 11f, i / 11f)),
            Offset(i * (sw + gap), 0f),
            Size(sw, size.height * .23f),
        )
        val palette =
            listOf(
                Color(0xffb06052),
                Color(0xffd2a68c),
                Color(0xff6585a7),
                Color(0xff657b4b),
                Color(0xff9c91bd),
                Color(0xff70a9a0),
                Color(0xffd48b35),
                Color(0xff5061ac),
                Color(0xffb55668),
                Color(0xff70477c),
                Color(0xffa0bd55),
                Color(0xffdcaa43),
                Color(0xff274994),
                Color(0xff519459),
                Color(0xffad3747),
                Color(0xffdacf48),
                Color(0xffb64b94),
                Color(0xff438eaa),
            )
        val w = (size.width - gap * 5) / 6
        val h = size.height * .14f
        palette.forEachIndexed { i, c ->
            drawRect(
                tint(c),
                Offset(i % 6 * (w + gap), size.height * .3f + i / 6 * (h + gap)),
                Size(w, h),
            )
        }
        for (i in 0..99) {
            val v = i / 99f
            drawRect(
                tint(Color(v, v, v)),
                Offset(size.width * i / 100, size.height * .87f),
                Size(size.width / 100 + 1, size.height * .1f),
            )
        }
    }
}

@Composable
fun CalibrationWorkspace() {
    val s = LocalStore.current
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        GlassPanel("色彩校准", "screen", Modifier.weight(1f).fillMaxHeight(), aside = { Badge("系统调色") }) {
            CalibrationChart(Modifier.fillMaxWidth().weight(1f).padding(vertical = 24.dp))
            Spacer(Modifier.height(16.dp))
            CButton("恢复原厂校准", Modifier.align(Alignment.End)) { s.calibration("原色") }
        }
        GlassPanel("显示调节", "settings", Modifier.weight(1f).fillMaxHeight()) {
            Segments(
                "色彩预设",
                listOf("标准")+(if((0 until (s.objectValue("displayColor").optJSONArray("supportedColorModes")?.length()?:0)).any{s.objectValue("displayColor").optJSONArray("supportedColorModes")?.optInt(it)==1})listOf("鲜艳")else emptyList())+listOf("护眼", "自定义"),
                s.text("colorPreset"),
                s::calibration,
                Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            ToggleRow("护眼色温", "nightActive",height=44)
            ToggleRow("OLED Mura 滤镜", "muraFilter",height=44)
            listOf(
                Triple("护眼色温", "temperature",Triple(s.objectValue("displayColor").optInt("minTemperature",2596).toFloat(),s.objectValue("displayColor").optInt("maxTemperature",4082).toFloat(),25f)),
                Triple("饱和度", "saturation",Triple(0f,100f,1f)),
            )
                .forEach { (label, key, range) ->
                    ControlRow(label, height = 48) {
                        RangeControl(
                            label,
                            s.number(key),
                            {
                                s.set(key, it.toInt())

                            },
                            Modifier.weight(1f),
                            range.first,
                            range.second,
                            range.third,
                            if (key == "temperature") "K" else "%",
                        )
                    }
                }
        }
    }
}

@Composable
fun BasicsWorkspace() {
    val s = LocalStore.current
    DisposableEffect(Unit){onDispose{s.cancelVibration()}}
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        GlassPanel("显示与音频", "screen", Modifier.weight(1f).fillMaxHeight()) {
            Spacer(Modifier.height(22.dp))
            Glyph("screen", size = 44, color = Cyan)
            RangeRow("屏幕亮度", "brightness", height = 86)
            RangeRow("媒体音量", "volume", height = 72)
            NetworkSummary("wifi","Wi-Fi")
            NetworkSummary("bluetooth","蓝牙")
        }
        GlassPanel("触感与震动", "peripherals", Modifier.weight(1f).fillMaxHeight()) {
            Spacer(Modifier.height(22.dp))
            Glyph("peripherals", size = 44, color = Cyan)
            RangeRow("震动强度预览", "vibration", min=0f, height = 86)
            TextLine("55 ms 手柄马达脉冲",13,Muted,Modifier.padding(vertical=16.dp))
            TextLine(s.objectValue("haptics").optString("device","调节滑块预览震动"),13,Muted)
            if(s.objectValue("haptics").optString("status")=="failed")TextLine(s.objectValue("haptics").optString("error"),13,Muted)
            if (s.message.isNotEmpty())
                TextLine(s.message, 12, Muted, Modifier.padding(top = 10.dp))
        }
    }
}

@Composable fun NetworkSummary(id:String,label:String){
    val s=LocalStore.current;val state=s.objectValue(id);val rows=state.optJSONArray("rows")
    val names=(0 until (rows?.length()?:0)).mapNotNull{rows?.optJSONObject(it)}
    Row(Modifier.fillMaxWidth().padding(top=10.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){TextLine(label,16);TextLine(names.firstOrNull{it.optBoolean("connected")}?.optString("name")?:if(s.liveReady(id))"${names.size} 个${if(id=="wifi")"已保存网络"else"已配对设备"}"else"USB 辅助未连接",12,Muted)}
        SwitchControl(label,s.on(id),{s.set(id,it)},s.liveReady(id))
        CButton("设置",icon="right"){s.invoke(id,"settings")}
    }
}
