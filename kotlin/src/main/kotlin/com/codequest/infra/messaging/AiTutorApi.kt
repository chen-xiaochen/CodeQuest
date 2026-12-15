package com.codequest.infra.messaging

import com.codequest.core.model.PlatformId
import com.codequest.infra.db.ProblemStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.logging.Logger

/**
 * AI 伴学端点(2.2.0;2.3.0 改单次全量):**一次请求生成全部 8 层提示**
 * (类型套路 → 思考方向 → 知识点 → 伪代码 → 参考实现 → 可优化点 → 优化代码 →
 * 举一反三),前端逐层展开当实力刻度(点开层数越少 = 独立解出能力越强)。
 *
 * - `GET /api/ai/config`:入口态探测(configured/model/language;**不回 apiKey**)
 * - `POST /api/ai/hints`:body `{platform, remoteId}`;题面取**本地缓存**
 *   ([ProblemStore.findDetail],缓存 miss 如实 404 引导先加载题面);模型按
 *   `===LAYER n===` 标记输出全部层,后端 [parseLayers] 切分,标题用后端常量表。
 *
 * 形态照 [ReviewApi]:无状态,配置/存储/chat 均构造注入按请求解析(切库/改设置
 * 即时生效);LLM 调用注入为挂起 lambda,单测零网络。
 */
