package com.neon.geminilike.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private sealed class MdBlock {
    data class Text(val content: String) : MdBlock()
    data class Code(val lang: String, val code: String) : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
}

private fun isTableSeparatorLine(line: String): Boolean {
    val t = line.trim()
    if (!t.contains("-")) return false
    val stripped = t.removePrefix("|").removeSuffix("|")
    val cells = stripped.split("|")
    if (cells.isEmpty()) return false
    return cells.all { cell ->
        val c = cell.trim()
        c.isNotEmpty() && c.all { it == '-' || it == ':' || it == ' ' } && c.contains("-")
    }
}

private fun parseTableRow(line: String): List<String> {
    var t = line.trim()
    if (t.startsWith("|")) t = t.drop(1)
    if (t.endsWith("|")) t = t.dropLast(1)
    return t.split("|").map { it.trim() }
}

private fun parseBlocks(markdown: String): List<MdBlock> {
    val result = mutableListOf<MdBlock>()
    val lines = markdown.lines()
    val textBuf = StringBuilder()
    val codeBuf = StringBuilder()
    var inCode = false
    var codeLang = ""

    fun flushText() {
        if (textBuf.isNotEmpty()) {
            val content = textBuf.toString().trimEnd()
            if (content.isNotEmpty()) result.add(MdBlock.Text(content))
            textBuf.clear()
        }
    }

    var idx = 0
    while (idx < lines.size) {
        val line = lines[idx]
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                flushText()
                inCode = true
                codeLang = trimmed.removePrefix("```").trim()
                codeBuf.clear()
            } else {
                result.add(MdBlock.Code(codeLang, codeBuf.toString().trimEnd()))
                inCode = false
                codeLang = ""
                codeBuf.clear()
            }
            idx++
            continue
        }

        if (inCode) {
            codeBuf.appendLine(line)
            idx++
            continue
        }

        // Detect Markdown table: header line with '|' followed by separator line
        if (line.contains("|") && idx + 1 < lines.size && isTableSeparatorLine(lines[idx + 1])) {
            flushText()
            val headers = parseTableRow(line)
            val rows = mutableListOf<List<String>>()
            idx += 2
            while (idx < lines.size) {
                val rLine = lines[idx]
                if (rLine.isBlank() || !rLine.contains("|")) break
                rows.add(parseTableRow(rLine))
                idx++
            }
            result.add(MdBlock.Table(headers, rows))
            continue
        }

        textBuf.appendLine(line)
        idx++
    }

    if (inCode) {
        result.add(MdBlock.Code(codeLang, codeBuf.toString().trimEnd()))
    } else {
        flushText()
    }
    return result
}

private fun formatInline(text: String, codeBg: androidx.compose.ui.graphics.Color): AnnotatedString {
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("**", i) -> {
                    val end = text.indexOf("**", i + 2)
                    if (end != -1) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(text.substring(i + 2, end))
                        }
                        i = end + 2
                    } else {
                        append("**")
                        i += 2
                    }
                }
                text[i] == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end != -1) {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = codeBg,
                                fontSize = 13.sp
                            )
                        ) {
                            append(" ${text.substring(i + 1, end)} ")
                        }
                        i = end + 1
                    } else {
                        append('`')
                        i++
                    }
                }
                text[i] == '*' && (i + 1 < text.length && text[i + 1] != ' ') -> {
                    val end = text.indexOf('*', i + 1)
                    if (end != -1) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(text.substring(i + 1, end))
                        }
                        i = end + 1
                    } else {
                        append('*')
                        i++
                    }
                }
                else -> {
                    append(text[i])
                    i++
                }
            }
        }
    }
}

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val blocks = parseBlocks(markdown)
    val inlineCodeBg = MaterialTheme.colorScheme.surfaceVariant

    SelectionContainer {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is MdBlock.Text -> {
                        block.content.lines().forEach { line ->
                            val trimmed = line.trimStart()
                            when {
                                trimmed.startsWith("### ") -> {
                                    Text(
                                        text = formatInline(trimmed.removePrefix("### "), inlineCodeBg),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }
                                trimmed.startsWith("## ") -> {
                                    Text(
                                        text = formatInline(trimmed.removePrefix("## "), inlineCodeBg),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }
                                trimmed.startsWith("# ") -> {
                                    Text(
                                        text = formatInline(trimmed.removePrefix("# "), inlineCodeBg),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }
                                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                                    Row(modifier = Modifier.padding(start = 6.dp)) {
                                        Text("• ", color = MaterialTheme.colorScheme.primary)
                                        Text(
                                            text = formatInline(trimmed.drop(2), inlineCodeBg),
                                            style = MaterialTheme.typography.bodyLarge,
                                            lineHeight = 24.sp
                                        )
                                    }
                                }
                                trimmed == "---" || trimmed == "***" -> {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                }
                                trimmed.isBlank() -> {
                                    Spacer(modifier = Modifier.height(2.dp))
                                }
                                else -> {
                                    Text(
                                        text = formatInline(line, inlineCodeBg),
                                        style = MaterialTheme.typography.bodyLarge,
                                        lineHeight = 24.sp
                                    )
                                }
                            }
                        }
                    }
                    is MdBlock.Code -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = block.lang.ifBlank { "code" },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(block.code)) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "复制代码",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Text(
                                text = block.code,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(12.dp)
                            )
                        }
                    }
                    is MdBlock.Table -> {
                        val colCount = maxOf(
                            block.headers.size,
                            block.rows.maxOfOrNull { it.size } ?: 0
                        ).coerceAtLeast(1)
                        val colWidths = (0 until colCount).map { colIdx ->
                            val headerLen = block.headers.getOrElse(colIdx) { "" }.length
                            val maxRowLen = block.rows.maxOfOrNull { it.getOrElse(colIdx) { "" }.length } ?: 0
                            val maxChars = maxOf(headerLen, maxRowLen)
                            (maxChars * 9 + 28).coerceIn(72, 220).dp
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                .horizontalScroll(rememberScrollState())
                        ) {
                            Column {
                                // Header row
                                Row(
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .padding(vertical = 8.dp)
                                ) {
                                    for (c in 0 until colCount) {
                                        Text(
                                            text = formatInline(block.headers.getOrElse(c) { "" }, inlineCodeBg),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier
                                                .width(colWidths[c])
                                                .padding(horizontal = 10.dp)
                                        )
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                // Data rows
                                block.rows.forEachIndexed { rIdx, row ->
                                    val rowBg = if (rIdx % 2 == 1) {
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                                    } else {
                                        MaterialTheme.colorScheme.background
                                    }
                                    Row(
                                        modifier = Modifier
                                            .background(rowBg)
                                            .padding(vertical = 8.dp)
                                    ) {
                                        for (c in 0 until colCount) {
                                            Text(
                                                text = formatInline(row.getOrElse(c) { "" }, inlineCodeBg),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onBackground,
                                                modifier = Modifier
                                                    .width(colWidths[c])
                                                    .padding(horizontal = 10.dp)
                                            )
                                        }
                                    }
                                    if (rIdx < block.rows.lastIndex) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
