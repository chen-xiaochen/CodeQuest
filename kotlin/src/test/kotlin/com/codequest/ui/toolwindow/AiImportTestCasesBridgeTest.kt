package com.codequest.ui.toolwindow

import com.codequest.core.model.Challenge
import com.codequest.core.model.ChallengeId
import com.codequest.core.model.Problem
import com.codequest.core.model.ProblemId
import com.codequest.infra.messaging.AiCodeReviewResultDto
import com.codequest.infra.messaging.AiCodeSectionDto
import com.codequest.infra.messaging.AiTutorException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * AI 特殊用例导入桥纯函数单测(2.3.0):payload 解析协议 + 导入逻辑核
 * (查题 → 查挑战 → 逐条落库;无题/无挑战错误路径),零 IDE 依赖。
 */
class AiImportTestCasesBridgeTest {
    private val request =
        AiImportTestCasesRequest(
            platform = "leetcode",
            remoteId = "two-sum",
            cases = listOf(AiImportCase("[2,7]", "[0,1]"), AiImportCase("[3,3]", "[0,1]")),
        )

    @Test
    fun `payload parses platform remoteId and cases`() {
        val payload = """{"platform":"leetcode","remoteId":"two-sum","cases":[{"input":"a","expected":"1"},{"input":"b"}]}"""
        val parsed = parseAiImportTestCasesPayload(payload)

        assertEquals("leetcode", parsed?.platform)
        assertEquals("two-sum", parsed?.remoteId)
        assertEquals(listOf(AiImportCase("a", "1"), AiImportCase("b", "")), parsed?.cases)
    }

    @Test
    fun `payload rejects missing fields and empty cases and bad json`() {
        assertNull(parseAiImportTestCasesPayload("not-json"))
        assertNull(parseAiImportTestCasesPayload("""{"platform":"","remoteId":"x","cases":[{"input":"a"}]}"""))
        assertNull(parseAiImportTestCasesPayload("""{"platform":"leetcode","remoteId":"two-sum","cases":[]}"""))
        // input 缺失的用例条目 → 整包拒(malformed 保护)
        assertNull(parseAiImportTestCasesPayload("""{"platform":"leetcode","remoteId":"two-sum","cases":[{"expected":"1"}]}"""))
    }

    @Test
    fun `import saves all cases to first challenge of the problem`() =
        runBlocking {
            val problem = Problem(id = ProblemId("p-1"), platformId = com.codequest.core.model.PlatformId("leetcode"), remoteId = "two-sum", title = "Two Sum", difficulty = com.codequest.core.model.Difficulty("easy"), url = "u", tags = emptyList(), fetchedAt = java.time.Instant.parse("2026-12-01T00:00:00Z"))
            val challenge = Challenge(ChallengeId("c-1"), ProblemId("p-1"), "Two Sum", java.time.Instant.parse("2026-12-01T00:00:00Z"))
            val saved = mutableListOf<Pair<ChallengeId, Pair<String, String>>>()

            val result =
                performImportAiTestCases(
                    request = request,
                    findProblem = { platformId, remoteId ->
                        if (platformId.value == "leetcode" && remoteId == "two-sum") problem else null
                    },
                    findChallenges = { problemId -> if (problemId.value == "p-1") listOf(challenge) else emptyList() },
                    saveTestCase = { challengeId, input, expected -> saved.add(challengeId to (input to expected)) },
                )

            assertTrue(result.ok)
            assertEquals(2, result.count)
            assertNull(result.error)
            assertEquals(
                listOf(
                    ChallengeId("c-1") to ("[2,7]" to "[0,1]"),
                    ChallengeId("c-1") to ("[3,3]" to "[0,1]"),
                ),
                saved,
            )
        }

    @Test
    fun `import fails with guidance when problem missing or challenge missing`() =
        runBlocking {
            val problemMissing =
                performImportAiTestCases(
                    request = request,
                    findProblem = { _, _ -> null },
                    findChallenges = { emptyList<com.codequest.core.model.Challenge>() },
                    saveTestCase = { _, _, _ -> Unit },
                )
            assertFalse(problemMissing.ok)
            assertTrue(problemMissing.error!!.contains("题面"))

            val problem = Problem(id = ProblemId("p-1"), platformId = com.codequest.core.model.PlatformId("leetcode"), remoteId = "two-sum", title = "Two Sum", difficulty = com.codequest.core.model.Difficulty("easy"), url = "u", tags = emptyList(), fetchedAt = java.time.Instant.parse("2026-12-01T00:00:00Z"))
            val challengeMissing =
                performImportAiTestCases(
                    request = request,
                    findProblem = { _, _ -> problem },
                    findChallenges = { emptyList<com.codequest.core.model.Challenge>() },
                    saveTestCase = { _, _, _ -> Unit },
                )
            assertFalse(challengeMissing.ok)
            assertTrue(challengeMissing.error!!.contains("开刷"))
        }

    // ------------------------------------------------------------------
    // 2.4.0:代码诊断逻辑核
    // ------------------------------------------------------------------

    @Test
    fun `code review passes read code to review and returns sections`() =
        runBlocking {
            val received = mutableListOf<String>()
            val result =
                performCodeReview(
                    readCode = { "class Solution { }" },
                    review = { code ->
                        received.add(code)
                        AiCodeReviewResultDto(
                            listOf(
                                AiCodeSectionDto(1, "代码解读", "解读"),
                                AiCodeSectionDto(2, "问题诊断", "无问题"),
                            ),
                        )
                    },
                )

            assertTrue(result.ok)
            assertEquals(listOf("class Solution { }"), received)
            assertEquals(2, result.sections.size)
            assertNull(result.error)
        }

    @Test
    fun `code review guides to start coding when no code`() =
        runBlocking {
            val result =
                performCodeReview(
                    readCode = { null },
                    review = { AiCodeReviewResultDto(emptyList()) },
                )

            assertFalse(result.ok)
            assertTrue(result.error!!.contains("开刷"))
        }

    @Test
    fun `code review maps tutor exception message to error`() =
        runBlocking {
            val result =
                performCodeReview(
                    readCode = { "code" },
                    review = { throw AiTutorException("ai-provider-error", "AI 服务调用失败") },
                )

            assertFalse(result.ok)
            assertEquals("AI 服务调用失败", result.error)
        }
}
