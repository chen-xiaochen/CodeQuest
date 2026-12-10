package com.codequest.ui.toolwindow
import com.codequest.infra.i18n.PluginBundle
import com.codequest.ui.challenge.CloudTestCoordinator
import com.codequest.ui.jcef.CQBridge
import com.codequest.ui.submission.ChallengeEditorGate
import com.codequest.ui.submission.SubmissionCoordinator
import com.codequest.ui.submission.SubmissionNotifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Computable
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap

/**
 * 测试用例/提交记录页「测试」「提交」按钮的桥接端:两个 tab 各有独立 [CQBridge],
 * 创建内容时 [register]、内容销毁时 [detach]。
 *
 * - JS → Kotlin:`testrun:run {challengeId, mode: cases|examples}` →
 *   [CloudTestCoordinator.runTest] / [runExamplesTest];`submission:submit {challengeId}` →
 *   [SubmissionCoordinator.submitFile]。按 challengeId 取入口文件,保存文档后读文本
 *   (与编辑器浮动键同一写法),查库与 IO 在 pooled 线程。
 * - Kotlin → JS:[broadcastBusy] 向所有已注册桥推 `challenge:busy
 *   {kind: test|submit, challengeId, running}`,页面据此置灰按钮。
 */
object ChallengeActionBridge {
    data class RunRequest(
        val challengeId: String,
        val mode: String,
    )

    private val bridges: MutableSet<CQBridge> = ConcurrentHashMap.newKeySet()

    const val KIND_TEST = "test"
    const val KIND_SUBMIT = "submit"

    fun register(
        project: Project,
        bridge: CQBridge,
    ) {
        bridges.add(bridge)
        bridge.on(TOPIC_TESTRUN_RUN) { payload -> handleTestRun(project, payload) }
        bridge.on(TOPIC_SUBMISSION_SUBMIT) { payload ->
            handleSubmit(project, payload)
        }
    }

    fun detach(bridge: CQBridge) {
        bridges.remove(bridge)
    }

    /** 向所有已注册桥推进行状态(单桥失败不中断其余桥)。 */
    fun broadcastBusy(
        kind: String,
        challengeId: String?,
        running: Boolean,
    ) {
        val payload =
            JsonObject(
                mapOf(
                    "kind" to JsonPrimitive(kind),
                    "challengeId" to (challengeId?.let { JsonPrimitive(it) } ?: JsonNull),
                    "running" to JsonPrimitive(running),
                ),
            ).toString()
        for (bridge in bridges) {
            runCatching { bridge.postMessage(TOPIC_CHALLENGE_BUSY, payload) }
        }
    }

    private fun handleTestRun(
        project: Project,
        payload: String,
    ) {
        val request = parseRunRequest(payload) ?: return notifyNotChallengeFile(project)
        ApplicationManager.getApplication().executeOnPooledThread<Any> {
            val source =
                runBlocking { readEntryFile(project, request.challengeId) }
                    ?: return@executeOnPooledThread notifyNotChallengeFile(project)
            val coordinator = project.getService(CloudTestCoordinator::class.java)
            if (request.mode == MODE_EXAMPLES) {
                coordinator.runExamplesTest(source.first, source.second)
            } else {
                coordinator.runTest(source.first, source.second)
            }
        }
    }

    private fun handleSubmit(
        project: Project,
        payload: String,
    ) {
        val request = parseSubmitRequest(payload) ?: return notifyNotChallengeFile(project)
        ApplicationManager.getApplication().executeOnPooledThread<Any> {
            val source =
                runBlocking { readEntryFile(project, request) }
                    ?: return@executeOnPooledThread notifyNotChallengeFile(project)
            project.getService(SubmissionCoordinator::class.java).submitFile(source.first, source.second)
        }
    }

    /** 挑战入口文件与其最新文本(先保存文档,无文档则读磁盘);定位不到时 null。 */
    private suspend fun readEntryFile(
        project: Project,
        challengeId: String,
    ): Pair<VirtualFile, String>? {
        val gate = project.getService(ChallengeEditorGate::class.java)
        val target = gate.targetForChallenge(challengeId) ?: return null
        val entry = gate.entryFilePath(target) ?: return null
        val file: VirtualFile = VfsUtil.findFileByIoFile(entry.toFile(), true) ?: return null
        var text = ""
        ApplicationManager.getApplication().invokeAndWait(
            Runnable {
                val documentManager = FileDocumentManager.getInstance()
                val document = documentManager.getDocument(file)
                document?.let { documentManager.saveDocument(it) }
                text =
                    document?.text
                        ?: ApplicationManager.getApplication().runReadAction(
                            Computable { VfsUtil.loadText(file) },
                        )
            },
        )
        return file to text
    }

    private fun notifyNotChallengeFile(project: Project) {
        SubmissionNotifications.notifyError(
            project,
            PluginBundle.message("submission.error.notChallengeFile"),
        )
    }
}

/** 解析 `testrun:run` payload(纯函数):`{"challengeId":"...","mode":"cases"|"examples"}`(mode 缺省 cases)。 */
internal fun parseRunRequest(payload: String): ChallengeActionBridge.RunRequest? =
    runCatching {
        val element = Json.parseToJsonElement(payload).jsonObject
        val mode = element["mode"]?.jsonPrimitive?.content ?: MODE_CASES
        if (mode != MODE_CASES && mode != MODE_EXAMPLES) {
            return null
        }
        element["challengeId"]
            ?.jsonPrimitive
            ?.content
            ?.takeIf { it.isNotEmpty() }
            ?.let { ChallengeActionBridge.RunRequest(it, mode) }
    }.getOrNull()

/** 解析 `submission:submit` payload(纯函数):`{"challengeId":"..."}`。 */
internal fun parseSubmitRequest(payload: String): String? = parseRunRequest(payload)?.challengeId

private const val TOPIC_TESTRUN_RUN = "testrun:run"
private const val TOPIC_SUBMISSION_SUBMIT = "submission:submit"
private const val TOPIC_CHALLENGE_BUSY = "challenge:busy"
private const val MODE_CASES = "cases"
private const val MODE_EXAMPLES = "examples"
