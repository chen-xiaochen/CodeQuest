package com.codequest.infra.messaging

import com.codequest.core.model.ContentFormat
import com.codequest.core.model.Difficulty
import com.codequest.core.model.PlatformId
import com.codequest.core.model.Problem
import com.codequest.core.model.ProblemDetail
import com.codequest.core.model.ProblemId
import com.codequest.infra.db.CodeQuestDatabase
import com.codequest.infra.db.ExposedProblemRepository
import com.codequest.infra.db.newTempDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [integration-ish unit] 2.2.0/2.3.0:AI 伴学两端点(config/hints 单次全量生成)——
 * 真实 ResourceHttpServer + 真实 SQLite ProblemStore + **stub chat**(零网络,
 * 断言 prompt 组装、层级切分与错误映射;模式照 ReviewApiHttpTest)。
 */
class AiTutorApiHttpTest {
    private lateinit var db: CodeQuestDatabase
    private lateinit var problems: ExposedProblemRepository
    private lateinit var server: ResourceHttpServer
    private val client = HttpClient.newHttpClient()

    /** 测试侧可变配置(模拟「改设置即刻生效」的按请求读取)。 */
    private var testConfig = AiTutorConfig(baseUrl = "", model = "", language = "java", apiKey = null)

    /** stub chat 应答(默认完整 8 层 + 特殊用例段标记;测试可改写)。 */
    private var chatAnswer: String = defaultEightLayerAnswer()

    /** stub chat 捕获(system, user),断言 prompt 组装。 */
    private var capturedSystem: String = ""
    private var capturedUser: String = ""
    private var failChat = false

    @BeforeTest
    fun setUp() {
        val handle = newTempDatabase()
        db = handle.first
        problems = ExposedProblemRepository(db)
        server =
            ResourceHttpServer(
                aiTutorApi =
                    AiTutorApi(
                        settings = { testConfig },
                        problems = { problems },
                        chat = { _, system, user ->
                            capturedSystem = system
                            capturedUser = user
                            if (failChat) error("boom: provider down") else chatAnswer
                        },
                    ),
            )
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.stop()
        db.close()
    }

    // ------------------------------------------------------------------
    // GET /api/ai/config
    // ------------------------------------------------------------------

