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

    @Test fun publicUpdaterNeedsNoAccount() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val state = UpdateController.get(ui.activity)
        val initial = state.automatic
        ui.onNodeWithText("公开发行版").assertIsDisplayed()
        ui.onNodeWithText("设置令牌").assertDoesNotExist()
        ui.onNodeWithTag("检查更新").assertIsEnabled()
        ui.onNodeWithTag("自动检查").performClick()
        try {
            ui.runOnIdle { assertEquals(!initial, state.automatic) }
        } finally {
            ui.runOnIdle { state.setAutomaticCheck(initial) }
        }
    }

    @Test fun obsoleteCredentialIsRetiredWithoutReadingIt() {
        val app = ui.activity.applicationContext
        val name = "fixture_vault"
        val prefs = app.getSharedPreferences(name, android.content.Context.MODE_PRIVATE)
        prefs.edit().putString("ciphertext", "unreadable").putBoolean("unrelated", true).commit()
        try {
            repeat(2) { retirePreviewAccess(app, name) }
            assertFalse(prefs.contains("ciphertext"))
            assertFalse(prefs.contains("removeKey"))
            assertTrue(prefs.getBoolean("unrelated", false))
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
