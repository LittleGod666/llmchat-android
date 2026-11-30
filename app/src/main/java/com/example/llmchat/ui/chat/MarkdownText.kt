package com.example.llmchat.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Markdown 自绘渲染（契约 §1：不用任何三方库 / 不用 Markwon）。
 * 支持：标题、粗斜体、行内代码、代码块（等宽背景 + 复制按钮 + Kotlin/Python/Java/JS/JSON
 * 关键字简单高亮）、无序/有序列表、表格、引用、分割线。
 */

// ==================== 块级解析 ====================

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Bullet(val indent: Int, val text: String) : MdBlock
    data class Ordered(val indent: Int, val number: Int, val text: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data object Divider : MdBlock
}

private val BULLET_REGEX = Regex("""^(\s*)[-*+]\s+(.*)$""")
private val ORDERED_REGEX = Regex("""^(\s*)\d+[.)]\s+(.*)$""")
private val TABLE_SEPARATOR_REGEX = Regex("""^\|?[\s:|-]+\|?$""")

private fun isBlockStart(line: String): Boolean {
    val t = line.trim()
    return t.isEmpty() || t.startsWith("#") || t.startsWith(">") || t.startsWith("```") ||
        t == "---" || t == "***" || t == "___" || t.startsWith("|") ||
        BULLET_REGEX.matches(line) || ORDERED_REGEX.matches(line)
}

private fun parseMarkdown(src: String): List<MdBlock> {
    val lines = src.replace("\r\n", "\n").split('\n')
    val blocks = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val t = line.trim()
        when {
            t.isEmpty() -> i++

            // 代码块 ```lang ... ```
            t.startsWith("```") -> {
                val lang = t.removePrefix("```").trim().lowercase()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    code.appendLine(lines[i]); i++
                }
                i++ // 跳过结束围栏
                blocks += MdBlock.Code(lang, code.toString().trimEnd('\n'))
            }

            // 分割线
            t == "---" || t == "***" || t == "___" -> {
                blocks += MdBlock.Divider; i++
            }

            // 标题
            t.startsWith("#") -> {
                val level = t.takeWhile { it == '#' }.length.coerceIn(1, 6)
                blocks += MdBlock.Heading(level, t.drop(level).trim())
                i++
            }

            // 引用
            t.startsWith(">") -> {
                val quote = StringBuilder()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    if (quote.isNotEmpty()) quote.append('\n')
                    quote.append(lines[i].trim().removePrefix(">").trim())
                    i++
                }
                blocks += MdBlock.Quote(quote.toString())
            }

            // 表格
            t.startsWith("|") && t.endsWith("|") -> {
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|") && lines[i].trim().endsWith("|")) {
                    val cells = lines[i].trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }
                    if (!TABLE_SEPARATOR_REGEX.matches(lines[i].trim())) rows += cells
                    i++
                }
                if (rows.isNotEmpty()) {
                    blocks += MdBlock.Table(rows.first(), rows.drop(1))
                }
            }

            // 无序列表（含续行）
            BULLET_REGEX.matches(line) -> {
                while (i < lines.size) {
                    val m = BULLET_REGEX.matchEntire(lines[i]) ?: break
                    val indent = (m.groupValues[1].length / 2).coerceIn(0, 3)
                    val text = StringBuilder(m.groupValues[2])
                    i++
                    // 续行：缩进的非列表非空行
                    while (i < lines.size && lines[i].trim().isNotEmpty() &&
                        !isBlockStart(lines[i]) && !BULLET_REGEX.matches(lines[i]) &&
                        !ORDERED_REGEX.matches(lines[i])
                    ) {
                        text.append(' ').append(lines[i].trim()); i++
                    }
                    blocks += MdBlock.Bullet(indent, text.toString())
                }
            }

            // 有序列表（含续行）
            ORDERED_REGEX.matches(line) -> {
                while (i < lines.size) {
                    val m = ORDERED_REGEX.matchEntire(lines[i]) ?: break
                    val indent = (m.groupValues[1].length / 2).coerceIn(0, 3)
                    val number = m.groupValues[0].trim().substringBefore('.').substringBefore(')').toIntOrNull() ?: 1
                    val text = StringBuilder(m.groupValues[2])
                    i++
                    while (i < lines.size && lines[i].trim().isNotEmpty() &&
                        !isBlockStart(lines[i]) && !BULLET_REGEX.matches(lines[i]) &&
                        !ORDERED_REGEX.matches(lines[i])
                    ) {
                        text.append(' ').append(lines[i].trim()); i++
                    }
                    blocks += MdBlock.Ordered(indent, number, text.toString())
                }
            }

            // 段落（聚合到空行或下一个块首）
            else -> {
                val para = StringBuilder()
                while (i < lines.size && lines[i].trim().isNotEmpty() && !isBlockStart(lines[i])) {
                    if (para.isNotEmpty()) para.append('\n')
                    para.append(lines[i].trim())
                    i++
                }
                blocks += MdBlock.Paragraph(para.toString())
            }
        }
    }
    return blocks
}

// ==================== 行内解析 ====================

