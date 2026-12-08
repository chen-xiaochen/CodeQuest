package com.codequest.platform.leetcode

import com.codequest.core.model.OJException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// -------------------------------------------------------------------
// 题解列表
// -------------------------------------------------------------------

/** 单次题解列表拉取条数(旧实现列表页默认量级)。 */
internal const val DEFAULT_SOLUTION_LIMIT: Int = 20

internal data class LeetCodeSolutionArticle(
    val uuid: String,
    val title: String,
    val slug: String,
)

/**
 * 官方题解列表(CN questionTopicsList / COM ugcArticleSolutionArticles)。
 * [orderBy] 为排序键(WP41,默认 HOT 同旧实现;映射见
 * [solutionOrderByGraphQLValue]);解析大小写不敏感,未知值回退 HOT。
 */
internal suspend fun LeetCodeApi.fetchSolutionArticles(
    questionSlug: String,
    orderBy: String? = null,
    limit: Int = DEFAULT_SOLUTION_LIMIT,
): List<LeetCodeSolutionArticle> {
    val operationName: String
    val query: String
    val dataField: String
    if (variant.isCn) {
        operationName = "questionTopicsList"
        query = LeetCodeGraphQL.SOLUTION_ARTICLES_CN
        dataField = "questionSolutionArticles"
    } else {
        operationName = "ugcArticleSolutionArticles"
        query = LeetCodeGraphQL.SOLUTION_ARTICLES_COM
        dataField = "ugcArticleSolutionArticles"
    }
    val variables =
        buildJsonObject {
            put("skip", 0)
            put("first", limit)
            put("questionSlug", questionSlug)
            // WP41:排序键映射;COM+oldest 无对应值,按旧实现发 JsonNull
            put(
                "orderBy",
                solutionOrderByGraphQLValue(variant, orderBy)?.let(::JsonPrimitive) ?: JsonNull,
            )
            put("userInput", "")
            put("tagSlugs", stringArray(emptyList()))
        }
    val data = graphql(operationName, query, variables)
    return data.child(dataField)["edges"]?.jsonArray.orEmpty().map { edge ->
        val node = edge.jsonObject.child("node")
        LeetCodeSolutionArticle(
            uuid = node["uuid"]?.jsonPrimitive?.content.orEmpty(),
            title = node["title"]?.jsonPrimitive?.content.orEmpty(),
            slug = node["slug"]?.jsonPrimitive?.content.orEmpty(),
        )
    }
}

/**
 * 题解排序键(REST/桥 camelCase)→ 站点 GraphQL orderBy 变量(WP41;
 * 旧 LeetCodeQuestionSolutionArticlesOrderBy 逐字事实):
 *
 * | 键          | CN               | COM           |
 * |-------------|------------------|---------------|
 * | mostUpvote  | MOST_UPVOTE      | MOST_UPVOTE   |
 * | hot         | HOT              | HOT           |
 * | newest      | NEWEST_TO_OLDEST | MOST_RECENT   |
 * | oldest      | OLDEST_TO_NEWEST | (无,发 null) |
 *
 * null/空/未知键回退 HOT(旧实现默认;端点侧不校验,消费方为自家前端下拉)。
 * 解析大小写不敏感、忽略首尾空白。
 */
internal fun solutionOrderByGraphQLValue(
    variant: LeetCodeVariant,
    orderBy: String?,
): String? {
    val key = orderBy?.trim()?.lowercase()
    return when (key) {
        "mostupvote" -> "MOST_UPVOTE"
        null, "", "hot" -> "HOT"
        "newest" -> if (variant.isCn) "NEWEST_TO_OLDEST" else "MOST_RECENT"
        "oldest" -> if (variant.isCn) "OLDEST_TO_NEWEST" else null
        else -> "HOT"
    }
}

/** 官方题解正文(WP31;content 为 Markdown 原文,COM 站点为二次转义形态)。 */
internal data class LeetCodeSolutionArticleDetail(
    val title: String,
    val slug: String,
    val content: String,
)

/**
 * 官方题解正文(CN `discussTopic` → `data.solutionArticle` / COM
 * `ugcArticleSolutionArticle` → `data.ugcArticleSolutionArticle`,
 * 变量均为 `{slug}`——旧 getSolutionArticle 事实)。content 缺失
 * (文章不可见/会员限定)抛 [OJException];COM 站点的反转义由
 * [LeetCodeSolutions] 承担(与旧 ArticleDetailPresenter 同层)。
 */
internal suspend fun LeetCodeApi.fetchSolutionArticleDetail(articleSlug: String): LeetCodeSolutionArticleDetail {
    val operationName: String
    val query: String
    val dataField: String
    if (variant.isCn) {
        operationName = "discussTopic"
        query = LeetCodeGraphQL.SOLUTION_ARTICLE_CN
        dataField = "solutionArticle"
    } else {
        operationName = "ugcArticleSolutionArticle"
        query = LeetCodeGraphQL.SOLUTION_ARTICLE_COM
        dataField = "ugcArticleSolutionArticle"
    }
    val variables =
        buildJsonObject {
            put("slug", articleSlug)
        }
    val data = graphql(operationName, query, variables)
    val node =
        data[dataField] as? JsonObject
            ?: throw OJException("LeetCode 题解文章不存在或不可见: $articleSlug")
    val content =
        node["content"]?.jsonPrimitive?.contentOrNullIfNull()
            ?: throw OJException("LeetCode 题解文章正文不可见(可能需要登录或会员): $articleSlug")
    return LeetCodeSolutionArticleDetail(
        title = node["title"]?.jsonPrimitive?.content.orEmpty(),
        slug = node["slug"]?.jsonPrimitive?.content ?: articleSlug,
        content = content,
    )
}
