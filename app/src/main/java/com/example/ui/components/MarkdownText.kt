package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLabColors
import kotlinx.coroutines.delay

private sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class CodeBlock(val language: String, val code: String) : MdBlock
    data class MathBlock(val expression: String) : MdBlock
    data class TableBlock(val headers: List<String>, val rows: List<List<String>>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Bullet(val prefix: String, val text: String) : MdBlock
}

object MathFormatter {
    private val replacements = listOf(
        "\\frac{" to "(",
        "\\alpha" to "α", "\\beta" to "β", "\\gamma" to "γ", "\\delta" to "δ",
        "\\theta" to "θ", "\\lambda" to "λ", "\\mu" to "μ", "\\sigma" to "σ",
        "\\pi" to "π", "\\omega" to "ω", "\\Sigma" to "Σ", "\\sum" to "∑",
        "\\prod" to "∏", "\\int" to "∫", "\\infty" to "∞", "\\sqrt" to "√",
        "\\pm" to "±", "\\times" to "×", "\\cdot" to "·", "\\leq" to "≤",
        "\\geq" to "≥", "\\neq" to "≠", "\\approx" to "≈", "\\rightarrow" to "→",
        "\\Rightarrow" to "⇒", "\\forall" to "∀", "\\exists" to "∃", "\\in" to "∈"
    )

    fun formatLatex(raw: String): String {
        var s = raw.trim()
        s = Regex("""\\frac\{([^{}]+)\}\{([^{}]+)\}""").replace(s) { m ->
            "(${m.groupValues[1]}) / (${m.groupValues[2]})"
        }
        replacements.forEach { (k, v) -> s = s.replace(k, v) }
        s = s.replace("{", "(").replace("}", ")")
        return s.trim()
    }
}

@Composable
fun MarkdownText(
    markdown: String,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }
                    InlineMarkdownText(text = block.text, style = style, color = textColor)
                }
                is MdBlock.Paragraph -> {
                    InlineMarkdownText(text = block.text, style = MaterialTheme.typography.bodyMedium, color = textColor)
                }
                is MdBlock.Quote -> {
                    val lab = LocalLabColors.current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .background(lab.cyan)
                                .padding(vertical = 8.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        InlineMarkdownText(
                            text = block.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = textColor.copy(alpha = 0.9f)
                        )
                    }
                }
                is MdBlock.Bullet -> {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = block.prefix,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        InlineMarkdownText(
                            text = block.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = textColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is MdBlock.CodeBlock -> {
                    SyntaxHighlightedCodeBlock(
                        code = block.code,
                        language = block.language
                    )
                }
                is MdBlock.MathBlock -> {
                    val lab = LocalLabColors.current
                    val pretty = remember(block.expression) { MathFormatter.formatLatex(block.expression) }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(lab.indigo.copy(alpha = 0.12f))
                            .border(1.dp, lab.indigo.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = pretty,
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = textColor
                            )
                        )
                    }
                }
                is MdBlock.TableBlock -> {
                    MarkdownTable(headers = block.headers, rows = block.rows, textColor = textColor)
                }
            }
        }
    }
}

