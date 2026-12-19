package studio.handheld.sidebar.console

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.accessibilityservice.AccessibilityServiceInfo
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import studio.handheld.sidebar.R
import studio.handheld.sidebar.SidebarService
import studio.handheld.sidebar.plugins.PluginNotificationListener

internal enum class AccessState { OFF, DISCONNECTED, CONNECTED }
internal enum class AccessPrompt { NONE, INTRO, REPAIR }

internal object AccessPolicy {
    fun state(listed:Boolean, connected:Boolean) = when {
        connected -> AccessState.CONNECTED
        listed -> AccessState.DISCONNECTED
        else -> AccessState.OFF
    }

    fun prompt(launcher:Boolean, seen:Boolean, previouslyConnected:Boolean, state:AccessState) = when {
        !launcher || state==AccessState.CONNECTED -> AccessPrompt.NONE
        previouslyConnected -> AccessPrompt.REPAIR
        !seen -> AccessPrompt.INTRO
        else -> AccessPrompt.NONE
    }

    fun askForNotifications(sdk:Int, enabled:Boolean, asked:Boolean, canAskAgain:Boolean) =
        sdk>=33 && !enabled && (!asked || canAskAgain)

    // A user may leave Settings for the game without ever returning to the activity.
    @JvmStatic fun recordConnection(context:Context) {
        val prefs=context.getSharedPreferences("console_access",Context.MODE_PRIVATE)
        if(!prefs.getBoolean("connected",false))
            prefs.edit().putBoolean("connected",true).putBoolean("seen",true).apply()
    }
}

/** Activity-scoped. Never retain this object in UiStore or the accessibility service. */
internal class ConsoleAccess(private val activity:ComponentActivity) {
    private val appName=activity.getString(R.string.app_name)
    private val prefs=activity.getSharedPreferences("console_access",Context.MODE_PRIVATE)
    private val packageUri=Uri.fromParts("package",activity.packageName,null)
    private val notifications=activity.getSystemService(NotificationManager::class.java)
    private val sidebar=ComponentName(activity,SidebarService::class.java)
    private val listener=ComponentName(activity,PluginNotificationListener::class.java)
    private val postNotifications=activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refresh()
        message=if(notify) "通知已开启，可在通知栏停止录屏或画面强化。" else "通知未开启，仍可在控制台停止录制。"
    }
    var state by mutableStateOf(AccessState.OFF)
        private set
    var exempt by mutableStateOf(false)
        private set
    var write by mutableStateOf(false)
        private set
    var media by mutableStateOf(false)
        private set
    var notify by mutableStateOf(false)
        private set
    var hidden by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    var prompt by mutableStateOf(AccessPrompt.NONE)
        private set

    private fun listed():Boolean {
        // Enabled and bound can differ, particularly after an app update or launcher cleanup.
        val enabled=runCatching {
            Settings.Secure.getString(activity.contentResolver,Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull()
        if(enabled!=null)return enabled.split(':').any { ComponentName.unflattenFromString(it)==sidebar }
        return activity.getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo.serviceInfo.let { s -> ComponentName(s.packageName,s.name)==sidebar } }
    }

    fun refresh() {
        val next=AccessPolicy.state(listed(),SidebarService.instance!=null)
        if(next!=state)message=""
        state=next
        if(state==AccessState.CONNECTED)AccessPolicy.recordConnection(activity)
        exempt=activity.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(activity.packageName)
        write=Settings.System.canWrite(activity)
        media=notifications.isNotificationListenerAccessGranted(listener)
        notify=notifications.areNotificationsEnabled()
        hidden=runCatching { currentTask()?.let { isHidden(it) } }.getOrNull() ?: false
    }

    fun start(launcher:Boolean, restored:AccessPrompt?):Boolean {
        refresh()
        prompt=restored ?: AccessPolicy.prompt(launcher,prefs.getBoolean("seen",false),
            prefs.getBoolean("connected",false),state)
        if(prefs.getBoolean("hideRecents",false) && !hidden)applyHidden(true)
        return restored!=null || prompt!=AccessPrompt.NONE
    }

    fun reportCheck(){
        message=when(state){
            AccessState.CONNECTED -> "已复查，侧栏服务已连接。"
            AccessState.DISCONNECTED -> "已复查，无障碍已开启，服务尚未连接。"
            AccessState.OFF -> "已复查，无障碍服务尚未开启，可继续使用控制台。"
        }
    }
    fun dismiss(){
        prefs.edit().putBoolean("seen",true).putBoolean("connected",state==AccessState.CONNECTED).apply()
        prompt=AccessPrompt.NONE
        message=""
    }

    private fun currentTask()=activity.getSystemService(ActivityManager::class.java)
        .appTasks.firstOrNull { it.taskInfo?.taskId==activity.taskId }
    private fun isHidden(task:ActivityManager.AppTask)=
        task.taskInfo?.let { (it.baseIntent.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)!=0 }
    fun applyHidden(value:Boolean) {
        val applied=runCatching {
            val task=currentTask() ?: return@runCatching false
            task.setExcludeFromRecents(value)
            isHidden(task)==value
        }.getOrDefault(false)
        if(applied) {
            hidden=value
            prefs.edit().putBoolean("hideRecents",value).apply()
            message=if(value)"已隐藏任务卡片，仍可从桌面图标进入控制台。" else "控制台将显示在最近任务中。"
        }else message="系统未确认任务卡片状态，请从桌面重新打开控制台后再试。"
    }

    private var pendingAction:String?=null

    fun returned(){
        refresh()
        val action=pendingAction ?: return
        pendingAction=null
        message=when(action){
            Settings.ACTION_ACCESSIBILITY_SETTINGS -> {
                reportCheck()
                return
            }
            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS ->
                if(exempt)"$appName 已设为不优化，仍请避免划掉任务卡片。" else "仍由系统管理电池优化，不影响手动使用。"
            Settings.ACTION_MANAGE_WRITE_SETTINGS ->
                if(write)"已允许调节系统亮度。" else "未允许修改系统设置，亮度调节暂不可用。"
            Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS ->
                if(media)"已允许媒体插件使用通知访问权限。" else "通知使用权未开启，仅影响媒体插件。"
            Settings.ACTION_APP_NOTIFICATION_SETTINGS ->
                if(notify)"已允许发送通知。" else "通知未开启，仍可从控制台停止录制。"
            else -> ""
        }
    }

    private fun settings(vararg intents:Intent) {
        message=""
        for(intent in intents){
            try { activity.startActivity(intent); pendingAction=intents.first().action; return }
            catch(_:android.content.ActivityNotFoundException){}
            catch(_:SecurityException){}
        }
        message="系统未提供此入口，请在系统设置中查找「$appName」。"
    }
    private fun details()=Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,packageUri)
    fun accessibility()=settings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),details())
    fun battery()=settings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),details())
    fun brightness()=settings(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,packageUri),
        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS),details())
    fun mediaControl()=settings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,listener.flattenToString()),
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    fun notification(){
        if(Build.VERSION.SDK_INT>=33 && AccessPolicy.askForNotifications(Build.VERSION.SDK_INT,notify,
                prefs.getBoolean("askedNotifications",false),
                activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))){
            prefs.edit().putBoolean("askedNotifications",true).apply()
            postNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }else settings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE,activity.packageName),details())
    }
}
