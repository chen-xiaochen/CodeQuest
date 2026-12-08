package com.codequest.ui.toolwindow

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * urlWithTheme 拼接形态锁定(JBColor.isBright 的值随测试环境 LAF 变化,
 * 故只断「补 ? 或 &」与 theme= 前缀,不断 light/dark 字面值)。
 */
class JcefToolWindowSupportTest {
    @Test
    fun `裸 URL 补问号拼 theme 参数`() {
        val url = JcefToolWindowSupport.urlWithTheme("http://127.0.0.1:2304/problems/")
        assertTrue(url.startsWith("http://127.0.0.1:2304/problems/?theme="), url)
    }

    @Test
    fun `已有 query 补合取符拼 theme 参数`() {
        val url =
            JcefToolWindowSupport.urlWithTheme("http://127.0.0.1:2304/problem-view/?platform=leetcode&remoteId=two-sum")
        assertTrue(url.contains("&theme="), url)
    }
}