@Composable
private fun MarkdownTable(
    headers: List<String>,
    rows: List<List<String>>,
    textColor: Color
) {
    val lab = LocalLabColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .horizontalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier
                .background(lab.cyan.copy(alpha = 0.14f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            headers.forEach { h ->
                Text(
                    text = h,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = lab.cyan,
                    modifier = Modifier.width(120.dp)
                )
            }
        }
        rows.forEachIndexed { idx, row ->
            Row(
                modifier = Modifier
                    .background(
                        if (idx % 2 == 0) Color.Transparent
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                headers.indices.forEach { col ->
                    Text(
                        text = row.getOrElse(col) { "" },
                        style = MaterialTheme.typography.bodySmall,
                        color = textColor,
                        modifier = Modifier.width(120.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun SyntaxHighlightedCodeBlock(
    code: String,
    language: String = "code",
    modifier: Modifier = Modifier
) {
    val lab = LocalLabColors.current
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1400)
            copied = false
        }
    }

    val highlighted = remember(code) { highlightSyntax(code, lab.cyan, lab.indigo, lab.amber, lab.emerald, lab.codeText) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(lab.codeBg)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White.copy(alpha = 0.05f))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = language.ifBlank { "code" }.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = lab.cyan
            )
            IconButton(
                onClick = {
                    clipboard.setText(AnnotatedString(code))
                    copied = true
                },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = "Copy code",
                    tint = if (copied) lab.emerald else lab.mutedText,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Text(
            text = highlighted,
            style = TextStyle(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 12.sp,
                lineHeight = 18.sp
            ),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(12.dp)
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun InlineMarkdownText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier
) {
    val lab = LocalLabColors.current
    val uriHandler = LocalUriHandler.current
    val normalized = remember(text) {
        Regex("""\$([^$\n]+)\$""").replace(text) { m -> "`${MathFormatter.formatLatex(m.groupValues[1])}`" }
    }
    val annotated = remember(normalized, color) {
        buildInlineAnnotatedString(normalized, color, lab.cyan, lab.codeBg)
    }

    ClickableText(
        text = annotated,
        style = style.copy(color = color),
        modifier = modifier,
        onClick = { offset ->
            annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
                .firstOrNull()?.let { ann ->
                    val url = ann.item.trim()
                    if (url.startsWith("https://") || url.startsWith("http://")) {
                        runCatching { uriHandler.openUri(url) }
                    }
                }
        }
    )
}

private fun parseMarkdownBlocks(input: String): List<MdBlock> {
    val lines = input.replace("\r\n", "\n").lines()
    val blocks = mutableListOf<MdBlock>()
    var i = 0
    val paraBuf = StringBuilder()

    fun flushPara() {
        val txt = paraBuf.toString().trim()
        if (txt.isNotEmpty()) blocks.add(MdBlock.Paragraph(txt))
        paraBuf.clear()
    }

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        when {
            trimmed.startsWith("```") -> {
                flushPara()
                val lang = trimmed.removePrefix("```").trim()
                val codeBuf = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeBuf.append(lines[i]).append('\n')
                    i++
                }
                blocks.add(MdBlock.CodeBlock(lang, codeBuf.toString().trimEnd()))
            }
            trimmed.startsWith("$$") -> {
                flushPara()
                if (trimmed.length > 4 && trimmed.endsWith("$$")) {
                    blocks.add(MdBlock.MathBlock(trimmed.removePrefix("$$").removeSuffix("$$")))
                } else {
                    val mathBuf = StringBuilder(trimmed.removePrefix("$$")).append('\n')
                    i++
                    while (i < lines.size && !lines[i].trim().endsWith("$$")) {
                        mathBuf.append(lines[i]).append('\n')
                        i++
                    }
                    if (i < lines.size) mathBuf.append(lines[i].trim().removeSuffix("$$"))
                    blocks.add(MdBlock.MathBlock(mathBuf.toString()))
                }
            }
            trimmed.startsWith("|") && trimmed.endsWith("|") && i + 1 < lines.size && lines[i + 1].trim().matches(Regex("""\|[\s\-:|]+\|""")) -> {
                flushPara()
                val headers = trimmed.trim('|').split("|").map { it.trim() }
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    rows.add(lines[i].trim().trim('|').split("|").map { it.trim() })
                    i++
                }
                i--
                blocks.add(MdBlock.TableBlock(headers, rows))
            }
            trimmed.startsWith("### ") -> {
                flushPara()
                blocks.add(MdBlock.Heading(3, trimmed.removePrefix("### ").trim()))
            }
            trimmed.startsWith("## ") -> {
                flushPara()
                blocks.add(MdBlock.Heading(2, trimmed.removePrefix("## ").trim()))
            }
            trimmed.startsWith("# ") -> {
                flushPara()
                blocks.add(MdBlock.Heading(1, trimmed.removePrefix("# ").trim()))
            }
            trimmed.startsWith("> ") -> {
                flushPara()
                blocks.add(MdBlock.Quote(trimmed.removePrefix("> ").trim()))
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                flushPara()
                blocks.add(MdBlock.Bullet("•", trimmed.substring(2).trim()))
            }
            Regex("""^\d+\.\s+.*""").matches(trimmed) -> {
                flushPara()
                val dot = trimmed.indexOf('.')
                val num = trimmed.substring(0, dot + 1)
                val body = trimmed.substring(dot + 1).trim()
                blocks.add(MdBlock.Bullet(num, body))
            }
            trimmed.isEmpty() -> flushPara()
            else -> {
                if (paraBuf.isNotEmpty()) paraBuf.append(' ')
                paraBuf.append(trimmed)
            }
        }
        i++
    }
    flushPara()
    return blocks
}

private fun buildInlineAnnotatedString(
    text: String,
    baseColor: Color,
    linkColor: Color,
    codeBg: Color
): AnnotatedString {
    val pattern = Regex("""(\*\*[^*]+\*\*|`[^`]+`|\*[^*]+\*|\[([^\]]+)\]\((https?://[^)\s]+)\))""")
    return buildAnnotatedString {
        var lastIdx = 0
        pattern.findAll(text).forEach { m ->
            if (m.range.first > lastIdx) {
                withStyle(SpanStyle(color = baseColor)) {
                    append(text.substring(lastIdx, m.range.first))
                }
            }
            val token = m.value
            when {
                token.startsWith("**") && token.endsWith("**") -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = baseColor)) {
                        append(token.substring(2, token.length - 2))
                    }
                }
                token.startsWith("`") && token.endsWith("`") -> {
                    withStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            background = codeBg.copy(alpha = 0.25f),
                            color = linkColor
                        )
                    ) {
                        append(" ${token.substring(1, token.length - 1)} ")
                    }
                }
                token.startsWith("*") && token.endsWith("*") -> {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = baseColor)) {
                        append(token.substring(1, token.length - 1))
                    }
                }
                token.startsWith("[") -> {
                    val label = m.groupValues[2]
                    val url = m.groupValues[3]
                    pushStringAnnotation(tag = "URL", annotation = url)
                    withStyle(
                        SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline,
                            fontWeight = FontWeight.Medium
                        )
                    ) {
                        append(label)
                    }
                    pop()
                }
            }
            lastIdx = m.range.last + 1
        }
        if (lastIdx < text.length) {
            withStyle(SpanStyle(color = baseColor)) {
                append(text.substring(lastIdx))
            }
        }
    }
}