class AiTutorApi(
    /** 按请求读取配置快照(设置改动即刻生效,无需重启)。 */
    private val settings: () -> AiTutorConfig,
    /** 按请求解析的题目存储(题面来自本地缓存)。 */
    private val problems: suspend () -> ProblemStore,
    /** chat 调用:参数 (config, system, user) → 模型应答 markdown 文本;真实实现见 [openAiCompatibleChat],测试注入 stub。 */
    private val chat: suspend (AiTutorConfig, String, String) -> String,
) {
    /** `GET /api/ai/config`:configured = baseUrl/model/apiKey 三者齐备。 */
    suspend fun config(): ProblemApiResponse {
        val current = settings()
        return ok(
            AiConfigResponseDto(
                configured = current.configured,
                model = current.model.takeIf { it.isNotBlank() },
                language = current.language,
            ),
        )
    }

    /** `POST /api/ai/hints`:单次生成全部层级。 */
    suspend fun hints(body: String): ProblemApiResponse {
        val request =
            try {
                JSON.decodeFromString<AiHintsRequestDto>(body)
            } catch (error: SerializationException) {
                return badRequest("malformed request body")
            }
        val current = settings()
        if (!current.configured) {
            return errorResponse(
                STATUS_BAD_REQUEST,
                AiErrorResponseDto(CODE_NOT_CONFIGURED, "AI 伴学未配置:请在设置中填写 API 地址、模型与 API Key"),
            )
        }
        val problem = problems().findByRemoteId(PlatformId(request.platform), request.remoteId)
        val detail = problem?.let { problems().findDetail(it.id) }
        if (problem == null || detail == null) {
            return errorResponse(
                STATUS_NOT_FOUND,
                AiErrorResponseDto(CODE_NOT_CACHED, "本地暂无该题题面缓存:先打开题面加载后再使用 AI 伴学"),
            )
        }
        val answer =
            try {
                chat(
                    current,
                    SYSTEM_PROMPT,
                    buildUserPrompt(problem.title, detail.contentMd, detail.contentFormat.name, current.language),
                )
            } catch (error: Exception) {
                LOGGER.warning("AI chat failed: $error")
                return errorResponse(
                    STATUS_INTERNAL_ERROR,
                    AiErrorResponseDto(CODE_PROVIDER_ERROR, error.message ?: "AI 服务调用失败"),
                )
            }
        val layers = parseLayers(answer)
        if (layers.isEmpty()) {
            return errorResponse(
                STATUS_INTERNAL_ERROR,
                AiErrorResponseDto(CODE_PROVIDER_ERROR, "AI 应答缺少层级标记(===LAYER n===),无法切分"),
            )
        }
        val testCases = parseTestCases(answer)
        return ok(AiLayersResponseDto(layers, testCases))
    }

    /**
     * 代码诊断(2.4.0,桥链路调用——代码由 IDE 侧现读,不经 HTTP):基于用户已写代码
     * 生成四块针对性提示(解读/诊断/建议/优化)。错误码语义同 [hints]。
     */
    suspend fun codeReview(
        platform: String,
        remoteId: String,
        code: String,
    ): AiCodeReviewResultDto =
        reviewGuard(
            guard = {
                val current = settings()
                if (!current.configured) {
                    throw AiTutorException(CODE_NOT_CONFIGURED, "AI 伴学未配置:请在设置中填写 API 地址、模型与 API Key")
                }
                val problem = problems().findByRemoteId(PlatformId(platform), remoteId)
                val detail = problem?.let { problems().findDetail(it.id) }
                if (problem == null || detail == null) {
                    throw AiTutorException(CODE_NOT_CACHED, "本地暂无该题题面缓存:先打开题面加载后再使用 AI 伴学")
                }
                AiCodeReviewInputs(problem.title, detail.contentMd, code, current)
            },
            block = { inputs ->
                val answer = chat(inputs.config, CODE_REVIEW_SYSTEM_PROMPT, buildCodeReviewPrompt(inputs))
                val sections = parseSections(answer)
                if (sections.isEmpty()) {
                    throw AiTutorException(CODE_PROVIDER_ERROR, "AI 应答缺少区块标记(===SECTION n===),无法切分")
                }
                AiCodeReviewResultDto(sections)
            },
        )

    /** 诊断前置(未配置/未缓存检查,suspend——内部查库)与主体分两层;chat 异常统一映射。 */
    private suspend fun <T> reviewGuard(
        guard: suspend () -> T,
        block: suspend (T) -> AiCodeReviewResultDto,
    ): AiCodeReviewResultDto =
        try {
            block(guard())
        } catch (error: Exception) {
            LOGGER.warning("AI code review failed: $error")
            throw error as? AiTutorException ?: AiTutorException(CODE_PROVIDER_ERROR, error.message ?: "AI 服务调用失败")
        }

    /** 代码诊断用户消息:题面(截断)+ 用户代码(截断)+ 四块任务指令。 */
    private fun buildCodeReviewPrompt(inputs: AiCodeReviewInputs): String =
        buildString {
            appendLine("# 题目:${inputs.title}")
            appendLine()
            appendLine("题面原文:")
            appendLine(inputs.content.take(MAX_CONTENT_CHARS))
            appendLine()
            appendLine("# 用户当前已写的代码(可能未完成,可能有 bug——这正是要诊断的):")
            appendLine("```${inputs.config.language}")
            appendLine(inputs.code.take(MAX_CODE_CHARS))
            appendLine("```")
            appendLine()
            appendLine("# 本次任务:按下列 4 块依次输出,每块以单独一行「===SECTION 块号===」开头(1 到 4),不可跳块、不可合并块")
            appendLine("- ===SECTION 1=== 代码解读:用户代码当前实现了什么、思路是什么(中性描述,不评判)")
            appendLine("- ===SECTION 2=== 问题诊断:指出 bug、边界遗漏、复杂度问题、可读性问题;没有问题就明说,不要硬找")
            appendLine("- ===SECTION 3=== 修改建议:针对诊断逐条给修改方向与关键代码片段(只给片段,不重写整个文件)")
            appendLine("- ===SECTION 4=== 优化方向:更优算法/数据结构思路(若已有更优解,点出差距在哪)")
        }

    /** 拼用户消息:题面(截断防超长)+ 全量分层任务指令。 */
    private fun buildUserPrompt(
        title: String,
        content: String,
        contentFormat: String,
        language: String,
    ): String =
        buildString {
            appendLine("# 题目:$title")
            appendLine()
            appendLine("题面原文(格式:$contentFormat):")
            appendLine(content.take(MAX_CONTENT_CHARS))
            appendLine()
            appendLine("# 本次任务:按下列 8 层逐层给出辅导内容,每层以单独一行「===LAYER 层号===」开头(如 ===LAYER 1===),层号 1 到 8 依次输出,不可跳层、不可合并层")
            AiTutorStages.TITLES.forEachIndexed { index, stageTitle ->
                appendLine("- ===LAYER ${index + 1}=== $stageTitle:${checkNotNull(AiTutorStages.instruction(index + 1, language))}")
            }
            appendLine()
            appendLine("# 最后:以单独一行「===TESTCASES===」开头,给出 5~10 个特殊测试用例")
            appendLine("(覆盖云端样例未覆盖的边界:极值/空输入/重复/溢出陷阱等)")
            appendLine("用一个 ```json 围栏块输出,格式 {\"cases\":[{\"input\":\"输入串\",\"expected\":\"期望输出串\"}]}")
            appendLine("input 为程序 stdin 喂入的完整输入,expected 为完整期望输出")
        }

    /** 切分模型应答:按 `===LAYER n===` 标记提取各层;无标记/编号越界该层丢弃。 */
    private fun parseLayers(answer: String): List<AiLayerDto> {
        val marker =
            Regex("""^\s*===LAYER\s+(\d+)===\s*$""", RegexOption.MULTILINE)
        val matches = marker.findAll(answer).toList()
        return matches.mapIndexedNotNull { index, match ->
            val stage = match.groupValues[1].toIntOrNull() ?: return@mapIndexedNotNull null
            val title = AiTutorStages.title(stage) ?: return@mapIndexedNotNull null
            val next = matches.getOrNull(index + 1)
            // 末层截到 TESTCASES 段(有)或文末,防把用例 JSON 混进第 8 层
            val end = next?.range?.first ?: (TESTCASES_SECTION.find(answer)?.range?.first ?: answer.length)
            val body = answer.substring(match.range.last + 1, end).trim()
            if (body.isEmpty()) null else AiLayerDto(stage, title, body)
        }
    }

    /** 提取特殊测试用例(===TESTCASES=== 后的首个 ```json 块);附属能力,解析失败回空表。 */
    private fun parseTestCases(answer: String): List<AiTestCaseDto> =
        runCatching {
            val section = TESTCASES_SECTION.findAll(answer).firstOrNull() ?: return emptyList()
            val after = answer.substring(section.range.last + 1)
            val json = JSON_BLOCK.find(after)?.groupValues?.get(1) ?: return emptyList()
            JSON
                .decodeFromString<AiTestCasesAnswerDto>(json)
                .cases
                .filter { it.input.isNotBlank() }
                .take(MAX_TEST_CASES)
        }.getOrDefault(emptyList())

    /** 切分代码诊断应答:===SECTION n=== 标记(1..4);照 [parseLayers] 容错语义。 */
    private fun parseSections(answer: String): List<AiCodeSectionDto> {
        val marker = Regex("""^\s*===SECTION\s+(\d+)===\s*$""", RegexOption.MULTILINE)
        val matches = marker.findAll(answer).toList()
        return matches.mapIndexedNotNull { index, match ->
            val stage = match.groupValues[1].toIntOrNull() ?: return@mapIndexedNotNull null
            val title = AiCodeReviewStages.title(stage) ?: return@mapIndexedNotNull null
            val next = matches.getOrNull(index + 1)
            val body = answer.substring(match.range.last + 1, next?.range?.first ?: answer.length).trim()
            if (body.isEmpty()) null else AiCodeSectionDto(stage, title, body)
        }
    }

    private fun ok(dto: Any): ProblemApiResponse = ProblemApiResponse(STATUS_OK, JSON.encodeDto(dto))

    private fun badRequest(message: String): ProblemApiResponse =
        errorResponse(STATUS_BAD_REQUEST, AiErrorResponseDto(CODE_BAD_REQUEST, message))

    private fun errorResponse(
        status: Int,
        dto: AiErrorResponseDto,
    ): ProblemApiResponse = ProblemApiResponse(status, JSON.encodeDto(dto))

    private fun Json.encodeDto(dto: Any): String =
        when (dto) {
            is AiConfigResponseDto -> encodeToString(AiConfigResponseDto.serializer(), dto)
            is AiLayersResponseDto -> encodeToString(AiLayersResponseDto.serializer(), dto)
            is AiErrorResponseDto -> encodeToString(AiErrorResponseDto.serializer(), dto)
            else -> throw IllegalArgumentException("unsupported dto: $dto")
        }

    private companion object {
        /** explicitNulls=false:config 未配置时 model 缺省不出现(前端判空简单,同 ReviewApi)。 */
        val JSON =
            Json {
                encodeDefaults = true
                explicitNulls = false
            }

        /** 题面截断上限(字符):LC 中长题面 HTML 形态 ~1 万字符,30k 足以覆盖并留裕量。 */
        const val MAX_CONTENT_CHARS = 30_000

        /** 特殊用例上限(prompt 要求 5~10,解析侧再钳制防模型刷量)。 */
        const val MAX_TEST_CASES = 10

        /** 用户代码截断上限(字符):诊断输入 20k 足覆盖刷题入口文件。 */
        const val MAX_CODE_CHARS = 20_000

        /** `===TESTCASES===` 段标记(模型输出协议,切分依赖)。 */
        val TESTCASES_SECTION = Regex("""^\s*===TESTCASES===\s*$""", RegexOption.MULTILINE)

        /** TESTCASES 段内首个 ```json 围栏块。 */
        val JSON_BLOCK = Regex("""```json\s*(.*?)```""", RegexOption.DOT_MATCHES_ALL)

        const val STATUS_OK = 200
        const val STATUS_BAD_REQUEST = 400
        const val STATUS_NOT_FOUND = 404
        const val STATUS_INTERNAL_ERROR = 500

        const val CODE_BAD_REQUEST = "bad-request"
        const val CODE_NOT_CONFIGURED = "ai-not-configured"
        const val CODE_NOT_CACHED = "problem-not-cached"
        const val CODE_PROVIDER_ERROR = "ai-provider-error"

        val LOGGER = Logger.getLogger(AiTutorApi::class.java.name)
    }
}

