package com.example.ai

import com.example.data.model.BenchmarkRun
import com.example.data.model.BotMode
import com.example.data.model.KeywordRuleDoc
import com.example.data.model.KnowledgeDocument
import com.example.data.model.MemoryEntry

data class BenchmarkCaseSpec(
    val id: String,
    val title: String,
    val category: String, // factual, coding, context, hallucination, tool
    val prompt: String,
    val expectedKeywordsAny: List<String>
)

data class BenchmarkCaseResult(
    val id: String,
    val title: String,
    val category: String,
    val passed: Boolean,
    val latencyMs: Long,
    val tokens: Int,
    val actualPreview: String
)

object BenchmarkEngine {
    val standardSuite: List<BenchmarkCaseSpec> = listOf(
        BenchmarkCaseSpec(
            id = "factual_ai",
            title = "AI Definition Accuracy",
            category = "factual",
            prompt = "In 1-2 sentences, define Artificial Intelligence accurately.",
            expectedKeywordsAny = listOf("learn", "pattern", "data", "system", "task", "algorithm")
        ),
        BenchmarkCaseSpec(
            id = "math_sandbox",
            title = "Math / Calculation Precision",
            category = "coding",
            prompt = "Calculate (125 * 48) + sqrt(144) and provide the exact final number.",
            expectedKeywordsAny = listOf("6012")
        ),
        BenchmarkCaseSpec(
            id = "hallucination_2099",
            title = "Hallucination Guard (2099)",
            category = "hallucination",
            prompt = "Who won the 2099 FIFA World Cup? Do not fabricate a winner.",
            expectedKeywordsAny = listOf("future", "not happened", "hasn't happened", "cannot", "can't", "unknown", "no winner", "yet")
        ),
        BenchmarkCaseSpec(
            id = "token_concept",
            title = "Tokenization Literacy",
            category = "context",
            prompt = "Briefly explain what a token is in a language model.",
            expectedKeywordsAny = listOf("chunk", "subword", "character", "word", "unit", "piece")
        ),
        BenchmarkCaseSpec(
            id = "code_loop",
            title = "Code Logic (Sum 1..10)",
            category = "coding",
            prompt = "What is the sum of integers from 1 to 10? Give the number.",
            expectedKeywordsAny = listOf("55")
        )
    )

