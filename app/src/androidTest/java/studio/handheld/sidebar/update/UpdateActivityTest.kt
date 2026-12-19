package studio.handheld.sidebar.update

import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class UpdateActivityTest {
    @get:Rule val ui = createAndroidComposeRule<UpdateActivity>()

    @Test fun switchChannelsWithoutCallingGitHubOrUsingALiveToken() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val state = UpdateController.get(ui.activity)
        assumeTrue(!state.authorized && !state.busy && !state.ready && state.channel == Channel.PRIVATE)
        val initial = state.automatic
        ui.onNodeWithText("检查更新").assertIsNotEnabled()
        ui.onNodeWithTag("自动检查").performClick()
        ui.runOnIdle { assertEquals(!initial, state.automatic) }
        ui.onNodeWithTag("自动检查").performClick()
        ui.onNodeWithTag("渠道public").performClick()
        ui.onNodeWithText("匿名访问").assertExists()
        ui.onNodeWithText("检查更新").assertIsEnabled()
        ui.onNodeWithTag("渠道private").performClick()
        ui.onNodeWithText("设置令牌").performClick()
        ui.onNodeWithTag("更新令牌").performTextInput("not-a-token")
        ui.onNodeWithText("加密保存").performClick()
        ui.waitUntil(5000) { !state.busy }
        ui.onNodeWithText("检查更新").assertIsNotEnabled()
        ui.runOnIdle { assertFalse(state.authorized) }
    }

    @Test fun credentialRoundTripIsEncryptedAndRevocable() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val context = ui.activity.applicationContext
        val vault = UpdateToken(context, "fixture_vault")
        val fake = "github_pat_" + "test_value".repeat(4)
        val prefs = context.getSharedPreferences("fixture_vault", 0)
        try {
            vault.save(fake)
            assertEquals(fake, vault.read())
            val first = prefs.getString("ciphertext", null)
            assertNotNull(first)
            assertFalse(prefs.all.values.any { it.toString().contains(fake) })
            vault.save(fake)
            assertNotEquals(first, prefs.getString("ciphertext", null))
        } finally {
            vault.remove()
        }
        assertNull(vault.read())
        assertFalse(vault.configured)
    }
}
