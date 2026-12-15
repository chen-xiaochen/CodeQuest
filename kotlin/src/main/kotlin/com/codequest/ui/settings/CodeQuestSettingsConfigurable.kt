package com.codequest.ui.settings

import com.codequest.core.workspace.TemplateAvailability
import com.codequest.core.workspace.TemplateStyle
import com.codequest.core.workspace.WorkspaceLanguage
import com.codequest.infra.db.DatabaseFolders
import com.codequest.infra.i18n.PluginBundle
import com.codequest.infra.settings.AiApiKeyStore
import com.codequest.infra.settings.CodeQuestSettings
import com.intellij.ide.actions.RevealFileAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.panel
import java.awt.Font
import java.nio.file.Files
import java.nio.file.Paths
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JPasswordField
import javax.swing.JTextField

/**
 * CodeQuest 设置面板(WP15 数据库文件夹 / WP39 模板与自定义 CSS):Kotlin UI DSL。
 *
 * ## Templates 区布局选型(WP39;WP46 升级双下拉)
 *
 * 「风格下拉 + 语言下拉 + 单编辑器 + 恢复默认/帮助按钮」而非逐组合平铺编辑器:
 * [TemplateStyle] 2 风格 × [WorkspaceLanguage] 5 语言 = 10 组合,平铺会撑到数屏高。
 * 下拉切换只动一个编辑器,切换 flush 时序/修改判定/归一化/持久化全部集中在
 * [TemplateDraftsState](纯 Kotlin 逻辑核,单测覆盖 isModified/归一化/持久化/切换时序)。
 * 两个 UI DSL `group` 折叠区承载,默认展开。
 *
 * ## 修改/生效语义
 *
 * - 模板(WP45 显式启用):**空白 = 未配置,非空白 = 已配置**(与内置默认一致也算);
 *   (风格,语言) 由两个下拉共同选择(WP46,取代 WP45 过渡期固定 LEETCODE 的
 *   PANEL_TEMPLATE_STYLE 常量);
 *   修改只对**之后创建**的 challenge 生效(两条创建链路经 createChallengeWithTemplate 读取);
 * - 自定义 CSS:仅文本存储(不校验,YAGNI),题面页**下次加载**时经
 *   `/api/custom.css` 拉取注入(端点按请求现读设置,apply 后无需重启)。
 *
 * 「数据库文件夹」校验语义(与旧版"路径不能为空"的差别,写明行为):
 * - **空值 = 默认态**,始终合法:数据库落在默认目录 `~/.codequest/`(面板注释展示当前默认目录),
 *   因此空值不报错——这正是回退默认目录的入口;
 * - **非空值**要求:必须是绝对路径(`settings.databaseFolder.error.invalid`),
 *   且若已存在则必须是目录而非文件(`settings.databaseFolder.error.notDirectory`);
 *   校验时机在 [apply](面板 OK/Apply 时抛 [ConfigurationException] 阻止保存)。
 *
 * apply 成功后经项目消息总线发布 [CodeQuestSettings.DATABASE_FOLDER_TOPIC],
 * `infra.db.DatabaseManager` 收到后 close 旧库并按新路径重建。
 *
 * WP22 修复(保留):`comment()` 文案必须保持**纯文本**——UI DSL `comment()`
 * 在 2026.2 不再按 JLabel HTML 渲染,含 `<html>` 标签会触发 UiDslException SEVERE 日志。
 */
