package studio.handheld.sidebar.console

import org.junit.Assert.*
import org.junit.Test

class AccessPolicyTest {
    @Test fun permissionIsNotALiveConnection() {
        assertEquals(AccessState.OFF,AccessPolicy.state(false,false))
        assertEquals(AccessState.DISCONNECTED,AccessPolicy.state(true,false))
        assertEquals(AccessState.CONNECTED,AccessPolicy.state(true,true))
        assertEquals(AccessState.CONNECTED,AccessPolicy.state(false,true))
    }

    @Test fun onlyLauncherOffersSetupAndSkipIsRespected() {
        for(state in AccessState.values()) {
            assertEquals(AccessPrompt.NONE,AccessPolicy.prompt(false,false,false,state))
            assertEquals(AccessPrompt.NONE,AccessPolicy.prompt(false,true,true,state))
            assertEquals(AccessPrompt.NONE,AccessPolicy.prompt(true,true,false,state))
        }
        assertEquals(AccessPrompt.INTRO,AccessPolicy.prompt(true,false,false,AccessState.OFF))
        assertEquals(AccessPrompt.NONE,AccessPolicy.prompt(true,false,false,AccessState.CONNECTED))
    }

    @Test fun lostServiceOffersRecoveryOnceUntilReconnected() {
        for(state in listOf(AccessState.OFF,AccessState.DISCONNECTED))
            assertEquals(AccessPrompt.REPAIR,AccessPolicy.prompt(true,true,true,state))
        assertEquals(AccessPrompt.NONE,AccessPolicy.prompt(true,true,true,AccessState.CONNECTED))
    }

    @Test fun notificationsDoNotLoopAfterDenial() {
        assertFalse(AccessPolicy.askForNotifications(32,false,false,false))
        assertTrue(AccessPolicy.askForNotifications(33,false,false,false))
        assertFalse(AccessPolicy.askForNotifications(35,true,false,false))
        assertTrue(AccessPolicy.askForNotifications(35,false,true,true))
        assertFalse(AccessPolicy.askForNotifications(35,false,true,false))
    }
}
