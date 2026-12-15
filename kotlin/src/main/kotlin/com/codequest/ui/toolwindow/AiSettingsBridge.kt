package com.codequest.ui.toolwindow

import com.codequest.core.model.ChallengeId
import com.codequest.core.model.PlatformId
import com.codequest.core.model.ProblemId
import com.codequest.core.model.TestCaseId
import com.codequest.core.model.TestCaseSource
import com.codequest.infra.db.DatabaseManager
import com.codequest.ui.jcef.CQBridge
import com.codequest.ui.settings.CodeQuestSettingsConfigurable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.logging.Logger

/**
 * AI 伴学设置与跳转桥(2.2.0 / 2.3.0):
 * - `ai:openSettings`(无 payload)→ 打开 CodeQuest 设置页。无回推消息:用户配置完成
 *   后回到页面点「刷新」重探配置。
 * - `ai:tutor:open`(2.3.0;payload `{platform, remoteId}`)→ 题面页「AI 伴学」按钮
 *   → [ProblemViewTabNavigator.showAiTutor] 切右窗第四 tab 并定向当前题。
 * - `ai:importTestCases`(2.3.0;payload `{platform, remoteId, cases:[{input,expected}]}`)
 *   → AI 生成的特殊测试用例自动导入当前题的挑战用例表(source=AI);无挑战回错误
 *   引导先开刷。结果回推 `ai:importTestCases-result` `{ok, count?, error?}`。
 * - `ai:codeReview`(2.4.0;payload `{platform, remoteId}`)→ 现读该题挑战入口文件
 *   (含编辑器未保存 buffer)→ AiTutorApi.codeReview → 四块诊断
 *   (解读/诊断/建议/优化)回推 `ai:codeReview-result` `{ok, sections?, error?}`。
 *   每次点击现读现分析,结果不缓存(代码随时变)。
 */
object AiSettingsBridge {
    const val TOPIC_AI_OPEN_SETTINGS = "ai:openSettings"

    /** 页面 → Kotlin:跳转 AI 伴学 tab;payload `{"platform":"...","remoteId":"..."}`。 */
    const val TOPIC_AI_TUTOR_OPEN = "ai:tutor:open"

    /** 页面 → Kotlin:导入 AI 特殊用例;payload `{platform, remoteId, cases:[...]}`。 */
    const val TOPIC_AI_IMPORT_TEST_CASES = "ai:importTestCases"

    /** Kotlin → 页面:导入结果;payload `{"ok":bool,"count":n,"error":"..."}`。 */
    const val TOPIC_AI_IMPORT_TEST_CASES_RESULT = "ai:importTestCases-result"

    /** 页面 → Kotlin:代码诊断;payload `{platform, remoteId}`。 */
    const val TOPIC_AI_CODE_REVIEW = "ai:codeReview"

    /** Kotlin → 页面:诊断结果;payload `{"ok":bool,"sections":[{stage,title,content}],"error":"..."}`。 */
    const val TOPIC_AI_CODE_REVIEW_RESULT = "ai:codeReview-result"

    private val LOGGER = Logger.getLogger(AiSettingsBridge::class.java.name)

