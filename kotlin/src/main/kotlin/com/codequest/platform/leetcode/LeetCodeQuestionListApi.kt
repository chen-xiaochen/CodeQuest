package com.codequest.platform.leetcode

import com.codequest.spi.ProblemFilter
import com.codequest.spi.TagInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// -------------------------------------------------------------------
// 题目列表
// -------------------------------------------------------------------

/** 列表项(remoteId 即 titleSlug,与旧实现 titleSlug 语义一致)。 */
internal data class LeetCodeQuestionListItem(
    val frontendQuestionId: String,
    val title: String,
    /** 1.6.0:副标题(标题另一语言形态);单语数据源为 null。 */
    val titleSecondary: String? = null,
    val titleSlug: String,
    val difficulty: String,
    val paidOnly: Boolean,
    val topicTags: List<TagInfo>,
    /** 站内做题状态原文("ac"/"AC"/"notac"/"NOT_AC"/null);1.2.1 起透传给 [com.codequest.spi.ProblemSummary.solvedOnPlatform]。 */
    val status: String? = null,
)

internal data class LeetCodeQuestionPage(
    val total: Int,
    val questions: List<LeetCodeQuestionListItem>,
)

/**
 * 题目列表分页查询。[skip]/[limit] 对应旧实现的 offset/limit;
 * [filter] 的 keyword → searchKeywords(CN)/searchKeyword(COM)、
 * difficulty → EASY/MEDIUM/HARD、tags → 标签 slug 列表(协议事实同旧实现);
 * sortBy → CN filters.orderBy / COM sortBy.sortField(白名单,见 [sortField])。
 */
internal suspend fun LeetCodeApi.fetchQuestionPage(
    filter: ProblemFilter,
    skip: Int,
    limit: Int,
): LeetCodeQuestionPage =
    if (variant.isCn) {
        fetchQuestionPageCn(filter, skip, limit)
    } else {
        fetchQuestionPageCom(filter, skip, limit)
    }

/** LeetCode 搜索过滤的难度取值(旧实现 leetCodeDifficulty:EASY/MEDIUM/HARD)。 */
internal fun difficultyFilterValue(raw: String): String? =
    when (raw.lowercase()) {
        "easy" -> "EASY"
        "medium" -> "MEDIUM"
        "hard" -> "HARD"
        else -> null
    }

/**
 * 排序字段白名单过滤(1.8.0 F3,2026-10-03 双站实测锁定):
 * - CN `problemsetQuestionList` 的 `filters.orderBy: QuestionOrderByEnum` 与 COM
 *   `problemsetQuestionListV2` 的 `sortBy.sortField: QuestionSortFieldEnumV2`
 *   共用同名枚举值 `FRONTEND_ID`(题号)/`DIFFICULTY`(Easy→Hard;实测 CN V2 同构);
 *   其余合法值 `AC_RATE`/`FREQUENCY`(V2 另有 `CUSTOM`)本插件无入口,不透传;
 * - 实测方向:两枚举均无 `_ASCENDING` 后缀形态(报错列类型名),CN V1 无方向控制
 *   (FRONTEND_ID 恒升序/1,2,3、DIFFICULTY 恒 Easy 在前),COM V2 另有
 *   `sortOrder: SortOrderEnum`(ASCENDING/DESCENDING),本实现恒 ASCENDING
 *   (排序档位无方向切换);`FRONTEND_QUESTION_ID`/`TITLE`/`QUESTION_ID` 等
 *   常见命名两站均 400(Expected type 枚举名),故白名单外回退 null。
 */
private fun sortField(sortBy: String?): String? =
    when (sortBy) {
        LeetCodeApi.SORT_FIELD_FRONTEND_ID, LeetCodeApi.SORT_FIELD_DIFFICULTY -> sortBy
        else -> null
    }

private suspend fun LeetCodeApi.fetchQuestionPageCn(
    filter: ProblemFilter,
    skip: Int,
    limit: Int,
): LeetCodeQuestionPage {
    val variables =
        buildJsonObject {
            put("skip", skip)
            put("limit", limit)
            put("categorySlug", "all-code-essentials")
            put(
                "filters",
                buildJsonObject {
                    filter.keyword?.let { put("searchKeywords", it) }
                    filter.difficulty?.let { difficultyFilterValue(it.value) }?.let { put("difficulty", it) }
                    if (filter.tags.isNotEmpty()) put("tags", stringArray(filter.tags))
                    // 1.8.0 F3:排序透传(白名单内才发,否则默认序;见 sortField KDoc)
                    sortField(filter.sortBy)?.let { put("orderBy", it) }
                },
            )
        }
    val data = graphql("problemsetQuestionList", LeetCodeGraphQL.PROBLEMSET_QUESTION_LIST_CN, variables)
    val list = data.child("problemsetQuestionList")
    return LeetCodeQuestionPage(
        total = list["total"]?.jsonPrimitive?.intOrNull ?: 0,
        questions =
            list["questions"]?.jsonArray.orEmpty().map { element ->
                val q = element.jsonObject
                val enTitle = q["title"]?.jsonPrimitive?.content.orEmpty()
                // 旧实现事实(UI 三处消费):titleCn 非空优先(CN 中文),title 兜底;
                // 1.6.0:另一侧标题不再丢弃,存 titleSecondary(中文为主英文为辅)
                val cnTitle = q["titleCn"]?.jsonPrimitive?.contentOrNullIfNull().orEmpty()
                val (primary, secondary) =
                    if (cnTitle.isNotEmpty()) cnTitle to enTitle else enTitle to null
                LeetCodeQuestionListItem(
                    frontendQuestionId = q["frontendQuestionId"]?.jsonPrimitive?.content.orEmpty(),
                    title = primary,
                    titleSecondary = secondary?.takeIf { it.isNotEmpty() },
                    titleSlug = q["titleSlug"]?.jsonPrimitive?.content.orEmpty(),
                    difficulty = q["difficulty"]?.jsonPrimitive?.content.orEmpty(),
                    paidOnly = q["paidOnly"]?.jsonPrimitive?.content == "true",
                    status = q["status"]?.jsonPrimitive?.contentOrNullIfNull(),
                    topicTags = parseTopicTags(q),
                )
            },
    )
}

