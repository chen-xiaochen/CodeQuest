package com.codequest.platform.leetcode

import com.codequest.core.model.OJException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// -------------------------------------------------------------------
// 云端测试(interpret,WP53;旧 runAnswer/getRunCodeResult 事实)
// -------------------------------------------------------------------

/**
 * 发起云端测试(POST /problems/{slug}/interpret_solution/,snake_case 信封
 * `{lang, data_input, question_id, typed_code}` + CSRF),返回 interpret_id
 * 供 [fetchInterpretCheck] 轮询(响应字段全集 = 旧 LeetCodeRunResponse,
 * 其余字段无消费方不解析)。
 */
internal suspend fun LeetCodeApi.interpretSolution(
    questionId: String,
    problemSlug: String,
    langSlug: String,
    code: String,
    dataInput: String,
): String {
    val body =
        buildJsonObject {
            put("lang", langSlug)
            put("data_input", dataInput)
            put("question_id", questionId)
            put("typed_code", code)
        }.toString()
    val raw = transport.postJson(variant.id, variant.interpretSolutionUrl(problemSlug), body, csrfHeaders())
    val interpretId =
        json
            .parseToJsonElement(raw)
            .jsonObject["interpret_id"]
            ?.jsonPrimitive
            ?.contentOrNullIfNull()
    return interpretId ?: throw OJException("LeetCode interpret_solution 响应缺少 interpret_id: $raw")
}

/** interpret /check/ 快照(字段名 = 旧 LeetCodeRunResult.Success 事实,snake_case)。 */
internal data class LeetCodeInterpretCheck(
    /** STARTED / PENDING / SUCCESS(SUCCESS = 终态)。 */
    val state: String,
    val statusMsg: String?,
    val codeAnswer: List<String>,
    val expectedCodeAnswer: List<String>,
    val compareResult: String?,
    val totalCorrect: Int?,
    val totalTestcases: Int?,
    val fullCompileError: String?,
    val compileError: String?,
    val fullRuntimeError: String?,
    val runtimeError: String?,
    val statusRuntime: String?,
    val statusMemory: String?,
)

/**
 * 轮询 interpret 结果(GET /submissions/detail/{interpretId}/check/,与提交
 * check 同族端点)。非终态(PENDING/STARTED)响应仅有 state,其余字段宽容为
 * null/空;缺 state 视为协议异常快速失败。
 */
internal suspend fun LeetCodeApi.fetchInterpretCheck(interpretId: String): LeetCodeInterpretCheck {
    val raw = transport.get(variant.id, variant.submissionCheckUrl(interpretId), csrfHeaders())
    val check =
        json
            .parseToJsonElement(raw)
            .jsonObject
            .takeIf { it["state"] != null }
            ?: throw OJException("LeetCode interpret check 响应缺少 state 字段: ${raw.take(LeetCodeApi.SNIPPET)}")
    return LeetCodeInterpretCheck(
        state = check["state"]?.jsonPrimitive?.content.orEmpty(),
        statusMsg = check["status_msg"]?.jsonPrimitive?.contentOrNullIfNull(),
        codeAnswer = check["code_answer"].stringListOrEmpty(),
        expectedCodeAnswer = check["expected_code_answer"].stringListOrEmpty(),
        compareResult = check["compare_result"]?.jsonPrimitive?.contentOrNullIfNull(),
        totalCorrect = check["total_correct"]?.jsonPrimitive?.flexibleIntOrNull(),
        totalTestcases = check["total_testcases"]?.jsonPrimitive?.flexibleIntOrNull(),
        fullCompileError = check["full_compile_error"]?.jsonPrimitive?.contentOrNullIfNull(),
        compileError = check["compile_error"]?.jsonPrimitive?.contentOrNullIfNull(),
        fullRuntimeError = check["full_runtime_error"]?.jsonPrimitive?.contentOrNullIfNull(),
        runtimeError = check["runtime_error"]?.jsonPrimitive?.contentOrNullIfNull(),
        statusRuntime = check["status_runtime"]?.jsonPrimitive?.contentOrNullIfNull(),
        statusMemory = check["status_memory"]?.jsonPrimitive?.contentOrNullIfNull(),
    )
}
