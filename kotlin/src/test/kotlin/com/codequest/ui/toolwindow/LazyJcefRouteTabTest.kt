package com.codequest.ui.toolwindow

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [LazyJcefRouteTab] URL 构建纯函数单测(WP80)。
 *
 * 主工具窗三路由(problems/contest/stats)经 [LazyJcefRouteTab] 惰性化后不带
 * challengeId——URL 必须是干净的 `<base>/<route>/`,不得残留 `?challengeId=`
 * 空尾巴;题面窗 testcases/submissions 传实参路径的 query 追加行为不变。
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
}