    @Test
    fun `config reports unconfigured without model and never echoes api key`() {
        val body = getJson("/api/ai/config")

        assertFalse(body["configured"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(body.containsKey("model")) // explicitNulls=false → 缺省不出现
        assertEquals("java", body["language"]!!.jsonPrimitive.content)
        assertFalse(body.toString().contains("secret")) // 绝不回 apiKey
    }

    @Test
    fun `config reports configured with model when settings complete`() {
        testConfig = AiTutorConfig(baseUrl = "https://api.example.com", model = "deepseek-chat", language = "python3", apiKey = "secret")

        val body = getJson("/api/ai/config")

        assertTrue(body["configured"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("deepseek-chat", body["model"]!!.jsonPrimitive.content)
        assertEquals("python3", body["language"]!!.jsonPrimitive.content)
    }

    // ------------------------------------------------------------------
    // POST /api/ai/hints:错误映射
    // ------------------------------------------------------------------

    @Test
    fun `hints rejects unconfigured with ai-not-configured`() {
        val (status, body) = post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum"}""")

        assertEquals(400, status)
        assertEquals("ai-not-configured", body["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `hints rejects malformed body`() {
        configure()
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        assertEquals(400, post("/api/ai/hints", "not-json").first)
        assertEquals("bad-request", post("/api/ai/hints", "not-json").second["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `hints returns 404 problem-not-cached when statement missing`() {
        configure()

        val (status, body) = post("/api/ai/hints", """{"platform":"leetcode","remoteId":"never-opened"}""")

        assertEquals(404, status)
        assertEquals("problem-not-cached", body["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `hints maps chat failure to ai-provider-error`() {
        configure()
        failChat = true
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        val (status, body) = post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum"}""")

        assertEquals(500, status)
        assertEquals("ai-provider-error", body["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `hints maps unmarked answer to ai-provider-error`() {
        configure()
        chatAnswer = "模型忘了打标记,直接给了一坨内容"
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        val (status, body) = post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum"}""")

        assertEquals(500, status)
        assertEquals("ai-provider-error", body["error"]!!.jsonPrimitive.content)
    }

    // ------------------------------------------------------------------
    // POST /api/ai/hints:全量生成与层级切分
    // ------------------------------------------------------------------

    @Test
    fun `hints returns all layers with backend titles and assembles prompt`() {
        configure()
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        val (status, body) = post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum"}""")

        assertEquals(200, status)
        val layers = body["layers"]!!.jsonArray.toList().map { it.jsonObject }
        assertEquals(8, layers.size)
        assertEquals(1, layers[0]["stage"]!!.jsonPrimitive.content.toInt())
        assertEquals("题目类型与套路", layers[0]["title"]!!.jsonPrimitive.content) // 标题来自后端常量
        assertEquals("第 8 层内容", layers[7]["content"]!!.jsonPrimitive.content)
        assertEquals("举一反三", layers[7]["title"]!!.jsonPrimitive.content)
        // prompt 组装:题面 + 8 层任务清单 + 特殊用例要求;语言占位符替换
        assertTrue(capturedUser.contains("Two Sum"))
        assertTrue(capturedUser.contains("给定一个整数数组"))
        assertTrue(capturedUser.contains("===LAYER 1==="))
        assertTrue(capturedUser.contains("8 层逐层给出辅导内容"))
        assertTrue(capturedUser.contains("===TESTCASES==="))
        assertTrue(capturedUser.contains("用 java 语言"))
        assertTrue(capturedSystem.contains("教练"))
    }

    @Test
    fun `hints parses special test cases from TESTCASES json block`() {
        configure()
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        val body = postJson("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum"}""")

        val cases = body["testCases"]!!.jsonArray.toList().map { it.jsonObject }
        assertEquals(2, cases.size)
        assertEquals("[2,7,11,15]", cases[0]["input"]!!.jsonPrimitive.content)
        assertEquals("[0,1]", cases[0]["expected"]!!.jsonPrimitive.content)
        // 第 8 层 body 不混入用例 JSON(末层截到 TESTCASES 段)
        val layer8 = body["layers"]!!.jsonArray.toList().map { it.jsonObject }[7]
        assertFalse(layer8["content"]!!.jsonPrimitive.content.contains("TESTCASES"))
    }

    @Test
    fun `hints tolerates missing TESTCASES section with empty list`() {
        configure()
        chatAnswer = (1..8).joinToString("\n\n") { "===LAYER $it===\n第 $it 层内容" }
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        val body = postJson("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum"}""")

        // 附属能力:缺段不挂请求,testCases 空表(encodeDefaults 落 [])
        assertEquals(0, body["testCases"]!!.jsonArray.toList().size)
        assertEquals(8, body["layers"]!!.jsonArray.toList().size)
    }

    @Test
    fun `hints keeps only marked layers when model skips some`() {
        configure()
        chatAnswer = "===LAYER 1===\n类型:哈希\n\n===LAYER 4===\n伪代码略"
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        val (status, body) = post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum"}""")

        assertEquals(200, status)
        val layers = body["layers"]!!.jsonArray.toList().map { it.jsonObject }
        assertEquals(2, layers.size) // 少给少返回,如实
        assertEquals(1, layers[0]["stage"]!!.jsonPrimitive.content.toInt())
        assertEquals(4, layers[1]["stage"]!!.jsonPrimitive.content.toInt())
        assertEquals("语言无关伪代码", layers[1]["title"]!!.jsonPrimitive.content)
    }

    @Test
    fun `hints drops out of range stage markers`() {
        configure()
        chatAnswer = "===LAYER 1===\n类型\n\n===LAYER 99===\n越界层被丢弃"
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        val body = postJson("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum"}""")

        val stages = body["layers"]!!.jsonArray.toList().map { it.jsonObject["stage"]!!.jsonPrimitive.content }
        assertEquals(listOf("1"), stages)
    }

    // ------------------------------------------------------------------
    // codeReview(2.4.0,桥链路直调;四块切分与 prompt 组装)
    // ------------------------------------------------------------------

    @Test
    fun `codeReview splits four sections with backend titles and embeds code`() =
        runBlocking {
            configure()
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
            chatAnswer =
                "===SECTION 1===\n用户用哈希表存差值\n\n===SECTION 2===\n无问题\n\n===SECTION 3===\n无建议\n\n===SECTION 4===\n已是最优"

            val result =
                serverApi().codeReview("leetcode", "two-sum", "class Solution { }")

            assertEquals(4, result.sections.size)
            assertEquals("代码解读", result.sections[0].title)
            assertEquals("优化方向", result.sections[3].title)
            assertEquals("无问题", result.sections[1].content)
            assertTrue(capturedUser.contains("class Solution { }")) // 用户代码进 prompt
            assertTrue(capturedUser.contains("用户当前已写的代码"))
            assertTrue(capturedUser.contains("===SECTION 1==="))
            assertTrue(capturedSystem.contains("代码评审教练"))
        }

    @Test
    fun `codeReview throws not-configured and not-cached as tutor exception`() =
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))

            val unconfigured =
                runCatching { serverApi().codeReview("leetcode", "two-sum", "code") }
                    .exceptionOrNull() as? AiTutorException
            assertEquals("ai-not-configured", unconfigured?.code)

            configure()
            val notCached =
                runCatching { serverApi().codeReview("leetcode", "never-opened", "code") }
                    .exceptionOrNull() as? AiTutorException
            assertEquals("problem-not-cached", notCached?.code)
        }

    @Test
    fun `codeReview throws provider error when sections unmarked`() =
        runBlocking {
            configure()
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
            chatAnswer = "忘了打标记"

            val error =
                runCatching { serverApi().codeReview("leetcode", "two-sum", "code") }
                    .exceptionOrNull() as? AiTutorException
            assertEquals("ai-provider-error", error?.code)
        }

    /** 直接构造 AiTutorApi(绕过 HTTP,stub chat 同 setUp 装配)。 */
    private fun serverApi(): AiTutorApi =
        AiTutorApi(
            settings = { testConfig },
            problems = { problems },
            chat = { _, system, user ->
                capturedSystem = system
                capturedUser = user
                chatAnswer
            },
        )

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun configure() {
        testConfig = AiTutorConfig(baseUrl = "https://api.example.com", model = "test-model", language = "java", apiKey = "secret")
    }

    /** 完整 8 层 + 特殊用例段应答(stub 默认)。 */
    private fun defaultEightLayerAnswer(): String =
        (1..8).joinToString("\n\n") { "===LAYER $it===\n第 $it 层内容" } +
            "\n\n===TESTCASES===\n```json\n" +
            """{"cases":[{"input":"[2,7,11,15]","expected":"[0,1]"},{"input":"[3,3]","expected":"[0,1]"}]}""" +
            "\n```"

    private fun problem(
        id: String,
    ) = Problem(
        id = ProblemId(id),
        platformId = PlatformId("leetcode"),
        remoteId = id,
        title = "Two Sum",
        difficulty = Difficulty("easy"),
        url = "https://leetcode.com/problems/$id/",
        tags = emptyList(),
        fetchedAt = Instant.parse("2026-12-01T00:00:00Z"),
    )

    private fun detail(id: String) =
        ProblemDetail(
            problemId = ProblemId(id),
            contentMd = "给定一个整数数组,返回两数之和的下标。",
            contentFormat = ContentFormat.MARKDOWN,
        )

    private fun request(
        path: String,
        method: String,
        body: String? = null,
    ): HttpResponse<String> =
        client.send(
            HttpRequest
                .newBuilder(URI.create("http://127.0.0.1:${server.listeningPort}$path"))
                .method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    private fun post(
        path: String,
        body: String,
    ): Pair<Int, JsonObject> {
        val response = request(path, "POST", body)
        return response.statusCode() to Json.parseToJsonElement(response.body()).jsonObject
    }

    private fun postJson(
        path: String,
        body: String,
    ): JsonObject = post(path, body).second

    private fun getJson(path: String): JsonObject = request(path, "GET").let { Json.parseToJsonElement(it.body()).jsonObject }

    private val kotlinx.serialization.json.JsonElement.jsonArray: kotlinx.serialization.json.JsonArray
        get() = this as kotlinx.serialization.json.JsonArray
}