    /** 在工具窗口的桥上注册命令 handler(工厂 configure 回调调用)。 */
    fun register(
        project: Project,
        bridge: CQBridge,
    ) {
        bridge.on(TOPIC_AI_OPEN_SETTINGS) {
            // showSettingsDialog 需 EDT;桥 handler 线程不确定,invokeLater 兜底
            ApplicationManager.getApplication().invokeLater {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, CodeQuestSettingsConfigurable::class.java)
            }
        }
        bridge.on(TOPIC_AI_TUTOR_OPEN) { payload ->
            val request = parseAiTutorOpenPayload(payload)
            if (request == null) {
                LOGGER.warning("dropping malformed $TOPIC_AI_TUTOR_OPEN payload: $payload")
                return@on
            }
            project.getService(ProblemViewTabNavigator::class.java).showAiTutor("${request.platform}\t${request.remoteId}")
        }
        bridge.on(TOPIC_AI_IMPORT_TEST_CASES) { payload ->
            val request = parseAiImportTestCasesPayload(payload)
            if (request == null) {
                LOGGER.warning("dropping malformed $TOPIC_AI_IMPORT_TEST_CASES payload: $payload")
                bridge.postMessage(
                    TOPIC_AI_IMPORT_TEST_CASES_RESULT,
                    AiImportTestCasesResult(ok = false, error = "malformed request").toJson(),
                )
                return@on
            }
            // DB 落库 IO 不占桥分发线程
            ApplicationManager.getApplication().executeOnPooledThread {
                val manager = project.getService(DatabaseManager::class.java)
                val result =
                    runBlocking {
                        performImportAiTestCases(
                            request = request,
                            findProblem = { platformId, remoteId -> manager.problemStore.findByRemoteId(platformId, remoteId) },
                            findChallenges = { problemId -> manager.challengeRepository.findByProblem(problemId) },
                            saveTestCase = { challengeId, input, expected ->
                                manager.testCaseRepository.save(
                                    com.codequest.core.model.TestCase(
                                        id = TestCaseId(UUID.randomUUID().toString()),
                                        challengeId = challengeId,
                                        input = input,
                                        expected = expected,
                                        source = TestCaseSource.AI,
                                    ),
                                )
                            },
                        )
                    }
                bridge.postMessage(TOPIC_AI_IMPORT_TEST_CASES_RESULT, result.toJson())
            }
        }
        bridge.on(TOPIC_AI_CODE_REVIEW) { payload ->
            val request = parseAiTutorOpenPayload(payload)
            if (request == null) {
                LOGGER.warning("dropping malformed $TOPIC_AI_CODE_REVIEW payload: $payload")
                bridge.postMessage(TOPIC_AI_CODE_REVIEW_RESULT, AiCodeReviewBridgeResult(ok = false, error = "malformed request").toJson())
                return@on
            }
            // 读文件(LLM 调用分钟级)走池线程,绝不占桥分发线程
            ApplicationManager.getApplication().executeOnPooledThread {
                val result =
                    runBlocking {
                        performCodeReview(
                            readCode = { readChallengeCode(project, request) },
                            review = { code -> aiTutorApi(project).codeReview(request.platform, request.remoteId, code) },
                        )
                    }
                bridge.postMessage(TOPIC_AI_CODE_REVIEW_RESULT, result.toJson())
            }
        }
    }

    /** AiTutorApi 装配(与 CodeQuestHttpServerService 同源设置/存储,chat 走真实客户端)。 */
    private fun aiTutorApi(project: Project): com.codequest.infra.messaging.AiTutorApi =
        com.codequest.infra.messaging.AiTutorApi(
            settings = {
                val state =
                    com.codequest.infra.settings.CodeQuestSettings
                        .getInstance(project)
                        .state
                com.codequest.infra.messaging.AiTutorConfig(
                    baseUrl = state.aiBaseUrl,
                    model = state.aiModel,
                    language =
                        com.codequest.core.workspace.WorkspaceLanguage
                            .fromId(state.aiLanguage)
                            ?.id ?: "java",
                    apiKey =
                        com.codequest.infra.settings.AiApiKeyStore
                            .get(),
                )
            },
            problems = { project.getService(DatabaseManager::class.java).problemStore },
            chat = { config, system, user ->
                com.codequest.infra.messaging
                    .openAiCompatibleChat(config, system, user)
            },
        )
}

/** ai:tutor:open 的载荷(2.3.0)。 */
data class AiTutorOpenRequest(
    val platform: String,
    val remoteId: String,
)

/** 解析 `ai:tutor:open` payload(纯函数,单测锁定协议);缺字段/空白/非法 JSON 返回 null。 */
fun parseAiTutorOpenPayload(payload: String): AiTutorOpenRequest? =
    runCatching {
        val element = Json.parseToJsonElement(payload).jsonObject
        val platform = element["platform"]?.jsonPrimitive?.content
        val remoteId = element["remoteId"]?.jsonPrimitive?.content
        if (platform.isNullOrBlank() || remoteId.isNullOrBlank()) null else AiTutorOpenRequest(platform, remoteId)
    }.getOrNull()

/** ai:importTestCases 的载荷(cases 由页面透传 AI 生成的特殊用例)。 */
@Serializable
data class AiImportTestCasesRequest(
    val platform: String,
    val remoteId: String,
    val cases: List<AiImportCase>,
)

@Serializable
data class AiImportCase(
    val input: String,
    val expected: String = "",
)

/** 解析 `ai:importTestCases` payload(纯函数,单测锁定协议);缺字段/空 cases 返回 null。 */
fun parseAiImportTestCasesPayload(payload: String): AiImportTestCasesRequest? =
    runCatching {
        val element = Json.parseToJsonElement(payload).jsonObject
        val platform = element["platform"]?.jsonPrimitive?.content
        val remoteId = element["remoteId"]?.jsonPrimitive?.content
        val cases =
            (element["cases"] as? kotlinx.serialization.json.JsonArray)
                ?.map { it.jsonObject }
                ?.map { item ->
                    AiImportCase(
                        input = item["input"]?.jsonPrimitive?.content ?: return null,
                        expected = item["expected"]?.jsonPrimitive?.content ?: "",
                    )
                }.orEmpty()
        if (platform.isNullOrBlank() || remoteId.isNullOrBlank() || cases.isEmpty()) {
            null
        } else {
            AiImportTestCasesRequest(platform, remoteId, cases)
        }
    }.getOrNull()

/** ai:importTestCases-result 的载荷。 */
data class AiImportTestCasesResult(
    val ok: Boolean,
    val count: Int = 0,
    val error: String? = null,
) {
    fun toJson(): String =
        kotlinx.serialization.json
            .buildJsonObject {
                put("ok", ok)
                put("count", count)
                if (error != null) put("error", error)
            }.toString()
}

/**
 * 导入逻辑核(2.3.0,纯函数式注入,单测零 IDE):查题 → 查该题已有挑战(取一个,
 * 同题多挑战时用例归首个——用例按题生效即可)→ 逐条落库(source=AI)。
 * 题未缓存/无挑战按错误带回,由页面引导。
 */
