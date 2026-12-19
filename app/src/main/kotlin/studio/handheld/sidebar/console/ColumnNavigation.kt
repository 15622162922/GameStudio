package studio.handheld.sidebar.console

import android.view.KeyEvent as AK
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.*
import kotlinx.coroutines.*
import kotlin.math.abs

private fun LayoutCoordinates.fullBounds():Rect {
    val p=positionInRoot()
    return Rect(p.x,p.y,p.x+size.width,p.y+size.height)
}

private fun Rect.intersectsAxis(other:Rect,vertical:Boolean)=if(vertical)
    minOf(right,other.right)-maxOf(left,other.left)>1f
else minOf(bottom,other.bottom)-maxOf(top,other.top)>1f

private fun Rect.along(vertical:Boolean)=if(vertical)center.y else center.x

class ColumnNavigation(val board:ColumnBoard?,val id:String){
    var bounds=Rect.Zero
    val nodes=mutableListOf<Node>()
    class Node(val card:ColumnNavigation,val id:String,val hint:String){
        val request=FocusRequester()
        var bounds=Rect.Zero
        var enabled=true
        val usable get()=enabled && bounds!=Rect.Zero
        fun focus()=usable && runCatching{request.requestFocus()}.getOrDefault(false)
    }
    fun ordered()=nodes.filter{it.usable}.sortedWith(compareBy({it.bounds.top},{it.bounds.left}))
}

private typealias Stop=ColumnNavigation.Node
class GridNavigation(val ids:List<String>,val columns:Int,val state:LazyGridState)

/** Explicit neighbours in a widget are processed before this bubbling handler.
 * Resolve the current card completely before looking at siblings on the same axis. */
class ColumnBoard(val session:NavigationSession,val route:String,private val scope:CoroutineScope){
    val cards=mutableListOf<ColumnNavigation>()
    val root=ColumnNavigation(this,"root")
    var grid:GridNavigation?=null
    private val linear=route.startsWith("sidebar/")
    private var lastRemoval:Job?=null
    fun detached(node:Stop){
        if(focused===node)focused=null
        val mark=session.mark(route)?:return
        if(!session.inContent || restoring || mark.card!=node.card.id || mark.control!=node.id)return
        lastRemoval?.cancel()
        lastRemoval=scope.launch{
            withFrameNanos{}
            if(session.board!==this@ColumnBoard || !session.inContent || restoring ||
                session.mark(route)!=mark || focused?.usable==true)return@launch
            if(!focusMark(mark)){
                val sibling=grid?.ids?.let{ids->ids.firstNotNullOfOrNull{card(it)?.ordered()?.firstOrNull()}}
                if(sibling?.focus()!=true)rail()
            }
        }
    }
    var focused:Stop?=null
    var rail:()->Unit={}
    var header:FocusRequester?=null
    private var columnX:Float?=null
    private var pending:Job?=null
    private var restoring=false
    fun focusChanged(n:Stop,hasFocus:Boolean){
        if(!hasFocus){if(focused===n)focused=null;return}
        focused=n
        if(!restoring && session.board===this)session.remember(route,
            FocusMark(n.card.id,n.id,n.card.ordered().indexOf(n).coerceAtLeast(0)),n.hint)
    }
    fun cancel(){lastRemoval?.cancel();pending?.cancel();pending=null;restoring=false}
    private fun card(id:String)=if(id=="root")root else cards.firstOrNull{it.id==id}
    private fun focusMark(mark:FocusMark):Boolean {
        val options=card(mark.card)?.ordered().orEmpty()
        val node=options.firstOrNull{it.id==mark.control}?:options.getOrNull(mark.position)?:options.lastOrNull()
        return node?.focus()==true
    }
    private fun reveal(id:String,select:(ColumnNavigation)->Boolean):Boolean{
        val g=grid?:return false
        val i=g.ids.indexOf(id)
        if(i<0)return false
        cancel()
        restoring=true
        pending=scope.launch{
            try{
                g.state.scrollToItem(i)
                repeat(4){
                    withFrameNanos{}
                    if(session.board!==this@ColumnBoard)return@launch
                    val target=card(id)
                    if(target!=null && target.ordered().isNotEmpty()){
                        restoring=false
                        if(select(target))return@launch
                    }
                }
                rail()
            }finally{restoring=false}
        }
        return true
    }
    fun restore():Boolean{
        val mark=session.mark(route)?:return false
        if(focusMark(mark))return true
        return reveal(mark.card){focusMark(mark)}
    }
    fun enter(fallback:FocusRequester){
        if(restore())return
        if(runCatching{fallback.requestFocus()}.getOrDefault(false))return
        (cards+root).flatMap{it.ordered()}.minWithOrNull(compareBy({it.bounds.top},{it.bounds.left}))?.focus()
    }

