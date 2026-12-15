package com.codequest.infra.settings

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.application.ApplicationManager

/**
 * AI 伴学 API Key 存储(2.2.0):PasswordSafe(OS 钥匙串级加密)而非 XML state——
 * key 绝不明文落盘。存取模式照 [com.codequest.infra.secrets.PasswordSafeSecretsStore]
 * (2026.2 兼容:getService 取实例;Kotlin 侧 PasswordSafe.getInstance() 已 HIDDEN)。
 * 需要运行中的 IntelliJ 平台,不做纯 JVM 单测;设置面板 apply 与 AI 端点按请求调用。
 */
object AiApiKeyStore {
    private fun passwordSafe(): PasswordSafe? = ApplicationManager.getApplication()?.getService(PasswordSafe::class.java)

    private fun attributes(): CredentialAttributes = CredentialAttributes("$SERVICE_NAME — ai-api-key")

    /** 读 key;未存储/无 IDE 环境(PasswordSafe 不可用)返回 null。 */
    fun get(): String? =
        passwordSafe()
            ?.get(attributes())
            ?.password
            ?.toString()
            ?.takeIf { it.isNotBlank() }

    /** 写 key;空串清除(置 null 即删)。写失败(凭据库被组策略禁用等)抛出由调用方上下文决定。 */
    fun set(value: String) {
        passwordSafe()?.set(attributes(), value.takeIf { it.isNotBlank() }?.let { Credentials(null, it) })
    }

    private const val SERVICE_NAME = "CodeQuest"
}
