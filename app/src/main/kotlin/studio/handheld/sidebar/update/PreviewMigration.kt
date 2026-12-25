package studio.handheld.sidebar.update

import android.content.Context
import java.security.KeyStore

/** Drop only the updater's obsolete local credential. No network or GitHub account changes. */
internal fun retirePreviewAccess(app: Context, namespace: String = "update_access") {
    val legacy = app.getSharedPreferences(namespace, Context.MODE_PRIVATE)
    if (!legacy.contains("ciphertext") && !legacy.getBoolean("removeKey", false)) return
    if (!legacy.edit().remove("ciphertext").putBoolean("removeKey", true).commit()) return
    // Keystore can be unavailable before unlock. Leave a retry marker in that case.
    runCatching {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "${app.packageName}.$namespace.github.release.v1"
        if (keys.containsAlias(alias)) keys.deleteEntry(alias)
        legacy.edit().remove("removeKey").apply()
    }
}
