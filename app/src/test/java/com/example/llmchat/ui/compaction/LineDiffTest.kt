package com.example.llmchat.ui.compaction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** LineDiff（行级 LCS diff）纯 JVM 单元测试。 */
class LineDiffTest {

    @Test
    fun `完全相同时全部 UNCHANGED`() {
        val out = diffLines("a\nb\nc", "a\nb\nc")
        assertEquals(3, out.size)
        assertTrue(out.all { it.type == DiffLineType.UNCHANGED })
    }

    @Test
    fun `新增行标记 ADDED`() {
        val out = diffLines("a\nc", "a\nb\nc")
        assertTrue(out.any { it.type == DiffLineType.ADDED && it.text == "b" })
        assertEquals(2, out.count { it.type == DiffLineType.UNCHANGED })
    }

    @Test
    fun `删除行标记 REMOVED`() {
        val out = diffLines("a\nb\nc", "a\nc")
        assertTrue(out.any { it.type == DiffLineType.REMOVED && it.text == "b" })
        assertEquals(2, out.count { it.type == DiffLineType.UNCHANGED })
    }

    @Test
    fun `修改一行 = REMOVED 旧 + ADDED 新`() {
        val out = diffLines("a\n旧内容\nc", "a\n新内容\nc")
        assertTrue(out.any { it.type == DiffLineType.REMOVED && it.text == "旧内容" })
        assertTrue(out.any { it.type == DiffLineType.ADDED && it.text == "新内容" })
        assertEquals(2, out.count { it.type == DiffLineType.UNCHANGED })
    }

    @Test
    fun `旧为空时全部 ADDED`() {
        val out = diffLines("", "x\ny")
        // 注意："" 与 "x\ny" 的 lines() 分别是 [""] 与 ["x","y"]
        assertTrue(out.any { it.type == DiffLineType.ADDED })
    }

    @Test
    fun `多处混合增删改`() {
        val old = "第1行\n删掉的行\n第3行\n改掉的行"
        val new = "第1行\n新加的行\n第3行\n新的行"
        val out = diffLines(old, new)
        assertTrue(out.any { it.type == DiffLineType.REMOVED && it.text == "删掉的行" })
        assertTrue(out.any { it.type == DiffLineType.ADDED && it.text == "新加的行" })
        assertTrue(out.any { it.type == DiffLineType.REMOVED && it.text == "改掉的行" })
        assertTrue(out.any { it.type == DiffLineType.ADDED && it.text == "新的行" })
        assertEquals(2, out.count { it.type == DiffLineType.UNCHANGED })
    }
}
