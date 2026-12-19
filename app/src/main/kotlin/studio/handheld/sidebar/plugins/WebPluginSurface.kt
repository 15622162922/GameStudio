package studio.handheld.sidebar.plugins

import android.app.Activity
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.*
import android.view.*
import android.webkit.*
import android.widget.FrameLayout
import androidx.webkit.*
import org.json.*
import java.io.*
import studio.handheld.sidebar.console.GamepadAxes

/** Local package UI: one session-bound, origin-checked message channel; no Java interface. */
class WebPluginSurface(val context:Context, val pluginId:String, val entry:String, val close:()->Unit, val failed:(String)->Unit) {
    private val runtime=PackageRuntime.get(context)
    private val pkg=runtime.requireEnabled(pluginId)
    val origin="https://${pluginId.replace('.', '-').replace('_','-')}-${pluginId.hashCode().toUInt()}.odin.invalid"
    private var alive=true
    private var reply:JavaScriptReplyProxy?=null
    private val subscribed=mutableSetOf<String>()
    private val axes=GamepadAxes()
    private var started=SystemClock.elapsedRealtimeNanos()
    private var openings=0
    var ready=false; private set
    val web=WebView(context)
    val view=object:FrameLayout(context) {
        override fun dispatchGenericMotionEvent(e:MotionEvent):Boolean = axes.dispatch(e){key->sendInput(key,0,axes.keyEvent(key).repeatCount>0)} || super.dispatchGenericMotionEvent(e)
        override fun dispatchKeyEvent(e:KeyEvent):Boolean {
            // Emergency escape stays native even when the renderer hangs.
            if(e.keyCode==KeyEvent.KEYCODE_BUTTON_START && e.action==0){ failed("紧急恢复官方侧栏");return true }
            if(web.rootWindowInsets?.isVisible(WindowInsets.Type.ime())==true && e.keyCode !in listOf(4,111,97))return super.dispatchKeyEvent(e)
            if(axes.consumeDuplicate(e))return true
            if(e.keyCode in keys.keys){sendInput(e.keyCode,e.action,e.repeatCount>0);return true}
            return super.dispatchKeyEvent(e)
        }
        override fun onWindowFocusChanged(hasWindowFocus:Boolean){super.onWindowFocusChanged(hasWindowFocus);if(!hasWindowFocus)axes.stop()}
        override fun onDetachedFromWindow(){axes.stop();super.onDetachedFromWindow()}
    }
    private val stateListener:()->Unit={ if(alive)subscribed.toList().forEach{push(obj("event" to "state","capability" to it,"snapshot" to runtime.snapshot(it)))} }
    private val invalidator:(String)->Unit={if(it==pluginId||it=="*"||it=="@slot"){close();dispose()}}
    init {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)){"WebView 消息通道不可用"}
        web.setBackgroundColor(Color.TRANSPARENT)
        web.settings.apply {
            // The host's updater has INTERNET. Plugin content is served by the local asset loader.
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptEnabled = true
            domStorageEnabled = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            textZoom = 100
        }
        view.addView(web,FrameLayout.LayoutParams(-1,-1));view.systemUiVisibility=5894
        val loader=WebViewAssetLoader.Builder().setDomain(Uri.parse(origin).host!!).addPathHandler("/",WebViewAssetLoader.PathHandler { path ->
            try {
                if(path=="odin.js")return@PathHandler WebResourceResponse("application/javascript","UTF-8",context.assets.open("odin-sdk.js"))
                val dir=pkg.directory ?:return@PathHandler null
                val f=File(dir,path).canonicalFile
                if(!f.path.startsWith(dir.canonicalPath+File.separator)||!f.isFile)return@PathHandler WebResourceResponse("text/plain","UTF-8",404,"Not Found",emptyMap(),ByteArrayInputStream(byteArrayOf()))
                val mime=when(f.extension){"html"->"text/html";"js"->"application/javascript";"css"->"text/css";"svg"->"image/svg+xml";"png"->"image/png";else->"application/octet-stream"}
                WebResourceResponse(mime,"UTF-8",200,"OK",mapOf("Content-Security-Policy" to "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'none'; frame-src 'none'; object-src 'none'; worker-src 'none'; base-uri 'none'"),f.inputStream())
            }catch(e:Exception){WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(byteArrayOf()))}
        }).build()
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest)=r.url.scheme!="https"||r.url.host!=Uri.parse(origin).host
            override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse = loader.shouldInterceptRequest(r.url) ?:WebResourceResponse("text/plain","UTF-8",403,"Blocked",emptyMap(),ByteArrayInputStream(byteArrayOf()))
            override fun onRenderProcessGone(v:WebView,d:RenderProcessGoneDetail):Boolean { if(alive){runtime.core.ownerLost(pluginId);dispose();failed("插件渲染进程退出，已恢复官方侧栏")};return true }
            override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError){if(r.isForMainFrame&&alive)failed("插件页面加载失败：${e.description}")}
        }
        WebViewCompat.addWebMessageListener(web,"__odin",setOf(origin)){_,message,source,main,proxy->
            if(!alive||!main||source.toString().trimEnd('/')!=origin||runtime.get(pluginId)?.enabled!=true)return@addWebMessageListener
            reply=proxy
            val raw=message.data ?:return@addWebMessageListener
            if(raw.length>65536)return@addWebMessageListener
            val request=runCatching{JSONObject(raw)}.getOrNull() ?:return@addWebMessageListener
            val id=request.optLong("id")
            runtime.handler.post {
                if(!alive)return@post
                try {
                    val method=request.getString("method");val p=request.optJSONObject("params") ?:JSONObject()
                    if(method !in setOf("runtime.ready","input.close","bus.subscribe","bus.unsubscribe")) {
                        runtime.dispatchAsync(pluginId,method,p){result,error->
                            if(alive)proxy.postMessage(if(error==null)obj("id" to id,"ok" to true,"result" to result).toString()else obj("id" to id,"ok" to false,"error" to obj("code" to ((error as? BridgeError)?.code?:"failed"),"message" to error.message)).toString())
                        }
                        return@post
                    }
                    val result:Any=when(method){
                        "runtime.ready"->{if(!ready){ready=true;recordFrame(if(openings>1)"warm"else"cold")};obj("status" to "ready")}
                        "input.close"->{close();obj("status" to "closed")}
                        "bus.subscribe"->{runtime.permitted(pluginId,"bus.read");subscribed.add(p.getString("capability"));runtime.snapshot(p.getString("capability"))}
                        "bus.unsubscribe"->{subscribed.remove(p.getString("capability"));JSONObject()}
                        else->runtime.dispatch(pluginId,method,p)
                    }
                    if(alive)proxy.postMessage(obj("id" to id,"ok" to true,"result" to result).toString())
                }catch(e:Exception){if(alive)proxy.postMessage(obj("id" to id,"ok" to false,"error" to obj("code" to ((e as? BridgeError)?.code ?: "failed"),"message" to e.message)).toString())}
            }
        }
        runtime.listeners.add(stateListener);runtime.invalidators.add(invalidator);all.add(this)
        web.loadUrl("$origin/$entry")
        runtime.handler.postDelayed({if(alive&&!ready)failed("插件启动超时")},8000)
    }
    private fun sendInput(key:Int,action:Int,repeated:Boolean){if(!alive)return;push(obj("event" to "input","input" to obj("key" to (keys[key] ?:key.toString()),"action" to if(action==0)"down" else "up","repeat" to repeated)))}
    fun key(key:Int){sendInput(key,0,false);sendInput(key,1,false)}
    fun push(value:JSONObject){if(alive)reply?.postMessage(value.toString())}
    fun shown(){if(openings>0)started=SystemClock.elapsedRealtimeNanos();openings++;ready=false;web.onResume();push(obj("event" to "visible","visible" to true));web.requestFocusFromTouch()}
    fun hidden(){axes.stop();subscribed.clear();push(obj("event" to "visible","visible" to false));web.onPause()}
    private fun recordFrame(pool:String){
        val start=started;val opening=openings
        val readyMs=(SystemClock.elapsedRealtimeNanos()-started)/1e6
        web.postVisualStateCallback(SystemClock.uptimeMillis(),object:WebView.VisualStateCallback(){override fun onComplete(id:Long){
            if(!alive||opening!=openings||!view.isAttachedToWindow)return
            view.viewTreeObserver.registerFrameCommitCallback{
                if(opening==openings&&view.isAttachedToWindow){val ms=(SystemClock.elapsedRealtimeNanos()-start)/1e6
                File(context.getExternalFilesDir("diagnostics"),"web-open.csv").appendText("${System.currentTimeMillis()},$pluginId,$pool,$opening,$readyMs,$ms\n")}
            };view.invalidate()
        }})
    }
    fun dispose(){if(!alive)return;alive=false;axes.stop();subscribed.clear();runtime.listeners.remove(stateListener);runtime.invalidators.remove(invalidator);all.remove(this);(web.parent as? android.view.ViewGroup)?.removeView(web);web.destroy();reply=null}
    fun isAlive()=alive
    companion object {
        private val all=mutableSetOf<WebPluginSurface>()
        fun closeAll(){all.toList().forEach{it.close()}}
        val keys=mapOf(19 to "up",20 to "down",21 to "left",22 to "right",23 to "A",66 to "A",96 to "A",97 to "B",4 to "B",111 to "B",99 to "X",100 to "Y",102 to "L1",103 to "R1",45 to "L1",33 to "R1")
    }
}

class PluginPageActivity:Activity(){
    private var surface:WebPluginSurface?=null
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);window.decorView.systemUiVisibility=5894
        try{surface=WebPluginSurface(this,intent.getStringExtra("pluginId")!!,intent.getStringExtra("entry")!!,::finish){PackageRuntime.get(this).notice=it;finish()};setContentView(surface!!.view);surface!!.shown()}catch(e:Exception){PackageRuntime.get(this).notice=e.message ?:"页面不可用";finish()}
    }
    override fun onDestroy(){surface?.dispose();super.onDestroy()}
    override fun onStop(){surface?.hidden();super.onStop()}
    override fun onRestart(){super.onRestart();surface?.shown()}
}
