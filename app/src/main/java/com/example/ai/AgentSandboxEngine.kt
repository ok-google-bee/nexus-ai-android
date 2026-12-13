package com.example.ai

import com.example.data.model.KnowledgeDocument
import com.example.data.model.MemoryEntry
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class AgentToolSpec(
    val name: String,
    val title: String,
    val permissionScope: String,
    val description: String,
    val enabledByDefault: Boolean = true
)

data class ToolExecutionResult(
    val toolName: String,
    val success: Boolean,
    val output: String,
    val durationMs: Long,
    val error: String? = null
)

object AgentSandboxEngine {
    val toolRegistry: List<AgentToolSpec> = listOf(
        AgentToolSpec(
            name = "calculator",
            title = "Safe Calculator",
            permissionScope = "Pure Math (No Network/FS)",
            description = "Recursive-descent arithmetic & scientific evaluator (+ - * / ^ % sqrt sin cos tan log ln abs pi e)."
        ),
        AgentToolSpec(
            name = "code_sandbox",
            title = "Isolated Script Sandbox",
            permissionScope = "Bounded Compute (Max 1,000 steps)",
            description = "Safe mini-interpreter for variables, conditionals, bounded loops, and print() with zero host OS access."
        ),
        AgentToolSpec(
            name = "knowledge_search",
            title = "RAG Knowledge Retriever",
            permissionScope = "Read User Knowledge Base",
            description = "Searches user-owned documents via TF-IDF cosine similarity."
        ),
        AgentToolSpec(
            name = "web_search",
            title = "Live Web Research",
            permissionScope = "HTTPS Allowlist (Wikipedia/arXiv)",
            description = "Fetches verifiable references and preprints with SSRF protections."
        ),
        AgentToolSpec(
            name = "memory_lookup",
            title = "Approved Memory Lookup",
            permissionScope = "Read Approved Memories",
            description = "Retrieves user-approved facts and preferences."
        )
    )

