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
 * [integration-ish unit] 2.2.0:AI 伴学两端点(config/hints)——真实 ResourceHttpServer +
 * 真实 SQLite ProblemStore + **stub chat**(零网络,断言 prompt 组装与错误映射;
 * 模式照 ReviewApiHttpTest)。
 */
class AiTutorApiHttpTest {
    private lateinit var db: CodeQuestDatabase
    private lateinit var problems: ExposedProblemRepository
    private lateinit var server: ResourceHttpServer
    private val client = HttpClient.newHttpClient()

    /** 测试侧可变配置(模拟「改设置即刻生效」的按请求读取)。 */
    private var testConfig = AiTutorConfig(baseUrl = "", model = "", language = "java", apiKey = null)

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
                            if (failChat) throw IllegalStateException("boom: provider down")
                            "stub answer"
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
        val (status, body) = post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum","stage":1}""")

        assertEquals(400, status)
        assertEquals("ai-not-configured", body["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `hints rejects stage out of range and malformed body`() {
        configure()
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        assertEquals(400, post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum","stage":0}""").first)
        assertEquals(400, post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum","stage":6}""").first)
        assertEquals(400, post("/api/ai/hints", "not-json").first)
        assertEquals("bad-request", post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum","stage":9}""").second["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `hints returns 404 problem-not-cached when statement missing`() {
        configure()

        val (status, body) = post("/api/ai/hints", """{"platform":"leetcode","remoteId":"never-opened","stage":1}""")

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

        val (status, body) = post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum","stage":1}""")

        assertEquals(500, status)
        assertEquals("ai-provider-error", body["error"]!!.jsonPrimitive.content)
    }

    // ------------------------------------------------------------------
    // POST /api/ai/hints:正常路径与 prompt 组装
    // ------------------------------------------------------------------

    @Test
    fun `hints stage one assembles statement and stage instruction into prompt`() {
        configure()
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        val (status, body) = post("/api/ai/hints", """{"platform":"leetcode","remoteId":"two-sum","stage":1}""")

        assertEquals(200, status)
        assertEquals(1, body["stage"]!!.jsonPrimitive.content.toInt())
        assertEquals("题目类型与思路", body["title"]!!.jsonPrimitive.content)
        assertEquals("stub answer", body["content"]!!.jsonPrimitive.content)
        // prompt 组装:题面 + 层指令 + 禁剧透人设;history 为空不出现「之前已给出的提示」
        assertTrue(capturedUser.contains("Two Sum"))
        assertTrue(capturedUser.contains("给定一个整数数组"))
        assertTrue(capturedUser.contains("本次任务:给出第 1 层"))
        assertFalse(capturedUser.contains("之前已给出的提示"))
        assertTrue(capturedSystem.contains("教练"))
    }

    @Test
    fun `hints later stage embeds history and language into prompt`() {
        configure()
        testConfig = testConfig.copy(language = "go")
        runBlocking {
            problems.save(problem("two-sum"))
            problems.saveDetail(detail("two-sum"))
        }

        val body =
            """{"platform":"leetcode","remoteId":"two-sum","stage":3,""" +
                """"history":[{"stage":1,"content":"方向:哈希表一次遍历"},{"stage":2,"content":"伪代码:map 保存差值"}]}"""

        val (status, response) = post("/api/ai/hints", body)

        assertEquals(200, status)
        assertEquals("参考实现", response["title"]!!.jsonPrimitive.content)
        assertTrue(capturedUser.contains("之前已给出的提示"))
        assertTrue(capturedUser.contains("方向:哈希表一次遍历"))
        assertTrue(capturedUser.contains("伪代码:map 保存差值"))
        // 语言占位符替换 + history 按层排序
        assertTrue(capturedUser.contains("用 go 语言"))
        assertTrue(capturedUser.indexOf("第 1 层") < capturedUser.indexOf("第 2 层"))
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private fun configure() {
        testConfig = AiTutorConfig(baseUrl = "https://api.example.com", model = "test-model", language = "java", apiKey = "secret")
    }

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

    private fun getJson(path: String): JsonObject = request(path, "GET").let { Json.parseToJsonElement(it.body()).jsonObject }
}
