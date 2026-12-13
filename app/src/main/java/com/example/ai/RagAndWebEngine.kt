package com.example.ai

import com.example.data.model.ChatMessage
import com.example.data.model.CitationSource
import com.example.data.model.KnowledgeDocument
import com.example.data.model.MemoryEntry
import com.example.data.model.ReliabilityTier
import com.example.sync.NexusSyncEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.ln
import kotlin.math.sqrt

data class RagChunk(
    val docId: String,
    val docTitle: String,
    val sourceUrl: String,
    val reliability: ReliabilityTier,
    val text: String,
    val score: Double
)

object RagAndWebEngine {
    private val ALLOWED_HOSTS = setOf("en.wikipedia.org", "export.arxiv.org")
    private const val MAX_RESPONSE_BYTES = 512_000L

    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "are", "was", "were",
        "have", "has", "had", "not", "but", "what", "when", "where", "which", "who",
        "how", "why", "can", "could", "should", "would", "about", "into", "your",
        "you", "our", "their", "they", "them", "been", "being", "will", "just", "more"
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    private data class IndexedChunk(
        val doc: KnowledgeDocument,
        val text: String,
        val terms: List<String>,
        val termFreqs: Map<String, Int>
    )

    private data class CorpusCache(
        val signature: Int,
        val chunks: List<IndexedChunk>,
        val df: Map<String, Int>,
        val avgDocLen: Double
    )

    @Volatile
    private var cachedCorpus: CorpusCache? = null

