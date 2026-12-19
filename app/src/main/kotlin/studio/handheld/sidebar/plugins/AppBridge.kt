package studio.handheld.sidebar.plugins

import android.app.NotificationManager
import android.content.*
import android.media.MediaMetadata
import android.media.session.*
import android.provider.Settings
import android.service.notification.NotificationListenerService
import org.json.*

class PluginNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() { PackageRuntime.get(this).notice="媒体访问已连接" }
}

class AppBridge(private val runtime: PackageRuntime) {
    private val context get()=runtime.context
    private fun target(id:String,pkg:String) {
        val targets=runtime.requireEnabled(id).manifest.optJSONObject("targets")?.strings("packages") ?: emptyList()
        if(id!="official.core" && pkg !in targets && "*" !in targets)throw BridgeError("permissionDenied","目标 App 未声明")
    }
    fun mediaGranted() = context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(context,PluginNotificationListener::class.java))
    private fun sessions():List<MediaController> = if(!mediaGranted())emptyList() else runCatching { context.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(context,PluginNotificationListener::class.java)) }.getOrDefault(emptyList())
    fun mediaSnapshot(id:String):JSONObject {
        runtime.permitted(id,"app.media")
        if(!mediaGranted())return obj("availability" to "permissionRequired","message" to "需要通知使用权","playing" to false)
        val controller=sessions().firstOrNull { runCatching{target(id,it.packageName)}.isSuccess }
            ?:return obj("availability" to "noSession","message" to "无活跃媒体会话","playing" to false)
        val meta=controller.metadata;val playback=controller.playbackState
        val duration=meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0
        val playing=playback?.state==PlaybackState.STATE_PLAYING
        val delta=if(playing && playback!!.lastPositionUpdateTime>0)((android.os.SystemClock.elapsedRealtime()-playback.lastPositionUpdateTime)*playback.playbackSpeed).toLong()else 0L
        val position=((playback?.position ?: 0)+delta).coerceIn(0,if(duration>0)duration else Long.MAX_VALUE)
        return obj("availability" to "ready","package" to controller.packageName,"title" to (meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "未提供曲名"),"artist" to (meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""),"durationMs" to duration,"positionMs" to position,"playing" to playing,"actions" to (playback?.actions ?: 0))
    }
    fun call(id:String,method:String,p:JSONObject):Any {
        return when(method){
            "app.queryInstalled" -> {
                runtime.permitted(id,"app.intent");val pkg=p.getString("package");target(id,pkg)
                try{val info=context.packageManager.getPackageInfo(pkg,0);obj("package" to pkg,"status" to "installed","version" to info.versionName)}catch(e:android.content.pm.PackageManager.NameNotFoundException){obj("package" to pkg,"status" to "unknown","message" to "未发现或受系统包可见性限制")}
            }
            "app.launch" -> {
                runtime.permitted(id,"app.intent");val pkg=p.getString("package");target(id,pkg)
                val intent=context.packageManager.getLaunchIntentForPackage(pkg) ?:throw BridgeError("unavailable","没有可用启动入口")
                WebPluginSurface.closeAll()
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                obj("status" to "requested")
            }
            "app.media.snapshot" -> mediaSnapshot(id)
            "app.media.requestAccess" -> {
                runtime.permitted(id,"app.media");WebPluginSurface.closeAll()
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                obj("status" to "needsUserAction")
            }
            "app.media.command" -> {
                runtime.permitted(id,"app.media")
                if(!mediaGranted())throw BridgeError("permissionDenied","请先授予通知使用权")
                val c=sessions().firstOrNull{runCatching{target(id,it.packageName)}.isSuccess} ?:throw BridgeError("noSession","无活跃媒体会话")
                val action=p.getString("action");val flag=when(action){"play"->PlaybackState.ACTION_PLAY;"pause"->PlaybackState.ACTION_PAUSE;"next"->PlaybackState.ACTION_SKIP_TO_NEXT;"previous"->PlaybackState.ACTION_SKIP_TO_PREVIOUS;"seek"->PlaybackState.ACTION_SEEK_TO;else->throw BridgeError("invalidArgument","未知媒体动作")}
                if((c.playbackState?.actions ?: 0L) and flag==0L)throw BridgeError("unsupported","此播放器未提供该动作")
                when(action){"play"->c.transportControls.play();"pause"->c.transportControls.pause();"next"->c.transportControls.skipToNext();"previous"->c.transportControls.skipToPrevious();"seek"->c.transportControls.seekTo(p.optLong("positionMs").coerceAtLeast(0))}
                obj("status" to "requested")
            }
            else -> throw BridgeError("notImplemented","该桥接接口尚未接通")
        }
    }
}