class CodeQuestSettingsConfigurable(
    private val project: Project,
) : Configurable {
    private val languages = WorkspaceLanguage.ALL

    private var folderField: TextFieldWithBrowseButton? = null
    private var styleComboValue: TemplateStyle = INITIAL_TEMPLATE_STYLE
    private var languageComboValue: WorkspaceLanguage = languages.first()

    /** 1.2.3:持有下拉组件引用,reset 时显式同步显示与内部值(bindItem 已弃用,见下)。 */
    private var styleCombo: JComboBox<TemplateStyle>? = null
    private var languageCombo: JComboBox<WorkspaceLanguage>? = null

    /**
     * 1.2.3:**程序化选择防抖**——JComboBox 的 ActionListener 对程序化
     * setSelectedItem 同样触发;初始化/reset 期间同步下拉显示时置 true,
     * 仅用户真实选择走 switchSelection(否则与内部值错位后产生错键 flush)。
     */
    private var suppressTemplateSelection = false
    private var templateArea: JBTextArea? = null
    private var cssArea: JBTextArea? = null
    private var drafts: TemplateDraftsState? = null

    /** 2.2.0:AI 伴学区块组件(引用同 folderField 模式:createComponent 创建,reset/apply 读写)。 */
    private var aiBaseUrlField: JTextField? = null
    private var aiApiKeyField: JPasswordField? = null
    private var aiModelField: JTextField? = null
    private var aiLanguageCombo: JComboBox<WorkspaceLanguage>? = null

    override fun getDisplayName(): String = PluginBundle.message("settings.displayName")

    override fun createComponent(): JComponent {
        val settings = CodeQuestSettings.getInstance(project)
        drafts = TemplateDraftsState(initial = settings.state.templates)
        // 1.2.2 修复:初始语言定位到「当前风格下已配置的语言」(Java 优先),而非固定
        // 第一项 Kotlin——否则配完 Java 重开设置停在 Kotlin 页,观感「模版变成 Kotlin」
        languageComboValue =
            TemplateAvailability.defaultLanguage(
                TemplateAvailability.usableLanguages(INITIAL_TEMPLATE_STYLE, settings.state.templates),
            ) ?: languages.first()

        val field = TextFieldWithBrowseButton()
        field.addBrowseFolderListener(
            PluginBundle.message("settings.databaseFolder.title"),
            null,
            project,
            FileChooserDescriptorFactory.createSingleFolderDescriptor(),
        )
        folderField = field

        val templateEditor = codeTextArea(rows = TEMPLATE_AREA_ROWS)
        templateArea = templateEditor
        val cssEditor = codeTextArea(rows = CSS_AREA_ROWS)
        cssArea = cssEditor

        // 2.2.0:AI 伴学区块(baseUrl/model/语言进 state,apiKey 走 PasswordSafe)
        val aiUrl = JTextField().apply { text = settings.state.aiBaseUrl }
        aiBaseUrlField = aiUrl
        val aiKey = JPasswordField()
        aiApiKeyField = aiKey
        val aiModel = JTextField().apply { text = settings.state.aiModel }
        aiModelField = aiModel
        val aiLanguage =
            JComboBox(languages.toTypedArray()).apply {
                selectedItem = WorkspaceLanguage.fromId(settings.state.aiLanguage) ?: WorkspaceLanguage.JAVA
            }
        aiLanguageCombo = aiLanguage

        return panel {
            row(PluginBundle.message("settings.databaseFolder.label")) {
                cell(field).resizableColumn().align(Align.FILL)
                button(PluginBundle.message("settings.databaseFolder.openFolder")) { openDatabaseFolder() }
            }
            row {
                comment(
                    PluginBundle.message(
                        "settings.databaseFolder.description",
                        DatabaseFolders.defaultFolder().toString(),
                    ),
                )
            }

            group(PluginBundle.message("settings.templates.group")) {
                row(PluginBundle.message("settings.templates.style.label")) {
                    // 1.2.3:弃用 bindItem(其 reset/apply 期间的程序化 setSelectedItem 会触发
                    // setter,与内部值错位后把编辑器文本 flush 到错误 (风格,语言) 键——实测
                    // 「配 Java 后所有语言串成同一份模版/开刷落到 Kotlin」的根因);改为
                    // 挂监听前显式初始化选中项(显示=内部值)+ ActionListener 只认用户选择。
                    val combo = comboBox(TemplateStyle.entries.toList(), styleListRenderer()).component
                    combo.selectedItem = styleComboValue
                    styleCombo = combo
                    combo.addActionListener {
                        if (suppressTemplateSelection) return@addActionListener
                        val selected = combo.selectedItem as? TemplateStyle ?: return@addActionListener
                        switchSelection(selected, languageComboValue)
                    }
                }
                row(PluginBundle.message("settings.templates.language.label")) {
                    val combo = comboBox(languages).component
                    combo.selectedItem = languageComboValue
                    languageCombo = combo
                    combo.addActionListener {
                        if (suppressTemplateSelection) return@addActionListener
                        val selected = combo.selectedItem as? WorkspaceLanguage ?: return@addActionListener
                        switchSelection(styleComboValue, selected)
                    }
                }
                row {
                    comment(PluginBundle.message("settings.templates.description"))
                }
                row(PluginBundle.message("settings.templates.editor.label")) {
                    cell(templateEditor).resizableColumn().align(Align.FILL)
                }.resizableRow()
                row {
                    button(PluginBundle.message("settings.templates.restoreDefault")) { restoreDefaultTemplate() }
                    button(PluginBundle.message("settings.templates.help.button")) { TemplateHelpDialog(project).show() }
                }
            }

            group(PluginBundle.message("settings.customCss.group")) {
                row {
                    comment(PluginBundle.message("settings.customCss.description"))
                }
                row(PluginBundle.message("settings.customCss.editor.label")) {
                    cell(cssEditor).resizableColumn().align(Align.FILL)
                }.resizableRow()
            }

            // 2.2.0:AI 伴学(OpenAI 兼容接口;apiKey 走 PasswordSafe 不落 XML)
            group(PluginBundle.message("settings.ai.group")) {
                row {
                    comment(PluginBundle.message("settings.ai.description"))
                }
                row(PluginBundle.message("settings.ai.baseUrl.label")) {
                    cell(aiUrl).resizableColumn().align(Align.FILL)
                    comment(PluginBundle.message("settings.ai.baseUrl.comment"))
                }
                row(PluginBundle.message("settings.ai.apiKey.label")) {
                    cell(aiKey).resizableColumn().align(Align.FILL)
                }
                row(PluginBundle.message("settings.ai.model.label")) {
                    cell(aiModel).resizableColumn().align(Align.FILL)
                    comment(PluginBundle.message("settings.ai.model.comment"))
                }
                row(PluginBundle.message("settings.ai.language.label")) {
                    cell(aiLanguage)
                }
            }
        }
    }

    override fun isModified(): Boolean {
        val state = CodeQuestSettings.getInstance(project).state
        val folderModified = folderField?.text?.trim() != state.databaseFolder
        val cssModified = cssArea?.text.orEmpty() != state.customCss
        // 当前 (风格,语言) 的编辑器文本未 flush,按实时值参与判定(与 apply 的 flush 语义一致)
        val templatesModified =
            drafts?.isModified(styleComboValue, languageComboValue.id, templateArea?.text.orEmpty()) ?: false
        // 2.2.0:AI 伴学四字段(apiKey 只判输入是否与存储不同——PasswordSafe 读一次参与比较)
        val aiModified =
            aiBaseUrlField?.text?.trim() != state.aiBaseUrl ||
                aiModelField?.text?.trim() != state.aiModel ||
                (aiLanguageCombo?.selectedItem as? WorkspaceLanguage)?.id != WorkspaceLanguage.fromId(state.aiLanguage)?.id ||
                String(aiApiKeyField?.password ?: charArrayOf()).takeIf { it.isNotEmpty() } != AiApiKeyStore.get()
        return folderModified || cssModified || templatesModified || aiModified
    }

    override fun reset() {
        val state = CodeQuestSettings.getInstance(project).state
        folderField?.text = state.databaseFolder
        drafts = TemplateDraftsState(initial = state.templates)
        cssArea?.text = state.customCss
        // 1.2.2/1.2.3:定位回「当前风格下已配置的语言」(Java 优先),并显式同步下拉
        // 显示与内部值——程序化设置期间防抖,不触发 switchSelection 的错键 flush
        suppressTemplateSelection = true
        languageComboValue =
            TemplateAvailability.defaultLanguage(
                TemplateAvailability.usableLanguages(INITIAL_TEMPLATE_STYLE, state.templates),
            ) ?: languages.first()
        styleCombo?.selectedItem = styleComboValue
        languageCombo?.selectedItem = languageComboValue
        suppressTemplateSelection = false
        templateArea?.text = drafts?.editorText(styleComboValue, languageComboValue.id).orEmpty()
        // 2.2.0:AI 伴学区块回填(apiKey 来自 PasswordSafe)
        aiBaseUrlField?.text = state.aiBaseUrl
        aiModelField?.text = state.aiModel
        aiLanguageCombo?.selectedItem = WorkspaceLanguage.fromId(state.aiLanguage) ?: WorkspaceLanguage.JAVA
        aiApiKeyField?.text = AiApiKeyStore.get().orEmpty()
    }

    override fun apply() {
        val text = folderField?.text?.trim().orEmpty()
        if (text.isNotEmpty()) {
            val path = Paths.get(text)
            if (!path.isAbsolute) {
                throw ConfigurationException(PluginBundle.message("settings.databaseFolder.error.invalid"))
            }
            if (Files.exists(path) && !Files.isDirectory(path)) {
                throw ConfigurationException(PluginBundle.message("settings.databaseFolder.error.notDirectory"))
            }
        }
        // flush 当前 (风格,语言) 编辑器文本后再归一化持久化
        drafts?.onEditorText(styleComboValue, languageComboValue.id, templateArea?.text.orEmpty())
        val settings = CodeQuestSettings.getInstance(project)
        val effectiveFile = settings.updateDatabaseFolder(text)
        settings.updateTemplatesAndCustomCss(
            templates = drafts?.toPersisted() ?: emptyMap(),
            customCss = cssArea?.text.orEmpty(),
        )
        // 按新持久化状态刷新草稿基线(否则 apply 后 isModified 仍对旧基线报 true),
        // 并把编辑器回填为规范文本(空覆盖 → 内置默认)
        drafts = TemplateDraftsState(initial = settings.state.templates)
        templateArea?.text = drafts?.editorText(styleComboValue, languageComboValue.id).orEmpty()
        // 2.2.0:AI 伴学持久化(三个文本字段进 state,apiKey 走 PasswordSafe;同步回填保持基线一致)
        settings.updateAiSettings(
            baseUrl = aiBaseUrlField?.text?.trim().orEmpty(),
            model = aiModelField?.text?.trim().orEmpty(),
            language = (aiLanguageCombo?.selectedItem as? WorkspaceLanguage)?.id.orEmpty(),
        )
        AiApiKeyStore.set(aiApiKeyField?.password?.let { String(it) }.orEmpty())
        // 修复#45 附带加固:切库失败不再判定整个 apply 失败——模板/CSS 已写入 state,
        // 若在此抛异常,设置对话框报"无法保存设置"会让用户误以为**全部**改动未生效;
        // 失败仅记日志(重启后按新路径打开),不阻塞设置保存。
        runCatching {
            project.messageBus
                .syncPublisher(CodeQuestSettings.DATABASE_FOLDER_TOPIC)
                .databaseFolderChanged(effectiveFile.parent)
        }.onFailure { error ->
            Logger
                .getInstance(CodeQuestSettingsConfigurable::class.java)
                .warn("Database folder switch failed (state kept, effective after restart): $error")
        }
    }

    override fun disposeUIResources() {
        folderField = null
        styleCombo = null
        languageCombo = null
        templateArea = null
        cssArea = null
        drafts = null
        aiBaseUrlField = null
        aiApiKeyField = null
        aiModelField = null
        aiLanguageCombo = null
    }

    /** 用系统文件管理器打开当前数据库文件夹(空串回退默认目录,目录不存在时先创建,异常仅记日志)。 */
    private fun openDatabaseFolder() {
        val raw = folderField?.text?.trim().orEmpty()
        runCatching {
            val folder = requireNotNull(DatabaseFolders.databaseFile(raw).parent)
            Files.createDirectories(folder)
            RevealFileAction.openDirectory(folder)
        }.onFailure { error ->
            Logger
                .getInstance(CodeQuestSettingsConfigurable::class.java)
                .warn("Failed to open database folder: $error")
        }
    }

    /**
     * 风格/语言切换(WP46):旧 (风格,语言) 编辑器文本落草稿,新组合回填
     * (覆盖 ?: 内置默认);flush 时序在 [TemplateDraftsState.switchSelection](单测锁定)。
     */
    private fun switchSelection(
        newStyle: TemplateStyle,
        newLanguage: WorkspaceLanguage,
    ) {
        if (newStyle == styleComboValue && newLanguage == languageComboValue) return
        templateArea?.text =
            drafts
                ?.switchSelection(
                    oldStyle = styleComboValue,
                    oldLanguageId = languageComboValue.id,
                    editorText = templateArea?.text.orEmpty(),
                    newStyle = newStyle,
                    newLanguageId = newLanguage.id,
                ).orEmpty()
        styleComboValue = newStyle
        languageComboValue = newLanguage
    }

    /** 恢复默认(WP45):草稿回填内置默认文本(非空白 = 已配置),编辑器同步;不再清空。 */
    private fun restoreDefaultTemplate() {
        drafts?.restoreDefault(styleComboValue, languageComboValue.id)
        templateArea?.text = drafts?.editorText(styleComboValue, languageComboValue.id).orEmpty()
    }

    /** 风格下拉展示名(bundle 双语;枚举顺序 ACM,LEETCODE)。 */
    private fun styleLabel(style: TemplateStyle): String =
        PluginBundle.message(
            when (style) {
                TemplateStyle.ACM -> "settings.templates.style.acm"
                TemplateStyle.LEETCODE -> "settings.templates.style.leetcode"
            },
        )

    private fun styleListRenderer() = SimpleListCellRenderer.create<TemplateStyle>("") { style -> styleLabel(style) }

    private fun codeTextArea(rows: Int): JBTextArea =
        JBTextArea().apply {
            this.rows = rows
            font = Font(Font.MONOSPACED, Font.PLAIN, font.size)
        }

    private companion object {
        const val TEMPLATE_AREA_ROWS = 10
        const val CSS_AREA_ROWS = 5

        /** 面板初始风格 = 历史默认(WP45 过渡期同款;reset 不重置用户选择)。 */
        val INITIAL_TEMPLATE_STYLE = TemplateStyle.LEETCODE
    }
}