    fun move(from:Stop,code:Int):Boolean{
        if(pending?.isActive==true)return true
        fun stop():Boolean{session.inputBarrier();return true}
        val vertical=code==AK.KEYCODE_DPAD_DOWN || code==AK.KEYCODE_DPAD_UP
        val forward=code==AK.KEYCODE_DPAD_DOWN || code==AK.KEYCODE_DPAD_RIGHT
        val sign=if(forward)1 else -1
        val here=from.bounds
        val group=from.card
        if(!vertical)columnX=null
        fun along(b:Rect)=sign*(b.along(vertical)-here.along(vertical))
        fun across(b:Rect)=abs(b.along(!vertical)-here.along(!vertical))
        fun pick(list:List<Stop>)=list.minWithOrNull(compareBy({along(it.bounds)},{across(it.bounds)}))
        if(group!==root){
            // Geometry within a card: vertical rows may mix switches and full-width sliders.
            val local=group.ordered().filter{n->
                val b=n.bounds
                n!==from && along(b)>4 && if(vertical)
                    abs(here.center.y-b.center.y)>=minOf(here.height,b.height)*.62f
                else here.intersectsAxis(b,false) && !here.intersectsAxis(b,true)
            }
            val nearest=pick(local)
            if(nearest!=null){
                val row=local.filter{abs(along(it.bounds)-along(nearest.bounds))<5}
                val target=row.minByOrNull{across(it.bounds)}?:nearest
                target.focus()
                return true
            }
        }
        if(linear && vertical){
            if(pick(root.ordered().filter{it!==from && along(it.bounds)>5})?.focus()!=true)return stop()
            return true
        }
        val anchor=if(vertical)columnX?.takeIf{it in group.bounds.left..group.bounds.right}?:here.center.x else here.center.y
        fun enterCard(dest:ColumnNavigation):Boolean{
            val nodes=dest.ordered()
            val near=nodes.minWithOrNull(compareBy<Stop>(
                {if(vertical)sign*it.bounds.center.y else abs(it.bounds.center.y-anchor)},
                {if(vertical)abs(it.bounds.center.x-anchor) else sign*it.bounds.center.x}))
            if(vertical)columnX=if(anchor in dest.bounds.left..dest.bounds.right)anchor else dest.bounds.center.x
            if(near?.focus()!=true)return false
            session.crossing()
            return true
        }

        // Lazy siblings may not be composed. Index by stable data IDs, never by visible cells.
        val g=grid
        if(g!=null){
            val i=g.ids.indexOf(group.id)
            if(i>=0){
                val step=if(vertical)g.columns else 1
                var next=i+sign*step
                while(next in g.ids.indices && (vertical || i/g.columns==next/g.columns)){
                    val id=g.ids[next]
                    val dest=card(id)
                    if(dest==null || dest.bounds==Rect.Zero)return reveal(id,::enterCard)
                    if(enterCard(dest))return true
                    next+=sign*step
                }
                if(vertical && forward)return stop()
                if(!vertical){if(!forward)rail();return stop()}
            }
        }
        val origin=if(group===root)here else group.bounds
        data class Exit(val rect:Rect,val node:Stop?,val card:ColumnNavigation?)
        fun eligible(b:Rect):Boolean{
            if(b==Rect.Zero || !origin.intersectsAxis(b,vertical))return false
            return if(vertical){
                if(forward)b.top>=origin.bottom-3 else b.bottom<=origin.top+3
            }else if(forward)b.left>=origin.right-3 else b.right<=origin.left+3
        }
        val exits=cards.filter{it!==group && eligible(it.bounds) && it.nodes.any{n->n.usable}}
            .map{Exit(it.bounds,null,it)}+root.ordered().filter{it!==from && eligible(it.bounds)}.map{Exit(it.bounds,it,null)}
        fun distance(b:Rect)=if(vertical){
            if(forward)b.top-origin.bottom else origin.top-b.bottom
        }else if(forward)b.left-origin.right else origin.left-b.right
        val best=exits.minWithOrNull(compareBy({distance(it.rect)},{abs(it.rect.along(!vertical)-anchor)}))
        if(best?.node!=null){if(best.node.focus() && group!==root)session.crossing();return true}
        if(best?.card!=null){enterCard(best.card);return true}
        if(code==AK.KEYCODE_DPAD_LEFT)rail()
        if(code==AK.KEYCODE_DPAD_UP && !linear)header?.requestFocus()
        return stop()
    }
}

