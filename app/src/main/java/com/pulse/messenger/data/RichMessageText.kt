package com.pulse.messenger.data

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Small deterministic Markdown subset used by chat bubbles; raw source remains in the database. */
@Composable
fun RichMessageText(
    source: String,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit = 14.sp,
    lineHeight: androidx.compose.ui.unit.TextUnit = 19.sp
) {
    var revealSpoilers by remember(source) { mutableStateOf(false) }
    val blocks = remember(source, revealSpoilers) { splitCodeFences(source, revealSpoilers) }
    Column {
        blocks.forEach { block ->
            if (block.isCode) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(9.dp),
                    color = Color(0xFF202638)
                ) {
                    Text(
                        block.text,
                        modifier = Modifier.padding(10.dp),
                        color = Color(0xFFE7EAF3),
                        fontFamily = FontFamily.Monospace,
                        fontSize = (fontSize.value - 1f).sp,
                        lineHeight = (lineHeight.value + 1f).sp
                    )
                }
            } else if (block.text.isNotEmpty()) {
                val annotated = buildAnnotatedString {
                    appendInlineMarkdown(block.text, revealSpoilers, color)
                }
                Text(
                    text = annotated,
                    color = color,
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    modifier = if (block.hasSpoiler && !revealSpoilers) Modifier.clickable { revealSpoilers = true } else Modifier
                )
            }
        }
        if (blocks.any { it.hasSpoiler } && !revealSpoilers) {
            Text("Нажмите, чтобы показать спойлер", color = Color(0xFF6875D8), fontSize = 10.sp,
                modifier = Modifier.clickable { revealSpoilers = true }.padding(top = 2.dp))
        }
    }
}

private data class MarkdownBlock(val text: String, val isCode: Boolean, val hasSpoiler: Boolean = false)

private fun splitCodeFences(source: String, revealSpoilers: Boolean): List<MarkdownBlock> {
    val result = mutableListOf<MarkdownBlock>()
    val parts = source.split("```")
    if (parts.size == 1) return listOf(MarkdownBlock(parts[0], false, "||" in parts[0]))
    parts.forEachIndexed { index, part ->
        if (part.isEmpty()) return@forEachIndexed
        if (index % 2 == 1) {
            val code = part.substringAfter('\n', part).trimEnd()
            result += MarkdownBlock(code, true)
        } else {
            result += MarkdownBlock(part, false, "||" in part)
        }
    }
    return result
}

private fun androidx.compose.ui.text.AnnotatedString.Builder.appendInlineMarkdown(
    input: String,
    revealSpoilers: Boolean,
    baseColor: Color
) {
    val tokens = listOf("**", "~~", "||", "*", "`")
    var index = 0
    while (index < input.length) {
        val token = tokens.firstOrNull { input.startsWith(it, index) && input.indexOf(it, index + it.length) >= 0 }
        if (token == null) {
            append(input[index])
            index++
            continue
        }
        val end = input.indexOf(token, index + token.length)
        if (end < 0) {
            append(input[index])
            index++
            continue
        }
        val raw = input.substring(index + token.length, end)
        val style = when (token) {
            "**" -> SpanStyle(fontWeight = FontWeight.Bold)
            "~~" -> SpanStyle(textDecoration = TextDecoration.LineThrough)
            "||" -> SpanStyle(background = Color(0xFF424A60), color = if (revealSpoilers) baseColor else Color.Transparent)
            "*" -> SpanStyle(fontWeight = FontWeight.Medium, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)
            "`" -> SpanStyle(fontFamily = FontFamily.Monospace, background = Color(0x14000000))
            else -> SpanStyle()
        }
        val start = length
        append(if (token == "||" && !revealSpoilers) "●".repeat(raw.codePointCount(0, raw.length).coerceAtMost(80)) else raw)
        addStyle(style, start, length)
        index = end + token.length
    }
}