    suspend fun executeTool(
        toolName: String,
        toolInput: String,
        knowledgeDocs: List<KnowledgeDocument>,
        memories: List<MemoryEntry>
    ): ToolExecutionResult {
        val start = System.currentTimeMillis()
        return try {
            when (toolName) {
                "calculator" -> {
                    val value = SafeMathParser(toolInput).parse()
                    val formatted = if (value % 1.0 == 0.0 && abs(value) < 1e15) {
                        value.toLong().toString()
                    } else {
                        String.format(java.util.Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
                    }
                    ToolExecutionResult(toolName, true, "Result: $formatted", (System.currentTimeMillis() - start).coerceAtLeast(1L))
                }
                "code_sandbox" -> {
                    val out = runMiniSandbox(toolInput)
                    ToolExecutionResult(toolName, true, out, (System.currentTimeMillis() - start).coerceAtLeast(1L))
                }
                "knowledge_search" -> {
                    val chunks = RagAndWebEngine.retrieveKnowledgeChunks(toolInput, knowledgeDocs, topK = 3)
                    val out = if (chunks.isEmpty()) {
                        "No matching chunks found in Knowledge Base (${knowledgeDocs.size} docs indexed)."
                    } else {
                        chunks.joinToString("\n\n") { c ->
                            "[${c.docTitle} | score=${String.format(java.util.Locale.US, "%.2f", c.score)}]\n${c.text}"
                        }
                    }
                    ToolExecutionResult(toolName, true, out, (System.currentTimeMillis() - start).coerceAtLeast(1L))
                }
                "web_search" -> {
                    val sources = RagAndWebEngine.searchWebResearch(toolInput, maxResults = 3)
                    val out = if (sources.isEmpty()) {
                        "No live web sources found for \"$toolInput\"."
                    } else {
                        sources.joinToString("\n\n") { s ->
                            "[${s.index}] ${s.title} (${s.reliability.label})\n${s.snippet}\nURL: ${s.url}"
                        }
                    }
                    ToolExecutionResult(toolName, true, out, (System.currentTimeMillis() - start).coerceAtLeast(1L))
                }
                "memory_lookup" -> {
                    val hits = RagAndWebEngine.retrieveRelevantMemories(toolInput, memories, limit = 5)
                    val out = if (hits.isEmpty()) {
                        "No matching approved memories found."
                    } else {
                        hits.joinToString("\n") { "- (${it.category}) ${it.content}" }
                    }
                    ToolExecutionResult(toolName, true, out, (System.currentTimeMillis() - start).coerceAtLeast(1L))
                }
                else -> ToolExecutionResult(
                    toolName = toolName,
                    success = false,
                    output = "",
                    durationMs = 1L,
                    error = "Unknown tool \"$toolName\" is not registered in the Tool Registry."
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult(
                toolName = toolName,
                success = false,
                output = "",
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L),
                error = e.message ?: "Tool execution failed"
            )
        }
    }

    fun planLocallyForGoal(userGoal: String): List<PlannedAgentStep> {
        val clean = userGoal.trim()
        if (clean.isBlank()) return emptyList()
        val steps = mutableListOf<PlannedAgentStep>()
        val lower = clean.lowercase()

        // Detect arithmetic expressions or math intent
        val mathCandidate = Regex("""[0-9()+*/%^.\-\s]*(?:sqrt|abs|sin|cos|tan|log|ln|round|min|max|clamp)\s*\([^)]+\)[0-9()+*/%^.\-\s]*|[0-9.]+\s*[+\-*/^%]\s*[0-9.()+\-*/^%\s]+""")
            .find(clean)?.value?.trim()
        if (!mathCandidate.isNullOrBlank() && mathCandidate.length >= 3) {
            steps.add(PlannedAgentStep("Evaluate arithmetic expression", "calculator", mathCandidate.take(160)))
        }
        if (lower.contains("sum ") || Regex("""\b\d+\s*\.\.\s*\d+\b""").containsMatchIn(lower)) {
            val rangeMatch = Regex("""(\d+)\s*(?:\.\.|to)\s*(\d+)""").find(lower)
            val a = rangeMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
            val b = rangeMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 10
            val safeScript = "let s = 0\nfor i in $a..$b { let s = s + i }\nprint(s)"
            steps.add(PlannedAgentStep("Run bounded accumulation loop", "code_sandbox", safeScript))
        }
        steps.add(PlannedAgentStep("Search Knowledge Base", "knowledge_search", clean.take(120)))
        steps.add(PlannedAgentStep("Lookup Approved Memories", "memory_lookup", clean.take(120)))
        return steps.take(4)
    }

    /**
     * Strictly sandboxed pure-Kotlin mini-script interpreter:
     * Supports: `let name = expr`, `for i in a..b { ... }`, `if cond { ... }`, `print(expr)`.
     * Enforces max 1,000 loop iterations and 250ms execution ceiling with ZERO reflection or OS access.
     */
    fun runMiniSandbox(code: String): String {
        val env = mutableMapOf<String, Double>("pi" to PI, "e" to Math.E)
        val strings = mutableMapOf<String, String>()
        val output = mutableListOf<String>()
        val deadline = System.currentTimeMillis() + 250L
        var steps = 0

        fun tick() {
            steps++
            require(steps <= 1000) { "Sandbox step limit exceeded (max 1,000 instructions)." }
            require(System.currentTimeMillis() <= deadline) { "Sandbox execution timed out (250ms limit)." }
            require(output.size <= 200) { "Sandbox output line limit exceeded (max 200 lines)." }
        }

        fun splitTopLevelPlus(expr: String): List<String> {
            val parts = mutableListOf<String>()
            val cur = StringBuilder()
            var inDouble = false
            var inSingle = false
            for (c in expr) {
                when {
                    c == '"' && !inSingle -> {
                        inDouble = !inDouble
                        cur.append(c)
                    }
                    c == '\'' && !inDouble -> {
                        inSingle = !inSingle
                        cur.append(c)
                    }
                    c == '+' && !inDouble && !inSingle -> {
                        parts.add(cur.toString())
                        cur.setLength(0)
                    }
                    else -> cur.append(c)
                }
            }
            if (cur.isNotEmpty()) parts.add(cur.toString())
            return parts
        }

        fun evalStringOrNum(raw: String): String {
            val expr = raw.trim()
            if (expr.isEmpty()) return ""
            val plusParts = splitTopLevelPlus(expr)
            if (plusParts.size > 1 && (expr.contains("\"") || expr.contains("'") || strings.keys.any { expr.contains(it) })) {
                return plusParts.joinToString("") { evalStringOrNum(it) }
            }
            if (expr.length >= 2 && ((expr.startsWith("\"") && expr.endsWith("\"")) || (expr.startsWith("'") && expr.endsWith("'")))) {
                return expr.substring(1, expr.length - 1)
            }
            strings[expr]?.let { return it }
            if (expr.startsWith("len(") && expr.endsWith(")") && expr.length > 5) {
                val inner = expr.substring(4, expr.length - 1).trim()
                return evalStringOrNum(inner).length.toString()
            }
            val num = SafeMathParser(expr, env).parse()
            return if (num % 1.0 == 0.0 && abs(num) < 1e15) num.toLong().toString()
            else String.format(java.util.Locale.US, "%.4f", num).trimEnd('0').trimEnd('.')
        }

        fun evalCondition(cond: String): Boolean {
            val ops = listOf(">=", "<=", "==", "!=", ">", "<")
            for (op in ops) {
                val idx = cond.indexOf(op)
                if (idx > 0) {
                    val left = SafeMathParser(cond.substring(0, idx), env).parse()
                    val right = SafeMathParser(cond.substring(idx + op.length), env).parse()
                    return when (op) {
                        ">=" -> left >= right
                        "<=" -> left <= right
                        "==" -> abs(left - right) < 1e-9
                        "!=" -> abs(left - right) >= 1e-9
                        ">" -> left > right
                        "<" -> left < right
                        else -> false
                    }
                }
            }
            return SafeMathParser(cond, env).parse() != 0.0
        }

        fun execStatements(statements: List<String>) {
            for (rawLine in statements) {
                tick()
                val line = rawLine.trim().removeSuffix(";")
                if (line.isBlank() || line.startsWith("//")) continue
                when {
                    line.startsWith("let ") -> {
                        val rest = line.removePrefix("let ").trim()
                        val eq = rest.indexOf('=')
                        require(eq > 0) { "Invalid let statement: $line" }
                        val name = rest.substring(0, eq).trim()
                        require(name.matches(Regex("[a-zA-Z_][a-zA-Z0-9_]*"))) { "Invalid variable name: $name" }
                        require(env.size + strings.size < 64 || env.containsKey(name) || strings.containsKey(name)) {
                            "Sandbox variable limit reached (max 64 variables)."
                        }
                        val rhs = rest.substring(eq + 1).trim()
                        if (rhs.startsWith("\"") || rhs.startsWith("'")) {
                            val q = rhs[0]
                            require(rhs.length >= 2 && rhs.endsWith(q)) { "Unterminated string literal in let statement." }
                            strings[name] = rhs.substring(1, rhs.length - 1).take(1024)
                        } else {
                            env[name] = SafeMathParser(rhs, env).parse()
                        }
                    }
                    line.startsWith("print(") && line.endsWith(")") -> {
                        val inside = line.removePrefix("print(").removeSuffix(")")
                        output.add(evalStringOrNum(inside))
                    }
                    line.startsWith("if ") && line.contains("{") && line.endsWith("}") -> {
                        val brace = line.indexOf('{')
                        val cond = line.substring(3, brace).trim()
                        val body = line.substring(brace + 1, line.length - 1).split(";")
                        if (evalCondition(cond)) execStatements(body)
                    }
                    line.startsWith("for ") && line.contains(" in ") && line.contains("{") && line.endsWith("}") -> {
                        val brace = line.indexOf('{')
                        val header = line.substring(4, brace).trim()
                        val match = Regex("""([a-zA-Z_]\w*)\s+in\s+(.+)\.\.(.+)""").matchEntire(header)
                            ?: throw IllegalArgumentException("Invalid for header: $header")
                        val varName = match.groupValues[1]
                        val startD = SafeMathParser(match.groupValues[2], env).parse()
                        val endD = SafeMathParser(match.groupValues[3], env).parse()
                        require(abs(startD) < 1e9 && abs(endD) < 1e9) { "Loop bound out of range." }
                        val startVal = startD.toInt()
                        val endVal = endD.toInt()
                        val count = abs(endVal - startVal) + 1
                        require(count <= 200) { "Loop range too large ($count > 200)." }
                        val body = line.substring(brace + 1, line.length - 1).split(";")
                        val range = if (startVal <= endVal) startVal..endVal else startVal downTo endVal
                        for (i in range) {
                            env[varName] = i.toDouble()
                            execStatements(body)
                        }
                    }
                    Regex("""^[a-zA-Z_][a-zA-Z0-9_]*\s*=\s*.+$""").matches(line) -> {
                        val eq = line.indexOf('=')
                        val name = line.substring(0, eq).trim()
                        val rhs = line.substring(eq + 1).trim()
                        env[name] = SafeMathParser(rhs, env).parse()
                    }
                    else -> {
                        output.add(evalStringOrNum(line))
                    }
                }
            }
        }

        val normalized = code
            .replace("\r\n", "\n")
            .replace(Regex("""\{\s*\n"""), "{ ")
            .replace(Regex("""\n\s*\}"""), " }")
        execStatements(normalized.lines())

        val result = if (output.isEmpty()) {
            val vars = env.filterKeys { it != "pi" && it != "e" }
            if (vars.isEmpty()) "(Sandbox finished with 0 output lines · $steps steps)"
            else "Variables: " + vars.entries.joinToString(", ") { "${it.key}=${it.value}" }
        } else {
            output.joinToString("\n")
        }
        return "$result\n[sandbox: $steps/1000 steps]"
    }

    /**
     * Pure recursive-descent mathematical expression evaluator (no eval/reflection).
     */
    private class SafeMathParser(
        private val input: String,
        private val vars: Map<String, Double> = mapOf("pi" to PI, "e" to Math.E)
    ) {
        private var pos = -1
        private var ch = 0

        private fun nextChar() {
            ch = if (++pos < input.length) input[pos].code else -1
        }

        private fun eat(charToEat: Int): Boolean {
            while (ch == ' '.code || ch == '\t'.code) nextChar()
            if (ch == charToEat) {
                nextChar()
                return true
            }
            return false
        }

        fun parse(): Double {
            nextChar()
            val x = parseExpression()
            while (ch == ' '.code || ch == '\t'.code) nextChar()
            if (pos < input.length) {
                throw IllegalArgumentException("Unexpected character '${ch.toChar()}' in expression \"$input\"")
            }
            require(x.isFinite()) { "Expression produced non-finite number (NaN/Infinity)." }
            return x
        }

        private fun parseExpression(): Double {
            var x = parseTerm()
            while (true) {
                x = when {
                    eat('+'.code) -> x + parseTerm()
                    eat('-'.code) -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                x = when {
                    eat('*'.code) -> x * parseFactor()
                    eat('/'.code) -> {
                        val d = parseFactor()
                        if (d == 0.0) throw ArithmeticException("Division by zero")
                        x / d
                    }
                    eat('%'.code) -> {
                        val d = parseFactor()
                        if (d == 0.0) throw ArithmeticException("Modulo by zero")
                        x % d
                    }
                    else -> return x
                }
            }
        }

        private fun parseFactor(): Double {
            if (eat('+'.code)) return parseFactor()
            if (eat('-'.code)) return -parseFactor()
            var x: Double
            val startPos = pos
            when {
                eat('('.code) -> {
                    x = parseExpression()
                    if (!eat(')'.code)) throw IllegalArgumentException("Missing closing parenthesis")
                }
                (ch in '0'.code..'9'.code) || ch == '.'.code -> {
                    while ((ch in '0'.code..'9'.code) || ch == '.'.code) nextChar()
                    x = input.substring(startPos, pos).toDoubleOrNull()
                        ?: throw IllegalArgumentException("Malformed number literal")
                }
                ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code || ch == '_'.code -> {
                    while (ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code || ch in '0'.code..'9'.code || ch == '_'.code) nextChar()
                    val name = input.substring(startPos, pos)
                    if (eat('('.code)) {
                        val args = mutableListOf(parseExpression())
                        while (eat(','.code)) {
                            args.add(parseExpression())
                        }
                        if (!eat(')'.code)) throw IllegalArgumentException("Missing ')' after function $name")
                        val a = args[0]
                        x = when (name.lowercase()) {
                            "sqrt" -> sqrt(a)
                            "sin" -> sin(Math.toRadians(a))
                            "cos" -> cos(Math.toRadians(a))
                            "tan" -> tan(Math.toRadians(a))
                            "log" -> log10(a)
                            "ln" -> ln(a)
                            "abs" -> abs(a)
                            "round" -> a.roundToLong().toDouble()
                            "min" -> kotlin.math.min(a, args.getOrElse(1) { a })
                            "max" -> kotlin.math.max(a, args.getOrElse(1) { a })
                            "clamp" -> a.coerceIn(
                                args.getOrElse(1) { a },
                                args.getOrElse(2) { kotlin.math.max(a, args.getOrElse(1) { a }) }
                            )
                            else -> throw IllegalArgumentException("Unknown function: $name")
                        }
                    } else {
                        x = vars[name] ?: vars[name.lowercase()]
                            ?: throw IllegalArgumentException("Unknown identifier: $name")
                    }
                }
                else -> throw IllegalArgumentException("Unexpected expression token at position $pos")
            }
            if (eat('^'.code)) {
                val exp = parseFactor()
                x = x.pow(exp)
            }
            require(x.isFinite()) { "Intermediate math overflow or undefined value." }
            return x
        }
    }
}
