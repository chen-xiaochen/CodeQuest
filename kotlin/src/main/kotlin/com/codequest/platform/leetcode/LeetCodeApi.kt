package com.codequest.platform.leetcode

import com.codequest.core.model.OJException
import com.codequest.spi.OJTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * LeetCode API 封装(WP19):GraphQL / REST 端点到 Kotlin 数据的纯映射层。
 *
 * 端点与协议事实沿用旧 Scala 实现(LeetCodeApi.scala):
 * - 登录态:`globalData` 查询 → `data.userStatus.isSignedIn`;
 * - 题目列表:CN `problemsetQuestionList`(skip/limit/filters + orderBy 排序)、COM
 *   `problemsetQuestionListV2`(skip/limit/searchKeyword/filtersV2 结构 + sortBy);
 * - 题目详情:`questionData`(titleSlug → content,HTML);
 * - 提交:REST `POST /problems/{slug}/submit/`(`{lang, question_id, typed_code}`,
 *   snake_case 信封),响应 `{submission_id}`;
 * - 提交轮询:REST `GET /submissions/detail/{id}/check/`(`state` ∈ STARTED/PENDING/SUCCESS,
 *   SUCCESS 时 `status_msg` 给出判定);
 * - 题解列表:CN `questionTopicsList` → `data.questionSolutionArticles`、
 *   COM `ugcArticleSolutionArticles` → `data.ugcArticleSolutionArticles`;
 * - 题解正文(WP31):CN `discussTopic` → `data.solutionArticle`、COM
 *   `ugcArticleSolutionArticle` → `data.ugcArticleSolutionArticle`
 *   (content 为 Markdown 原文,COM 站点为二次转义形态);
 * - 公司题单(WP42):公司列表 `questionCompanyTagsV2`(CN 走 companyTagsV2.
 *   companyTagInfoNodes / COM 走 companyTags)、公司题单 `favoriteQuestionList`
 *   (favoriteSlug = 公司 slug[-期间后缀],filtersV2 完整骨架同 problemsetQuestionListV2);
 * - 题单/收藏夹(WP56):题单分页泛化为任意 favoriteSlug(公司/学习计划/收藏夹
 *   共用 [fetchFavoriteQuestionPage]);我的收藏夹清单 GraphQL `favoritesLists`
 *   (spec 预估的 favoriteFolders 两站点 schema 均不存在,实测改用真实查询)+
 *   REST `GET /api/list_favorites/` 备选;
 * - 云端测试(WP53):REST `POST /problems/{slug}/interpret_solution/`
 *   (`{lang, data_input, question_id, typed_code}`)→ `{interpret_id}`,轮询同族
 *   `GET /submissions/detail/{interpretId}/check/` 到 state == SUCCESS
 *   (字段全集 = 旧 LeetCodeRunResult.Success);
 * - 站内提交历史(1.7.0 F2):GraphQL `submissionList`(offset/limit,用户全局
 *   倒序)→ `submissions[]` + `lastKey`(null = 无更多);runtime/memory 为字符串
 *   原文,解析成毫秒/KB,失败降级 null;
 * - 收藏写(1.9.0 F1):mutation `addQuestionToFavorite`/`removeQuestionFromFavorite`
 *   (`{favoriteIdHash, questionId}` → `{ok, error}`;questionId 为 **String!** 非
 *   ID!,2026-10-03 CN 实测)+ 默认夹定位 `favoritesLists` idHash 变体(FavoriteNode
 *   无 isDefaultFavorite 标记,按 name=="Favorite" 认定,插件源锁定);
 * - 题目提示(1.9.0 F2):GraphQL `questionHints` → `data.question.hints` 字符串
 *   数组(双站匿名可查,失败降级空表)。
 *
 * 收藏初始态降级声明(1.9.0 F1,spec §1.2 如实记录):`questionData` 的
 * QuestionNode **无收藏态字段**——isFavorited/isFavorite/favorite/favorited/
 * isInMyFavorites 2026-10-03 CN 匿名实测全部「Cannot query field」,故
 * ProblemStatement 不透出收藏态,前端中性星标 + 首次点击后本地记忆。
 *
 * 所有请求携带 `x-csrftoken` + `Referer`(csrftoken 取自 `/api/home/` 种下的 cookie,
 * 缺失时为空串,与旧实现一致)。非 2xx 已由 [OJTransport] 翻译为领域异常;
 * GraphQL `errors` 信封与结构缺失抛 [OJException]。
 */