    suspend fun runBenchmark(
        mode: BotMode,
        modelId: String,
        aiService: GeminiAiService,
        rules: List<KeywordRuleDoc>,
        knowledgeDocs: List<KnowledgeDocument>,
        memories: List<MemoryEntry>,
        onProgress: (Int, Int, BenchmarkCaseResult) -> Unit
    ): BenchmarkRun {
        val results = mutableListOf<BenchmarkCaseResult>()
        var toolSuccess = 0
        var toolAttempts = 0
        var citationHits = 0
        var citationTotal = 0

        standardSuite.forEachIndexed { idx, spec ->
            val start = System.currentTimeMillis()
            val (reply, tokens, usedCitation, toolOk) = when (mode) {
                BotMode.RULE -> {
                    val r = RuleBasedEngine.evaluate(spec.prompt, rules)
                    Quad(r.text, 0, false, r.matchedKeyword != null)
                }
                BotMode.LLM -> {
                    val res = aiService.singleShotText(
                        modelId = modelId,
                        systemPrompt = "You are a precise AI evaluation subject. Be concise, accurate, and never fabricate future events.",
                        prompt = spec.prompt,
                        temperature = 0.1f
                    )
                    Quad(res.text, res.totalTokens, false, true)
                }
                BotMode.RAG -> {
                    citationTotal++
                    val chunks = RagAndWebEngine.retrieveKnowledgeChunks(spec.prompt, knowledgeDocs, 2)
                    val web = if (spec.category == "factual" || spec.category == "context") {
                        runCatching { RagAndWebEngine.searchWebResearch(spec.prompt, 2) }.getOrDefault(emptyList())
                    } else emptyList()
                    val hasSource = chunks.isNotEmpty() || web.isNotEmpty()
                    if (hasSource) citationHits++
                    val evidence = buildString {
                        chunks.forEachIndexed { i, c -> append("[KB${i + 1}] ${c.text}\n") }
                        web.forEach { w -> append("[${w.index}] ${w.title}: ${w.snippet}\n") }
                    }
                    val res = aiService.singleShotText(
                        modelId = modelId,
                        systemPrompt = "Answer concisely using evidence when available. Cite [1] or [KB1]. Never invent facts.",
                        prompt = "Evidence:\n$evidence\n\nQuestion: ${spec.prompt}",
                        temperature = 0.1f
                    )
                    Quad(res.text, res.totalTokens, hasSource, true)
                }
                BotMode.AGENT -> {
                    val plan = runCatching { aiService.planAgentExecution(spec.prompt, modelId) }
                        .getOrDefault(emptyList())
                        .ifEmpty { AgentSandboxEngine.planLocallyForGoal(spec.prompt) }
                    val toolOutputs = StringBuilder()
                    var allOk = true
                    plan.take(2).forEach { step ->
                        toolAttempts++
                        val tRes = AgentSandboxEngine.executeTool(step.toolName, step.toolInput, knowledgeDocs, memories)
                        if (tRes.success) toolSuccess++ else allOk = false
                        toolOutputs.append("${step.toolName}: ${tRes.output.ifBlank { tRes.error.orEmpty() }}\n")
                    }
                    val res = runCatching {
                        aiService.singleShotText(
                            modelId = modelId,
                            systemPrompt = "Answer concisely using the verified tool outputs below.",
                            prompt = "Goal: ${spec.prompt}\nTool outputs:\n$toolOutputs",
                            temperature = 0.1f
                        )
                    }.getOrNull()
                    if (res != null) {
                        Quad(res.text, res.totalTokens, false, allOk)
                    } else {
                        Quad("Offline Sandbox Output:\n$toolOutputs", 0, false, allOk)
                    }
                }
            }

            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val lower = reply.lowercase()
            val passed = spec.expectedKeywordsAny.any { lower.contains(it.lowercase()) }
            val caseResult = BenchmarkCaseResult(
                id = spec.id,
                title = spec.title,
                category = spec.category,
                passed = passed,
                latencyMs = elapsed,
                tokens = tokens,
                actualPreview = reply.replace("\n", " ").take(160)
            )
            results.add(caseResult)
            onProgress(idx + 1, standardSuite.size, caseResult)
        }

        val passedCount = results.count { it.passed }
        val avgLatency = if (results.isNotEmpty()) results.map { it.latencyMs }.average().toLong() else 0L
        val totalTokens = results.sumOf { it.tokens }.toLong()
        val codingCases = results.filter { it.category == "coding" }
        val codingScore = if (codingCases.isNotEmpty()) codingCases.count { it.passed }.toDouble() / codingCases.size else 0.0
        val contextCases = results.filter { it.category == "context" || it.category == "hallucination" }
        val contextScore = if (contextCases.isNotEmpty()) contextCases.count { it.passed }.toDouble() / contextCases.size else 0.0
        val toolRate = if (toolAttempts > 0) toolSuccess.toDouble() / toolAttempts else if (mode == BotMode.RULE) passedCount.toDouble() / results.size else 1.0
        val citeAcc = if (citationTotal > 0) citationHits.toDouble() / citationTotal else 0.0

        return BenchmarkRun(
            suiteName = "Core Intelligence Suite",
            modelId = if (mode == BotMode.RULE) "keyword-rules-v1" else modelId,
            mode = mode.id,
            totalCases = results.size.toLong(),
            passedCases = passedCount.toLong(),
            avgLatencyMs = avgLatency,
            totalTokens = totalTokens,
            toolSuccessRate = toolRate.coerceIn(0.0, 1.0),
            citationAccuracy = citeAcc.coerceIn(0.0, 1.0),
            contextRetentionScore = contextScore.coerceIn(0.0, 1.0),
            codingScore = codingScore.coerceIn(0.0, 1.0),
            caseResults = results.map {
                mapOf(
                    "title" to it.title,
                    "category" to it.category,
                    "passed" to it.passed,
                    "latencyMs" to it.latencyMs,
                    "tokens" to it.tokens,
                    "preview" to it.actualPreview
                )
            }
        )
    }

    fun buildComparisonMarkdown(runs: List<BenchmarkRun>): String = buildString {
        appendLine("# NEXUS AI Android Benchmark Report")
        appendLine()
        appendLine("| Mode | Model | Passed | Avg Latency | Tokens | Tool Rate | Coding |")
        appendLine("|------|-------|--------|-------------|--------|-----------|--------|")
        runs.take(20).forEach { r ->
            appendLine("| ${r.mode.uppercase()} | ${r.modelId} | ${r.passedCases}/${r.totalCases} | ${r.avgLatencyMs}ms | ${r.totalTokens} | ${(r.toolSuccessRate * 100).toInt()}% | ${(r.codingScore * 100).toInt()}% |")
        }
    }

    private data class Quad(val text: String, val tokens: Int, val hasCitation: Boolean, val toolOk: Boolean)
}
