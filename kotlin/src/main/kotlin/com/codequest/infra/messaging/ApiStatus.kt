package com.codequest.infra.messaging

/** 各 *Api 共用的 HTTP 状态码。 */
internal const val STATUS_OK = 200
internal const val STATUS_BAD_REQUEST = 400
internal const val STATUS_UNAUTHORIZED = 401
internal const val STATUS_FORBIDDEN = 403
internal const val STATUS_NOT_FOUND = 404
internal const val STATUS_INTERNAL_ERROR = 500
internal const val STATUS_BAD_GATEWAY = 502
internal const val STATUS_RATE_LIMITED = 429

internal const val MILLIS_PER_SECOND = 1000L
internal const val DEFAULT_RETRY_AFTER_SECONDS = 1L

/** 毫秒 → 秒向上取整(Retry-After 头,至少 1 秒;平台未给重试建议时用默认值)。 */
internal fun retryAfterSeconds(retryAfterMs: Long?): Long {
    val millis = retryAfterMs ?: DEFAULT_RETRY_AFTER_SECONDS * MILLIS_PER_SECOND
    return ((millis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND).coerceAtLeast(DEFAULT_RETRY_AFTER_SECONDS)
}