/**
 * topicTags 数组 → [TagInfo](1.6.0):name 原文、slug、nameTranslated→中文名;
 * 三字段按站点/查询差异缺失时为 null(CN 列表/题单带 nameTranslated,COM 仅
 * name+slug,studyPlanV2Detail 双站同构带全三字段)。
 */
internal fun parseTopicTags(question: JsonObject): List<TagInfo> =
    question["topicTags"]
        ?.jsonArray
        .orEmpty()
        .mapNotNull { element ->
            val tag = element.jsonObject
            val name = tag["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            TagInfo(
                name = name,
                slug = tag["slug"]?.jsonPrimitive?.contentOrNullIfNull()?.takeIf { it.isNotEmpty() },
                nameCn = tag["nameTranslated"]?.jsonPrimitive?.contentOrNullIfNull()?.takeIf { it.isNotEmpty() },
            )
        }

private suspend fun LeetCodeApi.fetchQuestionPageCom(
    filter: ProblemFilter,
    skip: Int,
    limit: Int,
): LeetCodeQuestionPage {
    val variables =
        buildJsonObject {
            put("skip", skip)
            put("limit", limit)
            put("categorySlug", "all-code-essentials")
            put("searchKeyword", filter.keyword.orEmpty())
            put(
                "filters",
                buildJsonObject {
                    // 空子过滤结构为旧实现逐字事实(服务端要求完整 filter 骨架)
                    put(
                        "companyFilter",
                        buildJsonObject {
                            put("companySlugs", stringArray(emptyList()))
                            put("operator", "IS")
                        },
                    )
                    put(
                        "positionFilter",
                        buildJsonObject {
                            put("positionSlugs", stringArray(emptyList()))
                            put("operator", "IS")
                        },
                    )
                    put("acceptanceFilter", buildJsonObject { })
                    put("frequencyFilter", buildJsonObject { })
                    put(
                        "languageFilter",
                        buildJsonObject {
                            put("languageSlugs", stringArray(emptyList()))
                            put("operator", "IS")
                        },
                    )
                    put(
                        "difficultyFilter",
                        buildJsonObject {
                            put(
                                "difficulties",
                                stringArray(listOfNotNull(filter.difficulty?.let { difficultyFilterValue(it.value) })),
                            )
                            put("operator", "IS")
                        },
                    )
                    put(
                        "premiumFilter",
                        buildJsonObject {
                            put("premiumStatus", stringArray(emptyList()))
                            put("operator", "IS")
                        },
                    )
                    put(
                        "statusFilter",
                        buildJsonObject {
                            put("questionStatuses", stringArray(emptyList()))
                            put("operator", "IS")
                        },
                    )
                    put(
                        "topicFilter",
                        buildJsonObject {
                            put("topicSlugs", stringArray(filter.tags))
                            put("operator", "IS")
                        },
                    )
                    put("filterCombineType", "ALL")
                },
            )
            put(
                "sortBy",
                buildJsonObject {
                    // 1.8.0 F3:sortBy 透传(白名单内替换,未知/空照旧 CUSTOM;sortOrder
                    // 恒 ASCENDING——排序档位无方向切换;见 sortField KDoc)
                    put("sortField", sortField(filter.sortBy) ?: SORT_FIELD_CUSTOM)
                    put("sortOrder", "ASCENDING")
                },
            )
        }
    val data = graphql("problemsetQuestionListV2", LeetCodeGraphQL.PROBLEMSET_QUESTION_LIST_V2, variables)
    val list = data.child("problemsetQuestionListV2")
    return LeetCodeQuestionPage(
        total = list["totalLength"]?.jsonPrimitive?.intOrNull ?: 0,
        questions =
            list["questions"]?.jsonArray.orEmpty().map { element ->
                val q = element.jsonObject
                LeetCodeQuestionListItem(
                    frontendQuestionId = q["questionFrontendId"]?.jsonPrimitive?.content.orEmpty(),
                    title = q["title"]?.jsonPrimitive?.content.orEmpty(),
                    titleSlug = q["titleSlug"]?.jsonPrimitive?.content.orEmpty(),
                    difficulty = q["difficulty"]?.jsonPrimitive?.content.orEmpty(),
                    paidOnly = q["paidOnly"]?.jsonPrimitive?.content == "true",
                    status = q["status"]?.jsonPrimitive?.contentOrNullIfNull(),
                    // 1.6.0:V2 查询补 topicTags(name+slug;COM 无 nameTranslated,
                    // 中文名由 tag 表已 enrich 的行回退);列表无中文字段(V2 实测
                    // translatedTitle 请求不返回),titleSecondary 为 null
                    topicTags = parseTopicTags(q),
                )
            },
    )
}

/** COM V2 无排序输入时的兜底值(旧实现逐字事实,隐藏已解等筛选下的默认序)。 */
private const val SORT_FIELD_CUSTOM: String = "CUSTOM"
