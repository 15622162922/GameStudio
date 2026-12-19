package studio.handheld.sidebar.update

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Only ciphertext and a fresh nonce leave this class. The AES key stays in Android Keystore. */
internal class UpdateToken(app: Context, namespace: String = "update_access") {
    private val prefs = app.getSharedPreferences(namespace, Context.MODE_PRIVATE)
    private val alias = "${app.packageName}.$namespace.github.release.v1"
    private val associatedData = "github:${UpdatePolicy.REPO_ID}".toByteArray()
    val configured get() = prefs.contains("ciphertext")

    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun save(value: String) {
        val token = value.trim()
        ensureUpdate(token.matches(Regex("github_pat_[A-Za-z0-9_]{20,240}")),
            "请填写 GitHub 精细化令牌（github_pat_ 开头）")
        val k = keys().getKey(alias, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, k)
        cipher.updateAAD(associatedData)
        val encrypted = cipher.iv + cipher.doFinal(token.toByteArray())
        ensureUpdate(prefs.edit().putString("ciphertext", Base64.getEncoder().encodeToString(encrypted)).commit(),
            "授权保存失败")
    }

    fun read(): String? {
        val data = prefs.getString("ciphertext", null) ?: return null
        try {
            val bytes = Base64.getDecoder().decode(data)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keys().getKey(alias, null), GCMParameterSpec(128, bytes, 0, 12))
            cipher.updateAAD(associatedData)
            return cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
        } catch (_: Exception) {
            throw UpdateProblem("无法读取本机授权，请移除后重新设置令牌")
        }
    }

    fun remove() {
        ensureUpdate(prefs.edit().clear().commit(), "未能移除本机授权")
        keys().deleteEntry(alias)
    }
}
