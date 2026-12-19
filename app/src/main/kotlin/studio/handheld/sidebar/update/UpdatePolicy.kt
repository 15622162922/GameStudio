package studio.handheld.sidebar.update

import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.util.Base64

internal enum class Channel(val id: String, val title: String) {
    PRIVATE("private", "私有"), PUBLIC("public", "公开");

    fun authorization(token: String?): String? = when (this) {
        PRIVATE -> {
            if (token.isNullOrBlank()) throw UpdateProblem("请先设置私有仓库的只读令牌")
            "Bearer $token"
        }
        PUBLIC -> null
    }
}

internal class UpdateProblem(val reason: String) : Exception(reason)

internal fun ensureUpdate(condition: Boolean, reason: String = "更新清单不匹配") {
    if (!condition) throw UpdateProblem(reason)
}

internal object UpdatePolicy {
    const val REPO_ID = 1502912675L
    const val MAX_APK = 256L * 1024 * 1024
    const val MAX_MANIFEST = 64 * 1024
    const val APK = "GameStudio.apk"
    const val MANIFEST = "update.json"
    private const val DAY = 86_400_000L

    fun due(enabled: Boolean, authorized: Boolean, now: Long, last: Long): Boolean =
        enabled && authorized && (last <= 0L || now < last || now - last >= DAY)

    fun showBadge(code: Long, installed: Long, skipped: Long) = code > installed && code != skipped

    fun downloadTarget(location: String): URI {
        val uri = URI(location)
        ensureUpdate(
            uri.scheme == "https" && uri.rawUserInfo == null && uri.port == -1 &&
                uri.fragment == null && uri.rawAuthority in setOf(
                    "release-assets.githubusercontent.com", "objects.githubusercontent.com",
                    "github-releases.githubusercontent.com"
                ),
            "已阻止不受信任的下载跳转"
        )
        return uri
    }

    fun verifyPayload(encoded: String, signature: String, key: PublicKey): ByteArray {
        val bytes = Base64.getDecoder().decode(encoded)
        val algorithm = when (key.algorithm) {
            "RSA" -> "SHA256withRSA"
            "EC" -> "SHA256withECDSA"
            else -> throw UpdateProblem("当前应用的签名类型不受支持")
        }
        val valid = Signature.getInstance(algorithm).run {
            initVerify(key)
            update(bytes)
            verify(Base64.getDecoder().decode(signature))
        }
        ensureUpdate(valid, "更新清单签名验证失败")
        return bytes
    }

    fun copyChecked(
        source: InputStream, destination: OutputStream?, expected: Long, sha256: String,
        progress: (Int) -> Unit = {}
    ) {
        ensureUpdate(expected in 1..MAX_APK && sha256.matches(Regex("[0-9a-f]{64}")))
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        var total = 0L
        var previous = -1
        while (true) {
            val count = source.read(buffer)
            if (count < 0) break
            total += count
            ensureUpdate(total <= expected, "安装包超过声明的大小")
            hash.update(buffer, 0, count)
            destination?.write(buffer, 0, count)
            val percent = (total * 100 / expected).toInt()
            if (percent != previous) progress(percent)
            previous = percent
        }
        ensureUpdate(total == expected, "下载不完整，请重新下载")
        val actual = hash.digest().joinToString("") { "%02x".format(it) }
        ensureUpdate(actual == sha256, "安装包摘要不匹配，已停止更新")
    }
}
