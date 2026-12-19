package studio.handheld.sidebar.console

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import studio.handheld.sidebar.plugins.*

internal val LocalSidebarTouch = compositionLocalOf { false }
private val RowShape = RoundedCornerShape(11.dp)
private val SlabShape = RoundedCornerShape(16.dp)
private val Subtle = Color(0xffa1b3c6)
private val Live = Color(0xff70dfb6)

@Composable
internal fun SidebarGroup(modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit){
    Column(modifier.fillMaxWidth().clip(SlabShape)
        .background(Brush.verticalGradient(listOf(Color(0xff1a2533),Color(0xff111a25))))
        .border(1.dp,Color.White.copy(.08f),SlabShape).padding(4.dp),content=content)
}

@Composable
internal fun SideDivider(){
    Box(Modifier.fillMaxWidth().padding(horizontal=11.dp).height(1.dp).background(Color.White.copy(.075f)))
}

/** A row has one focus target, even when the whole surface is a touch target. */
@Composable
internal fun SideCard(height:Int,modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit){
    var hasFocus by remember { mutableStateOf(false) }
    val lit=hasFocus && !LocalSidebarTouch.current
    Column(modifier.fillMaxWidth().height(height.dp).onFocusChanged{hasFocus=it.hasFocus}
        .focusGroup().clip(RowShape)
        .background(if(lit)Color(0xff1c3748) else Color.Transparent)
        .border(1.5.dp,if(lit)Cyan else Color.Transparent,RowShape),
        verticalArrangement=Arrangement.Center,content=content)
}

@Composable
private fun Modifier.rowTarget(tag:String,enabled:Boolean,hint:String,onClick:()->Unit,checked:Boolean?=null):Modifier {
    val requester=remember{FocusRequester()}
    val target=testTag(tag).columnNode(enabled,tag,hint).focusRequester(requester)
    val click={requester.requestFocus();onClick()}
    return if(checked==null)target.clickable(enabled=enabled,role=Role.Button,onClick=click)
           else target.toggleable(checked,enabled=enabled,role=Role.Switch){click()}
}

@Composable
internal fun IconPlate(icon:String,on:Boolean=true,tint:Color=Cyan){
    val foreground=if(on)tint else Subtle
    Box(Modifier.size(38.dp).background(foreground.copy(.115f),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center){
        Glyph(icon,size=23,color=foreground)
    }
}

@Composable
private fun SideSwitch(on:Boolean,enabled:Boolean){
    val tint=when{!enabled->Color(0xff26313f);on->Cyan;else->Color(0xff384655)}
    Box(Modifier.size(45.dp,26.dp).background(tint,CircleShape).padding(3.dp)){
        Box(Modifier.align(if(on) Alignment.CenterEnd else Alignment.CenterStart)
            .size(20.dp).background(if(!enabled)Dim else if(on)Color(0xff0b2430)else Ink,CircleShape))
    }
}

@Composable
internal fun RowScope.SideLabel(label:String,detail:String="",enabled:Boolean=true){
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
        TextLine(label,17,if(enabled)Ink else Subtle,bold=true)
        if(detail.isNotBlank())TextLine(detail,14,Subtle,exactSize=true)
    }
}

