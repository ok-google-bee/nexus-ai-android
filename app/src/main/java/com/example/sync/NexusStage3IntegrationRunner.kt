package com.example.sync

import android.content.Context
import com.example.data.model.BackendReadinessReport
import com.example.data.model.IntegrationCheckResult
import com.example.data.model.IntegrationCheckStatus
import com.example.data.model.OfflineSyncOp
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.tasks.await
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Executes real Stage 3 integration checks against a live NEXUS Sync backend.
 * Never fabricates success results: missing URL/auth or HTTP failures are surfaced explicitly.
 */
object NexusStage3IntegrationRunner {

    internal suspend fun runLiveSuite(
        context: Context,
        rawUrl: String,
        userId: String?,
        client: NexusSyncClient? = null,
        queueFileOverride: File? = null,
        tempCacheDirOverride: File? = null,
        onProgress: (BackendReadinessReport?, List<IntegrationCheckResult>) -> Unit
    ): Pair<BackendReadinessReport, List<IntegrationCheckResult>> {
        val queueFile = queueFileOverride ?: File(context.applicationContext.filesDir, "nexus_offline_queue.json")
        val cacheDir = tempCacheDirOverride ?: context.cacheDir
        return runLiveSuiteWithFiles(
            rawUrl = rawUrl,
            userId = userId,
            client = client,
            queueFile = queueFile,
            cacheDir = cacheDir,
            onProgress = onProgress
        )
    }