val LocalColumnBoard=staticCompositionLocalOf<ColumnBoard?>{null}
val LocalColumnNavigation=staticCompositionLocalOf<ColumnNavigation?>{null}
val LocalNodePrefix=staticCompositionLocalOf{""}

@Composable fun rememberBoard(session:NavigationSession,route:String,rail:()->Unit):ColumnBoard{
    val scope=rememberCoroutineScope()
    val board=remember(session,route){ColumnBoard(session,route,scope)}
    SideEffect{board.rail=rail}
    DisposableEffect(board){
        session.board=board
        onDispose{board.cancel();if(session.board===board)session.board=null}
    }
    return board
}
@Composable fun rememberColumnNavigation(key:Any?=null):ColumnNavigation {
    val board=LocalColumnBoard.current
    val id=key?.toString()?.takeIf{it.isNotBlank()}?:"card-"+currentCompositeKeyHashCode
    val nav=remember(board,id){ColumnNavigation(board,id)}
    DisposableEffect(nav){board?.cards?.add(nav);onDispose{board?.cards?.remove(nav)}}
    return nav
}
fun Modifier.cardBounds(nav:ColumnNavigation)=onGloballyPositioned{nav.bounds=it.fullBounds()}

@Composable fun Modifier.columnNode(enabled:Boolean=true,id:String="",hint:String="确认"):Modifier {
    val column=LocalColumnNavigation.current?:LocalColumnBoard.current?.root?:return this
    val board=column.board?:return this
    val name=LocalNodePrefix.current+id.ifBlank{"node-"+currentCompositeKeyHashCode}
    val node=remember(column,name,hint){ColumnNavigation.Node(column,name,hint)}
    SideEffect{
        if(node.enabled && !enabled)board.detached(node)
        node.enabled=enabled
    }
    DisposableEffect(node){
        column.nodes.add(node)
        onDispose{column.nodes.remove(node);board.detached(node)}
    }
    return this.focusRequester(node.request).onGloballyPositioned{node.bounds=it.fullBounds()}
        .onFocusChanged{board.focusChanged(node,it.isFocused)}
        .onKeyEvent{event->
            val e=event.nativeKeyEvent
            if(event.type!=KeyEventType.KeyDown || !e.isDirection())false else {
                val handled=board.move(node,e.keyCode)
                navTrace{
                    val target=board.focused
                    "move route="+board.route+" t="+e.eventTime+" dir="+e.keyCode+" repeat="+e.repeatCount+
                        " mode="+board.session.edit+" card="+column.id.hashCode()+" index="+column.nodes.indexOf(node)+
                        " to="+target?.card?.id?.hashCode()+"/"+target?.card?.nodes?.indexOf(target)
                }
                handled
            }
        }
}


@Composable fun GridStops(state:LazyGridState,ids:List<String>,columns:Int){
    val board=LocalColumnBoard.current?:return
    DisposableEffect(board,state,ids,columns){
        val grid=GridNavigation(ids,columns,state)
        board.grid=grid
        onDispose{if(board.grid===grid)board.grid=null}
    }
}
