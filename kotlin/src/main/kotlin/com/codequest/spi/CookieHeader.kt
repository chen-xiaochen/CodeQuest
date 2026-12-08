package com.codequest.spi

/** `LEETCODE_SESSION=xxx; csrftoken=yyy` → map(cookie 值可含 `=`，按首个 `=` 切分)。 */
internal fun parseCookieHeader(header: String): Map<String, String> =
    header
        .split(';')
        .mapNotNull { pair ->
            val trimmed = pair.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            val idx = trimmed.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            trimmed.take(idx) to trimmed.substring(idx + 1)
        }.toMap()