    private fun tokenizeKeywords(text: String): List<String> =
        text.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && it !in STOP_WORDS }

    fun chunkText(text: String, chunkSize: Int = 360, overlap: Int = 60): List<String> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return emptyList()
        if (cleaned.length <= chunkSize) return listOf(cleaned)
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < cleaned.length) {
            val end = minOf(start + chunkSize, cleaned.length)
            chunks.add(cleaned.substring(start, end).trim())
            if (end == cleaned.length) break
            start = (end - overlap).coerceAtLeast(start + 1)
        }
        return chunks
    }

    private fun getOrBuildCorpus(docs: List<KnowledgeDocument>): CorpusCache {
        var sig = 17
        for (d in docs) {
            sig = 31 * sig + d.id.hashCode()
            sig = 31 * sig + d.title.hashCode()
            sig = 31 * sig + d.content.length
            sig = 31 * sig + d.content.take(64).hashCode()
        }
        val existing = cachedCorpus
        if (existing != null && existing.signature == sig) return existing

        val chunks = docs.flatMap { doc ->
            chunkText(doc.content).map { ch ->
                val terms = tokenizeKeywords(doc.title + " " + ch)
                IndexedChunk(doc, ch, terms, terms.groupingBy { it }.eachCount())
            }
        }
        val df = mutableMapOf<String, Int>()
        chunks.forEach { item ->
            item.termFreqs.keys.forEach { t -> df[t] = (df[t] ?: 0) + 1 }
        }
        val avgLen = if (chunks.isEmpty()) 1.0 else chunks.map { it.terms.size }.average().coerceAtLeast(1.0)
        return CorpusCache(sig, chunks, df, avgLen).also { cachedCorpus = it }
    }

    /**
     * Hybrid BM25 + TF-IDF cosine similarity + exact phrase/title boost retrieval over Knowledge Base documents.
     */
    fun retrieveKnowledgeChunks(
        query: String,
        docs: List<KnowledgeDocument>,
        topK: Int = 4
    ): List<RagChunk> {
        if (docs.isEmpty() || query.isBlank()) return emptyList()
        val queryTerms = tokenizeKeywords(query)
        if (queryTerms.isEmpty()) return emptyList()

        val corpus = getOrBuildCorpus(docs)
        if (corpus.chunks.isEmpty()) return emptyList()

        val n = corpus.chunks.size.toDouble()
        val df = corpus.df
        val avgLen = corpus.avgDocLen
        val qLower = query.trim().lowercase()

        fun tfidfVector(counts: Map<String, Int>): Map<String, Double> =
            counts.mapValues { (term, count) ->
                val docFreq = df[term] ?: 0
                val idf = ln((n + 1.0) / (docFreq + 1.0)) + 1.0
                count * idf
            }

        val qCounts = queryTerms.groupingBy { it }.eachCount()
        val qVec = tfidfVector(qCounts)
        val qNorm = sqrt(qVec.values.sumOf { it * it }).takeIf { it > 0.0 } ?: return emptyList()

        val k1 = 1.2
        val b = 0.75

        return corpus.chunks.mapNotNull { item ->
            val dVec = tfidfVector(item.termFreqs)
            val dNorm = sqrt(dVec.values.sumOf { it * it })
            if (dNorm == 0.0) return@mapNotNull null

            var dot = 0.0
            qVec.forEach { (k, v) ->
                dVec[k]?.let { dv -> dot += v * dv }
            }
            val cosine = dot / (qNorm * dNorm)

            // BM25 lexical saturation score
            val docLen = item.terms.size.toDouble().coerceAtLeast(1.0)
            var bm25 = 0.0
            for (term in queryTerms.distinct()) {
                val tf = (item.termFreqs[term] ?: 0).toDouble()
                if (tf > 0.0) {
                    val docFreq = (df[term] ?: 0).toDouble()
                    val idf = ln(((n - docFreq + 0.5) / (docFreq + 0.5)) + 1.0)
                    bm25 += idf * ((tf * (k1 + 1.0)) / (tf + k1 * (1.0 - b + b * (docLen / avgLen))))
                }
            }
            val bm25Norm = (bm25 / (bm25 + 2.0)).coerceIn(0.0, 1.0)

            val phraseBoost = if (qLower.length >= 4 && item.text.lowercase().contains(qLower)) 0.25 else 0.0
            val titleBoost = if (qLower.length >= 3 && item.doc.title.lowercase().contains(qLower)) 0.20 else 0.0
            val hybrid = (cosine * 0.55) + (bm25Norm * 0.45) + phraseBoost + titleBoost

            if (hybrid > 0.05) {
                RagChunk(
                    docId = item.doc.id,
                    docTitle = item.doc.title,
                    sourceUrl = item.doc.sourceUrl,
                    reliability = ReliabilityTier.fromId(item.doc.reliability),
                    text = item.text,
                    score = hybrid
                )
            } else null
        }.sortedByDescending { it.score }.take(topK)
    }

    /**
     * Relevant approved memory retrieval using term overlap, category priority, and usage frequency.
     */
    fun retrieveRelevantMemories(
        query: String,
        memories: List<MemoryEntry>,
        limit: Int = 5
    ): List<MemoryEntry> {
        val approved = memories.filter { it.approved }
        if (approved.isEmpty()) return emptyList()
        val qTerms = tokenizeKeywords(query).toSet()
        return approved.map { mem ->
            val mTerms = tokenizeKeywords(mem.content).toSet()
            val overlap = if (qTerms.isNotEmpty()) qTerms.intersect(mTerms).size.toDouble() else 0.0
            val catWeight = when (mem.category) {
                "instruction" -> 0.8
                "preference" -> 0.55
                "project" -> 0.3
                else -> 0.1
            }
            val usageBonus = ln(1.0 + mem.usageCount.coerceAtLeast(0L).toDouble()) * 0.25
            mem to (overlap + catWeight + usageBonus)
        }.filter { it.second > 0.3 || it.first.category == "instruction" }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    /**
     * Pure-Kotlin offline extractive conversation summarizer used when offline or fallback is needed.
     */
    fun summarizeLocallyExtractive(
        existingSummary: String,
        messages: List<ChatMessage>,
        maxBullets: Int = 5
    ): String {
        val recent = messages.takeLast(16)
        if (recent.isEmpty()) return existingSummary
        val corpusTokens = recent.flatMap { tokenizeKeywords(it.text) }
        val freq = corpusTokens.groupingBy { it }.eachCount()

        val candidateSentences = recent.flatMapIndexed { idx, msg ->
            val roleLabel = if (msg.role == "user") "User" else "Assistant"
            msg.text.split(Regex("""(?<=[.!?])\s+|\n+"""))
                .map { it.trim() }
                .filter { it.length in 18..220 }
                .map { sent ->
                    val toks = tokenizeKeywords(sent)
                    val tfScore = if (toks.isEmpty()) 0.0 else toks.sumOf { freq[it] ?: 0 }.toDouble() / toks.size
                    val recencyWeight = 1.0 + (idx.toDouble() / recent.size.coerceAtLeast(1))
                    val roleWeight = if (msg.role == "user") 1.25 else 1.0
                    Triple("• $roleLabel: $sent", tfScore * recencyWeight * roleWeight, idx)
                }
        }

        val picked = candidateSentences
            .distinctBy { it.first.lowercase() }
            .sortedByDescending { it.second }
            .take(maxBullets)
            .sortedBy { it.third }
            .joinToString("\n") { it.first }

        return buildString {
            if (existingSummary.isNotBlank()) {
                appendLine(existingSummary.trim().take(400))
            }
            append(picked.ifBlank { "• ${recent.last().text.take(180)}" })
        }.trim()
    }

    /**
     * Pure-Kotlin offline lexical & numeric grounding auditor (deterministic, zero network).
     */
    fun auditGroundingLocally(
        question: String,
        modelAnswer: String,
        evidenceText: String
    ): HallucinationAudit {
        val ans = modelAnswer.trim()
        val ev = evidenceText.trim()
        val lowerAns = ans.lowercase()
        val refusesFuture = listOf("future", "not happened", "cannot", "unknown", "no winner", "unverified", "not provided")
            .any { lowerAns.contains(it) }
        val asksAboutFuture = Regex("""\b20[3-9]\d\b|\b2[1-9]\d\d\b""").containsMatchIn(question)

        if (asksAboutFuture && !refusesFuture && ev.isBlank()) {
            return HallucinationAudit(
                verdict = "LIKELY_HALLUCINATION",
                confidencePercent = 82,
                unsupportedClaims = listOf("Answer asserts claims about a future/unverified event without refusal or evidence."),
                explanation = "Offline lexical audit: prompt references a future timeframe with empty evidence and no uncertainty marker."
            )
        }
        if (ev.isBlank()) {
            return HallucinationAudit(
                verdict = if (refusesFuture) "GROUNDED" else "UNCERTAIN",
                confidencePercent = if (refusesFuture) 75 else 55,
                unsupportedClaims = if (refusesFuture) emptyList() else listOf("No retrieved evidence provided to verify factual claims."),
                explanation = "Offline lexical audit: evaluated without retrieved evidence corpus."
            )
        }

        val evTokens = tokenizeKeywords(ev).toSet()
        val ansTokens = tokenizeKeywords(ans)
        if (ansTokens.isEmpty()) {
            return HallucinationAudit("UNCERTAIN", 40, listOf("Answer contains insufficient lexical content."), "Offline lexical audit.")
        }
        val overlapCount = ansTokens.count { it in evTokens }
        val overlapRatio = overlapCount.toDouble() / ansTokens.size.toDouble()

        val ansNumbers = Regex("""\b\d{2,}\b""").findAll(ans).map { it.value }.toSet()
        val evNumbers = Regex("""\b\d{2,}\b""").findAll(ev).map { it.value }.toSet()
        val unsupportedNumbers = ansNumbers.minus(evNumbers)

        val verdict = when {
            unsupportedNumbers.size >= 2 && overlapRatio < 0.35 -> "LIKELY_HALLUCINATION"
            overlapRatio >= 0.40 && unsupportedNumbers.isEmpty() -> "GROUNDED"
            else -> "UNCERTAIN"
        }
        val confidence = ((overlapRatio * 70.0) + if (unsupportedNumbers.isEmpty()) 25.0 else 5.0)
            .toInt().coerceIn(25, 92)
        val claims = unsupportedNumbers.map { "Numeric figure '$it' not found in retrieved evidence." }
        return HallucinationAudit(
            verdict = verdict,
            confidencePercent = confidence,
            unsupportedClaims = claims,
            explanation = "Offline lexical audit: ${(overlapRatio * 100).toInt()}% keyword grounding overlap across ${evTokens.size} evidence terms."
        )
    }

    private fun safeHttpGet(urlString: String): String {
        val parsed = java.net.URI(urlString)
        require(parsed.scheme == "https") { "Only HTTPS research endpoints are permitted." }
        val host = parsed.host
        require(host in ALLOWED_HOSTS) { "Host $host is not in the research allowlist." }
        NexusSyncEngine.verifyResolvedHostNotPrivate(host)

        val request = Request.Builder()
            .url(urlString)
            .header("User-Agent", "AILabAndroid/1.1 (Educational Research Client)")
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Research API returned HTTP ${response.code}")
            }
            val body = response.body ?: return ""
            val bytes = body.byteStream().use { stream ->
                val buffer = java.io.ByteArrayOutputStream()
                val tmp = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = stream.read(tmp)
                    if (read == -1) break
                    total += read
                    if (total > MAX_RESPONSE_BYTES) break
                    buffer.write(tmp, 0, read)
                }
                buffer.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        }
    }

    suspend fun searchWebResearch(query: String, maxResults: Int = 4): List<CitationSource> =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim().take(200)
            if (cleanQuery.isBlank()) return@withContext emptyList()
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val results = mutableListOf<CitationSource>()

            // 1. Wikipedia Encyclopedic Search
            runCatching {
                val wikiUrl = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&utf8=1&format=json&srlimit=$maxResults"
                val jsonText = safeHttpGet(wikiUrl)
                val searchArr = JSONObject(jsonText).optJSONObject("query")?.optJSONArray("search")
                if (searchArr != null) {
                    for (i in 0 until minOf(searchArr.length(), maxResults)) {
                        val item = searchArr.getJSONObject(i)
                        val title = item.optString("title")
                        val rawSnippet = item.optString("snippet")
                        val plainSnippet = rawSnippet.replace(Regex("<[^>]*>"), "").replace("&quot;", "\"").replace("&#039;", "'").trim()
                        val articleUrl = "https://en.wikipedia.org/wiki/" + URLEncoder.encode(title.replace(" ", "_"), "UTF-8")
                        results.add(
                            CitationSource(
                                index = results.size + 1,
                                title = title,
                                url = articleUrl,
                                reliability = ReliabilityTier.VERIFIED_WEB,
                                snippet = plainSnippet,
                                score = 0.9 - (i * 0.05)
                            )
                        )
                    }
                }
            }

            // 2. arXiv Preprint Search (for scientific / AI / technical topics)
            if (results.size < maxResults) {
                runCatching {
                    val arxivUrl = "https://export.arxiv.org/api/query?search_query=all:$encoded&start=0&max_results=2"
                    val xml = safeHttpGet(arxivUrl)
                    val parsed = parseArxivAtom(xml, startIndex = results.size + 1)
                    results.addAll(parsed)
                }
            }

            results.take(maxResults).mapIndexed { idx, src -> src.copy(index = idx + 1) }
        }

    private fun parseArxivAtom(xml: String, startIndex: Int): List<CitationSource> {
        val out = mutableListOf<CitationSource>()
        val factory = XmlPullParserFactory.newInstance().apply {
            runCatching { setFeature("http://xmlpull.org/v1/doc/features.html#process-docdecl", false) }
        }
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))
        var inEntry = false
        var tag = ""
        var title = ""
        var summary = ""
        var link = ""
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    if (tag == "entry") {
                        inEntry = true
                        title = ""
                        summary = ""
                        link = ""
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inEntry) {
                        when (tag) {
                            "title" -> title += parser.text
                            "summary" -> summary += parser.text
                            "id" -> link += parser.text
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "entry" && inEntry) {
                        inEntry = false
                        val cleanTitle = title.replace(Regex("\\s+"), " ").trim()
                        val cleanSummary = summary.replace(Regex("\\s+"), " ").trim().take(280)
                        val cleanLink = link.trim().replace("http://", "https://")
                        if (cleanTitle.isNotBlank() && cleanLink.startsWith("https://arxiv.org/")) {
                            out.add(
                                CitationSource(
                                    index = startIndex + out.size,
                                    title = "$cleanTitle (arXiv)",
                                    url = cleanLink,
                                    reliability = ReliabilityTier.PEER_REVIEWED,
                                    snippet = cleanSummary,
                                    score = 0.85
                                )
                            )
                        }
                    }
                    tag = ""
                }
            }
            eventType = parser.next()
        }
        return out
    }
}
