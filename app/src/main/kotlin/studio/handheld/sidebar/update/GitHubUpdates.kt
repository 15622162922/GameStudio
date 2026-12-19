package studio.handheld.sidebar.update

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal data class Asset(val id: Long, val size: Long)
internal data class Release(val tag: String, val manifest: Asset, val apk: Asset)

// Only the API receives credentials. A redirect always uses a new, anonymous connection.
internal class GitHubUpdates(
    private val channel: Channel,
    token: String?,
    private val open: (URI) -> HttpsURLConnection = { it.toURL().openConnection() as HttpsURLConnection }
) {
    private val authorization = channel.authorization(token)
    private val base = "https://api.github.com/repositories/${UpdatePolicy.REPO_ID}"

    private suspend fun <T> request(path: String, binary: Boolean, read: (InputStream) -> T): T {
        var target = URI(base + path)
        repeat(4) { hop ->
            currentCoroutineContext().ensureActive()
            val connection = open(target)
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 12_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("User-Agent", "GameStudio-Android")
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("Accept", if (binary) "application/octet-stream" else "application/vnd.github+json")
                if (hop == 0 && authorization != null) {
                    connection.setRequestProperty("Authorization", authorization)
                }
                when (connection.responseCode) {
                    200 -> return connection.inputStream.use(read)
                    301, 302, 303, 307, 308 -> {
                        ensureUpdate(binary, "仓库地址已变化，请联系维护者")
                        target = UpdatePolicy.downloadTarget(connection.getHeaderField("Location").orEmpty())
                    }
                    401 -> throw UpdateProblem("令牌无效或已过期，请重新授权")
                    403, 429 -> throw UpdateProblem("访问受限，请检查读取权限或稍后重试")
                    404 -> throw UpdateProblem(when {
                        path == "/releases/latest" -> "仓库可访问，暂时没有可用的正式 Release"
                        binary -> "更新附件已移除，请重新检查"
                        channel == Channel.PRIVATE -> "无法访问私有仓库，请检查令牌的仓库范围和内容读取权限"
                        else -> "仓库暂未公开或不可用，请检查渠道设置"
                    })
                    else -> throw UpdateProblem("GitHub 请求失败，请稍后重试")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw UpdateProblem("下载跳转次数超限")
    }

    private suspend fun json(path: String) = request(path, false) {
        JSONObject(it.bounded(1024 * 1024).toString(Charsets.UTF_8))
    }

    suspend fun latest(): Release {
        val repository = json("")
        ensureUpdate(repository.getLong("id") == UpdatePolicy.REPO_ID, "仓库身份不匹配")
        val data = json("/releases/latest")
        ensureUpdate(!data.getBoolean("draft") && !data.getBoolean("prerelease"))
        val files = data.getJSONArray("assets")
        fun asset(name: String, limit: Long): Asset {
            val file = (0 until files.length()).map { files.getJSONObject(it) }
                .singleOrNull { it.getString("name") == name }
                ?: throw UpdateProblem("发布缺少唯一的 $name 附件")
            val asset = Asset(file.getLong("id"), file.getLong("size"))
            ensureUpdate(file.getString("state") == "uploaded" && asset.id > 0 && asset.size in 1..limit)
            return asset
        }
        return Release(
            data.getString("tag_name"),
            asset(UpdatePolicy.MANIFEST, UpdatePolicy.MAX_MANIFEST.toLong()),
            asset(UpdatePolicy.APK, UpdatePolicy.MAX_APK)
        )
    }

    suspend fun manifest(release: Release) = asset(release.manifest) { stream ->
        stream.bounded(UpdatePolicy.MAX_MANIFEST).also {
            ensureUpdate(it.size.toLong() == release.manifest.size, "清单下载不完整")
        }
    }

    suspend fun <T> asset(asset: Asset, read: (InputStream) -> T): T =
        request("/releases/assets/${asset.id}", true, read)

    private fun InputStream.bounded(limit: Int): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = read(buffer)
            if (count < 0) return result.toByteArray()
            ensureUpdate(result.size() + count <= limit, "更新响应过大")
            result.write(buffer, 0, count)
        }
    }
}
