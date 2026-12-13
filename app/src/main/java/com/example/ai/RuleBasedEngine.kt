package com.example.ai

import com.example.data.model.KeywordRuleDoc

data class RuleReplyResult(
    val text: String,
    val matchedKeyword: String?,
    val meta: String,
    val latencyMs: Long
)

object RuleBasedEngine {
    val defaultRules: List<KeywordRuleDoc> = listOf(
        KeywordRuleDoc(
            id = "default_hello",
            keywords = listOf("hello", "hi", "hey"),
            reply = "Hello! I am a rule-based bot. Try asking \"What is AI?\" or switch to Gemini LLM mode.",
            enabled = true
        ),
        KeywordRuleDoc(
            id = "default_ai",
            keywords = listOf("ai", "artificial intelligence"),
            reply = "AI is software that learns patterns from data instead of following only rigid if/else rules.",
            enabled = true
        ),
        KeywordRuleDoc(
            id = "default_token",
            keywords = listOf("token", "tokens"),
            reply = "Tokens are small chunks of text (roughly 3-4 characters or 3/4 of a word) that language models read and write.",
            enabled = true
        ),
        KeywordRuleDoc(
            id = "default_help",
            keywords = listOf("help", "what can you do"),
            reply = "In Rule-Based mode, I only reply to keywords I was programmed to recognize: hello, ai, token, help.",
            enabled = true
        )
    )

    fun evaluate(userText: String, rules: List<KeywordRuleDoc>): RuleReplyResult {
        val start = System.currentTimeMillis()
        val activeRules = (rules.ifEmpty { defaultRules }).filter { it.enabled }
        val lower = userText.lowercase()
        for (rule in activeRules) {
            val matched = rule.keywords.firstOrNull { kw ->
                val clean = kw.trim().lowercase()
                clean.isNotBlank() && Regex("(?i)(?:^|\\W)" + Regex.escape(clean) + "(?:$|\\W)").containsMatchIn(lower)
            }
            if (matched != null) {
                val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                return RuleReplyResult(
                    text = rule.reply,
                    matchedKeyword = matched,
                    meta = "Rule matched keyword: \"$matched\" (${elapsed}ms · 0 LLM tokens)",
                    latencyMs = elapsed
                )
            }
        }
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
        return RuleReplyResult(
            text = "I don't have a keyword rule for that yet. Switch to Gemini LLM, RAG + Web, or AI Agent mode to handle open-ended requests — or add a custom rule in the Inspector!",
            matchedKeyword = null,
            meta = "No keyword matched (fallback · ${elapsed}ms · 0 LLM tokens)",
            latencyMs = elapsed
        )
    }

    const val ANNOTATED_CODE_SNIPPET = """// 1. RULE-BASED ENGINE: Matches fixed keywords (no AI!)
fun evaluateRule(userText: String, rules: List<KeywordRule>): String {
  val lower = userText.lowercase()
  for (rule in rules) {
    if (rule.keywords.any { lower.contains(it) }) return rule.reply
  }
  return "No rule matched." // Brittle on unexpected phrasing
}

// 2. LIVE GEMINI ENGINE (Firebase AI Logic + App Check)
// No hardcoded API key in the APK!
val model = Firebase.ai.generativeModel(
  modelName = "gemini-4-hydrogen",
  systemInstruction = content { text(systemPrompt) },
  generationConfig = generationConfig {
    temperature = 0.7f
    maxOutputTokens = 2048
    thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.LOW }
  }
)

// Send history + approved memories + retrieved RAG chunks
val chat = model.startChat(history = conversationHistory)
chat.sendMessageStream(userPrompt).collect { chunk ->
  val delta = chunk.text ?: return@collect
  emitStreamingDelta(delta) // Live token streaming
}"""
}
