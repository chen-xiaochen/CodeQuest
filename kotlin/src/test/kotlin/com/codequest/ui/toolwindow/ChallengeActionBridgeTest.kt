package com.codequest.ui.toolwindow

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** 测试用例/提交记录页「测试」「提交」按钮的桥命令解析(`testrun:run` / `submission:submit`)。 */
class ChallengeActionBridgeTest {
    @Test
    fun `parses test run payload with mode`() {
        assertEquals(ChallengeActionBridge.RunRequest("c-1", "cases"), parseRunRequest("""{"challengeId":"c-1","mode":"cases"}"""))
        assertEquals(ChallengeActionBridge.RunRequest("c-1", "examples"), parseRunRequest("""{"challengeId":"c-1","mode":"examples"}"""))
    }

    @Test
    fun `missing mode defaults to cases and bad payload is rejected`() {
        assertEquals(ChallengeActionBridge.RunRequest("c-1", "cases"), parseRunRequest("""{"challengeId":"c-1"}"""))
        assertNull(parseRunRequest("""{"mode":"cases"}"""))
        assertNull(parseRunRequest("""{"challengeId":"c-1","mode":"bogus"}"""))
        assertNull(parseRunRequest("not-json"))
    }
}
