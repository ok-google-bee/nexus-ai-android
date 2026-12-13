package com.example.ai

import com.example.data.model.ChatMessage
import com.example.data.model.ContextBudget
import com.example.data.model.TokenChip

object TokenizerEngine {
    private val TOKEN_REGEX = Regex("""\s+|\d+(?:\.\d+)?|[A-Za-z]+|[^\sA-Za-z\d]""")

    fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        return maxOf(1, Math.ceil(text.length / 4.0).toInt())
    }

    /**
     * Produces visual subword-style token chips approximating BPE/SentencePiece segmentation
     * for educational inspection in the Tokenization Lab.
     */
    fun tokenizeForDisplay(text: String): List<TokenChip> {
        if (text.isEmpty()) return emptyList()
        val chips = mutableListOf<TokenChip>()
        TOKEN_REGEX.findAll(text.take(2000)).forEach { match ->
            val piece = match.value
            when {
                piece.all { it.isWhitespace() } -> {
                    val label = piece.replace("\n", "↵").replace(" ", "·")
                    chips.add(TokenChip(label, "space"))
                }
                piece.all { it.isDigit() || it == '.' } -> chips.add(TokenChip(piece, "number"))
                piece.length == 1 && !piece[0].isLetterOrDigit() -> chips.add(TokenChip(piece, "punct"))
                piece.length <= 6 -> chips.add(TokenChip(piece, "word"))
                else -> {
                    // Break longer words into ~4-char subword segments to illustrate BPE splitting
                    var i = 0
                    var first = true
                    while (i < piece.length) {
                        val end = minOf(i + 4, piece.length)
                        chips.add(TokenChip(piece.substring(i, end), if (first) "word" else "subword"))
                        first = false
                        i = end
                    }
                }
            }
        }
        return chips
    }

    fun computeContextBudget(
        systemPrompt: String,
        memoriesText: String,
        ragText: String,
        summaryText: String,
        messages: List<ChatMessage>,
        maxWindowTokens: Int
    ): ContextBudget {
        val sys = estimateTokens(systemPrompt)
        val mem = estimateTokens(memoriesText)
        val rag = estimateTokens(ragText)
        val sum = estimateTokens(summaryText)
        val hist = messages.sumOf { estimateTokens(it.text) }
        return ContextBudget(
            systemTokens = sys,
            memoryTokens = mem,
            ragTokens = rag,
            summaryTokens = sum,
            historyTokens = hist,
            maxWindowTokens = maxWindowTokens
        )
    }
}
