package com.codequest.platform.leetcode

import com.codequest.core.model.OJException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// -------------------------------------------------------------------
// 提交与轮询(REST,旧实现事实)
// -------------------------------------------------------------------

/** 提交代码,返回平台侧 submissionId。 */
internal suspend fun LeetCodeApi.submitCode(
    questionId: String,
    problemSlug: String,
    langSlug: String,
    code: String,
): String {
    val body =
        buildJsonObject {
            put("lang", langSlug)
            put("question_id", questionId)
            put("typed_code", code)
        }.toString()
    val raw = transport.postJson(variant.id, variant.submitUrl(problemSlug), body, csrfHeaders())
    val submissionId =
        json
            .parseToJsonElement(raw)
            .jsonObject["submission_id"]
            ?.jsonPrimitive
            ?.intOrNull
            ?: throw OJException("LeetCode 提交响应缺少 submission_id: $raw")
    return submissionId.toString()
}

/** 提交结果快照(/check/ 端点关键字段)。 */
internal data class LeetCodeSubmissionCheck(
    /** STARTED / PENDING / SUCCESS。 */
    val state: String,
    /** SUCCESS 时的判定原文,如 "Accepted" / "Wrong Answer" / "Compile Error"。 */
    val statusMsg: String?,
    /** 内存(KB,平台原始 int)。 */
    val memory: Int?,
    /** 耗时原文,如 "4 ms"。 */
    val statusRuntime: String?,
)

internal suspend fun LeetCodeApi.fetchSubmissionCheck(submissionId: String): LeetCodeSubmissionCheck {
    val raw = transport.get(variant.id, variant.submissionCheckUrl(submissionId), csrfHeaders())
    val check = json.parseToJsonElement(raw).jsonObject
    return LeetCodeSubmissionCheck(
        state = check["state"]?.jsonPrimitive?.content.orEmpty(),
        statusMsg = check["status_msg"]?.jsonPrimitive?.contentOrNullIfNull(),
        memory = check["memory"]?.jsonPrimitive?.intOrNull,
        statusRuntime = check["status_runtime"]?.jsonPrimitive?.contentOrNullIfNull(),
    )
}

/**
 * /check/ 响应的详情超集(WP36):同一端点、全量字段解析。字段名与语义 =
 * 旧 LeetCodeSubmitAnswerResult.Success 事实(snake_case);
 * 与 [LeetCodeSubmissionCheck] 分离,轮询热路径不解析用不到的字段。
 */
internal data class LeetCodeSubmissionCheckDetail(
    val state: String,
    val statusMsg: String?,
    val memory: Int?,
    val statusRuntime: String?,
    val prettyLang: String?,
    val runtimePercentile: Double?,
    val memoryPercentile: Double?,
    val totalCorrect: Int?,
    val totalTestcases: Int?,
    val inputFormatted: String?,
    val input: String?,
    val codeOutput: String?,
    val expectedOutput: String?,
    val fullCompileError: String?,
    val compileError: String?,
    val fullRuntimeError: String?,
    val runtimeError: String?,
)

/** 详情拉取(按需低频,如 submissions 页展开;不落库)。 */
internal suspend fun LeetCodeApi.fetchSubmissionCheckDetail(submissionId: String): LeetCodeSubmissionCheckDetail {
    val raw = transport.get(variant.id, variant.submissionCheckUrl(submissionId), csrfHeaders())
    val check =
        json
            .parseToJsonElement(raw)
            .jsonObject
            .takeIf { it["state"] != null }
            ?: throw OJException("LeetCode 提交详情响应缺少 state 字段: ${raw.take(LeetCodeApi.SNIPPET)}")
    return LeetCodeSubmissionCheckDetail(
        state = check["state"]?.jsonPrimitive?.content.orEmpty(),
        statusMsg = check["status_msg"]?.jsonPrimitive?.contentOrNullIfNull(),
        memory = check["memory"]?.jsonPrimitive?.intOrNull,
        statusRuntime = check["status_runtime"]?.jsonPrimitive?.contentOrNullIfNull(),
        prettyLang = check["pretty_lang"]?.jsonPrimitive?.contentOrNullIfNull(),
        runtimePercentile = check["runtime_percentile"]?.jsonPrimitive?.numberOrNullPercentile(),
        memoryPercentile = check["memory_percentile"]?.jsonPrimitive?.numberOrNullPercentile(),
        totalCorrect = check["total_correct"]?.jsonPrimitive?.flexibleIntOrNull(),
        totalTestcases = check["total_testcases"]?.jsonPrimitive?.flexibleIntOrNull(),
        inputFormatted = check["input_formatted"]?.jsonPrimitive?.contentOrNullIfNull(),
        input = check["input"]?.jsonPrimitive?.contentOrNullIfNull(),
        codeOutput = check["code_output"]?.jsonPrimitive?.contentOrNullIfNull(),
        expectedOutput = check["expected_output"]?.jsonPrimitive?.contentOrNullIfNull(),
        fullCompileError = check["full_compile_error"]?.jsonPrimitive?.contentOrNullIfNull(),
        compileError = check["compile_error"]?.jsonPrimitive?.contentOrNullIfNull(),
        fullRuntimeError = check["full_runtime_error"]?.jsonPrimitive?.contentOrNullIfNull(),
        runtimeError = check["runtime_error"]?.jsonPrimitive?.contentOrNullIfNull(),
    )
}

/**
 * 数字字段兼容解析(WP36):LC /check/ 响应的百分位/计数有时以字符串承载
 * (旧 circe 模型即按 Option[Float]/Option[Int] 解码,两种形态都见过)。
 */
private fun JsonPrimitive.numberOrNullPercentile(): Double? = contentOrNullIfNull()?.toDoubleOrNull()
