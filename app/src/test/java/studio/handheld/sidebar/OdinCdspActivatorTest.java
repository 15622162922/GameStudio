package studio.handheld.sidebar;

import static org.junit.Assert.*;
import org.junit.Test;

public class OdinCdspActivatorTest {
    @Test public void resultMustCarryTheRunIdOfThisAttempt(){
        String log="2026-12-25 10:00:00 BEGIN nonce=a1b2c3d4 boot=x uid=0\n"
                +"2026-12-25 10:00:01 RESULT OK nonce=deadbeef state=running mode=666 rpcd=running\n";
        assertNull(OdinCdspActivator.parseResult(log,"a1b2c3d4"));
        assertEquals("OK",OdinCdspActivator.parseResult(log,"deadbeef"));
    }
    @Test public void failureCodeIsParsedWithMatchingRunId(){
        String log="2026-12-25 10:00:01 RESULT FAIL WRONG_KERNEL nonce=0a1b2c3d kernel=other\n";
        assertEquals("FAIL:WRONG_KERNEL",OdinCdspActivator.parseResult(log,"0a1b2c3d"));
        assertNull(OdinCdspActivator.parseResult(log,"0a1b2c3e"));
        assertNull(OdinCdspActivator.parseResult("", "0a1b2c3d"));
        assertNull(OdinCdspActivator.parseResult("RESULT OK nonce=0a1b2c3d\n", null));
    }
}