class LeetCodeApi(
    internal val variant: LeetCodeVariant,
    internal val transport: OJTransport,
) {
    internal val json = Json

    // -------------------------------------------------------------------
    // 公共请求底座
    // -------------------------------------------------------------------

    /** GET /api/home/ 触发 Set-Cookie csrftoken,返回该平台 Jar 中的 csrftoken(缺失为空串)。 */
    internal suspend fun fetchCsrfToken(): String {
        transport.get(variant.id, variant.csrfUrl)
        return transport.cookies(variant.id, variant.homeUrl)["csrftoken"].orEmpty()
    }

    /** 旧实现 commonHeaders:x-csrftoken + Referer。 */
    internal suspend fun csrfHeaders(): Map<String, String> =
        mapOf(
            "x-csrftoken" to fetchCsrfToken(),
            "Referer" to variant.homeUrl,
        )

    /** GraphQL 收口:校验 errors 信封并取出 data 对象。 */
    internal suspend fun graphql(
        operationName: String,
        query: String,
        variables: JsonObject,
    ): JsonObject {
        val raw =
            transport.postGraphQL(
                platformId = variant.id,
                url = variant.graphqlUrl,
                query = query,
                variables = variables.toString(),
                operationName = operationName,
                headers = csrfHeaders(),
            )
        val body = json.parseToJsonElement(raw).jsonObject
        body["errors"]?.let { errors ->
            if (errors is JsonObject || errors.jsonArray.isNotEmpty()) {
                throw OJException("LeetCode GraphQL '$operationName' 返回 errors: $errors")
            }
        }
        return body["data"] as? JsonObject
            ?: throw OJException("LeetCode GraphQL '$operationName' 响应缺少 data 字段(可能为 null)")
    }

    internal fun JsonObject.child(name: String): JsonObject = this[name]?.jsonObject ?: throw OJException("LeetCode 响应缺少字段 '$name': $this")

    // -------------------------------------------------------------------
    // 登录态
    // -------------------------------------------------------------------

    /** 登录态查询结果。 */
    data class LeetCodeUserStatus(
        val isSignedIn: Boolean,
        val username: String?,
        val userSlug: String?,
    )

    /** `globalData` → data.userStatus(isSignedIn / username / userSlug)。 */
    suspend fun fetchUserStatus(): LeetCodeUserStatus {
        val data = graphql("globalData", LeetCodeGraphQL.GLOBAL_DATA, buildJsonObject { })
        val status = data.child("userStatus")
        return LeetCodeUserStatus(
            isSignedIn =
                status["isSignedIn"]?.jsonPrimitive?.content?.toBooleanStrict()
                    ?: throw OJException("LeetCode userStatus 缺少 isSignedIn"),
            username = status["username"]?.jsonPrimitive?.contentOrNullIfNull(),
            userSlug = status["userSlug"]?.jsonPrimitive?.contentOrNullIfNull(),
        )
    }

    /** 默认收藏夹 idHash 的进程内缓存(见 [fetchDefaultFavoriteIdHash])。 */
    @Volatile
    internal var cachedDefaultFavoriteIdHash: String? = null

    companion object {
        /** LeetCode 单次题目列表请求上限(协议限制 100)。 */
        const val MAX_PAGE_SIZE: Int = 100

        /**
         * 排序协议枚举值(1.8.0 F3 实测,见 [sortField] KDoc):端点层把对外值域
         * (`id`/`difficulty`)映射到这两个名字透传(值形态即协议枚举名,SPI 契约)。
         */
        const val SORT_FIELD_FRONTEND_ID: String = "FRONTEND_ID"
        const val SORT_FIELD_DIFFICULTY: String = "DIFFICULTY"

        /** 错误响应截断长度(WP36 详情解析失败信息)。 */
        internal const val SNIPPET: Int = 200
    }
}

/** List<String> → JsonArray(builders 无 Iterable 重载,逐项 add)。 */
internal fun stringArray(values: List<String>): JsonArray =
    buildJsonArray {
        values.forEach { add(it) }
    }

/** JSON null 字段 → Kotlin null(content 访问对 JsonNull 会抛异常,先判空)。 */
internal fun JsonPrimitive.contentOrNullIfNull(): String? = if (this is JsonNull) null else content

/** 多候选字段名宽容取首个非空字符串值(WP56 收藏夹条目:站点/接口形态不一)。 */
internal fun JsonObject.pickString(vararg names: String): String? =
    names.firstNotNullOfOrNull { name ->
        (this[name] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?.takeIf { it.isNotEmpty() }
    }

/** 多候选字段名宽容取首个长整数值(数字/字符串两种承载形态;submissionList 的 id/timestamp)。 */
internal fun JsonObject.pickLong(vararg names: String): Long? =
    names.firstNotNullOfOrNull { name ->
        (this[name] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.let { it.longOrNull ?: it.contentOrNullIfNull()?.toLongOrNull() }
    }

/** 数字字段兼容解析(WP36):/check/ 计数有时以字符串承载。 */
internal fun JsonPrimitive.flexibleIntOrNull(): Int? = intOrNull ?: contentOrNullIfNull()?.toIntOrNull()

/** 字符串数组字段宽容解析(WP53):null/JsonNull/非数组/含 null 元素一律降级为空或跳过。 */
internal fun JsonElement?.stringListOrEmpty(): List<String> =
    (
        (this as? JsonArray)
            ?.mapNotNull { el ->
                (el as? JsonPrimitive)
                    ?.takeIf { it !is JsonNull }
                    ?.content
            }
    ).orEmpty()