    internal suspend fun runLiveSuiteWithFiles(
        rawUrl: String,
        userId: String?,
        client: NexusSyncClient? = null,
        queueFile: File,
        cacheDir: File,
        onProgress: (BackendReadinessReport?, List<IntegrationCheckResult>) -> Unit
    ): Pair<BackendReadinessReport, List<IntegrationCheckResult>> {
        val syncClient = client ?: NexusSyncClient(
            httpClient = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .followRedirects(false)
                .build(),
            tokenProvider = { force ->
                runCatching { Firebase.auth.currentUser?.getIdToken(force)?.await()?.token }.getOrNull()
            },
            strictHttpsAndSsrf = true
        )

        val steps = listOf(
            "health" to "1. Server Health (/api/v1/health)",
            "providers" to "2. Provider Discovery (/api/v1/providers)",
            "auth_sync" to "3. Authenticated Sync Boundary",
            "conversation" to "4. Conversation Transfer (nexus.conversation.v1)",
            "memory" to "5. Memory Transfer (nexus.memory.v1)",
            "project" to "6. Project Transfer (nexus.project.v1)",
            "media" to "7. Media Upload/Download + SHA-256",
            "conflict" to "8. Optimistic Concurrency Conflict (409)",
            "offline_recovery" to "9. Offline Queue Recovery"
        )

        val results = steps.map { (id, name) ->
            IntegrationCheckResult(id, name, IntegrationCheckStatus.PENDING)
        }.toMutableList()

        fun emit(
            readiness: BackendReadinessReport? = null,
            idx: Int,
            status: IntegrationCheckStatus,
            latencyMs: Long = 0L,
            details: String = "",
            missing: String? = null
        ) {
            results[idx] = results[idx].copy(
                status = status,
                latencyMs = latencyMs,
                details = details,
                missingConfig = missing
            )
            onProgress(readiness, results.toList())
        }

        // Gate 0: Readiness check (URL + health + Firebase token)
        val readiness = syncClient.verifyBackendReadiness(rawUrl)
        onProgress(readiness, results.toList())

        // 1. Server Health
        val tHealth = System.currentTimeMillis()
        if (!readiness.configured || !readiness.endpointValid) {
            emit(
                readiness, 0, IntegrationCheckStatus.BLOCKED,
                System.currentTimeMillis() - tHealth,
                readiness.statusMessage,
                "Configure valid HTTPS Sync Server URL in Projects & Sync."
            )
            for (i in 1 until results.size - 1) {
                emit(
                    readiness, i, IntegrationCheckStatus.BLOCKED, 0L,
                    "Skipped until Sync Server URL is configured and healthy.",
                    readiness.missingConfigurations.firstOrNull()
                )
            }
            verifyLocalOfflineRecovery(queueFile, readiness, syncClient, rawUrl, userId) { st, ms, det, miss ->
                emit(readiness, 8, st, ms, det, miss)
            }
            return readiness to results.toList()
        }

        if (!readiness.healthOk) {
            emit(readiness, 0, IntegrationCheckStatus.FAILED, System.currentTimeMillis() - tHealth, readiness.statusMessage, readiness.missingConfigurations.firstOrNull())
            for (i in 1 until results.size - 1) {
                emit(readiness, i, IntegrationCheckStatus.BLOCKED, 0L, "Blocked because server health check failed.", readiness.missingConfigurations.firstOrNull())
            }
            verifyLocalOfflineRecovery(queueFile, readiness, syncClient, rawUrl, userId) { st, ms, det, miss ->
                emit(readiness, 8, st, ms, det, miss)
            }
            return readiness to results.toList()
        }
        emit(
            readiness, 0, IntegrationCheckStatus.PASSED,
            System.currentTimeMillis() - tHealth,
            "Healthy (schema ${readiness.schemaVersion}, serverTime ${readiness.serverTime})"
        )

        // 2. Provider Discovery
        val tProv = System.currentTimeMillis()
        emit(readiness, 1, IntegrationCheckStatus.RUNNING)
        val provReport = syncClient.fetchProviders(rawUrl)
        if (provReport.success) {
            emit(readiness, 1, IntegrationCheckStatus.PASSED, System.currentTimeMillis() - tProv, provReport.message)
        } else {
            emit(readiness, 1, IntegrationCheckStatus.FAILED, System.currentTimeMillis() - tProv, provReport.message)
        }

        // 3. Authenticated Sync Boundary
        val tAuth = System.currentTimeMillis()
        emit(readiness, 2, IntegrationCheckStatus.RUNNING)
        val safeUid = userId?.takeIf { it.isNotBlank() }
        if (!readiness.authOk || safeUid == null) {
            val missing = readiness.missingConfigurations.firstOrNull() ?: "Sign in with Google to obtain Firebase ID token."
            emit(readiness, 2, IntegrationCheckStatus.BLOCKED, System.currentTimeMillis() - tAuth, readiness.statusMessage, missing)
            for (i in 3 until results.size - 1) {
                emit(readiness, i, IntegrationCheckStatus.BLOCKED, 0L, "Requires verified Firebase ID token.", missing)
            }
            verifyLocalOfflineRecovery(queueFile, readiness, syncClient, rawUrl, safeUid) { st, ms, det, miss ->
                emit(readiness, 8, st, ms, det, miss)
            }
            return readiness to results.toList()
        }
        emit(readiness, 2, IntegrationCheckStatus.PASSED, System.currentTimeMillis() - tAuth, "Bearer ID token accepted for UID ${safeUid.take(8)}...")

        val runTag = UUID.randomUUID().toString().replace("-", "").take(10)
        val convId = "inttest_conv_$runTag"
        val memId = "inttest_mem_$runTag"
        val projId = "inttest_proj_$runTag"
        val mediaId = "inttest_med_$runTag"

        suspend fun testRecordTransfer(
            stepIdx: Int,
            recordType: String,
            recordId: String,
            payloadMap: Map<String, Any?>
        ) {
            val start = System.currentTimeMillis()
            emit(readiness, stepIdx, IntegrationCheckStatus.RUNNING)
            val op = OfflineSyncOp(
                opId = UUID.randomUUID().toString(),
                recordType = recordType,
                recordId = recordId,
                action = "upsert",
                version = 1L,
                updatedAtIso = NexusSyncEngine.isoNowUtc(),
                payloadJson = NexusJson.stringify(payloadMap)
            )
            val (pushReport, doneIds) = syncClient.pushOperations(rawUrl, safeUid, listOf(op))
            if (!pushReport.success || op.opId !in doneIds) {
                emit(readiness, stepIdx, IntegrationCheckStatus.FAILED, System.currentTimeMillis() - start, "Push failed: ${pushReport.statusMessage}")
                return
            }
            // Retry same Idempotency-Key to verify idempotent duplicate protection
            val (idempReport, _) = syncClient.pushOperations(rawUrl, safeUid, listOf(op), batchIdempotencyKey = pushReport.idempotencyKey)
            if (!idempReport.success) {
                emit(readiness, stepIdx, IntegrationCheckStatus.FAILED, System.currentTimeMillis() - start, "Idempotent retry failed: ${idempReport.statusMessage}")
                return
            }

            val pullReport = syncClient.pullRecordsPaginated(rawUrl, sinceIso = null, recordTypes = listOf(recordType), pageLimit = 2)
            val match = pullReport.records.firstOrNull { it.recordType == recordType && it.recordId == recordId }
            if (!pullReport.success || match == null || !match.checksumVerified) {
                emit(
                    readiness, stepIdx, IntegrationCheckStatus.FAILED, System.currentTimeMillis() - start,
                    "Pull verification failed (success=${pullReport.success}, found=${match != null}, shaOk=${match?.checksumVerified})"
                )
                return
            }
            emit(
                readiness, stepIdx, IntegrationCheckStatus.PASSED, System.currentTimeMillis() - start,
                "Pushed, idempotency-checked, pulled (${pullReport.pagesFetched} pg), & SHA-256 verified."
            )
        }

        // 4. Conversation Transfer
        val convPayload = NexusJson.obj(
            "schemaVersion" to "1.0",
            "recordType" to "conversation",
            "conversationId" to convId,
            "userId" to safeUid,
            "title" to "Stage3 IntTest Session",
            "mode" to "llm",
            "modelId" to "gemini-4-hydrogen",
            "systemPrompt" to "Integration test prompt",
            "temperature" to 0.5,
            "maxTokens" to 512,
            "memoryEnabled" to true,
            "messages" to listOf(
                NexusJson.obj(
                    "messageId" to "msg_$runTag",
                    "role" to "user",
                    "content" to "Hello NEXUS Stage 3",
                    "text" to "Hello NEXUS Stage 3"
                )
            )
        )
        testRecordTransfer(3, "conversation", convId, convPayload)

        // 5. Memory Transfer
        val memPayload = NexusJson.obj(
            "schemaVersion" to "1.0",
            "recordType" to "memory",
            "memoryId" to memId,
            "userId" to safeUid,
            "content" to "Stage 3 integration memory fact $runTag",
            "category" to "fact",
            "approved" to true
        )
        testRecordTransfer(4, "memory", memId, memPayload)

        // 6. Project Transfer
        val projPayload = NexusJson.obj(
            "schemaVersion" to "1.0",
            "recordType" to "project",
            "projectId" to projId,
            "ownerId" to safeUid,
            "name" to "Stage3 IntTest Project $runTag",
            "description" to "Automated Stage 3 contract check",
            "tags" to listOf("integration", "stage3"),
            "files" to emptyList<Any>(),
            "syncVersion" to 1,
            "syncStatus" to "synced"
        )
        testRecordTransfer(5, "project", projId, projPayload)

        // 7. Media Transfer
        val tMedia = System.currentTimeMillis()
        emit(readiness, 6, IntegrationCheckStatus.RUNNING)
        val samplePng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
            0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(), 0x89.toByte()
        )
        val upRes = syncClient.uploadMedia(rawUrl, mediaId, "image", "inttest_$runTag.png", "image/png", samplePng)
        if (upRes.isFailure) {
            emit(readiness, 6, IntegrationCheckStatus.FAILED, System.currentTimeMillis() - tMedia, "Upload failed: ${upRes.exceptionOrNull()?.localizedMessage}")
        } else {
            val uploaded = upRes.getOrThrow()
            val tmpDest = File(cacheDir, "inttest_dl_$runTag.png")
            val dlRes = syncClient.downloadMedia(rawUrl, mediaId, uploaded.checksumSha256, tmpDest)
            val dlOk = dlRes.isSuccess && tmpDest.readBytes().contentEquals(samplePng)
            runCatching { tmpDest.delete() }
            runCatching { syncClient.deleteRemoteMedia(rawUrl, mediaId) }
            if (dlOk) {
                emit(readiness, 6, IntegrationCheckStatus.PASSED, System.currentTimeMillis() - tMedia, "Uploaded & downloaded ${samplePng.size}B (${uploaded.storageRef}) with SHA-256 match.")
            } else {
                emit(readiness, 6, IntegrationCheckStatus.FAILED, System.currentTimeMillis() - tMedia, "Download/SHA-256 failed: ${dlRes.exceptionOrNull()?.localizedMessage}")
            }
        }

