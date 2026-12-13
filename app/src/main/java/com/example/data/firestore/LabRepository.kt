package com.example.data.firestore

import android.content.Context
import com.example.R
import com.example.data.model.BenchmarkRun
import com.example.data.model.BotMode
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSession
import com.example.data.model.KeywordRuleDoc
import com.example.data.model.KnowledgeDocument
import com.example.data.model.KnowledgeSourceType
import com.example.data.model.MemoryCategory
import com.example.data.model.MemoryEntry
import com.example.data.model.NexusMediaItem
import com.example.data.model.NexusProject
import com.example.data.model.ReliabilityTier
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

class LabRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    init {
        configureOfflineCache(db)
    }

    companion object {
        fun configureOfflineCache(db: FirebaseFirestore) {
            runCatching {
                val settings = FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(
                        PersistentCacheSettings.newBuilder()
                            .setSizeBytes(100L * 1024L * 1024L)
                            .build()
                    )
                    .build()
                db.firestoreSettings = settings
            }
        }
    }

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun <T> Flow<T>.guardFirestoreStream(uid: String, path: String): Flow<T> = catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, OperationType.LIST, path)
        }
        throw error
    }

    // =========================================================================
    // SESSIONS & MESSAGES
    // =========================================================================

    fun observeSessions(userId: String): Flow<List<ChatSession>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank" }
        val path = "users/$userId/sessions"
        emitAll(
            db.collection("users").document(userId).collection("sessions")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(ChatSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .guardFirestoreStream(userId, path)
        )
    }

    suspend fun createSession(
        title: String = "AI Basics Lab",
        mode: BotMode = BotMode.RULE,
        modelId: String = "gemini-4-hydrogen",
        systemPrompt: String = "You are a friendly AI tutor who explains concepts simply in 1-2 sentences.",
        temperature: Double = 0.7,
        maxTokens: Long = 2048L,
        memoryEnabled: Boolean = true
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/sessions"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().ifBlank { "New Session" }.take(120)
            val cleanPrompt = systemPrompt.trim().take(4000)
            val docRef = db.collection("users").document(uid).collection("sessions").document()
            docPath = docRef.path
            val payload = mapOf(
                "title" to cleanTitle,
                "mode" to mode.id,
                "modelId" to modelId.take(80),
                "systemPrompt" to cleanPrompt,
                "summary" to "",
                "messageCount" to 0L,
                "totalTokens" to 0L,
                "temperature" to temperature.coerceIn(0.0, 2.0),
                "maxTokens" to maxTokens.coerceIn(128L, 8192L),
                "memoryEnabled" to memoryEnabled,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateSession(
        sessionId: String,
        title: String? = null,
        mode: BotMode? = null,
        modelId: String? = null,
        systemPrompt: String? = null,
        summary: String? = null,
        messageCount: Long? = null,
        totalTokens: Long? = null,
        temperature: Double? = null,
        maxTokens: Long? = null,
        memoryEnabled: Boolean? = null
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            require(sessionId.isNotBlank()) { "Session ID must not be blank" }
            val docRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            docPath = docRef.path
            val updates = buildMap<String, Any> {
                title?.let { put("title", it.trim().ifBlank { "Untitled" }.take(120)) }
                mode?.let { put("mode", it.id) }
                modelId?.let { put("modelId", it.take(80)) }
                systemPrompt?.let { put("systemPrompt", it.take(4000)) }
                summary?.let { put("summary", it.take(8000)) }
                messageCount?.let { put("messageCount", it.coerceIn(0L, 10000L)) }
                totalTokens?.let { put("totalTokens", it.coerceIn(0L, 10_000_000L)) }
                temperature?.let { put("temperature", it.coerceIn(0.0, 2.0)) }
                maxTokens?.let { put("maxTokens", it.coerceIn(128L, 8192L)) }
                memoryEnabled?.let { put("memoryEnabled", it) }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteSession(sessionId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            require(sessionId.isNotBlank()) { "Session ID must not be blank" }
            val sessionRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            docPath = sessionRef.path
            // Delete messages subcollection in batches first
            val msgs = sessionRef.collection("messages").get().await()
            if (!msgs.isEmpty) {
                val batch = db.batch()
                msgs.documents.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            sessionRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    fun observeMessages(userId: String, sessionId: String): Flow<List<ChatMessage>> = flow {
        require(userId.isNotBlank() && sessionId.isNotBlank()) { "User ID and Session ID must not be blank" }
        val path = "users/$userId/sessions/$sessionId/messages"
        emitAll(
            db.collection("users").document(userId)
                .collection("sessions").document(sessionId)
                .collection("messages")
                .orderBy("orderIndex", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(ChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.orderIndex }
                }
                .guardFirestoreStream(userId, path)
        )
    }

    suspend fun addMessage(
        sessionId: String,
        role: String,
        text: String,
        mode: BotMode,
        modelId: String,
        meta: String,
        sourceBadge: String,
        promptTokens: Long,
        outputTokens: Long,
        latencyMs: Long,
        injectedMemoryCount: Long,
        orderIndex: Long,
        citations: List<Map<String, String>> = emptyList(),
        agentSteps: List<Map<String, String>> = emptyList(),
        attachmentNames: List<String> = emptyList()
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/sessions/$sessionId/messages"
        return try {
            val uid = requireUserId()
            require(sessionId.isNotBlank()) { "Session ID must not be blank" }
            val cleanRole = role.takeIf { it in listOf("user", "assistant", "system") } ?: "user"
            val docRef = db.collection("users").document(uid)
                .collection("sessions").document(sessionId)
                .collection("messages").document()
            docPath = docRef.path

            val payload = buildMap<String, Any> {
                put("role", cleanRole)
                put("text", text.take(60000))
                put("mode", mode.id)
                put("modelId", modelId.take(80))
                put("meta", meta.take(500))
                put("sourceBadge", sourceBadge.take(80))
                put("promptTokens", promptTokens.coerceIn(0L, 1_000_000L))
                put("outputTokens", outputTokens.coerceIn(0L, 1_000_000L))
                put("latencyMs", latencyMs.coerceIn(0L, 600_000L))
                put("injectedMemoryCount", injectedMemoryCount.coerceIn(0L, 100L))
                put("orderIndex", orderIndex.coerceIn(0L, 100_000L))
                if (citations.isNotEmpty()) put("citations", citations.take(12))
                if (agentSteps.isNotEmpty()) put("agentSteps", agentSteps.take(15))
                if (attachmentNames.isNotEmpty()) put("attachmentNames", attachmentNames.take(10))
                put("createdAt", FieldValue.serverTimestamp())
            }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMessageText(sessionId: String, messageId: String, newText: String, newMeta: String? = null): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/sessions/$sessionId/messages/$messageId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid)
                .collection("sessions").document(sessionId)
                .collection("messages").document(messageId)
            docPath = docRef.path
            val updates = buildMap<String, Any> {
                put("text", newText.take(60000))
                if (newMeta != null) put("meta", newMeta.take(500))
            }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMessagesAfter(sessionId: String, afterOrderIndexInclusive: Long): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/sessions/$sessionId/messages"
        return try {
            val uid = requireUserId()
            val colRef = db.collection("users").document(uid)
                .collection("sessions").document(sessionId)
                .collection("messages")
            val toDelete = colRef.whereGreaterThanOrEqualTo("orderIndex", afterOrderIndexInclusive).get().await()
            if (!toDelete.isEmpty) {
                val batch = db.batch()
                toDelete.documents.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // =========================================================================
    // PERSISTENT MEMORY
    // =========================================================================

    fun observeMemories(userId: String): Flow<List<MemoryEntry>> = flow {
        require(userId.isNotBlank())
        val path = "users/$userId/memories"
        emitAll(
            db.collection("users").document(userId).collection("memories")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(MemoryEntry::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .guardFirestoreStream(userId, path)
        )
    }

    suspend fun addMemory(
        content: String,
        category: MemoryCategory,
        approved: Boolean = true,
        sourceSessionId: String = ""
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/memories"
        return try {
            val uid = requireUserId()
            val cleanContent = content.trim().take(1000)
            require(cleanContent.isNotBlank()) { "Memory content cannot be empty" }
            val docRef = db.collection("users").document(uid).collection("memories").document()
            docPath = docRef.path
            val payload = mapOf(
                "content" to cleanContent,
                "category" to category.id,
                "approved" to approved,
                "sourceSessionId" to sourceSessionId.take(128),
                "usageCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMemory(
        memoryId: String,
        content: String? = null,
        category: MemoryCategory? = null,
        approved: Boolean? = null,
        incrementUsage: Boolean = false
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/memories/$memoryId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("memories").document(memoryId)
            docPath = docRef.path
            val updates = buildMap<String, Any> {
                content?.let {
                    val clean = it.trim().take(1000)
                    require(clean.isNotBlank()) { "Memory content cannot be empty" }
                    put("content", clean)
                }
                category?.let { put("category", it.id) }
                approved?.let { put("approved", it) }
                if (incrementUsage) put("usageCount", FieldValue.increment(1L))
                put("updatedAt", FieldValue.serverTimestamp())
            }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMemory(memoryId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/memories/$memoryId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("memories").document(memoryId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // =========================================================================
    // KNOWLEDGE BASE (RAG)
    // =========================================================================

    fun observeKnowledgeDocs(userId: String): Flow<List<KnowledgeDocument>> = flow {
        require(userId.isNotBlank())
        val path = "users/$userId/knowledgeDocs"
        emitAll(
            db.collection("users").document(userId).collection("knowledgeDocs")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(KnowledgeDocument::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .guardFirestoreStream(userId, path)
        )
    }

    suspend fun addKnowledgeDoc(
        title: String,
        content: String,
        sourceType: KnowledgeSourceType,
        sourceUrl: String = "",
        reliability: ReliabilityTier = ReliabilityTier.USER_KNOWLEDGE,
        chunkCount: Long = 1L
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/knowledgeDocs"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().take(200)
            val cleanContent = content.trim().take(50000)
            require(cleanTitle.isNotBlank() && cleanContent.isNotBlank()) { "Document title and content are required" }
            val docRef = db.collection("users").document(uid).collection("knowledgeDocs").document()
            docPath = docRef.path
            val payload = mapOf(
                "title" to cleanTitle,
                "content" to cleanContent,
                "sourceType" to sourceType.id,
                "sourceUrl" to sourceUrl.trim().take(500),
                "reliability" to reliability.id,
                "chunkCount" to chunkCount.coerceIn(1L, 500L),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteKnowledgeDoc(docId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/knowledgeDocs/$docId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("knowledgeDocs").document(docId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // =========================================================================
    // BENCHMARKS
    // =========================================================================

    fun observeBenchmarks(userId: String): Flow<List<BenchmarkRun>> = flow {
        require(userId.isNotBlank())
        val path = "users/$userId/benchmarks"
        emitAll(
            db.collection("users").document(userId).collection("benchmarks")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(BenchmarkRun::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .guardFirestoreStream(userId, path)
        )
    }

    suspend fun saveBenchmarkRun(run: BenchmarkRun): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/benchmarks"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("benchmarks").document()
            docPath = docRef.path
            val payload = buildMap<String, Any> {
                put("suiteName", run.suiteName.take(120).ifBlank { "Lab Benchmark" })
                put("modelId", run.modelId.take(80))
                put("mode", run.mode)
                put("totalCases", run.totalCases.coerceIn(1L, 50L))
                put("passedCases", run.passedCases.coerceIn(0L, 50L))
                put("avgLatencyMs", run.avgLatencyMs.coerceIn(0L, 600_000L))
                put("totalTokens", run.totalTokens.coerceIn(0L, 10_000_000L))
                put("toolSuccessRate", run.toolSuccessRate.coerceIn(0.0, 1.0))
                put("citationAccuracy", run.citationAccuracy.coerceIn(0.0, 1.0))
                put("contextRetentionScore", run.contextRetentionScore.coerceIn(0.0, 1.0))
                put("codingScore", run.codingScore.coerceIn(0.0, 1.0))
                if (run.caseResults.isNotEmpty()) put("caseResults", run.caseResults.take(30))
                put("createdAt", FieldValue.serverTimestamp())
            }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    // =========================================================================
    // KEYWORD RULES (RULE-BASED BOT)
    // =========================================================================

    fun observeRules(userId: String): Flow<List<KeywordRuleDoc>> = flow {
        require(userId.isNotBlank())
        val path = "users/$userId/rules"
        emitAll(
            db.collection("users").document(userId).collection("rules")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(KeywordRuleDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt ?: Timestamp(0, 0) }
                }
                .guardFirestoreStream(userId, path)
        )
    }

    suspend fun seedDefaultRulesIfEmpty(userId: String): Result<Unit> {
        val path = "users/$userId/rules"
        return try {
            val uid = requireUserId()
            check(uid == userId)
            val existing = db.collection("users").document(uid).collection("rules").limit(1).get().await()
            if (existing.isEmpty) {
                val defaults = listOf(
                    listOf("hello", "hi", "hey") to "Hello! I am a rule-based bot. Try asking \"What is AI?\" or switch to Gemini LLM mode.",
                    listOf("ai", "artificial intelligence") to "AI is software that learns patterns from data instead of following only rigid if/else rules.",
                    listOf("token", "tokens") to "Tokens are small chunks of text (roughly 3-4 characters or 3/4 of a word) that language models read and write.",
                    listOf("help", "what can you do") to "In Rule-Based mode, I only reply to keywords I was programmed to recognize: hello, ai, token, help."
                )
                val batch = db.batch()
                defaults.forEach { (kws, reply) ->
                    val ref = db.collection("users").document(uid).collection("rules").document()
                    batch.set(
                        ref,
                        mapOf(
                            "keywords" to kws,
                            "reply" to reply,
                            "enabled" to true,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun addRule(keywords: List<String>, reply: String): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/rules"
        return try {
            val uid = requireUserId()
            val cleanKeywords = keywords.map { it.trim().lowercase() }.filter { it.isNotBlank() }.take(15)
            val cleanReply = reply.trim().take(1000)
            require(cleanKeywords.isNotEmpty() && cleanReply.isNotBlank()) { "Keywords and reply are required" }
            val docRef = db.collection("users").document(uid).collection("rules").document()
            docPath = docRef.path
            docRef.set(
                mapOf(
                    "keywords" to cleanKeywords,
                    "reply" to cleanReply,
                    "enabled" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleRule(ruleId: String, enabled: Boolean): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/rules/$ruleId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("rules").document(ruleId)
            docPath = docRef.path
            docRef.update(mapOf("enabled" to enabled, "updatedAt" to FieldValue.serverTimestamp())).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteRule(ruleId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/rules/$ruleId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("rules").document(ruleId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // =========================================================================
    // NEXUS PROJECTS & STUDIO MEDIA LIBRARY
    // =========================================================================

    fun observeProjects(userId: String): Flow<List<NexusProject>> = flow {
        require(userId.isNotBlank())
        val path = "users/$userId/projects"
        emitAll(
            db.collection("users").document(userId).collection("projects")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(NexusProject::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .filter { it.deletedAtIso.isNullOrBlank() }
                        .sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .guardFirestoreStream(userId, path)
        )
    }

    suspend fun createProject(
        name: String,
        description: String,
        tags: List<String> = emptyList(),
        files: List<Map<String, Any>> = emptyList(),
        syncStatus: String = "local_only"
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/projects"
        return try {
            val uid = requireUserId()
            val cleanName = name.trim().ifBlank { "Untitled Project" }.take(120)
            val cleanDesc = description.trim().take(2000)
            val cleanTags = tags.map { it.trim().take(32) }.filter { it.isNotBlank() }.take(10)
            val cleanFiles = files.take(20)
            val safeStatus = syncStatus.takeIf { it in listOf("local_only", "pending", "synced", "conflict") } ?: "local_only"
            val docRef = db.collection("users").document(uid).collection("projects").document()
            docPath = docRef.path
            val payload = mapOf(
                "name" to cleanName,
                "description" to cleanDesc,
                "files" to cleanFiles,
                "tags" to cleanTags,
                "syncVersion" to 1L,
                "syncStatus" to safeStatus,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateProject(
        projectId: String,
        name: String? = null,
        description: String? = null,
        tags: List<String>? = null,
        files: List<Map<String, Any>>? = null,
        syncVersion: Long? = null,
        syncStatus: String? = null,
        deletedAtIso: String? = null
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/projects/$projectId"
        return try {
            val uid = requireUserId()
            require(projectId.isNotBlank()) { "Project ID must not be blank" }
            val docRef = db.collection("users").document(uid).collection("projects").document(projectId)
            docPath = docRef.path
            val updates = buildMap<String, Any> {
                name?.let { put("name", it.trim().ifBlank { "Untitled Project" }.take(120)) }
                description?.let { put("description", it.trim().take(2000)) }
                tags?.let { list -> put("tags", list.map { it.trim().take(32) }.filter { it.isNotBlank() }.take(10)) }
                files?.let { put("files", it.take(20)) }
                syncVersion?.let { put("syncVersion", it.coerceIn(1L, 1_000_000L)) }
                syncStatus?.let { s ->
                    if (s in listOf("local_only", "pending", "synced", "conflict")) put("syncStatus", s)
                }
                deletedAtIso?.let { if (it.isNotBlank()) put("deletedAtIso", it.take(64)) }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteProject(projectId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/projects/$projectId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("projects").document(projectId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    fun observeMediaItems(userId: String): Flow<List<NexusMediaItem>> = flow {
        require(userId.isNotBlank())
        val path = "users/$userId/mediaItems"
        emitAll(
            db.collection("users").document(userId).collection("mediaItems")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(NexusMediaItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .guardFirestoreStream(userId, path)
        )
    }

    suspend fun addMediaItem(
        mediaType: String,
        title: String,
        prompt: String,
        mimeType: String,
        localPath: String,
        storageRef: String = "",
        providerId: String = "firebase_ai_logic",
        durationMs: Long = 0L,
        syncStatus: String = "local_only"
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/mediaItems"
        return try {
            val uid = requireUserId()
            val safeType = mediaType.takeIf { it in listOf("image", "video", "audio", "voice") } ?: "image"
            val safeTitle = title.trim().ifBlank { "Studio Asset" }.take(160)
            val safeStatus = syncStatus.takeIf { it in listOf("local_only", "pending", "synced", "conflict") } ?: "local_only"
            val docRef = db.collection("users").document(uid).collection("mediaItems").document()
            docPath = docRef.path
            val payload = mapOf(
                "mediaType" to safeType,
                "title" to safeTitle,
                "prompt" to prompt.trim().take(2000),
                "mimeType" to mimeType.trim().ifBlank { "application/octet-stream" }.take(120),
                "localPath" to localPath.take(500),
                "storageRef" to storageRef.take(500),
                "providerId" to providerId.ifBlank { "local" }.take(80),
                "durationMs" to durationMs.coerceIn(0L, 36_000_000L),
                "syncVersion" to 1L,
                "syncStatus" to safeStatus,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMediaItem(mediaId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/mediaItems/$mediaId"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("mediaItems").document(mediaId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // =========================================================================
    // CONVERSATION & ECOSYSTEM BUNDLE EXPORT / IMPORT (JSON v1.0)
    // =========================================================================

    fun exportSessionToJson(session: ChatSession, messages: List<ChatMessage>): String {
        val root = JSONObject().apply {
            put("schemaVersion", "1.0")
            put("ecosystem", "NEXUS_AI")
            put("platformOrigin", "android")
            put("recordType", "conversation")
            put("conversationId", session.id)
            put("title", session.title)
            put("mode", session.mode)
            put("modelId", session.modelId)
            put("systemPrompt", session.systemPrompt)
            put("summary", session.summary)
            put("temperature", session.temperature)
            put("maxTokens", session.maxTokens)
            put("memoryEnabled", session.memoryEnabled)
            val arr = JSONArray()
            messages.forEach { m ->
                arr.put(
                    JSONObject().apply {
                        put("messageId", m.id)
                        put("role", m.role)
                        put("content", m.text)
                        put("text", m.text)
                        put("mode", m.mode)
                        put("modelId", m.modelId)
                        put("meta", m.meta)
                        put("sourceBadge", m.sourceBadge)
                        put("promptTokens", m.promptTokens)
                        put("outputTokens", m.outputTokens)
                        put("latencyMs", m.latencyMs)
                    }
                )
            }
            put("messages", arr)
        }
        return root.toString(2)
    }

    suspend fun importSessionFromJson(rawJson: String): Result<String> {
        return try {
            require(rawJson.length <= 1_000_000) { "Import file exceeds 1MB safety limit." }
            val root = JSONObject(rawJson)
            if (root.has("conversations") && root.has("ecosystem")) {
                val convs = root.optJSONArray("conversations")
                if (convs != null && convs.length() > 0) {
                    var lastId = ""
                    for (cIdx in 0 until minOf(convs.length(), 10)) {
                        lastId = importSingleSessionObject(convs.getJSONObject(cIdx)).getOrThrow()
                    }
                    return Result.success(lastId)
                }
            }
            importSingleSessionObject(root)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Invalid conversation JSON: ${e.localizedMessage ?: "parse error"}"))
        }
    }

    suspend fun importEcosystemBundleJson(rawJson: String): Result<String> {
        return try {
            require(rawJson.length <= 2_000_000) { "Ecosystem bundle exceeds 2MB safety limit." }
            val root = JSONObject(rawJson)
            var convCount = 0
            var memCount = 0
            var projCount = 0

            val convs = root.optJSONArray("conversations")
            if (convs != null) {
                for (i in 0 until minOf(convs.length(), 15)) {
                    importSingleSessionObject(convs.getJSONObject(i)).getOrThrow()
                    convCount++
                }
            } else if (root.has("messages")) {
                importSingleSessionObject(root).getOrThrow()
                convCount++
            }

            val mems = root.optJSONArray("memories")
            if (mems != null) {
                for (i in 0 until minOf(mems.length(), 50)) {
                    val m = mems.getJSONObject(i)
                    val content = m.optString("content").trim()
                    if (content.isNotBlank()) {
                        addMemory(
                            content = content,
                            category = MemoryCategory.fromId(m.optString("category")),
                            approved = m.optBoolean("approved", true),
                            sourceSessionId = m.optString("sourceSessionId", "")
                        )
                        memCount++
                    }
                }
            }

            val projs = root.optJSONArray("projects")
            if (projs != null) {
                for (i in 0 until minOf(projs.length(), 20)) {
                    val p = projs.getJSONObject(i)
                    val name = p.optString("name").trim()
                    if (name.isNotBlank()) {
                        val tagsArr = p.optJSONArray("tags")
                        val tags = buildList {
                            if (tagsArr != null) {
                                for (t in 0 until minOf(tagsArr.length(), 10)) add(tagsArr.optString(t))
                            }
                        }
                        val filesArr = p.optJSONArray("files")
                        val files = buildList {
                            if (filesArr != null) {
                                for (f in 0 until minOf(filesArr.length(), 20)) {
                                    val fo = filesArr.optJSONObject(f) ?: continue
                                    add(
                                        mapOf(
                                            "name" to fo.optString("name", "file").take(120),
                                            "mimeType" to fo.optString("mimeType", "application/octet-stream").take(80),
                                            "sizeBytes" to fo.optLong("sizeBytes", 0L).coerceAtLeast(0L)
                                        )
                                    )
                                }
                            }
                        }
                        createProject(
                            name = name,
                            description = p.optString("description", ""),
                            tags = tags,
                            files = files,
                            syncStatus = "synced"
                        )
                        projCount++
                    }
                }
            }

            Result.success("Imported $convCount session(s), $memCount memory(s), $projCount project(s).")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Invalid NEXUS bundle JSON: ${e.localizedMessage ?: "parse error"}"))
        }
    }

    private suspend fun importSingleSessionObject(json: JSONObject): Result<String> {
        val title = json.optString("title", "Imported Session").trim().ifBlank { "Imported Session" }.take(120)
        val mode = BotMode.fromId(json.optString("mode", "llm"))
        val modelId = json.optString("modelId", "gemini-4-hydrogen").take(80)
        val systemPrompt = json.optString("systemPrompt", "You are a helpful NEXUS AI assistant.").take(4000)
        val summary = json.optString("summary", "").take(8000)
        val temperature = json.optDouble("temperature", 0.7).coerceIn(0.0, 2.0)
        val maxTokens = json.optLong("maxTokens", 2048L).coerceIn(128L, 8192L)
        val memoryEnabled = json.optBoolean("memoryEnabled", true)

        val createdId = createSession(
            title = title,
            mode = mode,
            modelId = modelId,
            systemPrompt = systemPrompt,
            temperature = temperature,
            maxTokens = maxTokens,
            memoryEnabled = memoryEnabled
        ).getOrThrow()

        val msgArray = json.optJSONArray("messages") ?: JSONArray()
        val maxMessages = minOf(msgArray.length(), 100)
        var totalTokens = 0L
        for (i in 0 until maxMessages) {
            val item = msgArray.getJSONObject(i)
            val metadata = item.optJSONObject("metadata")
            val role = item.optString("role", "user").takeIf { it in listOf("user", "assistant", "system") } ?: "user"
            val text = item.optString("text", "").ifBlank { item.optString("content", "") }.take(60000)
            val pTok = item.optLong("promptTokens", metadata?.optLong("promptTokens", 0L) ?: 0L).coerceAtLeast(0L)
            val oTok = item.optLong("outputTokens", metadata?.optLong("outputTokens", 0L) ?: 0L).coerceAtLeast(0L)
            totalTokens += pTok + oTok
            addMessage(
                sessionId = createdId,
                role = role,
                text = text,
                mode = BotMode.fromId(item.optString("mode", metadata?.optString("mode", mode.id) ?: mode.id)),
                modelId = item.optString("modelId", modelId),
                meta = item.optString("meta", "Imported turn"),
                sourceBadge = item.optString("sourceBadge", metadata?.optString("sourceBadge", "IMPORTED") ?: "IMPORTED"),
                promptTokens = pTok,
                outputTokens = oTok,
                latencyMs = item.optLong("latencyMs", metadata?.optLong("latencyMs", 0L) ?: 0L).coerceAtLeast(0L),
                injectedMemoryCount = 0L,
                orderIndex = i.toLong()
            )
        }
        updateSession(
            sessionId = createdId,
            summary = summary,
            messageCount = maxMessages.toLong(),
            totalTokens = totalTokens
        )
        return Result.success(createdId)
    }

    // =========================================================================
    // STAGE 3 BIDIRECTIONAL SYNC HYDRATION (FIRESTORE RULES COMPLIANT)
    // =========================================================================

    private fun sanitizeDocId(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120)
        return cleaned.ifBlank { "sync_${System.currentTimeMillis()}" }
    }

    suspend fun getSessionOnce(sessionId: String): ChatSession? {
        return runCatching {
            val uid = requireUserId()
            val safeId = sanitizeDocId(sessionId)
            db.collection("users").document(uid).collection("sessions").document(safeId)
                .get().await().toObject(ChatSession::class.java)
        }.getOrNull()
    }

    suspend fun getSessionMessagesOnce(sessionId: String): List<ChatMessage> {
        return runCatching {
            val uid = requireUserId()
            val safeId = sanitizeDocId(sessionId)
            db.collection("users").document(uid).collection("sessions").document(safeId)
                .collection("messages")
                .orderBy("orderIndex", Query.Direction.ASCENDING)
                .get().await()
                .toObjects(ChatMessage::class.java)
        }.getOrDefault(emptyList())
    }

    suspend fun getMediaItemsOnce(): List<NexusMediaItem> {
        return runCatching {
            val uid = requireUserId()
            db.collection("users").document(uid).collection("mediaItems")
                .get().await().toObjects(NexusMediaItem::class.java)
        }.getOrDefault(emptyList())
    }

    suspend fun updateMediaItemSyncState(
        mediaId: String,
        storageRef: String? = null,
        localPath: String? = null,
        syncVersion: Long? = null,
        syncStatus: String? = null
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauth"}/mediaItems/$mediaId"
        return try {
            val uid = requireUserId()
            val safeId = sanitizeDocId(mediaId)
            val docRef = db.collection("users").document(uid).collection("mediaItems").document(safeId)
            docPath = docRef.path
            val updates = buildMap<String, Any> {
                storageRef?.let { put("storageRef", it.take(500)) }
                localPath?.let { put("localPath", it.take(500)) }
                syncVersion?.let { put("syncVersion", it.coerceIn(1L, 1_000_000L)) }
                syncStatus?.let { s ->
                    if (s in listOf("local_only", "pending", "synced", "conflict")) put("syncStatus", s)
                }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun applyPulledSyncRecords(records: List<com.example.data.model.PulledSyncRecord>): Result<Int> {
        var applied = 0
        for (rec in records) {
            if (!rec.checksumVerified) continue
            val res = applySingleSyncPayload(
                recordType = rec.recordType,
                recordId = rec.recordId,
                version = rec.version,
                deletedAtIso = rec.deletedAtIso,
                payloadJson = rec.payloadJson
            )
            if (res.isSuccess) applied++
        }
        return Result.success(applied)
    }

    suspend fun applySingleSyncPayload(
        recordType: String,
        recordId: String,
        version: Long,
        deletedAtIso: String?,
        payloadJson: String
    ): Result<Unit> {
        return try {
            val uid = requireUserId()
            val safeId = sanitizeDocId(recordId)
            val payload = runCatching { JSONObject(payloadJson) }.getOrDefault(JSONObject())
            val isDeleted = !deletedAtIso.isNullOrBlank() ||
                (!payload.isNull("deletedAt") && payload.optString("deletedAt", "").isNotBlank())

            when (recordType) {
                "conversation" -> {
                    if (isDeleted) {
                        deleteSession(safeId)
                    } else {
                        upsertConversationFromSync(uid, safeId, payload)
                    }
                }
                "memory" -> {
                    if (isDeleted) {
                        deleteMemory(safeId)
                    } else {
                        upsertMemoryFromSync(uid, safeId, payload)
                    }
                }
                "project" -> {
                    if (isDeleted) {
                        deleteProject(safeId)
                    } else {
                        upsertProjectFromSync(uid, safeId, version, payload)
                    }
                }
                "media" -> {
                    if (isDeleted) {
                        deleteMediaItem(safeId)
                    } else {
                        upsertMediaFromSync(uid, safeId, version, payload)
                    }
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun upsertConversationFromSync(uid: String, sessionId: String, json: JSONObject) {
        val sessionRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
        val title = json.optString("title", "Synced Session").trim().ifBlank { "Synced Session" }.take(120)
        val mode = BotMode.fromId(json.optString("mode", "llm"))
        val modelId = json.optString("modelId", "gemini-4-hydrogen").ifBlank { "gemini-4-hydrogen" }.take(80)
        val systemPrompt = json.optString("systemPrompt", "You are a helpful NEXUS AI assistant.").take(4000)
        val summary = json.optString("summary", "").take(8000)
        val temperature = json.optDouble("temperature", 0.7).coerceIn(0.0, 2.0)
        val maxTokens = json.optLong("maxTokens", 2048L).coerceIn(128L, 8192L)
        val memoryEnabled = json.optBoolean("memoryEnabled", true)
        val msgArray = json.optJSONArray("messages") ?: JSONArray()
        val msgCount = minOf(msgArray.length(), 100).toLong()
        val totalTokens = json.optLong("totalTokens", 0L).coerceIn(0L, 10_000_000L)

        val exists = sessionRef.get().await().exists()
        if (exists) {
            sessionRef.update(
                mapOf(
                    "title" to title,
                    "mode" to mode.id,
                    "modelId" to modelId,
                    "systemPrompt" to systemPrompt,
                    "summary" to summary,
                    "messageCount" to msgCount,
                    "totalTokens" to totalTokens,
                    "temperature" to temperature,
                    "maxTokens" to maxTokens,
                    "memoryEnabled" to memoryEnabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        } else {
            sessionRef.set(
                mapOf(
                    "title" to title,
                    "mode" to mode.id,
                    "modelId" to modelId,
                    "systemPrompt" to systemPrompt,
                    "summary" to summary,
                    "messageCount" to msgCount,
                    "totalTokens" to totalTokens,
                    "temperature" to temperature,
                    "maxTokens" to maxTokens,
                    "memoryEnabled" to memoryEnabled,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }

        val msgsCol = sessionRef.collection("messages")
        val existingMsgs = msgsCol.get().await().documents.associateBy { it.id }
        for (i in 0 until minOf(msgArray.length(), 100)) {
            val item = msgArray.optJSONObject(i) ?: continue
            val metadata = item.optJSONObject("metadata")
            val rawMsgId = item.optString("messageId", "msg_${sessionId}_$i")
            val msgId = sanitizeDocId(rawMsgId)
            val msgRef = msgsCol.document(msgId)
            val role = item.optString("role", "user").takeIf { it in listOf("user", "assistant", "system") } ?: "user"
            val text = item.optString("text", "").ifBlank { item.optString("content", "") }.take(60000)
            val mMode = BotMode.fromId(item.optString("mode", metadata?.optString("mode", mode.id) ?: mode.id))
            val mModel = item.optString("modelId", modelId).ifBlank { modelId }.take(80)
            val metaStr = item.optString("meta", "Synced").take(500)
            val badge = item.optString("sourceBadge", metadata?.optString("sourceBadge", "SYNCED") ?: "SYNCED").take(80)
            val pTok = item.optLong("promptTokens", metadata?.optLong("promptTokens", 0L) ?: 0L).coerceIn(0L, 1_000_000L)
            val oTok = item.optLong("outputTokens", metadata?.optLong("outputTokens", 0L) ?: 0L).coerceIn(0L, 1_000_000L)
            val lat = item.optLong("latencyMs", metadata?.optLong("latencyMs", 0L) ?: 0L).coerceIn(0L, 600_000L)
            val injMem = item.optLong("injectedMemoryCount", metadata?.optLong("injectedMemoryCount", 0L) ?: 0L).coerceIn(0L, 100L)
            val order = item.optLong("orderIndex", metadata?.optLong("orderIndex", i.toLong()) ?: i.toLong()).coerceIn(0L, 100_000L)

            if (existingMsgs.containsKey(msgId)) {
                msgRef.update(
                    mapOf(
                        "text" to text,
                        "mode" to mMode.id,
                        "modelId" to mModel,
                        "meta" to metaStr,
                        "sourceBadge" to badge,
                        "promptTokens" to pTok,
                        "outputTokens" to oTok,
                        "latencyMs" to lat,
                        "injectedMemoryCount" to injMem
                    )
                ).await()
            } else {
                msgRef.set(
                    mapOf(
                        "role" to role,
                        "text" to text,
                        "mode" to mMode.id,
                        "modelId" to mModel,
                        "meta" to metaStr,
                        "sourceBadge" to badge,
                        "promptTokens" to pTok,
                        "outputTokens" to oTok,
                        "latencyMs" to lat,
                        "injectedMemoryCount" to injMem,
                        "orderIndex" to order,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        }
    }

    private suspend fun upsertMemoryFromSync(uid: String, memoryId: String, json: JSONObject) {
        val content = json.optString("content", "").trim().take(1000)
        if (content.isBlank()) return
        val category = MemoryCategory.fromId(json.optString("category", "fact"))
        val approved = json.optBoolean("approved", true)
        val sourceSessionId = json.optString("sourceSessionId", "").take(128)
        val usageCount = json.optLong("usageCount", 0L).coerceIn(0L, 1_000_000L)
        val ref = db.collection("users").document(uid).collection("memories").document(memoryId)
        if (ref.get().await().exists()) {
            ref.update(
                mapOf(
                    "content" to content,
                    "category" to category.id,
                    "approved" to approved,
                    "usageCount" to usageCount,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        } else {
            ref.set(
                mapOf(
                    "content" to content,
                    "category" to category.id,
                    "approved" to approved,
                    "sourceSessionId" to sourceSessionId,
                    "usageCount" to usageCount,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
    }

    private suspend fun upsertProjectFromSync(uid: String, projectId: String, version: Long, json: JSONObject) {
        val name = json.optString("name", "Synced Project").trim().ifBlank { "Synced Project" }.take(120)
        val desc = json.optString("description", "").trim().take(2000)
        val tagsArr = json.optJSONArray("tags")
        val tags = buildList {
            if (tagsArr != null) {
                for (i in 0 until minOf(tagsArr.length(), 10)) {
                    val t = tagsArr.optString(i).trim().take(32)
                    if (t.isNotBlank()) add(t)
                }
            }
        }
        val filesArr = json.optJSONArray("files")
        val files = buildList {
            if (filesArr != null) {
                for (i in 0 until minOf(filesArr.length(), 20)) {
                    val f = filesArr.optJSONObject(i) ?: continue
                    add(
                        mapOf(
                            "name" to f.optString("name", "file").take(120),
                            "mimeType" to f.optString("mimeType", "application/octet-stream").take(80),
                            "sizeBytes" to f.optLong("sizeBytes", 0L).coerceAtLeast(0L)
                        )
                    )
                }
            }
        }
        val safeVersion = version.coerceIn(1L, 1_000_000L)
        val ref = db.collection("users").document(uid).collection("projects").document(projectId)
        if (ref.get().await().exists()) {
            ref.update(
                mapOf(
                    "name" to name,
                    "description" to desc,
                    "files" to files,
                    "tags" to tags,
                    "syncVersion" to safeVersion,
                    "syncStatus" to "synced",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        } else {
            ref.set(
                mapOf(
                    "name" to name,
                    "description" to desc,
                    "files" to files,
                    "tags" to tags,
                    "syncVersion" to safeVersion,
                    "syncStatus" to "synced",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
    }

    private suspend fun upsertMediaFromSync(uid: String, mediaId: String, version: Long, json: JSONObject) {
        val mediaType = json.optString("mediaType", "image").takeIf { it in listOf("image", "video", "audio", "voice") } ?: "image"
        val title = json.optString("title", "Synced Media").trim().ifBlank { "Synced Media" }.take(160)
        val prompt = json.optString("prompt", "").trim().take(2000)
        val mimeType = json.optString("mimeType", "application/octet-stream").ifBlank { "application/octet-stream" }.take(120)
        val storageRef = json.optString("storageRef", "").take(500)
        val providerMeta = json.optJSONObject("providerMetadata")
        val providerId = providerMeta?.optString("providerId", "")?.ifBlank { null }
            ?: json.optString("providerId", "nexus_sync_api").ifBlank { "nexus_sync_api" }
        val durationMs = json.optLong("durationMs", 0L).coerceIn(0L, 36_000_000L)
        val safeVersion = version.coerceIn(1L, 1_000_000L)

        val ref = db.collection("users").document(uid).collection("mediaItems").document(mediaId)
        val existingSnap = ref.get().await()
        if (existingSnap.exists()) {
            val currentLocalPath = existingSnap.getString("localPath").orEmpty().take(500)
            ref.update(
                mapOf(
                    "title" to title,
                    "prompt" to prompt,
                    "localPath" to currentLocalPath,
                    "storageRef" to storageRef,
                    "syncVersion" to safeVersion,
                    "syncStatus" to "synced",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        } else {
            ref.set(
                mapOf(
                    "mediaType" to mediaType,
                    "title" to title,
                    "prompt" to prompt,
                    "mimeType" to mimeType,
                    "localPath" to "",
                    "storageRef" to storageRef,
                    "providerId" to providerId.take(80),
                    "durationMs" to durationMs,
                    "syncVersion" to safeVersion,
                    "syncStatus" to "synced",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
        }
    }
}