private val INLINE_REGEX = Regex(
    """(`[^`]+`)|(\*\*[^*]+\*\*)|(__[^_]+__)|(\*[^*\n]+\*)|(_[^_\n]+_)|(~~[^~]+~~)|(\[[^\]]+]\([^)]+\))"""
)

/** 行内标记 → AnnotatedString（粗斜体 / 行内代码 / 删除线 / 链接） */
private fun buildInline(text: String, baseColor: Color, linkColor: Color): AnnotatedString =
    buildAnnotatedString {
        var last = 0
        for (m in INLINE_REGEX.findAll(text)) {
            if (m.range.first > last) append(text.substring(last, m.range.first))
            val seg = m.value
            when {
                seg.startsWith("`") -> withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = baseColor.copy(alpha = 0.12f),
                        color = baseColor
                    )
                ) { append(seg.removeSurrounding("`")) }

                seg.startsWith("**") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(seg.removeSurrounding("**"))
                }

                seg.startsWith("__") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(seg.removeSurrounding("__"))
                }

                seg.startsWith("*") -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(seg.removeSurrounding("*"))
                }

                seg.startsWith("_") -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(seg.removeSurrounding("_"))
                }

                seg.startsWith("~~") -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                    append(seg.removeSurrounding("~~"))
                }

                seg.startsWith("[") -> {
                    val label = seg.substringAfter('[').substringBefore(']')
                    pushStringAnnotation(tag = "URL", annotation = seg.substringAfter('(').substringBefore(')'))
                    withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                        append(label)
                    }
                    pop()
                }
            }
            last = m.range.last + 1
        }
        if (last < text.length) append(text.substring(last))
    }

// ==================== 代码高亮 ====================

private val KEYWORDS: Map<String, Set<String>> = mapOf(
    "kotlin" to setOf(
        "package", "import", "class", "object", "interface", "fun", "val", "var", "return", "if", "else",
        "when", "for", "while", "do", "in", "is", "as", "null", "true", "false", "this", "super",
        "sealed", "data", "enum", "suspend", "private", "public", "internal", "protected", "companion",
        "override", "by", "try", "catch", "finally", "throw", "break", "continue", "lateinit", "init",
        "constructor", "get", "set", "typealias", "operator", "inline", "vararg", "open", "abstract"
    ),
    "java" to setOf(
        "package", "import", "public", "private", "protected", "class", "interface", "enum", "extends",
        "implements", "new", "return", "if", "else", "for", "while", "do", "switch", "case", "break",
        "continue", "try", "catch", "finally", "throw", "throws", "void", "int", "long", "double", "float",
        "boolean", "char", "byte", "short", "static", "final", "abstract", "synchronized", "null", "true",
        "false", "this", "super", "instanceof", "default", "try"
    ),
    "python" to setOf(
        "def", "class", "return", "if", "elif", "else", "for", "while", "break", "continue", "import",
        "from", "as", "pass", "raise", "try", "except", "finally", "with", "lambda", "None", "True",
        "False", "and", "or", "not", "in", "is", "global", "nonlocal", "yield", "assert", "async", "await"
    ),
    "javascript" to setOf(
        "function", "return", "if", "else", "for", "while", "do", "break", "continue", "var", "let",
        "const", "class", "extends", "new", "this", "super", "import", "export", "from", "default",
        "try", "catch", "finally", "throw", "typeof", "instanceof", "null", "undefined", "true", "false",
        "async", "await", "of", "in", "delete", "switch", "case"
    ),
    "json" to setOf("true", "false", "null")
)

private val LANG_ALIASES = mapOf(
    "kt" to "kotlin", "kts" to "kotlin",
    "py" to "python", "python3" to "python",
    "js" to "javascript", "ts" to "javascript", "jsx" to "javascript", "tsx" to "javascript",
    "node" to "javascript"
)

private val CODE_TOKEN_REGEX = Regex(
    """(\"\"\"[\s\S]*?\"\"\"|//[^\n]*|#[^\n]*|/\*[\s\S]*?\*/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')|(\b\d[\w.]*\b)|([A-Za-z_$][\w$]*)"""
)

/** 代码关键字简单高亮（Kotlin/Python/Java/JS/JSON） */
private fun highlightCode(code: String, lang: String, colors: HighlightColors): AnnotatedString {
    val keyLang = LANG_ALIASES[lang] ?: lang
    val kws = KEYWORDS[keyLang] ?: emptySet()
    return buildAnnotatedString {
        var last = 0
        for (m in CODE_TOKEN_REGEX.findAll(code)) {
            if (m.range.first > last) append(code.substring(last, m.range.first))
            val g = m.value
            when {
                m.groups[1] != null -> {
                    val isComment = g.startsWith("//") || g.startsWith("#") || g.startsWith("/*")
                    withStyle(
                        SpanStyle(
                            color = if (isComment) colors.comment else colors.string,
                            fontStyle = if (isComment) FontStyle.Italic else FontStyle.Normal
                        )
                    ) { append(g) }
                }

                m.groups[2] != null -> withStyle(SpanStyle(color = colors.number)) { append(g) }

                else -> {
                    val isKeyword = g in kws
                    val isJsonKey = keyLang == "json" &&
                        code.substring(m.range.last + 1).trimStart().startsWith(":")
                    when {
                        isKeyword -> withStyle(
                            SpanStyle(color = colors.keyword, fontWeight = FontWeight.SemiBold)
                        ) { append(g) }

                        isJsonKey -> withStyle(SpanStyle(color = colors.keyword)) { append(g) }

                        else -> append(g)
                    }
                }
            }
            last = m.range.last + 1
        }
        if (last < code.length) append(code.substring(last))
    }
}