/** AI 伴学配置快照(2.2.0;按请求组装,不缓存)。 */
data class AiTutorConfig(
    val baseUrl: String,
    val model: String,
    val language: String,
    val apiKey: String?,
) {
    /** 三项齐备才算已配置(apiKey 在 PasswordSafe,缺任一回未配置引导)。 */
    val configured: Boolean
        get() = apiKey?.isNotBlank() == true && baseUrl.isNotBlank() && model.isNotBlank()
}

/** AI 伴学业务错误(2.4.0 codeReview 桥链路:错误码 + 用户可读文案,无 HTTP 语境)。 */
class AiTutorException(
    val code: String,
    message: String,
) : IllegalStateException(message)

/** codeReview 的前置检查产物(prompt 组装输入)。 */
private data class AiCodeReviewInputs(
    val title: String,
    val content: String,
    val code: String,
    val config: AiTutorConfig,
)

/** 代码诊断四块标题(2.4.0;模型只给块号,标题由后端常量下发)。 */
internal object AiCodeReviewStages {
    val TITLES =
        listOf(
            "代码解读",
            "问题诊断",
            "修改建议",
            "优化方向",
        )

    /** 块标题;越界返回 null(该块丢弃)。 */
    fun title(stage: Int): String? = TITLES.getOrNull(stage - 1)
}

