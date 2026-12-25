package studio.handheld.sidebar.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.*
import org.json.JSONException
import studio.handheld.sidebar.BuildConfig
import studio.handheld.sidebar.RecorderSession
import studio.handheld.sidebar.SharedCapture

private data class Offer(val update: VerifiedUpdate, val raw: ByteArray, val release: Release?)

/** One operation at a time. No Activity survives a configuration change in the application scope. */
internal class UpdateController(
    private val app: Context,
    private val client: () -> GitHubUpdates = { GitHubUpdates() }
) {
    companion object {
        private var instance: UpdateController? = null
        @Synchronized fun get(context: Context): UpdateController =
            instance ?: UpdateController(context.applicationContext).also { instance = it }
    }

    private val prefs = app.getSharedPreferences("updates_v1", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var operation: Job? = null
    private var awaitingPermission = false
    private val folder = File(app.cacheDir, "updates")
    private val verified = File(folder, "verified")
    private val metadata = File(folder, "ready.json")
    private val partial = File(folder, "download.part")
    private fun file(update: VerifiedUpdate) = File(verified, "${update.sha256}.apk")
    private val installed = BuildConfig.VERSION_CODE.toLong()
    private var offer by mutableStateOf<Offer?>(null)
    val update get() = offer?.update
    var automatic by mutableStateOf(prefs.getBoolean("auto", !BuildConfig.DEBUG))
        private set
    var lastSuccess by mutableLongStateOf(prefs.getLong("checked.public", 0L))
        private set
    private var skipped by mutableLongStateOf(prefs.getLong("skip.public", 0L))
    val badge get() = UpdatePolicy.showBadge(update?.versionCode ?: 0, installed, skipped)
    var busy by mutableStateOf(false)
        private set
    var progress by mutableIntStateOf(-1)
        private set
    var ready by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set

    init {
        // Retire preview-channel state without reading any stored credential.
        prefs.edit().remove("channel").remove("attempt.private")
            .remove("checked.private").remove("skip.private").apply()
        scope.launch(Dispatchers.IO) { retirePreviewAccess(app) }
        val requested = prefs.getLong("install", 0)
        if (requested > 0 && installed >= requested) {
            prefs.edit().remove("install").apply()
            message = "已更新至 ${BuildConfig.VERSION_NAME}"
            clearFiles()
        } else if (metadata.exists()) {
            runTask("正在复查已下载的更新") {
                val saved = withContext(Dispatchers.IO) {
                    try {
                        ensureUpdate(metadata.length() in 1..UpdatePolicy.MAX_MANIFEST.toLong())
                        val raw = metadata.readBytes()
                        val verifier = UpdateVerifier(app)
                        val info = verifier.manifest(raw)
                        verifier.archive(file(info), info)
                        Offer(info, raw, null)
                    } catch (e: Exception) {
                        clearFiles()
                        throw UpdateProblem("上次下载已失效，请重新检查")
                    }
                }
                offer = saved
                ready = true
                message = "安装包已验证，可继续安装"
            }
        } else clearFiles()
    }

    private fun clearFiles() {
        partial.delete()
        metadata.delete()
        verified.listFiles()?.forEach { it.delete() }
    }

    private fun runTask(label: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = label
        operation = scope.launch {
            try {
                block()
            } catch (_: CancellationException) {
                message = "下载已取消，可重新下载"
            } catch (e: UpdateProblem) {
                message = e.reason
            } catch (_: IOException) {
                message = "无法完成请求，请检查网络或可用空间后重试"
            } catch (_: JSONException) {
                message = "发布信息格式有误"
            } catch (_: Exception) {
                // Exception text may contain a signed URL. Never render or log it.
                message = "操作失败，请检查更新文件后重试"
            } finally {
                progress = -1
                busy = false
            }
        }
    }

    fun setAutomaticCheck(value: Boolean) {
        automatic = value
        prefs.edit().putBoolean("auto", value).apply()
    }

    fun onLaunch() {
        if (!busy && !ready && UpdatePolicy.due(automatic, System.currentTimeMillis(),
                prefs.getLong("attempt.public", 0L))) check()
    }

    fun check() {
        if (busy) return
        prefs.edit().putLong("attempt.public", System.currentTimeMillis()).apply()
        runTask("正在检查 GitHub Releases") {
            val latest = withContext(Dispatchers.IO) {
                val api = client()
                val release = api.latest()
                val raw = api.manifest(release)
                Offer(UpdateVerifier(app).manifest(raw, release), raw, release)
            }
            lastSuccess = System.currentTimeMillis()
            prefs.edit().putLong("checked.public", lastSuccess).apply()
            if (latest.update != update) {
                clearFiles()
                ready = false
            }
            offer = latest.takeIf { it.update.versionCode > installed }
            message = when {
                offer == null -> "已是最新版本"
                ready -> "安装包已验证，可继续安装"
                latest.update.versionCode == skipped -> "已跳过此版，仍可手动下载"
                else -> "发现新版本 ${latest.update.versionName}"
            }
        }
    }

    fun skip() {
        if (busy) return
        skipped = update?.versionCode ?: return
        prefs.edit().putLong("skip.public", skipped).apply()
        message = "已跳过此版，仍可手动下载"
    }

    fun cancel() {
        if (progress >= 0) operation?.cancel()
    }

    fun download() {
        val selected = offer ?: return
        val release = selected.release ?: return
        val info = selected.update
        runTask("正在下载安装包") {
            progress = 0
            try {
                withContext(Dispatchers.IO) {
                    verified.mkdirs()
                    val task = currentCoroutineContext()
                    client().asset(release.apk) { source ->
                        partial.outputStream().use { out ->
                            UpdatePolicy.copyChecked(source, out, info.bytes, info.sha256) {
                                task.ensureActive()
                                progress = it
                            }
                        }
                    }
                    task.ensureActive()
                    val target = file(info)
                    Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    UpdateVerifier(app).archive(target, info)
                    task.ensureActive()
                    metadata.writeBytes(selected.raw)
                }
                ready = true
                message = "安装包与当前应用签名一致，等待安装"
            } finally {
                if (!ready) clearFiles()
            }
        }
    }

    private fun idleForInstall(): Boolean {
        if (SharedCapture.activeId() == 0L && !RecorderSession.recording()) return true
        message = "请先停止录屏、补帧和超分，再安装更新"
        return false
    }

    fun onInstallerReturn(allowed: Boolean) {
        if (!awaitingPermission) return
        awaitingPermission = false
        message = if (allowed) "已允许此来源，请选择安装更新" else "尚未允许安装，已保留下载"
    }

    fun install(activity: Activity) {
        val info = update ?: return
        if (!ready || busy || !idleForInstall()) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            message = "请在系统设置中允许此来源，返回后再次选择安装"
            runCatching {
                awaitingPermission = true
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${app.packageName}")))
            }.onFailure { message = "请在系统设置中允许 GameStudio 安装应用" }
            return
        }
        runTask("正在复核安装包") {
            val apk = file(info)
            try {
                withContext(Dispatchers.IO) { UpdateVerifier(app).archive(apk, info) }
            } catch (e: Exception) {
                ready = false
                offer = null
                clearFiles()
                throw UpdateProblem("安装包复核失败，请重新检查更新")
            }
            if (!activity.hasWindowFocus() || activity.isFinishing || !idleForInstall()) {
                message = "请返回更新页，停止采集后再次选择安装"
                return@runTask
            }
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.updates", apk)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            prefs.edit().putLong("install", info.versionCode).apply()
            activity.startActivity(intent)
            message = "已交给系统安装，取消后可再次选择安装"
        }
    }
}