private fun highlightSyntax(
    code: String,
    keywordColor: Color,
    typeColor: Color,
    numberColor: Color,
    stringColor: Color,
    defaultColor: Color
): AnnotatedString {
    val keywords = setOf(
        "fun", "val", "var", "if", "else", "for", "in", "return", "let", "async",
        "await", "function", "const", "class", "object", "suspend", "when", "try",
        "catch", "import", "package", "true", "false", "null", "print"
    )
    val tokenRegex = Regex("""(//.*$|"(?:\\.|[^"])*"|'(?:\\.|[^'])*'|\b\d+(?:\.\d+)?\b|\b[A-Za-z_]\w*\b)""", RegexOption.MULTILINE)
    return buildAnnotatedString {
        var last = 0
        tokenRegex.findAll(code).forEach { m ->
            if (m.range.first > last) {
                withStyle(SpanStyle(color = defaultColor)) {
                    append(code.substring(last, m.range.first))
                }
            }
            val tok = m.value
            val color = when {
                tok.startsWith("//") -> Color(0xFF64748B)
                tok.startsWith("\"") || tok.startsWith("'") -> stringColor
                tok[0].isDigit() -> numberColor
                tok in keywords -> keywordColor
                tok[0].isUpperCase() -> typeColor
                else -> defaultColor
            }
            withStyle(SpanStyle(color = color)) {
                append(tok)
            }
            last = m.range.last + 1
        }
        if (last < code.length) {
            withStyle(SpanStyle(color = defaultColor)) {
                append(code.substring(last))
            }
        }
    }
}