/** 代码评审教练人设(2.4.0):诊断用户已写代码,给方向不代写完整文件。 */
private const val CODE_REVIEW_SYSTEM_PROMPT =
    """你是一位算法题代码评审教练,正在评审用户为当前题目写下的代码,回答遵守:
- 使用简体中文(代码与专有名词保留原文);
- 输出 Markdown(代码一律用围栏代码块);
- 严格按任务要求的 4 块结构输出,每块以单独一行「===SECTION 块号===」开头;
- 修改建议只给关键片段,不替用户重写整个文件;
- 用户代码没有问题就明说,不要为了凑数硬找问题。"""

/**
 * 分层提示阶段(2.3.0 扩到 8 层,单次全量生成后逐层展开当实力刻度);instruction
 * 内 `{language}` 占位符由调用方替换为设置的语言。
 */
internal object AiTutorStages {
    val TITLES =
        listOf(
            "题目类型与套路",
            "思考方向",
            "关键知识点",
            "语言无关伪代码",
            "参考实现",
            "可优化点",
            "优化后的代码",
            "举一反三",
        )

    private val INSTRUCTIONS =
        listOf(
            "只回答两件事:①这题属于什么类型/套路(如「滑动窗口」「区间 DP」,点明即可);" +
                "②一句话概括这类题的通用解法骨架。严禁给出伪代码、具体步骤或代码。",
            "给 2~3 句思考方向,指出该往哪个方向想、第一步该干什么。严禁伪代码与数据结构实现细节。",
            "列出本题需要的关键知识点:涉及的数据结构、核心不变量/单调性、目标时间复杂度。",
            "给出语言无关的伪代码,只描述流程,不绑定任何具体语言。",
            "给出一份完整、可直接通过在线判题的参考实现代码(用 {language} 语言)," +
                "代码后附 2~4 条关键点说明(为什么这样写)。",
            "针对第 5 层的参考实现,逐条列出可优化点:时间/空间复杂度、边界条件、可读性与健壮性;只列点,不改代码。",
            "给出优化后的完整代码(用 {language} 语言),并在代码后逐条说明每处优化带来的收益。",
            "举一反三:①本题考察套路的一句话总结;②2~3 道同类套路题(平台内可指出题号);" +
                "③本题常见的变式与对应思路调整。",
        )

