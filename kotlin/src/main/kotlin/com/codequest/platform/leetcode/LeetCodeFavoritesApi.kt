package com.codequest.platform.leetcode

import com.codequest.core.model.AuthExpiredException
import com.codequest.core.model.OJException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// -------------------------------------------------------------------
// 学习计划(1.6.0)
// -------------------------------------------------------------------

/**
 * 学习计划详情(`studyPlanV2Detail`,全量单次返回):拍平 planSubGroups.questions,
 * total = 题目总数。会员计划未订阅时 questions 为空(premiumOnly=true),
 * slug 不存在时 data 字段为 null → 抛 [OJException](与 GraphQL 缺字段口径一致)。
 */
internal suspend fun LeetCodeApi.fetchStudyPlanDetail(planSlug: String): LeetCodeQuestionPage {
    val variables =
        buildJsonObject {
            put("planSlug", planSlug)
        }
    val data = graphql("studyPlanV2Detail", LeetCodeGraphQL.STUDY_PLAN_DETAIL, variables)
    val plan = data.child("studyPlanV2Detail")
    val questions =
        plan["planSubGroups"]
            ?.jsonArray
            .orEmpty()
            .flatMap { group ->
                group.jsonObject["questions"]?.jsonArray.orEmpty().map { element ->
                    val q = element.jsonObject
                    val enTitle = q["title"]?.jsonPrimitive?.content.orEmpty()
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
                        topicTags = parseTopicTags(q),
                    )
                }
            }
    return LeetCodeQuestionPage(total = questions.size, questions = questions)
}

// -------------------------------------------------------------------
// 我的收藏题单(WP56)
// -------------------------------------------------------------------

/** 收藏夹条目(slug 即 [fetchFavoriteQuestionPage] 的 favoriteSlug 输入)。 */
internal data class LeetCodeFavorite(
    val slug: String,
    val name: String,
    val questionCount: Int,
)

/**
 * 我的收藏夹清单——GraphQL `favoritesLists`(WP56 实测探测):spec 预估的
 * `favoriteFolders` 在两站点 schema 均不存在,真实查询为
 * `favoritesLists.allFavorites`;COM FavoriteNode 直出 slug/questionCount,
 * CN 无此二字段(slug 回退 id、题数按 questions 长度计,字段宽容解析)。
 * 匿名请求合法返回空数组;异常交由调用方降级 REST。
 */
internal suspend fun LeetCodeApi.fetchFavoriteFolders(): List<LeetCodeFavorite> {
    val data =
        graphql(
            "favoritesLists",
            if (variant.isCn) LeetCodeGraphQL.FAVORITES_LISTS_CN else LeetCodeGraphQL.FAVORITES_LISTS,
            buildJsonObject { },
        )
    val favorites = data.child("favoritesLists")["allFavorites"]?.jsonArray
    return favorites.orEmpty().mapNotNull { element ->
        val node = element.jsonObject
        val name = node.pickString("name") ?: return@mapNotNull null
        val slug = node.pickString("slug", "id") ?: return@mapNotNull null
        LeetCodeFavorite(
            slug = slug,
            name = name,
            questionCount =
                node.pickInt("questionCount")
                    ?: node["questions"]?.jsonArray?.size ?: 0,
        )
    }
}

/**
 * 我的收藏夹清单备选——REST `GET /api/list_favorites/`(旧插件端点事实,
 * WP56):顶层 `favorites` 数组(裸数组亦可),条目字段宽容解析
 * (key/slug/id → slug,questions_count/questionCount → 题数)。
 */
internal suspend fun LeetCodeApi.fetchFavoritesViaRest(): List<LeetCodeFavorite> {
    val raw = transport.get(variant.id, variant.listFavoritesUrl, csrfHeaders())
    val favorites =
        json.parseToJsonElement(raw).let { element ->
            (element as? JsonArray) ?: element.jsonObject["favorites"] as? JsonArray
        } ?: return emptyList()
    return favorites.mapNotNull { element ->
        val node = element.jsonObject
        val name = node.pickString("name") ?: return@mapNotNull null
        val slug = node.pickString("key", "slug", "id") ?: return@mapNotNull null
        LeetCodeFavorite(
            slug = slug,
            name = name,
            questionCount = node.pickInt("questions_count", "questionCount", "questionsCount") ?: 0,
        )
    }
}

// -------------------------------------------------------------------
// 收藏写(1.9.0 F1)
// -------------------------------------------------------------------

