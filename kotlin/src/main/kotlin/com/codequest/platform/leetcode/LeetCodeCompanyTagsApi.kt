package com.codequest.platform.leetcode

import com.codequest.spi.ProblemFilter
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// -------------------------------------------------------------------
// 公司题单(WP42)
// -------------------------------------------------------------------

/**
 * 公司列表(`questionCompanyTagsV2`,变量为空对象——旧 getQuestionCompanyTags 事实):
 * CN 响应 `data.companyTagsV2.companyTagInfoNodes`(questionCount 为 companyQuestionNum
 * 别名)、COM 响应 `data.companyTags`,查询文本与响应路径均按站点分支。
 */
internal suspend fun LeetCodeApi.fetchCompanyTags(): List<LeetCodeCompanyTag> {
    val data =
        graphql(
            "questionCompanyTagsV2",
            if (variant.isCn) LeetCodeGraphQL.QUESTION_COMPANY_TAGS_V2_CN else LeetCodeGraphQL.QUESTION_COMPANY_TAGS_V2,
            buildJsonObject { },
        )
    val nodes =
        if (variant.isCn) {
            data.child("companyTagsV2")["companyTagInfoNodes"]?.jsonArray
        } else {
            data["companyTags"]?.jsonArray
        }
    return nodes.orEmpty().map { element ->
        val node = element.jsonObject
        LeetCodeCompanyTag(
            name = node["name"]?.jsonPrimitive?.content.orEmpty(),
            slug = node["slug"]?.jsonPrimitive?.content.orEmpty(),
            questionCount = node["questionCount"]?.jsonPrimitive?.intOrNull ?: 0,
        )
    }
}

/** 公司标签(旧 LeetCodeQuestionCompanyTag:name/slug/questionCount;id 无消费方不透出)。 */
internal data class LeetCodeCompanyTag(
    val name: String,
    val slug: String,
    val questionCount: Int,
)

/**
 * 公司题单分页查询(`favoriteQuestionList`,旧 searchCompanyChallenges 逐字事实;
 * WP56 起委托泛化查询 [fetchFavoriteQuestionPage],线协议不变):
 *
 * - `favoriteSlug` = [companySlugs] 首项 +(`-$interviewPeriodSlug` 后缀,非 null 时);
 * - 其余公司进 `filtersV2.companyFilter.companySlugs`;
 * - [companySlugs] 为空时直接返回空页、不发请求(旧 Presenter 同款守卫)。
 */
internal suspend fun LeetCodeApi.fetchCompanyQuestionPage(
    companySlugs: List<String>,
    interviewPeriodSlug: String?,
    filter: ProblemFilter,
    skip: Int,
    limit: Int,
): LeetCodeQuestionPage {
    if (companySlugs.isEmpty()) return LeetCodeQuestionPage(total = 0, questions = emptyList())
    val favorite = companySlugs.first()
    val favoriteSlug = interviewPeriodSlug?.let { "$favorite-$it" } ?: favorite
    return fetchFavoriteQuestionPage(favoriteSlug, companySlugs.drop(1), filter, skip, limit)
}

/**
 * 题单分页查询泛化(WP56,`favoriteQuestionList`):任意收藏夹/学习计划 slug 的
 * 单页查询,公司题单([fetchCompanyQuestionPage])与其他题单共用。
 *
 * - [favoriteSlug] 原样进查询变量(公司题单 = 首公司 + 期间后缀);
 * - [extraCompanySlugs] 进 `filtersV2.companyFilter.companySlugs`(公司题单多公司
 *   交集;纯收藏夹/学习计划查询传空);
 * - [filter] 的 difficulty → difficultyFilter、tags → topicFilter;keyword 无对应
 *   输入(旧实现恒发空串 `searchKeyword: ""`,题单查询面板无关键字入口);
 * - `sortBy` 恒 `{CUSTOM, ASCENDING}`(旧实现无排序输入时的兜底值);
 * - `filtersV2` 为完整骨架(空子过滤结构为服务端要求的旧实现逐字事实)。
 *
 * 响应项 `translatedTitle` 非空优先(旧 LeetCodeChallengeListItem.titleCn 语义)。
 */
internal suspend fun LeetCodeApi.fetchFavoriteQuestionPage(
    favoriteSlug: String,
    extraCompanySlugs: List<String>,
    filter: ProblemFilter,
    skip: Int,
    limit: Int,
): LeetCodeQuestionPage {
    val variables =
        buildJsonObject {
            put("skip", skip)
            put("limit", limit)
            put("favoriteSlug", favoriteSlug)
            put(
                "filtersV2",
                buildJsonObject {
                    put(
                        "companyFilter",
                        buildJsonObject {
                            put("companySlugs", stringArray(extraCompanySlugs))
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
                    put("sortField", "CUSTOM")
                    put("sortOrder", "ASCENDING")
                },
            )
            put("searchKeyword", "")
        }
    val data =
        graphql(
            "favoriteQuestionList",
            if (variant.isCn) LeetCodeGraphQL.FAVORITE_QUESTION_LIST_CN else LeetCodeGraphQL.FAVORITE_QUESTION_LIST,
            variables,
        )
    val list = data.child("favoriteQuestionList")
    return LeetCodeQuestionPage(
        total = list["total"]?.jsonPrimitive?.intOrNull ?: 0,
        questions =
            list["questions"]?.jsonArray.orEmpty().map { element ->
                val q = element.jsonObject
                val enTitle = q["title"]?.jsonPrimitive?.content.orEmpty()
                // 字段名与普通列表不同:questionFrontendId / translatedTitle(旧模型
                // 即以 frontendQuestionId/titleCn 别名承载);1.6.0 双语同 CN 列表规则
                val translated = q["translatedTitle"]?.jsonPrimitive?.contentOrNullIfNull().orEmpty()
                val (primary, secondary) =
                    if (translated.isNotEmpty()) translated to enTitle else enTitle to null
                LeetCodeQuestionListItem(
                    frontendQuestionId = q["questionFrontendId"]?.jsonPrimitive?.content.orEmpty(),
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