@Composable
internal fun SideToggle(label:String,icon:String,checked:Boolean,modifier:Modifier=Modifier,detail:String="",
    enabled:Boolean=true,tag:String="侧栏$label",change:(Boolean)->Unit){
    SideCard(if(detail.isBlank())55 else 65,modifier){
        Row(Modifier.fillMaxSize().rowTarget(tag,enabled,"切换",{change(!checked)},checked)
            .padding(horizontal=11.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(11.dp)){
            IconPlate(icon,checked && enabled)
            SideLabel(label,if(!enabled && detail.isBlank())"暂不可用" else detail,enabled)
            SideSwitch(checked,enabled)
        }
    }
}

@Composable
internal fun SideAction(label:String,icon:String,modifier:Modifier=Modifier,detail:String="",value:String="",
    enabled:Boolean=true,tag:String=label,tint:Color=Cyan,action:()->Unit){
    SideCard(if(detail.isBlank())56 else 65,modifier){
        Row(Modifier.fillMaxSize().rowTarget(tag,enabled,"打开",action).padding(horizontal=11.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            IconPlate(icon,enabled,tint)
            SideLabel(label,detail,enabled)
            if(value.isNotBlank())TextLine(value,15,Subtle,Modifier.widthIn(max=112.dp))
            if(icon!="left")Glyph("right",size=22,color=Subtle)
        }
    }
}

@Composable
internal fun SideRecord(){
    val s=LocalStore.current
    val rec=s.recorder
    val busy=s.recordBusy
    val enabled=rec.optString("state")!="stopping" && s.enabled["recorder"]!=false
    val caption=when{
        s.recording->clockTime(s.recordSeconds)
        busy->rec.optString("statusText","等待授权")
        rec.optString("lastError").let{it.isNotBlank() && it!="null"}->rec.optString("statusText")
        else->s.text("resolution")+" · "+s.text("recordFps")+" FPS"
    }
    val red=Color(0xffff808a)
    SideCard(66){
        Row(Modifier.fillMaxSize().rowTarget("侧栏屏幕录制",enabled,if(busy)"停止" else "录制",{s.toggleRecording()})
            .padding(horizontal=11.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp)){
            IconPlate("video",true,red)
            SideLabel("屏幕录制",caption)
            Row(Modifier.background(red.copy(.12f),RoundedCornerShape(12.dp)).padding(13.dp,7.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                Box(Modifier.size(11.dp).background(red,if(busy)RoundedCornerShape(2.dp)else CircleShape))
                TextLine(if(busy)if(s.recording)"停止" else "取消" else "开始",16,red,bold=true)
            }
        }
    }
}

@Composable
internal fun SideRange(label:String,key:String,icon:String,modifier:Modifier=Modifier,min:Float=0f,
    max:Float=100f,step:Float=5f,unit:String="%",available:Boolean=true){
    val s=LocalStore.current
    val enabled=available && s.liveReady(key)
    val value=s.number(key)
    SideCard(81,modifier){
        Column(Modifier.fillMaxSize().padding(horizontal=12.dp)){
            Row(Modifier.fillMaxWidth().height(41.dp).padding(top=6.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                Glyph(icon,size=23,color=if(enabled)Cyan else Dim)
                TextLine(label,17,if(enabled)Ink else Muted,Modifier.weight(1f),bold=true)
                if(enabled){
                    TextLine(value.toInt().toString(),23,Ink,bold=true,mono=true)
                    TextLine(unit,15,Subtle)
                }else TextLine("暂不可用",14,Muted)
            }
            RangeControl("侧栏$label",value,{s.set(key,it.toInt())},Modifier.fillMaxWidth(),
                min,max,step,unit,enabled=enabled,showValue=false,panelTrack=true)
        }
    }
}

@Composable
internal fun SideChoice(label:String,key:String,options:List<String>,modifier:Modifier=Modifier,
    detail:String="",wide:Boolean=options.size>3,tag:String=label,available:Boolean=true){
    val s=LocalStore.current
    val owner=when(key){
        "engine","multiplier","compute" -> "framegen"
        "quality","sharpen","inputMode","manualHeight" -> "upscale"
        "rgbEffect" -> "rgb"
        "colorPreset" -> "displayColor"
        else -> key
    }
    val enabled=available && s.liveReady(owner)
    val stacked=wide || detail.isNotEmpty()
    val change:(String)->Unit={if(key=="hudPreset")s.hudPreset(it) else s.set(key,it)}
    SideCard(if(stacked)88 else 59,modifier){
        val strip:@Composable (Modifier)->Unit={m->
            SegmentStrip(tag,options,s.text(key),change,m.height(43.dp),enabled,true)
        }
        if(stacked){
            Column(Modifier.fillMaxWidth().padding(horizontal=10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    TextLine(label,17,if(enabled)Ink else Subtle,bold=true)
                    Spacer(Modifier.width(8.dp))
                    TextLine(if(enabled)detail else "暂不可用",14,Subtle,exactSize=true)
                }
                strip(Modifier.fillMaxWidth())
            }
        }else Row(Modifier.fillMaxSize().padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically){
            TextLine(label,16,if(enabled)Ink else Muted,Modifier.width(80.dp))
            strip(Modifier.weight(1f))
        }
    }
}

@Composable
internal fun RadioTile(label:String,key:String,icon:String,modifier:Modifier){
    val s=LocalStore.current
    val network=s.objectValue(key)
    val ready=s.liveReady(key)
    val on=ready && s.on(key)
    val rows=network.optJSONArray("rows")
    val connected=(0 until (rows?.length()?:0)).mapNotNull{rows?.optJSONObject(it)}.firstOrNull{it.optBoolean("connected")}
    val detail=when{
        !ready -> "辅助未连接"
        network.optBoolean("pending") -> "切换中"
        !on -> "已关闭"
        key=="wifi" -> s.wifiStatus
        connected!=null -> connected.optString("name","已连接")
        else -> "已开启"
    }
    SidebarGroup(modifier){
        SideCard(102){
            Column(Modifier.fillMaxSize().rowTarget("侧栏$label",ready,"切换",{s.set(key,!on)},on)
                .background(if(on)Cyan.copy(.055f) else Color.Transparent).padding(11.dp,9.dp),
                verticalArrangement=Arrangement.SpaceBetween){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Glyph(if(!on&&key=="wifi")"wifiOff" else icon,size=27,color=if(on)Cyan else Subtle)
                    Spacer(Modifier.weight(1f))
                    SideSwitch(on,ready)
                }
                Column {
                    TextLine(label,18,bold=true)
                    TextLine(detail,14,if(on)Color(0xffb9d6e3)else Subtle,exactSize=true)
                }
            }
        }
    }
}

@Composable
internal fun MetricTile(label:String,value:String,checked:Boolean,enabled:Boolean,modifier:Modifier,choose:()->Unit){
    SidebarGroup(modifier){
        SideCard(57){
            Column(Modifier.fillMaxSize().rowTarget("侧栏$label",enabled,"切换",choose,checked)
                .background(if(checked)Cyan.copy(.075f) else Color.Transparent).padding(horizontal=10.dp),
                verticalArrangement=Arrangement.spacedBy(3.dp,Alignment.CenterVertically)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    TextLine(label,16,if(checked)Cyan else Ink,Modifier.weight(1f),bold=checked)
                    val shape=RoundedCornerShape(6.dp)
                    Box(Modifier.size(21.dp).background(if(checked)Cyan else Color.Transparent,shape)
                        .border(1.dp,if(checked)Cyan else Dim,shape),contentAlignment=Alignment.Center){
                        if(checked)Glyph("check",size=17,color=Color(0xff07222e))
                    }
                }
                TextLine(value,16,if(value=="—")Dim else Subtle,mono=true)
            }
        }
    }
}

@Composable
internal fun SideReadings(vararg readings:Pair<String,String>){
    SidebarGroup{
        Row(Modifier.fillMaxWidth().height(67.dp),verticalAlignment=Alignment.CenterVertically){
            readings.forEachIndexed{i,(label,value)->
                if(i!=0)Box(Modifier.width(1.dp).height(34.dp).background(Edge))
                Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally){
                    TextLine(label,14,Subtle,exactSize=true)
                    TextLine(value,19,if(value=="—")Muted else Ink,bold=true,mono=true)
                }
            }
        }
    }
}

@Composable
internal fun SideSection(title:String,info:String="",active:Boolean=false){
    Row(Modifier.fillMaxWidth().height(24.dp).padding(horizontal=3.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
        TextLine(title,15,Subtle,bold=true)
        Spacer(Modifier.weight(1f))
        if(active)Box(Modifier.size(6.dp).background(Live,CircleShape))
        if(info.isNotBlank())TextLine(info,14,if(active)Live else Subtle,exactSize=true)
    }
}
