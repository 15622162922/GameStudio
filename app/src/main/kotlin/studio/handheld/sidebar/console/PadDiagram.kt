package studio.handheld.sidebar.console

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import org.json.JSONObject

// Diagram coordinates shared by the engraving, callouts and touch targets.
private data class PadMark(val key:String,val x:Int,val y:Int,val pinX:Int=x,val pinY:Int=y){
    val face get()=pinX==x && pinY==y
    val stick get()=key=="L3" || key=="R3"
    val rear get()=key=="M1" || key=="M2"
    val system get()=key=="HOME" || key=="BACK"
}
// Each visual row has four stops. The side callouts are offset, so a
// nearest-Y search would jump from START to the far edge instead of Y.
private val marks=listOf(
    PadMark("L2",121,21,158,62),PadMark("SELECT",210,21,218,103),
    PadMark("START",314,21,306,103),PadMark("R2",403,21,366,62),
    PadMark("L1",34,92,124,80),PadMark("UP",151,99),PadMark("Y",373,99),PadMark("R1",490,92,400,80),
    PadMark("LEFT",117,133),PadMark("RIGHT",185,133),PadMark("X",339,133),PadMark("B",407,133),
    PadMark("M1",34,187,109,207),PadMark("DOWN",151,167),PadMark("A",373,167),PadMark("M2",490,187,415,207),
    PadMark("L3",148,269,202,187),PadMark("BACK",224,269,244,143),
    PadMark("HOME",300,269,280,143),PadMark("R3",376,269,322,187)
)

private val padRows=marks.chunked(4)
private fun PadMark.neighbour(code:Key,navigation:Boolean):PadMark? {
    val index=marks.indexOf(this)
    val row=index/4
    val col=index%4
    val dr=when(code){Key.DirectionUp->-1;Key.DirectionDown->1;else->0}
    val dc=when(code){Key.DirectionLeft->-1;Key.DirectionRight->1;else->0}
    if(dr==0 && dc==0)return null
    val next=padRows.getOrNull(row+dr)?:return null
    val dest=next.getOrNull(col+dc)?:return null
    if(navigation || !dest.system)return dest
    return next[if(dc<0 || (dc==0 && col<2))0 else 3]
}

private fun DrawScope.drawPad(selected:String){
    val outline=Path().apply{
        moveTo(147f,70f)
        cubicTo(99f,70f,92f,111f,83f,161f)
        cubicTo(76f,199f,67f,241f,97f,241f)
        cubicTo(124f,241f,138f,201f,165f,201f)
        lineTo(359f,201f)
        cubicTo(386f,201f,400f,241f,427f,241f)
        cubicTo(457f,241f,448f,199f,441f,161f)
        cubicTo(432f,111f,425f,70f,377f,70f)
        cubicTo(320f,70f,313f,79f,262f,79f)
        cubicTo(211f,79f,204f,70f,147f,70f)
        close()
    }
    val steel=Color(0xff658097)
    val deep=Color(0xff0b131e)
    drawPath(outline,Brush.verticalGradient(listOf(Color(0xff223448),Color(0xff121e2b)),70f,240f))
    drawPath(outline,steel,style=Stroke(1.65f))
    drawCircle(deep,46f,Offset(151f,133f))
    drawCircle(deep,46f,Offset(373f,133f))
    drawRoundRect(steel,Offset(248f,100f),Size(28f,3f),CornerRadius(2f))
    for(m in marks){
        if(m.face)continue
        val pin=Offset(m.pinX.toFloat(),m.pinY.toFloat())
        val accent=if(m.key==selected)Cyan else steel
        val dx=when{m.x<65->27f;m.x>460->-27f;else->0f}
        val dy=when{m.y<40->15f;m.y>250->-15f;else->0f}
        val lead=Path().apply{
            moveTo(m.x+dx,m.y+dy)
            if(dy!=0f){
                val bend=if(dy>0)42f else 243f
                lineTo(m.x.toFloat(),bend)
                lineTo(pin.x,if(dy>0)56f else 223f)
            }
            lineTo(pin.x,pin.y)
        }
        drawPath(lead,accent,style=Stroke(1.3f,pathEffect=if(m.rear)PathEffect.dashPathEffect(floatArrayOf(4f,3f)) else null))
        when{
            m.stick -> {
                drawCircle(deep,25f,pin)
                drawCircle(accent,25f,pin,style=Stroke(1.5f))
                drawCircle(Color(0xff253749),19f,pin)
                drawCircle(accent,16f,pin,style=Stroke(1f))
            }
            m.system-> {
                drawCircle(deep,13f,pin)
                drawCircle(accent,13f,pin,style=Stroke(1.4f))
                val symbol=Path().apply{
                    if(m.key=="HOME"){
                        moveTo(-6f,0f);lineTo(0f,-6f);lineTo(6f,0f);lineTo(5f,0f)
                        lineTo(5f,5f);lineTo(-5f,5f);lineTo(-5f,0f);close()
                    }else{
                        moveTo(0f,-5f);lineTo(-5f,0f);lineTo(0f,5f);moveTo(-5f,0f);lineTo(6f,0f)
                    }
                }
                translate(pin.x,pin.y){drawPath(symbol,if(m.key==selected)Cyan else Muted,style=Stroke(1.6f,join=StrokeJoin.Round))}
            }
            else -> {
                val w=if(m.y<40 && m.key.length==2)36f else 22f
                val h=if(m.rear)12f else 8f
                drawRoundRect(accent,pin-Offset(w/2,h/2),Size(w,h),CornerRadius(5f))
                drawCircle(deep,2f,pin)
            }
        }
    }
}

