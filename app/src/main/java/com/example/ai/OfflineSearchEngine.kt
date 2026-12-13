package com.example.ai

import com.example.data.model.ChatMessage
import com.example.data.model.ChatSession
import com.example.data.model.KnowledgeDocument
import com.example.data.model.MemoryEntry
import com.example.data.model.NexusMediaItem
import com.example.data.model.NexusProject

enum class OfflineSearchKind(val label: String) {
    SESSION("Chat"),
    MESSAGE("Message"),
    MEMORY("Memory"),
    KNOWLEDGE("Knowledge"),
    PROJECT("Project"),
    MEDIA("Media")
}

data class OfflineSearchHit(
    val kind: OfflineSearchKind,
    val itemId: String,
    val sessionId: String? = null,
    val title: String,
    val snippet: String,
    val meta: String,
    val score: Double
)

/**
 * Pure-Kotlin local full-text search across all locally cached NEXUS AI entities.
 * Works 100% offline with zero network calls.
 */
object OfflineSearchEngine {
    private fun tokenize(text: String): List<String> =
        text.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 }

    private fun scoreText(queryLower: String, queryTerms: Set<String>, title: String, body: String): Double {
        if (queryTerms.isEmpty() && queryLower.isBlank()) return 0.0
        val titleLower = title.lowercase()
        val bodyLower = body.lowercase()
        var score = 0.0
        if (queryLower.length >= 2) {
            if (titleLower.contains(queryLower)) score += 4.0
            if (bodyLower.contains(queryLower)) score += 2.5
        }
        if (queryTerms.isNotEmpty()) {
            val titleTokens = tokenize(titleLower).toSet()
            val bodyTokens = tokenize(bodyLower).toSet()
            val titleMatches = queryTerms.count { it in titleTokens }
            val bodyMatches = queryTerms.count { it in bodyTokens }
            score += (titleMatches * 2.0) / queryTerms.size
            score += (bodyMatches * 1.2) / queryTerms.size
        }
        return score
    }

    private fun excerptAroundMatch(text: String, queryLower: String, maxLen: Int = 150): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= maxLen) return clean
        val idx = clean.lowercase().indexOf(queryLower)
        if (idx < 0) return clean.take(maxLen) + "..."
        val start = (idx - 40).coerceAtLeast(0)
        val end = (start + maxLen).coerceAtMost(clean.length)
        return (if (start > 0) "..." else "") + clean.substring(start, end) + (if (end < clean.length) "..." else "")
    }

    fun searchAll(
        query: String,
        sessions: List<ChatSession>,
        activeMessages: List<ChatMessage>,
        memories: List<MemoryEntry>,
        knowledgeDocs: List<KnowledgeDocument>,
        projects: List<NexusProject>,
        mediaItems: List<NexusMediaItem>,
        limit: Int = 30
    ): List<OfflineSearchHit> {
        val qLower = query.trim().lowercase()
        if (qLower.isBlank()) return emptyList()
        val qTerms = tokenize(qLower).toSet()
        val hits = mutableListOf<OfflineSearchHit>()

        sessions.forEach { s ->
            val sc = scoreText(qLower, qTerms, s.title, "${s.summary} ${s.mode} ${s.modelId}")
            if (sc > 0.35) {
                hits.add(
                    OfflineSearchHit(
                        kind = OfflineSearchKind.SESSION,
                        itemId = s.id,
                        sessionId = s.id,
                        title = s.title,
                        snippet = excerptAroundMatch(s.summary.ifBlank { "Mode: ${s.mode} · Model: ${s.modelId}" }, qLower),
                        meta = "${s.messageCount} msgs · ${s.mode.uppercase()}",
                        score = sc
                    )
                )
            }
        }

        activeMessages.forEach { m ->
            val sc = scoreText(qLower, qTerms, m.sourceBadge, m.text)
            if (sc > 0.35) {
                hits.add(
                    OfflineSearchHit(
                        kind = OfflineSearchKind.MESSAGE,
                        itemId = m.id,
                        sessionId = null,
                        title = "${m.role.replaceFirstChar { it.uppercase() }} message",
                        snippet = excerptAroundMatch(m.text, qLower),
                        meta = m.meta.ifBlank { m.sourceBadge },
                        score = sc
                    )
                )
            }
        }

        memories.forEach { mem ->
            val sc = scoreText(qLower, qTerms, mem.category, mem.content)
            if (sc > 0.35) {
                hits.add(
                    OfflineSearchHit(
                        kind = OfflineSearchKind.MEMORY,
                        itemId = mem.id,
                        title = "Memory (${mem.category})",
                        snippet = excerptAroundMatch(mem.content, qLower),
                        meta = if (mem.approved) "Approved · used ${mem.usageCount}x" else "Pending approval",
                        score = sc
                    )
                )
            }
        }

        knowledgeDocs.forEach { doc ->
            val sc = scoreText(qLower, qTerms, doc.title, doc.content)
            if (sc > 0.35) {
                hits.add(
                    OfflineSearchHit(
                        kind = OfflineSearchKind.KNOWLEDGE,
                        itemId = doc.id,
                        title = doc.title,
                        snippet = excerptAroundMatch(doc.content, qLower),
                        meta = "${doc.sourceType} · ${doc.chunkCount} chunks",
                        score = sc
                    )
                )
            }
        }

        projects.forEach { p ->
            val body = "${p.description} ${p.tags.joinToString(" ")} ${p.files.joinToString(" ") { it["name"].toString() }}"
            val sc = scoreText(qLower, qTerms, p.name, body)
            if (sc > 0.35) {
                hits.add(
                    OfflineSearchHit(
                        kind = OfflineSearchKind.PROJECT,
                        itemId = p.id,
                        title = p.name,
                        snippet = excerptAroundMatch(p.description.ifBlank { body }, qLower),
                        meta = "v${p.syncVersion} · ${p.syncStatus}",
                        score = sc
                    )
                )
            }
        }

        mediaItems.forEach { item ->
            val sc = scoreText(qLower, qTerms, item.title, "${item.prompt} ${item.mediaType} ${item.providerId}")
            if (sc > 0.35) {
                hits.add(
                    OfflineSearchHit(
                        kind = OfflineSearchKind.MEDIA,
                        itemId = item.id,
                        title = item.title,
                        snippet = excerptAroundMatch(item.prompt.ifBlank { item.mimeType }, qLower),
                        meta = "${item.mediaType} · ${item.syncStatus}",
                        score = sc
                    )
                )
            }
        }

        return hits.sortedByDescending { it.score }.take(limit)
    }
}