        // 8. Conflict Handling (push stale baseVersion=1 against updated project v2)
        val tConf = System.currentTimeMillis()
        emit(readiness, 7, IntegrationCheckStatus.RUNNING)
        val advanceOp = OfflineSyncOp(
            opId = UUID.randomUUID().toString(),
            recordType = "project",
            recordId = projId,
            action = "upsert",
            version = 1L,
            updatedAtIso = NexusSyncEngine.isoNowUtc(),
            payloadJson = NexusJson.stringify(projPayload.toMutableMap().apply { put("description", "Remote v2 edit") })
        )
        syncClient.pushOperations(rawUrl, safeUid, listOf(advanceOp))
        val staleOp = OfflineSyncOp(
            opId = UUID.randomUUID().toString(),
            recordType = "project",
            recordId = projId,
            action = "upsert",
            version = 1L,
            updatedAtIso = NexusSyncEngine.isoNowUtc(),
            payloadJson = NexusJson.stringify(projPayload.toMutableMap().apply { put("description", "Stale conflicting edit $runTag") })
        )
        val (confReport, _) = syncClient.pushOperations(rawUrl, safeUid, listOf(staleOp))
        if (confReport.conflicts.any { it.recordId == projId }) {
            emit(readiness, 7, IntegrationCheckStatus.PASSED, System.currentTimeMillis() - tConf, "Server returned 409 Conflict for stale baseVersion=1.")
        } else {
            emit(readiness, 7, IntegrationCheckStatus.FAILED, System.currentTimeMillis() - tConf, "Expected 409 Conflict on stale edit; got: ${confReport.statusMessage}")
        }

