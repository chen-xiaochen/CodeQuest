package com.codequest.ui.submission

import com.codequest.core.model.ChallengeLanguage
import com.codequest.core.model.ChallengeLanguageId
import com.codequest.core.model.ChallengeId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** 页面按 challengeId 定位入口文件:多语言工作区取第一个入口文件在磁盘上存在的语言。 */
class ChallengeEditorGateTest {
    @TempDir
    lateinit var root: Path

    private fun language(
        id: String,
        entry: String,
    ): ChallengeLanguage =
        ChallengeLanguage(ChallengeLanguageId(id), ChallengeId("c-1"), id, "", "", entry)

    @Test
    fun `picks first language whose entry file exists`() {
        root.resolve("Main.java").toFile().writeText("x")
        val java = language("java", "Main.java")
        val kotlin = language("kotlin", "Main.kt")

        assertEquals(java, entryLanguageOnDisk(root, listOf(kotlin, java)))
        assertNull(entryLanguageOnDisk(root, emptyList()))
    }

    @Test
    fun `null when no entry file is on disk`() {
        assertNull(entryLanguageOnDisk(root, listOf(language("kotlin", "Main.kt"))))
    }
}