@Composable
internal fun PadDiagram(key:String,bindings:JSONObject,modifier:Modifier,navigation:Boolean=true,onChange:(String)->Unit){
    BoxWithConstraints(modifier){
        val focusTargets=remember{marks.associateWith{FocusRequester()}}
        val dx=maxWidth/524
        val dy=maxHeight/290
        Canvas(Modifier.fillMaxSize()){
            withTransform({scale(size.width/524,size.height/290,pivot=Offset.Zero)}){drawPad(key)}
        }
        for(m in marks){
            val enabled=navigation || !m.system
            val selected=m.key==key
            val bound=bindings.has(m.key)
            val label=padLabel(m.key)
            val dpad=m.face && m.key.length>1
            val shape=if(m.face && !dpad)CircleShape else RoundedCornerShape(if(dpad)6.dp else 9.dp)
            val w=dx*when{m.face->32;m.key=="SELECT"->76;m.x==34 || m.x==490->58;else->68}
            val h=dy*32
            var focus by remember{mutableStateOf(false)}
            val tint=when{!enabled->Dim; selected||focus->Cyan;else->Ink}
            if(!m.face && enabled){
                val target=if(m.stick)50 else if(m.system)32 else 30
                Box(Modifier.offset(dx*(m.pinX-target/2),dy*(m.pinY-target/2))
                    .size(dx*target,dy*target).focusProperties{canFocus=false}
                    .clickable{onChange(m.key)}.clearAndSetSemantics{})
            }
            Box(Modifier.offset(dx*m.x-w/2,dy*m.y-h/2).size(w,h)
                .columnNode(enabled,m.key,"选键").focusRequester(focusTargets.getValue(m)).onFocusChanged{focus=it.isFocused}
                .onPreviewKeyEvent{event->
                    val to=m.neighbour(event.key,navigation)?:return@onPreviewKeyEvent false
                    if(event.type==KeyEventType.KeyDown)focusTargets.getValue(to).requestFocus()
                    true
                }
                .testTag("选择按键 "+m.key).semantics{
                    contentDescription=label
                    stateDescription=if(bound)"已绑定" else "未绑定"
                    this.selected=selected
                }
                .clip(shape).background(when{selected->Color(0xff153d52);focus->Color(0xff203b4e)
                    m.face->Color(0xff1e2f40);else->Color(0xff0c141e)})
                .border(if(focus)2.dp else 1.dp,if(focus)Ink else if(selected)Cyan else if(bound)PadMint.copy(.55f) else Edge,shape)
                .clickable(enabled=enabled){onChange(m.key)},contentAlignment=Alignment.Center){
                TextLine(label,if(dpad)18 else if(m.face)15 else 13,tint,bold=true,exactSize=true)
                if(bound)Box(Modifier.align(Alignment.TopEnd).padding(if(m.face)4.dp else 5.dp)
                    .size(4.dp).background(PadMint,CircleShape))
            }
        }
    }
}
