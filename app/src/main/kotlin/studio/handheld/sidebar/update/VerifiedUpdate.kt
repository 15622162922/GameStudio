package studio.handheld.sidebar.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.security.cert.CertificateFactory
import org.json.JSONObject

class UpdateFiles : FileProvider()

internal data class VerifiedUpdate(
    val versionCode: Long,
    val versionName: String,
    val minSdk: Int,
    val abi: String,
    val bytes: Long,
    val sha256: String,
    val notes: String
)

internal class UpdateVerifier(private val app: Context) {
    private val pm = app.packageManager
    private val installed = pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    private val signer = installed.signingInfo?.apkContentsSigners?.singleOrNull()
        ?: throw UpdateProblem("无法确认本机应用签名")
    private val key = CertificateFactory.getInstance("X.509")
        .generateCertificate(signer.toByteArray().inputStream()).publicKey

    fun manifest(raw: ByteArray, channel: Channel, release: Release? = null): VerifiedUpdate {
        ensureUpdate(raw.size in 1..UpdatePolicy.MAX_MANIFEST)
        val envelope = JSONObject(raw.toString(Charsets.UTF_8))
        val payload = UpdatePolicy.verifyPayload(
            envelope.getString("payload"), envelope.getString("signature"), key
        )
        val json = JSONObject(payload.toString(Charsets.UTF_8))
        ensureUpdate(json.getInt("format") == 1 && json.getString("packageName") == app.packageName)
        ensureUpdate(json.getLong("repositoryId") == UpdatePolicy.REPO_ID)
        ensureUpdate(json.getString("channel") == channel.id, "此版本不属于当前渠道")
        ensureUpdate(json.getString("file") == UpdatePolicy.APK)
        val update = VerifiedUpdate(
            json.getLong("versionCode"), json.getString("versionName"),
            json.getInt("minSdk"), json.getString("abi"), json.getLong("bytes"),
            json.getString("sha256"), json.getString("notes")
        )
        ensureUpdate(update.versionName.matches(Regex("[0-9]+[.][0-9]+[.][0-9]+")) &&
            update.versionCode in 1..Int.MAX_VALUE.toLong() && update.bytes in 1..UpdatePolicy.MAX_APK &&
            update.sha256.matches(Regex("[0-9a-f]{64}")) && update.notes.length <= 4000)
        if (release != null) {
            ensureUpdate(release.tag == "v${update.versionName}" && release.apk.size == update.bytes,
                "Release 标签或附件大小与签名清单不符")
        }
        ensureUpdate(update.minSdk in 1..Build.VERSION.SDK_INT && update.abi in Build.SUPPORTED_ABIS,
            "新版本与本机系统或处理器不兼容")
        return update
    }

    fun archive(file: File, update: VerifiedUpdate) {
        ensureUpdate(file.length() == update.bytes && update.versionCode > installed.longVersionCode,
            "安装包已失效或版本过低")
        file.inputStream().use {
            UpdatePolicy.copyChecked(it, null, update.bytes, update.sha256)
        }
        val pkg: PackageInfo = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw UpdateProblem("无法读取安装包或签名")
        ensureUpdate(pkg.packageName == app.packageName && pkg.longVersionCode == update.versionCode &&
            pkg.versionName == update.versionName && pkg.applicationInfo?.minSdkVersion == update.minSdk,
            "安装包身份或版本与签名清单不符")
        ensureUpdate(pkg.signingInfo?.apkContentsSigners?.singleOrNull() == signer,
            "安装包与当前应用签名不同，已保留原安装")
    }
}
