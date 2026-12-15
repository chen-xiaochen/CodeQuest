package com.codequest.ui.toolwindow

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 完成事件导航守卫纯函数单测(2.4.1):他题迟到完成不导航,同题/未知按原行为导航。 */
class ProblemViewTabNavigatorGuardTest {
    @Test
    fun `same challenge navigates as before`() {
        assertTrue(shouldNavigateCompletion(requested = "a", current = "a"))
    }

    @Test
    fun `other challenge completion is suppressed`() {
        assertFalse(shouldNavigateCompletion(requested = "old-problem", current = "next-problem"))
    }

    @Test
    fun `unknown side keeps legacy navigation`() {
        assertTrue(shouldNavigateCompletion(requested = null, current = "a")) // 事件无挑战概念
        assertTrue(shouldNavigateCompletion(requested = "a", current = null)) // 尚未开刷过
        assertTrue(shouldNavigateCompletion(requested = null, current = null))
    }
}
