package com.codequest.ui.toolwindow

import com.codequest.ui.jcef.CQBridge
import com.codequest.ui.settings.CodeQuestSettingsConfigurable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project

/**
 * AI 伴学设置入口桥(2.2.0):题面页「AI 伴学」未配置引导 → `ai:openSettings`
 * (无 payload)→ 打开 CodeQuest 设置页。无回推消息:用户配置完成后回到页面点
 * 「刷新」重探配置(设置改完页面不自动感知,一次手动刷新足够)。
 */
object AiSettingsBridge {
    const val TOPIC_AI_OPEN_SETTINGS = "ai:openSettings"

    /** 在工具窗口的桥上注册命令 handler(工厂 configure 回调调用)。 */
    fun register(
        project: Project,
        bridge: CQBridge,
    ) {
        bridge.on(TOPIC_AI_OPEN_SETTINGS) {
            // showSettingsDialog 需 EDT;桥 handler 线程不确定,invokeLater 兜底
            ApplicationManager.getApplication().invokeLater {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, CodeQuestSettingsConfigurable::class.java)
            }
        }
    }
}
