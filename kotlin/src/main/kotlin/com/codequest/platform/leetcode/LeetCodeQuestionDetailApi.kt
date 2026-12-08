package com.codequest.platform.leetcode

import com.codequest.core.model.OJException
import com.codequest.spi.CodeSnippet
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// -------------------------------------------------------------------
// 题目提示(1.9.0 F2)
// -------------------------------------------------------------------

/**
 * 题目提示(`questionHints` → data.question.hints,1.9.0 F2;协议事实见
 * [LeetCodeGraphQL.QUESTION_HINTS])。2026-10-03 双站匿名实测:two-sum 3 条
 * (元素可含 `<code>` HTML 实体,原样透出),add-two-numbers 空数组。
 * **任何失败形态(errors 信封/question 缺失/网络异常)降级空表不抛**
 * (SPI ProblemHintsCapable 契约:提示是附属能力,前端「无提示」兜底)。
 */
internal suspend fun LeetCodeApi.fetchHints(titleSlug: String): List<String> =
    runCatching {
        val variables =
            buildJsonObject {
                put("titleSlug", titleSlug)
            }
        val data = graphql("questionHints", LeetCodeGraphQL.QUESTION_HINTS, variables)
        (data["question"] as? JsonObject)?.get("hints").stringListOrEmpty()
    }.getOrDefault(emptyList())

// -------------------------------------------------------------------
// 题目详情
// -------------------------------------------------------------------

/** 题目详情(questionData 映射;content 为 HTML,CN 站点可回退 translatedContent)。 */
internal data class LeetCodeQuestionDetail(
    val questionId: String,
    val titleSlug: String,
    val title: String,
    val difficulty: String,
    val isPaidOnly: Boolean,
    /** 英文题面(HTML);会员题或缺失时可能为 null。 */
    val content: String?,
    /** 中文题面(HTML,CN 站点);缺失为 null。 */
    val translatedContent: String?,
    val topicTags: List<String>,
    /** 各语言起始代码(1.2.4);langSlug 与 WorkspaceLanguage.id 同名约定。 */
    val codeSnippets: List<CodeSnippet> = emptyList(),
    /** 题面示例用例输入(1.3.2,原版 LeetCodeChallengeData.exampleTestcaseList 事实):平台已按用例切好,每项为完整输入(多行用例内含换行)。 */
    val exampleTestcaseList: List<String> = emptyList(),
)

internal suspend fun LeetCodeApi.fetchQuestionDetail(slug: String): LeetCodeQuestionDetail {
    val variables =
        buildJsonObject {
            put("titleSlug", slug)
        }
    val data = graphql("questionData", LeetCodeGraphQL.QUESTION_DATA, variables)
    val question =
        data["question"]?.jsonObject
            ?: throw OJException("LeetCode 题目不存在或不可见: $slug")
    return LeetCodeQuestionDetail(
        questionId = question["questionId"]?.jsonPrimitive?.content.orEmpty(),
        titleSlug = question["titleSlug"]?.jsonPrimitive?.content ?: slug,
        title = question["title"]?.jsonPrimitive?.content.orEmpty(),
        difficulty = question["difficulty"]?.jsonPrimitive?.content.orEmpty(),
        isPaidOnly = question["isPaidOnly"]?.jsonPrimitive?.content == "true",
        content = question["content"]?.jsonPrimitive?.contentOrNullIfNull(),
        translatedContent = question["translatedContent"]?.jsonPrimitive?.contentOrNullIfNull(),
        topicTags =
            question["topicTags"]
                ?.jsonArray
                .orEmpty()
                .map { it.jsonObject["name"]?.jsonPrimitive?.content }
                .filterNotNull(),
        codeSnippets =
            question["codeSnippets"]
                ?.jsonArray
                .orEmpty()
                .mapNotNull { element ->
                    val snippet = element.jsonObject
                    val code = snippet["code"]?.jsonPrimitive?.contentOrNullIfNull() ?: return@mapNotNull null
                    CodeSnippet(
                        lang = snippet["lang"]?.jsonPrimitive?.content.orEmpty(),
                        langSlug = snippet["langSlug"]?.jsonPrimitive?.content.orEmpty(),
                        code = code,
                    )
                },
        exampleTestcaseList =
            question["exampleTestcaseList"]
                ?.jsonArray
                .orEmpty()
                .mapNotNull { it.jsonPrimitive.contentOrNullIfNull()?.takeIf { tc -> tc.isNotBlank() } },
    )
}