    /** 层标题;stage 越界返回 null。 */
    fun title(stage: Int): String? = TITLES.getOrNull(stage - 1)

    /** 本层任务指令;stage 越界返回 null。 */
    fun instruction(
        stage: Int,
        language: String,
    ): String? = INSTRUCTIONS.getOrNull(stage - 1)?.replace("{language}", language)
}

/** 教练人设:中文、markdown、按层输出不剧透。 */
private const val SYSTEM_PROMPT =
    """你是一位算法题教练,正在辅导用户解题,回答遵守:
- 使用简体中文(代码与专有名词保留原文);
- 输出 Markdown(代码一律用围栏代码块);
- 严格按任务要求的 8 层结构输出,每层以单独一行「===LAYER 层号===」开头;
- 前几层(类型/方向/知识点)绝不说破后面层次的具体解法与代码;
- 不复述题面,直接给内容。"""

// ---------------------------------------------------------------------------
// OpenAI 兼容客户端(单一实现,不抽象 provider 层;阻塞调用跑在 HTTP 服务线程池)
// ---------------------------------------------------------------------------

/**
 * OpenAI 兼容 `POST {baseUrl}/chat/completions`(stream=false):DeepSeek/Kimi/GLM/
 * Ollama/OpenAI 全适用。阻塞实现——ResourceHttpServer 请求线程池天然可阻塞(同
 * authRefresh 平台 IO 先例);连接 15s / 请求 120s 超时(LLM 慢响应保护)。
 */
internal fun openAiCompatibleChat(
    config: AiTutorConfig,
    system: String,
    user: String,
): String {
    val base = config.baseUrl.trim().trimEnd('/')
    val payload =
        ChatCompletionRequestDto(
            model = config.model,
            messages =
                listOf(
                    ChatMessageDto(role = "system", content = system),
                    ChatMessageDto(role = "user", content = user),
                ),
        )
    val request =
        HttpRequest
            .newBuilder(URI.create("$base/chat/completions"))
            .timeout(REQUEST_TIMEOUT)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    Json { encodeDefaults = true }.encodeToString(ChatCompletionRequestDto.serializer(), payload),
                    StandardCharsets.UTF_8,
                ),
            ).build()
    val response = CHAT_CLIENT.send(request, HttpResponse.BodyHandlers.ofString())
    requireHttpOk(response)
    val completion = parseCompletion(response.body())
    return completion.choices
        .firstOrNull()
        ?.message
        ?.content
        ?: error("AI 服务应答缺少 choices[0].message.content: ${response.body().take(ERROR_PREVIEW_CHARS)}")
}

