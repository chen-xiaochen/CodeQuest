package com.codequest.ui.toolwindow

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [LazyJcefRouteTab] URL 构建纯函数单测(WP80)。
 *
 * 主工具窗三路由(problems/contest/stats)经 [LazyJcefRouteTab] 惰性化后不带
 * challengeId——URL 必须是干净的 `<base>/<route>/`,不得残留 `?challengeId=`
 * 空尾巴;题面窗 testcases/submissions 传实参路径的 query 追加行为不变。
 * [LazyJcefRouteTab.needsReload] 锁定 show 的免重载判定。
 */
class LazyJcefRouteTabTest {
    @Test
    fun `null challengeId 不追加 query(主窗 problems-contest-stats 三路由)`() {
        listOf("problems", "contest", "stats").forEach { route ->
            assertEquals(
                "http://127.0.0.1:8080/$route/",
                LazyJcefRouteTab.buildUrl("http://127.0.0.1:8080", route, null),
            )
        }
    }

    @Test
    fun `非空 challengeId 追加过滤参数(题面窗路径行为不变)`() {
        assertEquals(
            "http://127.0.0.1:8080/testcases/?challengeId=abc123",
            LazyJcefRouteTab.buildUrl("http://127.0.0.1:8080", "testcases", "abc123"),
        )
    }

    @Test
    fun `challengeId 特殊字符经 URL 编码`() {
        val url = LazyJcefRouteTab.buildUrl("http://127.0.0.1:8080", "submissions", "a b&c")
        assertTrue(url.endsWith("?challengeId=a+b%26c"), url)
    }

    @Test
    fun `AI 伴学 tab 用自定义 queryKey problem(2-3-0)`() {
        // problem 串 = `platform\tremoteId`,URL 编码后 tab 字符变 %09
        val url = LazyJcefRouteTab.buildUrl("http://127.0.0.1:8080", "ai-tutor", "leetcode\ttwo-sum", "problem")
        assertEquals("http://127.0.0.1:8080/ai-tutor/?problem=leetcode%09two-sum", url)
    }

    @Test
    fun `未创建时 show 需要加载`() {
        assertTrue(LazyJcefRouteTab.needsReload(created = false, current = "abc123", requested = "abc123"))
    }

    @Test
    fun `已创建且 challengeId 相同 二次 show 不重载`() {
        assertFalse(LazyJcefRouteTab.needsReload(created = true, current = "abc123", requested = "abc123"))
    }

    @Test
    fun `已创建且传 null show 不重载`() {
        assertFalse(LazyJcefRouteTab.needsReload(created = true, current = "abc123", requested = null))
    }

    @Test
    fun `已创建且 challengeId 变化 才重载`() {
        assertTrue(LazyJcefRouteTab.needsReload(created = true, current = "abc123", requested = "def456"))
        assertTrue(LazyJcefRouteTab.needsReload(created = true, current = null, requested = "abc123"))
    }
}
