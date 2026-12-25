package studio.handheld.sidebar.console

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlin.random.Random
import kotlinx.coroutines.delay

private data class Star(val x: Float, val y: Float, val size: Float, val phase: Float)

/** Draw independently of the settings tree, only while the console has a visible window. */
@Composable
internal fun StudioSky() {
    val stars = remember {
        val r = Random(34)
        List(335) { Star(r.nextFloat(), r.nextFloat(), .45f+r.nextFloat()*1.1f, r.nextFloat()*6.28f) }
    }
    val clock = remember { mutableFloatStateOf(0f) }
    val line = remember { Path() }
    val wave = remember { Brush.horizontalGradient(listOf(Color.Transparent,Color(0xff477cba),Color(0xffd6eaff),Color(0xff7ebeff)),startX=310f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            delay(26)
            withFrameNanos { clock.floatValue = (it-start)/1_000_000_000f }
        }
    }
    Canvas(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xff0a182b),Color(0xff102139),Color(0xff071321))))) {
        val t=clock.floatValue
        val w=size.width
        val h=size.height
        val center=Offset(w*(.81f+.065f*sin(t*.16f)),h*(.33f+.1f*sin(t*.2f)))
        drawRect(Brush.radialGradient(listOf(Color(0x903e78b6),Color(0x5825558b),Color.Transparent),center,w*.54f))
        val glow=Offset(w*(.897f+.065f*sin(t*.1f)), h*(.38f+.075f*cos(.26f*t)))
        drawRect(Brush.radialGradient(listOf(Color(0x9ea5b3d0),Color(0x526488bd),Color.Transparent),glow,w*.245f))
        for(i in 0..22) {
            val u=i/22f
            val phase=t*.29f+u*.62f
            line.reset()
            line.moveTo(w*.1f,h*(.43f+u*.2f))
            line.cubicTo(w*.5f,h*(.12f+u*.85f+.15f*sin(phase)),w*.61f,h*(1.02f-u*.78f+.24f*cos(phase)),w*1.06f,h*(.12f+u*.49f+.12f*sin(phase)))
            drawPath(line,wave,alpha=if(i==0).36f else if(i==22).21f else .038f,style=Stroke((if(i==0)1.5f else 2.9f)*density))
        }
        line.reset()
        line.moveTo(w*.35f,h*.69f)
        line.cubicTo(w*.73f,h*(.37f+.14f*cos(t*.23f)),w*.82f,h*(.73f+.08f*sin(t*.31f)),w*1.04f,h*.16f)
        drawPath(line,wave,alpha=.42f,style=Stroke(1.3f*density))
        stars.forEach { star ->
            val x=(star.x+t*(.0018f+star.size*.0008f))%1f
            val y=star.y+.024f*sin(star.phase+t*.22f)
            val a=(.32f+.215f*cos(star.phase+t*.61f))*(if(x<.32f).4f else 1f)
            val point=Offset(x*w,y*h)
            if(star.size>1.25f)drawCircle(Color(0xffafd6ff),star.size*3f*density,point,a*.14f)
            drawCircle(Color(0xffdfedff),star.size*density,point,a)
        }
    }
}

@Composable
internal fun RailEntry(name:String,icon:String,selected:Boolean,modifier:Modifier,activate:()->Unit){
    val amount by animateFloatAsState(if(selected)1f else 0f,
        spring(dampingRatio=1f,stiffness=280f),label="rail scale")
    var focused by remember{mutableStateOf(false)}
    val tint=Color.White.copy(.81f+.12f*amount+if(focused).07f else 0f)
    Row(modifier.testTag("导航$name").semantics{this.selected=selected}
        .onFocusChanged{focused=it.isFocused}
        .clickable(remember{MutableInteractionSource()},null,onClick=activate)
        .padding(start=25.dp,end=6.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.width(41.dp)){
            Glyph(icon,Modifier.graphicsLayer{
                transformOrigin=TransformOrigin(0f,.5f)
                scaleX=1f+.18f*amount
                scaleY=scaleX
            },23,tint)
        }
        TextLine(name,20,tint,Modifier.graphicsLayer{
            transformOrigin=TransformOrigin(0f,.5f)
            scaleX=1f+.16f*amount
            scaleY=scaleX
        },bold=selected,exactSize=true)
    }
}

private class SlideMemory(var index:Int,var id:String){
    var direction=0
    var first=true
}

// Only the incoming page owns live focus, callbacks and hardware observers.
@Composable
internal fun SlidePage(index:Int,id:String,body:@Composable ()->Unit){
    val memory=remember{SlideMemory(index,id)}
    val a=rememberGraphicsLayer()
    val b=rememberGraphicsLayer()
    val slide=remember(id){Animatable(if(memory.id==id)1f else 0f)}
    LaunchedEffect(id){
        if(slide.value<1f)slide.animateTo(1f,tween(385,easing=CubicBezierEasing(.08f,.83f,.17f,1f)))
    }
    Box(Modifier.fillMaxSize().clipToBounds().drawWithContent{
        if(memory.id!=id){
            memory.first=!memory.first
            memory.direction=if(index>=memory.index)1 else -1
            memory.id=id
        }
        memory.index=index
        val current=if(memory.first)a else b
        val last=if(memory.first)b else a
        current.record{this@drawWithContent.drawContent()}
        val dy=memory.direction*size.height
        val fraction=slide.value
        if(fraction<1f)translate(top=-dy*fraction){drawLayer(last)}
        translate(top=dy*(1f-fraction)){drawLayer(current)}
    }){body()}
}