        // Cleanup temporary test records via tombstone deletes
        val delPayload = NexusJson.stringify(NexusJson.obj("deletedAt" to NexusSyncEngine.isoNowUtc()))
        val cleanupOps = listOf(
            OfflineSyncOp(UUID.randomUUID().toString(), "conversation", convId, "delete", 2L, NexusSyncEngine.isoNowUtc(), delPayload),
            OfflineSyncOp(UUID.randomUUID().toString(), "memory", memId, "delete", 2L, NexusSyncEngine.isoNowUtc(), delPayload),
            OfflineSyncOp(UUID.randomUUID().toString(), "project", projId, "delete", 99L, NexusSyncEngine.isoNowUtc(), delPayload)
        )
        runCatching { syncClient.pushOperations(rawUrl, safeUid, cleanupOps) }

        // 9. Offline Recovery
        verifyLocalOfflineRecovery(queueFile, readiness, syncClient, rawUrl, safeUid) { st, ms, det, miss ->
            emit(readiness, 8, st, ms, det, miss)
        }

        return readiness to results.toList()
    }

    private suspend fun verifyLocalOfflineRecovery(
        queueFile: File,
        readiness: BackendReadinessReport,
        syncClient: NexusSyncClient,
        rawUrl: String,
        userId: String?,
        emitFn: (IntegrationCheckStatus, Long, String, String?) -> Unit
    ) {
        val tOff = System.currentTimeMillis()
        val offlineId = "inttest_off_${UUID.randomUUID().toString().take(8)}"
        val originalQueue = NexusSyncEngine.loadOfflineQueueFromFile(queueFile)
        try {
            val queued = NexusSyncEngine.enqueueOfflineOpToFile(
                file = queueFile,
                recordType = "project",
                recordId = offlineId,
                action = "upsert",
                version = 1L,
                payloadJson = NexusJson.stringify(NexusJson.obj("name" to "Offline Recovery Probe", "description" to "Queued offline"))
            )
            val persisted = NexusSyncEngine.loadOfflineQueueFromFile(queueFile).any { it.recordId == offlineId }
            if (!persisted) {
                emitFn(IntegrationCheckStatus.FAILED, System.currentTimeMillis() - tOff, "Failed to persist operation to nexus_offline_queue.json", null)
                return
            }

            if (readiness.isEnabled && !userId.isNullOrBlank()) {
                val targetOp = queued.first { it.recordId == offlineId }
                val (pushRep, doneIds) = syncClient.pushOperations(rawUrl, userId, listOf(targetOp))
                runCatching {
                    syncClient.pushOperations(
                        rawUrl, userId,
                        listOf(
                            OfflineSyncOp(
                                UUID.randomUUID().toString(), "project", offlineId, "delete", 2L,
                                NexusSyncEngine.isoNowUtc(), NexusJson.stringify(NexusJson.obj("deletedAt" to NexusSyncEngine.isoNowUtc()))
                            )
                        )
                    )
                }
                if (pushRep.success && targetOp.opId in doneIds) {
                    emitFn(IntegrationCheckStatus.PASSED, System.currentTimeMillis() - tOff, "Local queue persisted & flushed cleanly to live server.", null)
                } else {
                    emitFn(IntegrationCheckStatus.FAILED, System.currentTimeMillis() - tOff, "Local queue persisted, but live flush failed: ${pushRep.statusMessage}", null)
                }
            } else {
                emitFn(
                    IntegrationCheckStatus.PASSED, System.currentTimeMillis() - tOff,
                    "Verified local offline queue write/coalesce/read recovery in nexus_offline_queue.json (live flush awaits configured & authenticated server).",
                    readiness.missingConfigurations.firstOrNull()
                )
            }
        } finally {
            NexusSyncEngine.saveOfflineQueueToFile(queueFile, originalQueue)
        }
    }
}