private class HighlightColors(
    val keyword: Color,
    val string: Color,
    val comment: Color,
    val number: Color
)

// ==================== 渲染 ====================

/**
 * Markdown 渲染入口：自绘、无三方库，深浅色随 LlmChatTheme（MaterialTheme.colorScheme）。
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier
) {
    val blocks = remember(markdown) { parseMarkdown(markdown) }
    Column(modifier = modifier.fillMaxWidth()) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> HeadingView(block)
                is MdBlock.Paragraph -> InlineText(
                    text = block.text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                )

                is MdBlock.Code -> CodeBlockView(block.lang, block.code)
                is MdBlock.Quote -> QuoteView(block.text)
                is MdBlock.Bullet -> Row(
                    modifier = Modifier.fillMaxWidth().padding(start = (block.indent * 16).dp, top = 1.dp, bottom = 1.dp)
                ) {
                    Text("•  ", style = MaterialTheme.typography.bodyMedium)
                    InlineText(
                        text = block.text,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                }

                is MdBlock.Ordered -> Row(
                    modifier = Modifier.fillMaxWidth().padding(start = (block.indent * 16).dp, top = 1.dp, bottom = 1.dp)
                ) {
                    Text("${block.number}.  ", style = MaterialTheme.typography.bodyMedium)
                    InlineText(
                        text = block.text,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                }

                is MdBlock.Table -> TableView(block.header, block.rows)
                MdBlock.Divider -> HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    thickness = 0.8.dp
                )
            }
        }
    }
}

/** 行内文本（粗斜体/行内代码/链接） */
@Composable
private fun InlineText(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val annotated = remember(text) { buildInline(text, colors.onSurface, colors.primary) }
    Text(text = annotated, style = style, modifier = modifier)
}

@Composable
private fun HeadingView(block: MdBlock.Heading) {
    val style: Pair<TextUnit, FontWeight> = when (block.level) {
        1 -> 22.sp to FontWeight.Bold
        2 -> 19.sp to FontWeight.Bold
        3 -> 17.sp to FontWeight.SemiBold
        else -> 15.sp to FontWeight.SemiBold
    }
    val size = style.first
    val weight = style.second
    InlineText(
        text = block.text,
        style = MaterialTheme.typography.bodyMedium.copy(
            fontSize = size,
            fontWeight = weight,
            lineHeight = size * 1.4f
        ),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)
    )
}

@Composable
private fun CodeBlockView(lang: String, code: String) {
    val clipboard = LocalClipboardManager.current
    val colors = MaterialTheme.colorScheme
    val highlightColors = remember(colors) {
        HighlightColors(
            keyword = colors.primary,
            string = colors.secondary,
            comment = colors.onSurfaceVariant,
            number = colors.tertiary
        )
    }
    val highlighted = remember(code, lang) { highlightCode(code, lang, highlightColors) }
    Surface(
        color = colors.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (lang.isEmpty()) "代码" else lang,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) {
                    Text("复制", style = MaterialTheme.typography.labelSmall)
                }
            }
            HorizontalDivider(thickness = 0.5.dp)
            SelectionContainer {
                Text(
                    text = highlighted,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 18.sp
                    ),
                    modifier = Modifier
                        .padding(8.dp)
                        .horizontalScroll(rememberScrollState())
                )
            }
        }
    }
}

@Composable
private fun QuoteView(text: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .background(colors.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
            .height(IntrinsicSize.Min)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(colors.primary, RoundedCornerShape(2.dp))
        )
        InlineText(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurfaceVariant),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun TableView(header: List<String>, rows: List<List<String>>) {
    val colors = MaterialTheme.colorScheme
    val cols = (listOf(header.size) + rows.map { it.size }).maxOrNull()?.coerceAtLeast(1) ?: 1
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(colors.surface, RoundedCornerShape(4.dp))
    ) {
        TableRow(cells = header, cols = cols, isHeader = true)
        HorizontalDivider(thickness = 0.8.dp, color = colors.outline)
        rows.forEachIndexed { index, row ->
            TableRow(cells = row, cols = cols, isHeader = false)
            if (index < rows.size - 1) HorizontalDivider(thickness = 0.5.dp, color = colors.outlineVariant)
        }
    }
}


@Composable
private fun TableRow(cells: List<String>, cols: Int, isHeader: Boolean) {
    Row(modifier = Modifier.fillMaxWidth()) {
        for (c in 0 until cols) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 6.dp, vertical = 5.dp)
            ) {
                InlineText(
                    text = cells.getOrNull(c) ?: "",
                    style = if (isHeader) MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                    else MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}