suspend fun performImportAiTestCases(
    request: AiImportTestCasesRequest,
    findProblem: suspend (PlatformId, String) -> com.codequest.core.model.Problem?,
    findChallenges: suspend (ProblemId) -> List<com.codequest.core.model.Challenge>,
    saveTestCase: suspend (ChallengeId, String, String) -> Unit,
): AiImportTestCasesResult {
    val problem =
        findProblem(PlatformId(request.platform), request.remoteId)
            ?: return AiImportTestCasesResult(ok = false, error = "本地无该题缓存,请先打开题面")
    val challenge =
        findChallenges(problem.id).firstOrNull()
            ?: return AiImportTestCasesResult(ok = false, error = "尚未开刷该题——先「一键开刷」再重新生成即可自动导入")
    request.cases.forEach { saveTestCase(challenge.id, it.input, it.expected) }
    return AiImportTestCasesResult(ok = true, count = request.cases.size)
}

// ---------------------------------------------------------------------------
// 2.4.0:代码诊断(桥链路)
// ---------------------------------------------------------------------------

/** ai:codeReview-result 的载荷(sections 四块;ok=false 时仅 error)。 */
data class AiCodeReviewBridgeResult(
    val ok: Boolean,
    val sections: List<com.codequest.infra.messaging.AiCodeSectionDto> = emptyList(),
    val error: String? = null,
) {
    fun toJson(): String =
        kotlinx.serialization.json
            .buildJsonObject {
                put("ok", ok)
                if (sections.isNotEmpty()) {
                    put(
                        "sections",
                        kotlinx.serialization.json.Json.encodeToString(
                            kotlinx.serialization.builtins.ListSerializer(
                                com.codequest.infra.messaging.AiCodeSectionDto
                                    .serializer(),
                            ),
                            sections,
                        ),
                    )
                }
                if (error != null) put("error", error)
            }.toString()
}

/**
 * 代码诊断逻辑核(2.4.0,纯函数式注入,单测零 IDE):readCode 现读用户代码
 * (null = 无挑战/无文件 → 引导开刷)→ review 生成四块。review 抛
 * [com.codequest.infra.messaging.AiTutorException] 时原样带回文案。
 */
suspend fun performCodeReview(
    readCode: suspend () -> String?,
    review: suspend (String) -> com.codequest.infra.messaging.AiCodeReviewResultDto,
): AiCodeReviewBridgeResult =
    try {
        val code = readCode()
        if (code.isNullOrBlank()) {
            AiCodeReviewBridgeResult(ok = false, error = "尚未开刷该题或入口文件为空——先「一键开刷」写下代码再来诊断")
        } else {
            val result = review(code)
            AiCodeReviewBridgeResult(ok = true, sections = result.sections)
        }
    } catch (error: com.codequest.infra.messaging.AiTutorException) {
        AiCodeReviewBridgeResult(ok = false, error = error.message)
    } catch (error: Exception) {
        AiSettingsBridgeLog.warn("code review failed: $error")
        AiCodeReviewBridgeResult(ok = false, error = error.message ?: "AI 诊断失败")
    }

/** 逻辑核用日志器(顶层 private 与 object 内 LOGGER 二选一,独立顶层避免私有可见性问题)。 */
private object AiSettingsBridgeLog {
    val logger = Logger.getLogger(AiSettingsBridge::class.java.name)

    fun warn(message: String) = logger.warning(message)
}

/**
 * 现读挑战入口文件最新文本(含编辑器未保存 buffer;定位链 = 题 → 挑战 → gate 快照,
 * 读法照 ChallengeActionBridge.readEntryFile 同模式:saveDocument 后取 text)。
 */
private suspend fun readChallengeCode(
    project: Project,
    request: AiTutorOpenRequest,
): String? {
    val manager = project.getService(DatabaseManager::class.java)
    val problem = manager.problemStore.findByRemoteId(PlatformId(request.platform), request.remoteId) ?: return null
    val challenge = manager.challengeRepository.findByProblem(problem.id).firstOrNull() ?: return null
    val gate = project.getService(com.codequest.ui.submission.ChallengeEditorGate::class.java)
    val target = gate.targetForChallenge(challenge.id.value) ?: return null
    val entry = gate.entryFilePath(target) ?: return null
    val file: com.intellij.openapi.vfs.VirtualFile =
        com.intellij.openapi.vfs.VfsUtil
            .findFileByIoFile(entry.toFile(), true) ?: return null
    var text = ""
    ApplicationManager.getApplication().invokeAndWait {
        val documentManager =
            com.intellij.openapi.fileEditor.FileDocumentManager
                .getInstance()
        val document = documentManager.getDocument(file)
        document?.let { documentManager.saveDocument(it) }
        text =
            document?.text
                ?: ApplicationManager.getApplication().runReadAction(
                    com.intellij.openapi.util
                        .Computable {
                            com.intellij.openapi.vfs.VfsUtil
                                .loadText(file)
                        },
                )
    }
    return text.takeIf { it.isNotBlank() }
}
