package com.codequest.platform

import com.codequest.platform.atcoder.AtCoderPlatform
import com.codequest.platform.codeforces.CodeForcesPlatform
import com.codequest.platform.hackerrank.HackerRankPlatform
import com.codequest.platform.leetcode.FakeOJTransport
import com.codequest.platform.leetcode.InMemoryCredentialStore
import com.codequest.platform.leetcode.LeetCodePlatform
import com.codequest.platform.leetcode.LeetCodeVariant
import com.codequest.platform.luogu.LuoguPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [unit] WP76:六平台 PlatformInfo.anonymousBrowse 声明——语义=题目列表与题面
 * 两层均匿名可取(2026-10-26 curl 实测,记录见各平台 KDoc):
 * - leetcode COM `problemsetQuestionListV2` 匿名 200(4095 题)+ `questionData` 匿名 200
 *   ——推翻 M3 checklist(2026-08-16)「COM 列表 401 需凭据」旧证:当时 V1
 *   `problemsetQuestionList` 时代,该端点现已在 COM 下线(匿名访问回 schema 错误);
 * - leetcodecn `problemsetQuestionList`/`questionData` 匿名 200;
 * - codeforces `api/problemset.problems`(11474 题)+ 题目页 HTML 匿名 200;
 * - atcoder kenkoooo `merged-problems.json`(9843 题)+ `/contests/{c}/tasks/{p}` 匿名 200;
 * - luogu C3VK 反爬握手(匿名可过)+ `problem/list`(17838 题)/`problem/P1001` 匿名 200;
 * - hackerrank `rest/contests/master/tracks/.../challenges`(442 题)+ 题目页
 *   initialData(body_html 62KB)匿名 200。
 *
 * 直构平台实例(FakeOJTransport + 内存凭据库,不走 EP 注册表、不上网络,
 * 同 PlatformTemplateStyleTest 模式)。
 */
class PlatformAnonymousBrowseTest {
    @Test
    fun `leetcode variants declare anonymous browse via variant`() {
        for (variant in LeetCodeVariant.entries) {
            assertEquals(true, variant.anonymousBrowse, variant.name)
            assertEquals(true, LeetCodePlatform(variant, FakeOJTransport(), InMemoryCredentialStore()).info.anonymousBrowse, variant.name)
        }
    }

    @Test
    fun `contest platforms declare anonymous browse`() {
        val platforms =
            mapOf(
                "codeforces" to CodeForcesPlatform(FakeOJTransport(), InMemoryCredentialStore()),
                "atcoder" to AtCoderPlatform(FakeOJTransport(), InMemoryCredentialStore()),
                "luogu" to LuoguPlatform(FakeOJTransport(), InMemoryCredentialStore()),
                "hackerrank" to HackerRankPlatform(FakeOJTransport(), InMemoryCredentialStore()),
            )
        platforms.forEach { (id, platform) ->
            assertTrue(platform.info.anonymousBrowse, "$id 应声明匿名可浏览(两层实测)")
        }
    }
}