/** 非 2xx 抛业务异常(错误体截断防日志爆炸)。 */
private fun requireHttpOk(response: HttpResponse<String>) {
    if (response.statusCode() !in HTTP_OK_MIN..HTTP_OK_MAX) {
        error("AI 服务返回 HTTP ${response.statusCode()}: ${response.body().take(ERROR_PREVIEW_CHARS)}")
    }
}

/** 应答 JSON 解析;非法 JSON 抛业务异常。 */
private fun parseCompletion(body: String): ChatCompletionResponseDto =
    try {
        Json { ignoreUnknownKeys = true }.decodeFromString<ChatCompletionResponseDto>(body)
    } catch (cause: SerializationException) {
        throw IllegalStateException("AI 服务应答不是合法 JSON: ${body.take(ERROR_PREVIEW_CHARS)}", cause)
    }

private val CHAT_CLIENT =
    HttpClient
        .newBuilder()
        .connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS))
        .build()

private const val CONNECT_TIMEOUT_SECONDS = 15L
private const val REQUEST_TIMEOUT_SECONDS = 120L
private val REQUEST_TIMEOUT = Duration.ofSeconds(REQUEST_TIMEOUT_SECONDS)
private const val HTTP_OK_MIN = 200
private const val HTTP_OK_MAX = 299

/** 错误体预览长度(诊断够用,防长体刷日志)。 */
private const val ERROR_PREVIEW_CHARS = 300

@Serializable
private data class ChatMessageDto(
    val role: String,
    val content: String,
)

@Serializable
private data class ChatCompletionRequestDto(
    val model: String,
    val messages: List<ChatMessageDto>,
)

@Serializable
private data class ChatCompletionResponseDto(
    val choices: List<ChatChoiceDto> = emptyList(),
)

@Serializable
private data class ChatChoiceDto(
    val message: ChatMessageDto? = null,
)

// ---------------------------------------------------------------------------
// 线协议 DTO(kotlinx.serialization;字段即公开 API 契约,勿随意改名)
// ---------------------------------------------------------------------------

@Serializable
private data class AiHintsRequestDto(
    val platform: String,
    val remoteId: String,
)

@Serializable
private data class AiConfigResponseDto(
    val configured: Boolean,
    /** 未配置时缺省不出现(explicitNulls=false)。 */
    val model: String? = null,
    /** 参考代码语言(WorkspaceLanguage.id 形态)。 */
    val language: String,
)

@Serializable
private data class AiLayersResponseDto(
    val layers: List<AiLayerDto>,
    /** 2.3.0:特殊测试用例(===TESTCASES=== 段解析;附属能力,缺段为空表)。 */
    val testCases: List<AiTestCaseDto> = emptyList(),
)

@Serializable
private data class AiLayerDto(
    val stage: Int,
    val title: String,
    /** 该层 markdown 内容(前端走 renderStatement 渲染)。 */
    val content: String,
)

@Serializable
private data class AiTestCaseDto(
    /** 程序 stdin 完整输入。 */
    val input: String,
    /** 完整期望输出。 */
    val expected: String,
)

/** 模型 TESTCASES 段应答形态(只取 cases)。 */
@Serializable
private data class AiTestCasesAnswerDto(
    val cases: List<AiTestCaseDto> = emptyList(),
)

// ---------------------------------------------------------------------------
// 2.4.0:代码诊断(桥链路,非 HTTP DTO——encodeToString 手动序列化)
// ---------------------------------------------------------------------------

/** 代码诊断结果(四块;经 ai:codeReview-result 桥回推前端)。 */
@Serializable
data class AiCodeReviewResultDto(
    val sections: List<AiCodeSectionDto>,
)

@Serializable
data class AiCodeSectionDto(
    val stage: Int,
    val title: String,
    /** 该块 markdown 内容(前端走 renderStatement 渲染)。 */
    val content: String,
)

@Serializable
private data class AiErrorResponseDto(
    val error: String,
    val message: String? = null,
)
