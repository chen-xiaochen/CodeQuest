package com.codequest.platform.leetcode

import com.codequest.core.model.OJException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant
import kotlin.math.roundToInt

// -------------------------------------------------------------------
// 用户竞赛分(1.7.0 F1)
// -------------------------------------------------------------------

/** 竞赛分快照(评分着色基准;仅取 [com.codequest.spi.UserContestRanking] 所需字段)。 */
internal data class LeetCodeUserContestRanking(
    val rating: Double,
    val attendedContestsCount: Int,
)

/**
 * 操作 `userContestRankingInfo` → data.userContestRanking(1.7.0 F1;[userSlug] 取
 * 登录态 userStatus 的 userSlug ?: username,两站点变量名同为 userSlug)。
 * 未参赛时该字段为 null → 返回 null(未登录也可能走 GraphQL errors 信封抛
 * [OJException],由消费方降级)。
 */
internal suspend fun LeetCodeApi.fetchUserContestRankingInfo(userSlug: String): LeetCodeUserContestRanking? {
    val variables =
        buildJsonObject {
            put("userSlug", userSlug)
        }
    val data = graphql("userContestRankingInfo", LeetCodeGraphQL.USER_CONTEST_RANKING_INFO, variables)
    val ranking = data["userContestRanking"] as? JsonObject ?: return null
    return LeetCodeUserContestRanking(
        rating =
            ranking["rating"]?.jsonPrimitive?.doubleOrNull
                ?: throw OJException("LeetCode userContestRankingInfo 缺少 rating: $ranking"),
        attendedContestsCount =
            ranking["attendedContestsCount"]?.jsonPrimitive?.intOrNull
                ?: throw OJException("LeetCode userContestRankingInfo 缺少 attendedContestsCount: $ranking"),
    )
}

// -------------------------------------------------------------------
// 站内提交历史(1.7.0 F2)
// -------------------------------------------------------------------

/** 站内提交条目(字段 = `remote_submission` 表所需;站方文案已归一,见 [parseSubmission])。 */
internal data class LeetCodeSubmission(
    val remoteId: String,
    val titleSlug: String,
    val title: String,
    /** "Accepted"/"通过" 已归一为 "AC"(record 契约:AC 判定 = "AC");其余照站方原文。 */
    val statusDisplay: String,
    val lang: String,
    /** 耗时(毫秒);"N/A"/空/解析失败为 null。 */
    val runtimeMs: Int?,
    /** 内存(KB);"66.3 MB" → 67891;解析失败为 null。 */
    val memoryKb: Int?,
    val submittedAt: Instant,
)

/** 站内提交分页(lastKey 为 null/空 → [hasMore] = false)。 */
internal data class LeetCodeSubmissionPage(
    val submissions: List<LeetCodeSubmission>,
    val hasMore: Boolean,
)

/**
 * 操作 `submissionList` → data.submissionList(1.7.0 F2;用户全局倒序,
 * 两站点同构)。runtime/memory 字符串解析失败降级 null 不抛;单条缺必需字段
 * (id/title/titleSlug/statusDisplay/lang/timestamp)则跳过该条——批量历史同步
 * 不因个别脏行整页失败(协议级错误仍走 errors 信封抛 [OJException])。
 */
internal suspend fun LeetCodeApi.fetchSubmissionPage(
    offset: Int,
    limit: Int,
): LeetCodeSubmissionPage {
    val variables =
        buildJsonObject {
            put("offset", offset)
            put("limit", limit)
        }
    val data = graphql("submissionList", LeetCodeGraphQL.SUBMISSION_LIST, variables)
    val list =
        data["submissionList"] as? JsonObject
            ?: throw OJException("LeetCode submissionList 响应缺少 submissionList 字段: $data")
    val rows =
        (list["submissions"] as? JsonArray)
            .orEmpty()
            .mapNotNull { it as? JsonObject }
            .mapNotNull(::parseSubmission)
    val hasMore =
        (list["lastKey"] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?.isNotEmpty() == true
    return LeetCodeSubmissionPage(submissions = rows, hasMore = hasMore)
}

/** 单条解析:必需字段缺失返回 null(调用方跳过);"Accepted"/"通过" 归一 "AC"。 */
private fun parseSubmission(row: JsonObject): LeetCodeSubmission? {
    val remoteId = row.pickString("id") ?: row.pickLong("id")?.toString()
    val titleSlug = row.pickString("titleSlug")
    val title = row.pickString("title")
    val statusRaw = row.pickString("statusDisplay")
    val lang = row.pickString("lang")
    val timestamp = row.pickLong("timestamp")
    if (remoteId == null || titleSlug == null || title == null) return null
    if (statusRaw == null || lang == null || timestamp == null) return null
    return LeetCodeSubmission(
        remoteId = remoteId,
        titleSlug = titleSlug,
        title = title,
        statusDisplay = if (statusRaw.equals("Accepted", ignoreCase = true) || statusRaw == "通过") "AC" else statusRaw,
        lang = lang,
        runtimeMs = row.pickString("runtime")?.let(::leadingNumber)?.toInt(),
        memoryKb = row.pickString("memory")?.let(::memoryKb),
        submittedAt = Instant.ofEpochSecond(timestamp),
    )
}

/** 取首个空白前的数字("64 ms" → 64.0;"N/A" → null)。 */
private fun leadingNumber(text: String): Double? = text.substringBefore(' ').trim().toDoubleOrNull()

/** "66.3 MB" → KB 整数(四舍五入);解析失败 null。 */
private fun memoryKb(text: String): Int? = leadingNumber(text)?.let { (it * KB_PER_MB).roundToInt() }

/** 内存原文 MB → KB 换算系数(站方 memory 恒为 MB 形态)。 */
private const val KB_PER_MB: Int = 1024