/**
 * 定位默认收藏夹 idHash(1.9.0 F1)——GraphQL `favoritesLists` 的 idHash
 * 变体查询(见 [LeetCodeGraphQL.FAVORITES_LISTS_ID_HASH])。协议实测
 * (2026-10-03 双站匿名):
 * - FavoriteNode **无 isDefaultFavorite 标记字段**(CN 实测「Cannot query
 *   field」),默认夹按 `name == "Favorite"` 认定——插件源事实
 *   (leetcode-extension-main leetcode.ts getUser:`private_favorites.find(
 *   name === "Favorite").id_hash`,两站共用);无同名夹 fallback 首个含
 *   idHash 的夹(站方命名漂移兜底,spec §1.2「缺失则 fallback 首夹」);
 * - 匿名请求合法返回空 allFavorites 数组 → **空列表视为未登录**抛
 *   [AuthExpiredException](登录态下默认夹恒存在,插件源同样以此为先决)。
 *
 * **进程内缓存**:首次定位后 @Volatile 缓存,后续写操作零额外往返;
 * 登录态变化(AuthApi refresh/logout)**不失效**——idHash 随账号走,换号
 * 场景由 IDE 重启或 [invalidateDefaultFavoriteCache](测试用)收敛,接受。
 */
internal suspend fun LeetCodeApi.fetchDefaultFavoriteIdHash(): String {
    cachedDefaultFavoriteIdHash?.let { return it }
    val data = graphql("favoritesLists", LeetCodeGraphQL.FAVORITES_LISTS_ID_HASH, buildJsonObject { })
    val favorites = data.child("favoritesLists")["allFavorites"]?.jsonArray
    val nodes = favorites.orEmpty().mapNotNull { it as? JsonObject }
    val idHash =
        nodes
            .firstOrNull { it.pickString("name") == DEFAULT_FAVORITE_NAME }
            ?.pickString("idHash")
            ?: nodes.firstNotNullOfOrNull { it.pickString("idHash") }
            ?: throw AuthExpiredException(
                "LeetCode 收藏夹列表为空或均缺 idHash(未登录,匿名请求返回空数组;详见 fetchDefaultFavoriteIdHash KDoc)",
            )
    cachedDefaultFavoriteIdHash = idHash
    return idHash
}

/** 清空默认夹 idHash 缓存(测试钩子;生产路径无消费方,见 KDoc 取舍)。 */
internal fun LeetCodeApi.invalidateDefaultFavoriteCache() {
    cachedDefaultFavoriteIdHash = null
}

/**
 * 加入默认收藏夹 mutation `addQuestionToFavorite`(1.9.0 F1;协议事实见
 * [LeetCodeGraphQL.ADD_QUESTION_TO_FAVORITE]):`{favoriteIdHash, questionId}`
 * (questionId 为数字主档 id,ProblemStatement.questionId 同源),响应
 * `{ok, error}`——ok=false 抛 [OJException](附站方 error 文案),未登录
 * 走 errors 信封同样抛 [OJException](CN 实测「用户未登录」信封,REST
 * 消费方按 502 回滚;transport 层 HTTP 401/403 抛的 [AuthExpiredException]
 * 原样透传不上抛转换)。重复加入站方幂等 ok=true 不视为失败。
 */
internal suspend fun LeetCodeApi.addToDefaultFavorite(questionId: String): Unit =
    mutateFavorite("addQuestionToFavorite", LeetCodeGraphQL.ADD_QUESTION_TO_FAVORITE, questionId)

/**
 * 从默认收藏夹移除 mutation `removeQuestionFromFavorite`(1.9.0 F1;骨架同
 * [addToDefaultFavorite])。**幂等语义**:题目不在夹中站方返回 ok=true 视为
 * 成功(插件源 starProblem 同一链路,spec §1.1 声明);其余错误形态同
 * [addToDefaultFavorite]。
 */
internal suspend fun LeetCodeApi.removeFromDefaultFavorite(questionId: String): Unit =
    mutateFavorite("removeQuestionFromFavorite", LeetCodeGraphQL.REMOVE_QUESTION_FROM_FAVORITE, questionId)

/** 收藏写公共骨架:定位默认夹 → mutation → ok=false/缺字段抛 [OJException]。 */
private suspend fun LeetCodeApi.mutateFavorite(
    operationName: String,
    query: String,
    questionId: String,
) {
    val variables =
        buildJsonObject {
            put("favoriteIdHash", fetchDefaultFavoriteIdHash())
            put("questionId", questionId)
        }
    val data = graphql(operationName, query, variables)
    val node =
        data[operationName] as? JsonObject
            ?: throw OJException("LeetCode $operationName 响应缺少 $operationName 字段: $data")
    if (node["ok"]?.jsonPrimitive?.content != "true") {
        val error = node.pickString("error").orEmpty()
        throw OJException("LeetCode $operationName 站方拒绝(ok=false${if (error.isEmpty()) "" else ": $error"})")
    }
}

/** 多候选字段名宽容取首个整数值(数字/字符串两种承载形态)。 */
private fun JsonObject.pickInt(vararg names: String): Int? =
    names.firstNotNullOfOrNull { name ->
        (this[name] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.let { it.intOrNull ?: it.content.toIntOrNull() }
    }

/** 默认收藏夹名(1.9.0 F1,插件源 getUser 事实:name === "Favorite";无标记字段,见 fetchDefaultFavoriteIdHash KDoc)。 */
private const val DEFAULT_FAVORITE_NAME: String = "Favorite"
