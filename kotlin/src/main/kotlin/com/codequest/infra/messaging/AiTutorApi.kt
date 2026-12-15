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
 * AI 伴学端点(2.2.0):题面页「层层递进提示」——一次请求只生成一层
 * (类型思路 → 知识点伪代码 → 参考实现 → 可优化点 → 优化代码),前端点击驱动。
 *
 * - `GET /api/ai/config`:入口态探测(configured/model/language;**不回 apiKey**)
 * - `POST /api/ai/hints`:body `{platform, remoteId, stage, history:[{stage,content}]}`;
 *   题面取**本地缓存**([ProblemStore.findDetail],不在线拉平台——缓存 miss 是用户
 *   还没打开过题面,如实 404 引导先加载);history 为前端已揭示层,供模型衔接
 *   且不剧透后面的内容。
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

    /** `POST /api/ai/hints`:生成第 stage 层提示(1..5)。 */
    suspend fun hints(body: String): ProblemApiResponse {
        val request =
            try {
                JSON.decodeFromString<AiHintsRequestDto>(body)
            } catch (error: SerializationException) {
                return badRequest("malformed request body")
            }
        val title = AiTutorStages.title(request.stage) ?: return badRequest("stage must be in 1..${AiTutorStages.TITLES.size}")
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
        val content =
            try {
                chat(
                    current,
                    SYSTEM_PROMPT,
                    buildUserPrompt(problem.title, detail.contentMd, detail.contentFormat.name, request, current.language),
                )
            } catch (error: Exception) {
                LOGGER.warning("AI chat failed: $error")
                return errorResponse(
                    STATUS_INTERNAL_ERROR,
                    AiErrorResponseDto(CODE_PROVIDER_ERROR, error.message ?: "AI 服务调用失败"),
                )
            }
        return ok(AiHintResponseDto(stage = request.stage, title = title, content = content.trim()))
    }

    /** 拼用户消息:题面(截断防超长)+ 已揭示层(history)+ 本次任务指令。 */
    private fun buildUserPrompt(
        title: String,
        content: String,
        contentFormat: String,
        request: AiHintsRequestDto,
        language: String,
    ): String =
        buildString {
            appendLine("# 题目:$title")
            appendLine()
            appendLine("题面原文(格式:$contentFormat):")
            appendLine(content.take(MAX_CONTENT_CHARS))
            if (request.history.isNotEmpty()) {
                appendLine()
                appendLine("# 之前已给出的提示")
                request.history.sortedBy { it.stage }.forEach { item ->
                    appendLine()
                    appendLine("## 第 ${item.stage} 层:${AiTutorStages.title(item.stage) ?: "提示"}")
                    appendLine(item.content)
                }
            }
            appendLine()
            appendLine("# 本次任务:给出第 ${request.stage} 层「$title」")
            appendLine(checkNotNull(AiTutorStages.instruction(request.stage, language)))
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
            is AiHintResponseDto -> encodeToString(AiHintResponseDto.serializer(), dto)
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

/**
 * 分层提示阶段(2.2.0):5 层层层递进,一次只给一层;instruction 内 `{language}`
 * 占位符由调用方替换为设置的语言。
 */
internal object AiTutorStages {
    val TITLES =
        listOf(
            "题目类型与思路",
            "知识点与伪代码",
            "参考实现",
            "可优化点",
            "优化后的代码",
        )

    private val INSTRUCTIONS =
        listOf(
            "只回答两件事:①这题属于什么类型/套路(如「滑动窗口」「区间 DP」,点明即可);" +
                "②大致的思考方向(一两句话,指出该往哪个方向想)。" +
                "严禁给出任何伪代码、具体步骤、数据结构细节或代码——用户要的是「点一下」,不是答案。",
            "回答两件事:①这题需要的关键知识点(涉及的数据结构、核心不变量/单调性、目标复杂度);" +
                "②语言无关的伪代码(只描述流程,不绑定任何具体语言)。",
            "给出一份完整、可直接通过在线判题的参考实现代码(用 {language} 语言)," +
                "代码后附 2~4 条关键点说明(为什么这样写)。",
            "针对第 3 层的参考实现,逐条列出可优化点:时间/空间复杂度、边界条件、可读性与健壮性;只列点,不改代码。",
            "给出优化后的完整代码(用 {language} 语言),并在代码后逐条说明每处优化带来的收益。",
        )

    /** 层标题;stage 越界返回 null(调用方按 400 拒)。 */
    fun title(stage: Int): String? = TITLES.getOrNull(stage - 1)

    /** 本层任务指令;stage 越界返回 null。 */
    fun instruction(
        stage: Int,
        language: String,
    ): String? = INSTRUCTIONS.getOrNull(stage - 1)?.replace("{language}", language)
}

/** 教练人设:中文、markdown、严格按层不剧透。 */
private const val SYSTEM_PROMPT =
    """你是一位算法题教练,正在辅导用户解题,回答遵守:
- 使用简体中文(代码与专有名词保留原文);
- 输出 Markdown(代码一律用围栏代码块);
- 严格按「本次任务」的要求控制内容层次:前几层绝不说破后面层次的内容;
- 不复述题面,直接给本层内容。"""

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
    /** 1..5;越界 400。 */
    val stage: Int,
    /** 前端已揭示层(升序或乱序均可,拼 prompt 时排序);空 = 第 1 层。 */
    val history: List<AiHintHistoryDto> = emptyList(),
)

@Serializable
private data class AiHintHistoryDto(
    val stage: Int,
    val content: String,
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
private data class AiHintResponseDto(
    val stage: Int,
    val title: String,
    /** 模型应答(markdown 纯文本,前端走 renderStatement 渲染)。 */
    val content: String,
)

@Serializable
private data class AiErrorResponseDto(
    val error: String,
    val message: String? = null,
)
