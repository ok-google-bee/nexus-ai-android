package com.example.sync

import android.content.Context
import android.util.Log
import com.example.data.model.BackendReadinessReport
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSession
import com.example.data.model.DiscoveredProviderModel
import com.example.data.model.MediaTransferResult
import com.example.data.model.MemoryEntry
import com.example.data.model.NexusMediaItem
import com.example.data.model.NexusProject
import com.example.data.model.OfflineSyncOp
import com.example.data.model.ProviderRegistryReport
import com.example.data.model.PulledSyncRecord
import com.example.data.model.SyncConflictItem
import com.example.data.model.SyncPullReport
import com.example.sync.NexusJson.bool
import com.example.sync.NexusJson.int
import com.example.sync.NexusJson.list
import com.example.sync.NexusJson.long
import com.example.sync.NexusJson.obj
import com.example.sync.NexusJson.optStrOrNull
import com.example.sync.NexusJson.str
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.URI
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val TAG = "NexusSyncEngine"
private const val QUEUE_FILE_NAME = "nexus_offline_queue.json"
private const val SCHEMA_VERSION = "1.0"
private const val MAX_MEDIA_SYNC_BYTES = 52_428_800L // 50 MiB max sync media cap
private const val MAX_PULL_PAGES = 50

private fun safeLogWarn(msg: String, tr: Throwable? = null) {
    runCatching { Log.w(TAG, msg, tr) }
}

data class SyncEndpointValidation(
    val valid: Boolean,
    val normalizedUrl: String,
    val reason: String? = null
)

data class SyncPushReport(
    val success: Boolean,
    val syncedCount: Int,
    val duplicateCount: Int = 0,
    val remainingQueued: Int,
    val conflicts: List<SyncConflictItem>,
    val rejectedMessages: List<String> = emptyList(),
    val statusMessage: String,
    val serverTime: String = "",
    val idempotencyKey: String = ""
)

/**
 * Production and testable client for NEXUS AI Stage 3 HTTPS Sync & Media APIs.
 * Public entrypoints on [NexusSyncEngine] always enforce strict HTTPS + SSRF protections.
 */
internal class NexusSyncClient(
    private val httpClient: OkHttpClient,
    private val tokenProvider: suspend (forceRefresh: Boolean) -> String?,
    private val strictHttpsAndSsrf: Boolean = true
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun validateUrl(rawUrl: String): SyncEndpointValidation {
        if (!strictHttpsAndSsrf) {
            val trimmed = rawUrl.trim().trimEnd('/')
            if (trimmed.isBlank()) return SyncEndpointValidation(false, "", "Sync endpoint URL is not configured.")
            val uri = runCatching { URI(trimmed) }.getOrNull()
                ?: return SyncEndpointValidation(false, "", "Malformed URL.")
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                return SyncEndpointValidation(false, "", "Unsupported scheme.")
            }
            return SyncEndpointValidation(true, trimmed)
        }
        return NexusSyncEngine.validateSyncEndpoint(rawUrl)
    }

    private fun assertSafeTargetUrl(url: String) {
        val check = validateUrl(url)
        if (!check.valid) throw SecurityException(check.reason ?: "Blocked unsafe URL")
        if (strictHttpsAndSsrf) {
            val host = URI(check.normalizedUrl).host ?: throw SecurityException("Missing host")
            NexusSyncEngine.verifyResolvedHostNotPrivate(host)
        }
    }

    private suspend fun executeAuthenticated(
        buildRequest: (idToken: String) -> Request
    ): Pair<Int, String> {
        var token = tokenProvider(false)?.takeIf { it.isNotBlank() }
            ?: throw SecurityException("Sign in with Google required to obtain Firebase ID token.")
        val firstReq = buildRequest(token)
        httpClient.newCall(firstReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.code == 401) {
                val refreshed = tokenProvider(true)?.takeIf { it.isNotBlank() }
                if (refreshed != null && refreshed != token) {
                    token = refreshed
                    val retryReq = buildRequest(token)
                    httpClient.newCall(retryReq).execute().use { retryResp ->
                        return retryResp.code to retryResp.body?.string().orEmpty()
                    }
                }
            }
            return resp.code to body
        }
    }

    suspend fun probeHealth(rawUrl: String): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        val check = validateUrl(rawUrl)
        if (!check.valid) return@withContext Result.failure(IllegalArgumentException(check.reason ?: "Invalid sync URL"))
        try {
            assertSafeTargetUrl(check.normalizedUrl)
            val req = Request.Builder()
                .url("${check.normalizedUrl}/api/v1/health")
                .header("Accept", "application/json")
                .header("X-Nexus-Client-Platform", "android")
                .header("X-Nexus-Schema-Version", SCHEMA_VERSION)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty().take(1000)
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("Health check returned HTTP ${resp.code}"))
                }
                val json = NexusJson.parseObjectOrNull(raw)
                val status = json?.str("status", "ok").orEmpty()
                val serverTime = json?.str("serverTime", "").orEmpty()
                val schema = json?.str("schemaVersion", SCHEMA_VERSION).orEmpty()
                if (status.isNotBlank() && status.lowercase() !in listOf("ok", "healthy", "up")) {
                    return@withContext Result.failure(IllegalStateException("Unhealthy server status: $status"))
                }
                Result.success(schema to serverTime)
            }
        } catch (e: Exception) {
            safeLogWarn("Sync health check failed", e)
            Result.failure(e)
        }
    }

    suspend fun verifyBackendReadiness(rawUrl: String): BackendReadinessReport = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) {
            return@withContext BackendReadinessReport(
                configured = false,
                endpointValid = false,
                healthOk = false,
                authOk = false,
                missingConfigurations = listOf("HTTPS Sync Server URL is not configured in Projects & Sync."),
                statusMessage = "Standalone mode: Sync server URL not configured."
            )
        }
        val urlCheck = validateUrl(trimmed)
        if (!urlCheck.valid) {
            return@withContext BackendReadinessReport(
                configured = true,
                endpointValid = false,
                healthOk = false,
                authOk = false,
                missingConfigurations = listOf(urlCheck.reason ?: "Invalid HTTPS Sync Server URL."),
                statusMessage = urlCheck.reason ?: "Invalid HTTPS Sync Server URL."
            )
        }

        val healthRes = probeHealth(urlCheck.normalizedUrl)
        if (healthRes.isFailure) {
            val err = healthRes.exceptionOrNull()?.localizedMessage ?: "Health endpoint unreachable."
            return@withContext BackendReadinessReport(
                configured = true,
                endpointValid = true,
                healthOk = false,
                authOk = false,
                missingConfigurations = listOf("Sync backend /api/v1/health failed: $err"),
                statusMessage = "Backend unreachable: $err"
            )
        }
        val (schema, serverTime) = healthRes.getOrThrow()

        val token = runCatching { tokenProvider(false) }.getOrNull()
        if (token.isNullOrBlank()) {
            return@withContext BackendReadinessReport(
                configured = true,
                endpointValid = true,
                healthOk = true,
                authOk = false,
                serverTime = serverTime,
                schemaVersion = schema,
                missingConfigurations = listOf("Sign in with Google to obtain a Firebase ID token."),
                statusMessage = "Server healthy ($schema), awaiting Google sign-in token."
            )
        }

        val authProbe = runCatching {
            assertSafeTargetUrl(urlCheck.normalizedUrl)
            val probeBody = NexusJson.stringify(
                NexusJson.obj(
                    "schemaVersion" to SCHEMA_VERSION,
                    "sinceIso" to null,
                    "cursor" to null,
                    "limit" to 1,
                    "includeDeleted" to false,
                    "recordTypes" to listOf("project")
                )
            )
            executeAuthenticated { tok ->
                Request.Builder()
                    .url("${urlCheck.normalizedUrl}/api/v1/sync/pull")
                    .header("Authorization", "Bearer $tok")
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("X-Nexus-Client-Platform", "android")
                    .header("X-Nexus-Schema-Version", SCHEMA_VERSION)
                    .header("X-Request-Id", UUID.randomUUID().toString())
                    .post(probeBody.toRequestBody(jsonMediaType))
                    .build()
            }
        }
        val (code, body) = authProbe.getOrElse { e ->
            return@withContext BackendReadinessReport(
                configured = true,
                endpointValid = true,
                healthOk = true,
                authOk = false,
                serverTime = serverTime,
                schemaVersion = schema,
                missingConfigurations = listOf("Authenticated probe failed: ${e.localizedMessage}"),
                statusMessage = "Authenticated sync check failed: ${e.localizedMessage}"
            )
        }
        if (code in 200..299) {
            BackendReadinessReport(
                configured = true,
                endpointValid = true,
                healthOk = true,
                authOk = true,
                serverTime = serverTime,
                schemaVersion = schema,
                statusMessage = "Backend healthy & Firebase ID token verified (schema $schema)."
            )
        } else {
            val detail = NexusSyncEngine.extractErrorMessage(body).ifBlank { "HTTP $code" }
            BackendReadinessReport(
                configured = true,
                endpointValid = true,
                healthOk = true,
                authOk = false,
                serverTime = serverTime,
                schemaVersion = schema,
                missingConfigurations = listOf("Firebase Admin auth rejected token ($detail). Ensure backend uses matching Firebase project."),
                statusMessage = "Auth boundary rejected token ($detail)."
            )
        }
    }

    suspend fun fetchProviders(rawUrl: String): ProviderRegistryReport = withContext(Dispatchers.IO) {
        val check = validateUrl(rawUrl)
        if (!check.valid) {
            return@withContext ProviderRegistryReport(false, message = check.reason ?: "Invalid sync URL")
        }
        try {
            assertSafeTargetUrl(check.normalizedUrl)
            val token = runCatching { tokenProvider(false) }.getOrNull()
            val reqBuilder = Request.Builder()
                .url("${check.normalizedUrl}/api/v1/providers")
                .header("Accept", "application/json")
                .header("X-Nexus-Client-Platform", "android")
                .header("X-Nexus-Schema-Version", SCHEMA_VERSION)
                .get()
            if (!token.isNullOrBlank()) reqBuilder.header("Authorization", "Bearer $token")

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext ProviderRegistryReport(false, message = "Providers API returned HTTP ${resp.code}")
                }
                val json = NexusJson.parseObject(raw)
                val schema = json.str("schemaVersion", SCHEMA_VERSION)
                val updated = json.str("registryUpdatedAt", "")
                val providersArr = json.list("providers").orEmpty()
                val models = buildList {
                    for (pAny in providersArr) {
                        @Suppress("UNCHECKED_CAST")
                        val p = pAny as? Map<String, Any?> ?: continue
                        val pid = p.str("providerId", "unknown")
                        val pRequiresBilling = p.bool("requiresBilling", false)
                        val modelsArr = p.list("models")
                        if (modelsArr != null) {
                            for (mAny in modelsArr) {
                                @Suppress("UNCHECKED_CAST")
                                val m = mAny as? Map<String, Any?> ?: continue
                                val caps = m.list("capabilities").orEmpty().mapNotNull { it as? String }
                                add(
                                    DiscoveredProviderModel(
                                        providerId = pid,
                                        modelId = m.str("modelId", ""),
                                        displayName = m.str("displayName", m.str("modelId", "")),
                                        tier = m.str("tier", if (pRequiresBilling) "blaze_required" else "free"),
                                        requiresBlaze = m.bool("requiresBlaze", pRequiresBilling),
                                        contextWindowTokens = m.int("contextWindowTokens", 32_768),
                                        capabilities = caps
                                    )
                                )
                            }
                        } else {
                            val caps = p.list("capabilities").orEmpty().mapNotNull { it as? String }
                            add(
                                DiscoveredProviderModel(
                                    providerId = pid,
                                    modelId = pid,
                                    displayName = p.str("displayName", pid),
                                    tier = if (pRequiresBilling) "blaze_required" else "free",
                                    requiresBlaze = pRequiresBilling,
                                    contextWindowTokens = 0,
                                    capabilities = caps
                                )
                            )
                        }
                    }
                }
                ProviderRegistryReport(
                    success = true,
                    schemaVersion = schema,
                    registryUpdatedAt = updated,
                    models = models,
                    message = "Discovered ${models.size} capability/model entry(s) (schema $schema)."
                )
            }
        } catch (e: Exception) {
            safeLogWarn("Provider discovery failed", e)
            ProviderRegistryReport(false, message = e.localizedMessage ?: "Provider discovery failed.")
        }
    }

    suspend fun pullRecordsPaginated(
        rawUrl: String,
        sinceIso: String?,
        recordTypes: List<String> = listOf("conversation", "memory", "project", "media"),
        pageLimit: Int = 50,
        includeDeleted: Boolean = true
    ): SyncPullReport = withContext(Dispatchers.IO) {
        val check = validateUrl(rawUrl)
        if (!check.valid) {
            return@withContext SyncPullReport(false, 0, emptyList(), sinceIso.orEmpty(), check.reason ?: "Invalid URL")
        }
        try {
            assertSafeTargetUrl(check.normalizedUrl)
            val allRecords = mutableListOf<PulledSyncRecord>()
            var cursor: String? = null
            var pages = 0
            var watermark = sinceIso.orEmpty()

            do {
                val reqJson = NexusJson.stringify(
                    NexusJson.obj(
                        "schemaVersion" to SCHEMA_VERSION,
                        "sinceIso" to sinceIso?.takeIf { it.isNotBlank() },
                        "cursor" to cursor,
                        "limit" to pageLimit.coerceIn(1, 200),
                        "includeDeleted" to includeDeleted,
                        "recordTypes" to recordTypes
                    )
                )
                val (code, rawBody) = executeAuthenticated { tok ->
                    Request.Builder()
                        .url("${check.normalizedUrl}/api/v1/sync/pull")
                        .header("Authorization", "Bearer $tok")
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json")
                        .header("X-Nexus-Client-Platform", "android")
                        .header("X-Nexus-Schema-Version", SCHEMA_VERSION)
                        .header("X-Request-Id", UUID.randomUUID().toString())
                        .post(reqJson.toRequestBody(jsonMediaType))
                        .build()
                }
                if (code !in 200..299) {
                    val err = NexusSyncEngine.extractErrorMessage(rawBody).ifBlank { "HTTP $code" }
                    return@withContext SyncPullReport(false, pages, allRecords, watermark, "Pull failed: $err")
                }

                val resp = NexusJson.parseObject(rawBody)
                pages++
                val newWatermark = resp.str("serverWatermarkIso", "").ifBlank { resp.str("serverTime", "") }
                if (newWatermark.isNotBlank()) watermark = newWatermark

                val recordsArr = resp.list("records").orEmpty()
                for (recAny in recordsArr) {
                    @Suppress("UNCHECKED_CAST")
                    val rec = recAny as? Map<String, Any?> ?: continue
                    val payloadMap = rec.obj("payload").orEmpty()
                    val payloadRaw = NexusJson.stringify(payloadMap)
                    val expectedChecksum = rec.str("checksumSha256", "").trim().lowercase()
                    val verified = if (expectedChecksum.length == 64) {
                        val directHash = NexusSyncEngine.sha256Hex(payloadRaw)
                        val altHash = rec.optStrOrNull("rawPayloadJson")?.let { NexusSyncEngine.sha256Hex(it) }
                        directHash == expectedChecksum || altHash == expectedChecksum ||
                            NexusSyncEngine.verifyCanonicalMapSha256(payloadMap, expectedChecksum)
                    } else true

                    allRecords.add(
                        PulledSyncRecord(
                            recordType = rec.str("recordType", ""),
                            recordId = rec.str("recordId", ""),
                            userId = rec.str("userId", ""),
                            version = rec.long("version", 1L),
                            updatedAtIso = rec.str("updatedAt", ""),
                            deletedAtIso = rec.optStrOrNull("deletedAt"),
                            checksumSha256 = expectedChecksum,
                            checksumVerified = verified,
                            payloadJson = payloadRaw
                        )
                    )
                }

                val hasMore = resp.bool("hasMore", false)
                val next = resp.optStrOrNull("nextCursor")
                cursor = if (hasMore && next != null && next != cursor) next else null
            } while (cursor != null && pages < MAX_PULL_PAGES)

            val corruptCount = allRecords.count { !it.checksumVerified }
            val msg = if (corruptCount > 0) {
                "Pulled ${allRecords.size} record(s) across $pages page(s); $corruptCount failed SHA-256 verification."
            } else {
                "Pulled ${allRecords.size} record(s) across $pages page(s)."
            }
            SyncPullReport(true, pages, allRecords, watermark, msg)
        } catch (e: Exception) {
            safeLogWarn("Paginated pull failed", e)
            SyncPullReport(false, 0, emptyList(), sinceIso.orEmpty(), e.localizedMessage ?: "Pull failed.")
        }
    }

    suspend fun pushOperations(
        rawUrl: String,
        userId: String,
        ops: List<OfflineSyncOp>,
        batchIdempotencyKey: String = UUID.randomUUID().toString()
    ): Pair<SyncPushReport, Set<String>> = withContext(Dispatchers.IO) {
        if (ops.isEmpty()) {
            return@withContext SyncPushReport(
                success = true,
                syncedCount = 0,
                remainingQueued = 0,
                conflicts = emptyList(),
                statusMessage = "Offline sync queue is empty."
            ) to emptySet()
        }
        val check = validateUrl(rawUrl)
        if (!check.valid) {
            return@withContext SyncPushReport(
                success = false,
                syncedCount = 0,
                remainingQueued = ops.size,
                conflicts = emptyList(),
                statusMessage = "Queued ${ops.size} item(s) locally. ${check.reason}"
            ) to emptySet()
        }

        try {
            assertSafeTargetUrl(check.normalizedUrl)
            val operationsList = ops.map { op ->
                val payloadMap = NexusJson.parseObjectOrNull(op.payloadJson).orEmpty()
                val compactPayload = NexusJson.stringify(payloadMap)
                NexusJson.obj(
                    "schemaVersion" to SCHEMA_VERSION,
                    "opId" to op.opId,
                    "recordType" to op.recordType,
                    "recordId" to op.recordId,
                    "userId" to userId,
                    "action" to op.action,
                    "baseVersion" to op.version,
                    "updatedAt" to op.updatedAtIso,
                    "checksumSha256" to NexusSyncEngine.sha256Hex(compactPayload),
                    "payload" to payloadMap
                )
            }

            val bodyStr = NexusJson.stringify(
                NexusJson.obj(
                    "schemaVersion" to SCHEMA_VERSION,
                    "clientId" to "android",
                    "idempotencyKey" to batchIdempotencyKey,
                    "operations" to operationsList
                )
            )

            val (code, rawBody) = executeAuthenticated { tok ->
                Request.Builder()
                    .url("${check.normalizedUrl}/api/v1/sync/push")
                    .header("Authorization", "Bearer $tok")
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("Idempotency-Key", batchIdempotencyKey)
                    .header("X-Nexus-Client-Platform", "android")
                    .header("X-Nexus-Schema-Version", SCHEMA_VERSION)
                    .header("X-Request-Id", UUID.randomUUID().toString())
                    .post(bodyStr.toRequestBody(jsonMediaType))
                    .build()
            }

            val respMap = NexusJson.parseObjectOrNull(rawBody)
            val serverTime = respMap?.str("serverTime", "").orEmpty()
            val conflicts = NexusSyncEngine.parseConflicts(rawBody)

            val doneOpIds = mutableSetOf<String>()
            val appliedArr = respMap?.list("applied")
            val dupArr = respMap?.list("duplicates")
            val rejArr = respMap?.list("rejected")

            var appliedCount = 0
            var duplicateCount = 0
            appliedArr?.forEach { itemAny ->
                @Suppress("UNCHECKED_CAST")
                val item = itemAny as? Map<String, Any?> ?: return@forEach
                val id = item.str("opId", "")
                if (id.isNotBlank()) doneOpIds.add(id)
                appliedCount++
            }
            dupArr?.forEach { itemAny ->
                @Suppress("UNCHECKED_CAST")
                val item = itemAny as? Map<String, Any?> ?: return@forEach
                val id = item.str("opId", "")
                if (id.isNotBlank()) doneOpIds.add(id)
                duplicateCount++
            }
            val rejectedMsgs = buildList {
                rejArr?.forEach { rAny ->
                    @Suppress("UNCHECKED_CAST")
                    val r = rAny as? Map<String, Any?> ?: return@forEach
                    add("${r.str("recordType")}/${r.str("recordId")}: ${r.str("message", r.str("code", "rejected"))}")
                }
            }

            if (code in 200..299 && appliedArr == null && conflicts.isEmpty() && rejectedMsgs.isEmpty()) {
                ops.forEach { doneOpIds.add(it.opId) }
                appliedCount = ops.size
            }

            val remainingCount = (ops.size - doneOpIds.size).coerceAtLeast(0)
            val report = when {
                code == 409 || conflicts.isNotEmpty() -> SyncPushReport(
                    success = false,
                    syncedCount = appliedCount,
                    duplicateCount = duplicateCount,
                    remainingQueued = remainingCount,
                    conflicts = conflicts,
                    rejectedMessages = rejectedMsgs,
                    statusMessage = "Detected ${conflicts.size} conflict(s) (applied $appliedCount, kept $remainingCount queued).",
                    serverTime = serverTime,
                    idempotencyKey = batchIdempotencyKey
                )
                code in 200..299 -> SyncPushReport(
                    success = rejectedMsgs.isEmpty(),
                    syncedCount = appliedCount,
                    duplicateCount = duplicateCount,
                    remainingQueued = remainingCount,
                    conflicts = emptyList(),
                    rejectedMessages = rejectedMsgs,
                    statusMessage = buildString {
                        append("Pushed $appliedCount record(s)")
                        if (duplicateCount > 0) append(", $duplicateCount idempotent duplicate(s)")
                        if (rejectedMsgs.isNotEmpty()) append(", ${rejectedMsgs.size} rejected")
                        append(".")
                    },
                    serverTime = serverTime,
                    idempotencyKey = batchIdempotencyKey
                )
                else -> {
                    val err = NexusSyncEngine.extractErrorMessage(rawBody).ifBlank { "HTTP $code" }
                    SyncPushReport(
                        success = false,
                        syncedCount = 0,
                        remainingQueued = ops.size,
                        conflicts = emptyList(),
                        statusMessage = "Sync push failed ($err); kept ${ops.size} op(s) queued offline.",
                        serverTime = serverTime,
                        idempotencyKey = batchIdempotencyKey
                    )
                }
            }
            report to doneOpIds
        } catch (e: Exception) {
            safeLogWarn("Push sync failed; keeping queue offline", e)
            SyncPushReport(
                success = false,
                syncedCount = 0,
                remainingQueued = ops.size,
                conflicts = emptyList(),
                statusMessage = "Network unavailable (${e.localizedMessage}); ${ops.size} item(s) remain queued.",
                idempotencyKey = batchIdempotencyKey
            ) to emptySet()
        }
    }

    suspend fun uploadMedia(
        rawUrl: String,
        mediaId: String,
        mediaType: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        idempotencyKey: String = UUID.randomUUID().toString()
    ): Result<MediaTransferResult> = withContext(Dispatchers.IO) {
        val check = validateUrl(rawUrl)
        if (!check.valid) return@withContext Result.failure(IllegalArgumentException(check.reason ?: "Invalid sync URL"))
        if (!NexusSyncEngine.isSupportedMimeType(mimeType)) {
            return@withContext Result.failure(IllegalArgumentException("Unsupported or blocked MIME type: $mimeType"))
        }
        if (bytes.size.toLong() > MAX_MEDIA_SYNC_BYTES) {
            return@withContext Result.failure(IllegalArgumentException("Media exceeds 50 MiB sync cap."))
        }
        try {
            assertSafeTargetUrl(check.normalizedUrl)
            val checksum = NexusSyncEngine.sha256Hex(bytes)
            val initBody = NexusJson.stringify(
                NexusJson.obj(
                    "schemaVersion" to SCHEMA_VERSION,
                    "mediaId" to mediaId,
                    "mediaType" to mediaType,
                    "fileName" to fileName.take(120),
                    "mimeType" to mimeType,
                    "sizeBytes" to bytes.size.toLong(),
                    "checksumSha256" to checksum
                )
            )

            val (initCode, initRaw) = executeAuthenticated { tok ->
                Request.Builder()
                    .url("${check.normalizedUrl}/api/v1/media/upload-init")
                    .header("Authorization", "Bearer $tok")
                    .header("Content-Type", "application/json")
                    .header("Idempotency-Key", idempotencyKey)
                    .header("X-Nexus-Client-Platform", "android")
                    .header("X-Nexus-Schema-Version", SCHEMA_VERSION)
                    .post(initBody.toRequestBody(jsonMediaType))
                    .build()
            }
            if (initCode !in 200..299) {
                return@withContext Result.failure(IllegalStateException("media/upload-init failed: ${NexusSyncEngine.extractErrorMessage(initRaw).ifBlank { "HTTP $initCode" }}"))
            }

            val initJson = NexusJson.parseObject(initRaw)
            val storageRef = initJson.str("storageRef", "nexus://media/unknown/$mediaId/$fileName")
            val alreadyExists = initJson.bool("alreadyExists", false)

            if (!alreadyExists) {
                val uploadUrl = initJson.str("uploadUrl", "")
                    .ifBlank { "${check.normalizedUrl}/api/v1/media/$mediaId/blob" }
                    .let { if (it.startsWith("/")) "${check.normalizedUrl}$it" else it }
                assertSafeTargetUrl(uploadUrl)

                val uploadMethod = initJson.str("uploadMethod", "PUT").uppercase()
                val extraHeaders = initJson.obj("uploadHeaders")
                val bodyMediaType = mimeType.toMediaType()
                val reqBuilder = Request.Builder()
                    .url(uploadUrl)
                    .header("Content-Type", mimeType)
                    .header("X-Nexus-Checksum-Sha256", checksum)

                extraHeaders?.forEach { (k, v) ->
                    if (v != null) reqBuilder.header(k, v.toString())
                }
                if (uploadUrl.startsWith(check.normalizedUrl)) {
                    val tok = tokenProvider(false)
                    if (!tok.isNullOrBlank()) reqBuilder.header("Authorization", "Bearer $tok")
                }

                val body = bytes.toRequestBody(bodyMediaType)
                if (uploadMethod == "POST") reqBuilder.post(body) else reqBuilder.put(body)

                httpClient.newCall(reqBuilder.build()).execute().use { putResp ->
                    if (!putResp.isSuccessful) {
                        val putErr = putResp.body?.string().orEmpty()
                        return@withContext Result.failure(IllegalStateException("media blob upload failed (${putResp.code}): $putErr"))
                    }
                }
            }

            val completeBody = NexusJson.stringify(
                NexusJson.obj(
                    "schemaVersion" to SCHEMA_VERSION,
                    "checksumSha256" to checksum,
                    "sizeBytes" to bytes.size.toLong()
                )
            )
            val (compCode, compRaw) = executeAuthenticated { tok ->
                Request.Builder()
                    .url("${check.normalizedUrl}/api/v1/media/$mediaId/complete")
                    .header("Authorization", "Bearer $tok")
                    .header("Content-Type", "application/json")
                    .header("X-Nexus-Client-Platform", "android")
                    .header("X-Nexus-Schema-Version", SCHEMA_VERSION)
                    .post(completeBody.toRequestBody(jsonMediaType))
                    .build()
            }
            if (compCode !in 200..299) {
                return@withContext Result.failure(IllegalStateException("media/complete failed (${compCode}): ${NexusSyncEngine.extractErrorMessage(compRaw)}"))
            }
            val compJson = NexusJson.parseObjectOrNull(compRaw)
            val finalStorageRef = compJson?.str("storageRef", storageRef).orEmpty().ifBlank { storageRef }
            Result.success(
                MediaTransferResult(
                    mediaId = mediaId,
                    storageRef = finalStorageRef,
                    checksumSha256 = checksum,
                    sizeBytes = bytes.size.toLong(),
                    alreadyExists = alreadyExists
                )
            )
        } catch (e: Exception) {
            safeLogWarn("Media upload failed", e)
            Result.failure(e)
        }
    }

    suspend fun downloadMedia(
        rawUrl: String,
        mediaId: String,
        expectedSha256: String?,
        destFile: File
    ): Result<MediaTransferResult> = withContext(Dispatchers.IO) {
        val check = validateUrl(rawUrl)
        if (!check.valid) return@withContext Result.failure(IllegalArgumentException(check.reason ?: "Invalid sync URL"))
        try {
            assertSafeTargetUrl(check.normalizedUrl)
            var token = tokenProvider(false)?.takeIf { it.isNotBlank() }
                ?: return@withContext Result.failure(SecurityException("Sign in required to download synced media."))

            val req = Request.Builder()
                .url("${check.normalizedUrl}/api/v1/media/$mediaId/download?disposition=attachment")
                .header("Authorization", "Bearer $token")
                .header("X-Nexus-Client-Platform", "android")
                .header("X-Nexus-Schema-Version", SCHEMA_VERSION)
                .get()
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401) {
                    token = tokenProvider(true)?.takeIf { it.isNotBlank() }
                        ?: return@withContext Result.failure(SecurityException("Firebase ID token expired (401)."))
                    val retryReq = req.newBuilder().header("Authorization", "Bearer $token").build()
                    httpClient.newCall(retryReq).execute().use { retryResp ->
                        return@withContext processMediaDownloadResponse(retryResp, mediaId, expectedSha256, destFile)
                    }
                }
                return@withContext processMediaDownloadResponse(resp, mediaId, expectedSha256, destFile)
            }
        } catch (e: Exception) {
            safeLogWarn("Media download failed", e)
            Result.failure(e)
        }
    }

    private fun processMediaDownloadResponse(
        resp: okhttp3.Response,
        mediaId: String,
        expectedSha256: String?,
        destFile: File
    ): Result<MediaTransferResult> {
        if (!resp.isSuccessful) {
            return Result.failure(IllegalStateException("media download failed: HTTP ${resp.code}"))
        }
        val contentType = resp.header("Content-Type").orEmpty().lowercase()
        val rawBytes = if (contentType.contains("application/json")) {
            val json = NexusJson.parseObject(resp.body?.string().orEmpty())
            val signedUrl = json.str("downloadUrl", "")
            if (signedUrl.isBlank()) return Result.failure(IllegalStateException("Missing downloadUrl in JSON response"))
            assertSafeTargetUrl(signedUrl)
            httpClient.newCall(Request.Builder().url(signedUrl).get().build()).execute().use { dl ->
                if (!dl.isSuccessful) return Result.failure(IllegalStateException("Signed download failed: HTTP ${dl.code}"))
                readBodyBounded(dl.body)
                    ?: return Result.failure(IllegalStateException("Downloaded media exceeds 50 MiB limit."))
            }
        } else {
            readBodyBounded(resp.body)
                ?: return Result.failure(IllegalStateException("Downloaded media exceeds 50 MiB limit."))
        }
        val actualSha = NexusSyncEngine.sha256Hex(rawBytes)
        val headerEtag = resp.header("ETag")?.trim('"')?.lowercase()?.takeIf { it.length == 64 }
        val expected = expectedSha256?.trim()?.lowercase()?.takeIf { it.length == 64 } ?: headerEtag
        if (expected != null && actualSha != expected) {
            return Result.failure(SecurityException("SHA-256 mismatch on downloaded media (expected $expected, got $actualSha)"))
        }

        destFile.parentFile?.mkdirs()
        destFile.writeBytes(rawBytes)
        return Result.success(
            MediaTransferResult(
                mediaId = mediaId,
                storageRef = "",
                checksumSha256 = actualSha,
                sizeBytes = rawBytes.size.toLong(),
                localPath = destFile.absolutePath
            )
        )
    }

    private fun readBodyBounded(body: okhttp3.ResponseBody?): ByteArray? {
        if (body == null) return ByteArray(0)
        val contentLen = body.contentLength()
        if (contentLen > MAX_MEDIA_SYNC_BYTES) return null
        return body.byteStream().use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val tmp = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = stream.read(tmp)
                if (n == -1) break
                total += n
                if (total > MAX_MEDIA_SYNC_BYTES) return@use null
                out.write(tmp, 0, n)
            }
            out.toByteArray()
        }
    }

    suspend fun deleteRemoteMedia(rawUrl: String, mediaId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val check = validateUrl(rawUrl)
        if (!check.valid) return@withContext Result.failure(IllegalArgumentException(check.reason ?: "Invalid sync URL"))
        try {
            assertSafeTargetUrl(check.normalizedUrl)
            val (code, body) = executeAuthenticated { tok ->
                Request.Builder()
                    .url("${check.normalizedUrl}/api/v1/media/$mediaId")
                    .header("Authorization", "Bearer $tok")
                    .header("X-Nexus-Client-Platform", "android")
                    .header("X-Nexus-Schema-Version", SCHEMA_VERSION)
                    .delete()
                    .build()
            }
            if (code in 200..299 || code == 404) Result.success(Unit)
            else Result.failure(IllegalStateException("Media delete failed (${code}): ${NexusSyncEngine.extractErrorMessage(body)}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

object NexusSyncEngine {
    private val SUPPORTED_MIME_PREFIXES = listOf("image/", "video/", "audio/")
    private val SUPPORTED_DOC_MIMES = setOf(
        "application/pdf",
        "text/plain",
        "text/markdown",
        "text/csv",
        "application/json"
    )
    private val BLOCKED_MIMES = setOf(
        "application/x-msdownload",
        "application/vnd.android.package-archive",
        "application/x-sh",
        "text/html",
        "image/svg+xml"
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    private val defaultClient: NexusSyncClient by lazy {
        NexusSyncClient(
            httpClient = httpClient,
            tokenProvider = { forceRefresh ->
                runCatching { Firebase.auth.currentUser?.getIdToken(forceRefresh)?.await()?.token }.getOrNull()
            },
            strictHttpsAndSsrf = true
        )
    }

    fun isSupportedMimeType(mimeType: String): Boolean {
        val lower = mimeType.trim().lowercase().substringBefore(';')
        if (lower.isBlank() || lower in BLOCKED_MIMES) return false
        return SUPPORTED_DOC_MIMES.contains(lower) || SUPPORTED_MIME_PREFIXES.any { lower.startsWith(it) }
    }

    fun isoNowUtc(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    internal fun verifyCanonicalMapSha256(map: Map<String, Any?>, expectedSha256: String): Boolean {
        val canonical = linkedMapOf<String, Any?>()
        map.keys.sorted().forEach { k -> canonical[k] = map[k] }
        return sha256Hex(NexusJson.stringify(canonical)) == expectedSha256
    }

    internal fun extractErrorMessage(rawBody: String): String = runCatching {
        val map = NexusJson.parseObject(rawBody)
        map.obj("error")?.str("message", "").orEmpty().ifBlank { map.str("message", "") }
    }.getOrDefault("")

    /**
     * Validates an optional NEXUS cross-platform sync server URL.
     * Enforces HTTPS and blocks loopback, link-local, metadata, and RFC1918 private networks.
     */
    fun validateSyncEndpoint(rawUrl: String): SyncEndpointValidation {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) {
            return SyncEndpointValidation(false, "", "Sync endpoint URL is not configured (standalone local mode).")
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return SyncEndpointValidation(false, "", "Malformed URL.")
        if (uri.scheme?.lowercase() != "https") {
            return SyncEndpointValidation(false, "", "Cross-platform sync requires HTTPS.")
        }
        val host = uri.host?.lowercase()?.trim()
            ?: return SyncEndpointValidation(false, "", "URL must contain a valid hostname.")
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) {
            return SyncEndpointValidation(false, "", "Loopback or local hostnames are blocked for security.")
        }
        if (isPrivateOrReservedLiteralIp(host)) {
            return SyncEndpointValidation(false, "", "Private or link-local IP addresses are blocked.")
        }
        return SyncEndpointValidation(true, trimmed)
    }

    private fun isPrivateOrReservedLiteralIp(host: String): Boolean {
        val clean = host.removePrefix("[").removeSuffix("]")
        val ipv4Match = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(clean)
        if (ipv4Match != null) {
            val a = ipv4Match.groupValues[1].toIntOrNull() ?: return true
            val b = ipv4Match.groupValues[2].toIntOrNull() ?: return true
            return when {
                a == 0 || a == 10 || a == 127 -> true
                a == 169 && b == 254 -> true
                a == 172 && b in 16..31 -> true
                a == 192 && b == 168 -> true
                a >= 224 -> true
                else -> false
            }
        }
        if (clean == "::1" || clean.startsWith("fe80:") || clean.startsWith("fc") || clean.startsWith("fd")) {
            return true
        }
        return false
    }

    internal fun verifyResolvedHostNotPrivate(host: String) {
        val addrs = InetAddress.getAllByName(host)
        for (addr in addrs) {
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress || addr.isMulticastAddress
            ) {
                throw SecurityException("Blocked private/loopback DNS resolution for host $host")
            }
        }
    }

    // =========================================================================
    // OFFLINE QUEUE PERSISTENCE (Private filesDir)
    // =========================================================================

    private fun currentAuthUidOrDefault(): String =
        runCatching { Firebase.auth.currentUser?.uid }.getOrNull()?.takeIf { it.isNotBlank() } ?: "signed_out"

    internal fun queueFileForUser(context: Context, userId: String = currentAuthUidOrDefault()): File {
        val safeHash = sha256Hex(userId.ifBlank { "signed_out" }).take(16)
        return File(context.applicationContext.filesDir, "nexus_offline_queue_$safeHash.json")
    }

    fun loadOfflineQueue(context: Context, userId: String = currentAuthUidOrDefault()): List<OfflineSyncOp> {
        val file = queueFileForUser(context, userId)
        return loadOfflineQueueFromFile(file)
    }

    internal fun loadOfflineQueueFromFile(file: File): List<OfflineSyncOp> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = NexusJson.parseValue(file.readText(Charsets.UTF_8)) as? List<*> ?: return emptyList()
            buildList {
                for (item in arr) {
                    @Suppress("UNCHECKED_CAST")
                    val o = item as? Map<String, Any?> ?: continue
                    add(
                        OfflineSyncOp(
                            opId = o.str("opId"),
                            recordType = o.str("recordType"),
                            recordId = o.str("recordId"),
                            action = o.str("action", "upsert"),
                            version = o.long("version", 1L),
                            updatedAtIso = o.str("updatedAtIso"),
                            payloadJson = o.str("payloadJson")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun enqueueOfflineOp(
        context: Context,
        recordType: String,
        recordId: String,
        action: String,
        version: Long,
        payload: JSONObject,
        userId: String = currentAuthUidOrDefault()
    ): List<OfflineSyncOp> = enqueueOfflineOpJson(context, recordType, recordId, action, version, payload.toString(), userId)

    fun enqueueOfflineOpJson(
        context: Context,
        recordType: String,
        recordId: String,
        action: String,
        version: Long,
        payloadJson: String,
        userId: String = currentAuthUidOrDefault()
    ): List<OfflineSyncOp> {
        val file = queueFileForUser(context, userId)
        return enqueueOfflineOpToFile(file, recordType, recordId, action, version, payloadJson)
    }

    internal fun enqueueOfflineOpToFile(
        file: File,
        recordType: String,
        recordId: String,
        action: String,
        version: Long,
        payloadJson: String
    ): List<OfflineSyncOp> {
        val existing = loadOfflineQueueFromFile(file)
            .filterNot { it.recordType == recordType && it.recordId == recordId }
            .toMutableList()
        existing.add(
            OfflineSyncOp(
                opId = UUID.randomUUID().toString(),
                recordType = recordType,
                recordId = recordId,
                action = action,
                version = version.coerceAtLeast(1L),
                updatedAtIso = isoNowUtc(),
                payloadJson = payloadJson
            )
        )
        saveOfflineQueueToFile(file, existing)
        return existing
    }

    fun saveOfflineQueue(context: Context, ops: List<OfflineSyncOp>, userId: String = currentAuthUidOrDefault()) {
        val file = queueFileForUser(context, userId)
        saveOfflineQueueToFile(file, ops)
    }

    internal fun saveOfflineQueueToFile(file: File, ops: List<OfflineSyncOp>) {
        val list = ops.takeLast(200).map { op ->
            NexusJson.obj(
                "opId" to op.opId,
                "recordType" to op.recordType,
                "recordId" to op.recordId,
                "action" to op.action,
                "version" to op.version,
                "updatedAtIso" to op.updatedAtIso,
                "payloadJson" to op.payloadJson
            )
        }
        file.parentFile?.mkdirs()
        file.writeText(NexusJson.stringify(list), Charsets.UTF_8)
    }

    // =========================================================================
    // CONTRACT-COMPLIANT NEXUS v1.0 SERIALIZERS & BUNDLE BUILDER
    // =========================================================================

    fun conversationToContractJson(
        userId: String,
        session: ChatSession,
        messages: List<ChatMessage>
    ): JSONObject = JSONObject(
        NexusJson.stringify(
            NexusJson.obj(
                "schemaVersion" to SCHEMA_VERSION,
                "ecosystem" to "NEXUS_AI",
                "platformOrigin" to "android",
                "recordType" to "conversation",
                "conversationId" to session.id,
                "userId" to userId,
                "title" to session.title,
                "mode" to session.mode,
                "modelId" to session.modelId,
                "systemPrompt" to session.systemPrompt,
                "summary" to session.summary,
                "messageCount" to messages.size.toLong().coerceAtLeast(session.messageCount),
                "totalTokens" to session.totalTokens,
                "temperature" to session.temperature,
                "maxTokens" to session.maxTokens,
                "memoryEnabled" to session.memoryEnabled,
                "syncVersion" to 1L,
                "syncStatus" to "local_only",
                "messages" to messages.map { m ->
                    NexusJson.obj(
                        "messageId" to m.id,
                        "conversationId" to session.id,
                        "userId" to userId,
                        "role" to m.role,
                        "content" to m.text,
                        "text" to m.text,
                        "mode" to m.mode,
                        "modelId" to m.modelId,
                        "meta" to m.meta,
                        "sourceBadge" to m.sourceBadge,
                        "promptTokens" to m.promptTokens,
                        "outputTokens" to m.outputTokens,
                        "latencyMs" to m.latencyMs,
                        "injectedMemoryCount" to m.injectedMemoryCount,
                        "orderIndex" to m.orderIndex,
                        "attachments" to m.attachmentNames,
                        "metadata" to NexusJson.obj(
                            "mode" to m.mode,
                            "sourceBadge" to m.sourceBadge,
                            "promptTokens" to m.promptTokens,
                            "outputTokens" to m.outputTokens,
                            "latencyMs" to m.latencyMs,
                            "injectedMemoryCount" to m.injectedMemoryCount,
                            "orderIndex" to m.orderIndex
                        )
                    )
                }
            )
        )
    )

    fun memoryToContractJson(userId: String, mem: MemoryEntry): JSONObject = JSONObject(
        NexusJson.stringify(
            NexusJson.obj(
                "schemaVersion" to SCHEMA_VERSION,
                "recordType" to "memory",
                "memoryId" to mem.id,
                "userId" to userId,
                "content" to mem.content,
                "category" to mem.category,
                "approved" to mem.approved,
                "sourceSessionId" to mem.sourceSessionId,
                "usageCount" to mem.usageCount,
                "syncVersion" to 1L,
                "syncStatus" to "local_only"
            )
        )
    )

    fun projectToContractJson(userId: String, project: NexusProject): JSONObject {
        val map = linkedMapOf<String, Any?>(
            "schemaVersion" to SCHEMA_VERSION,
            "recordType" to "project",
            "projectId" to project.id,
            "ownerId" to userId,
            "name" to project.name,
            "description" to project.description,
            "tags" to project.tags,
            "files" to project.files,
            "syncVersion" to project.syncVersion,
            "syncStatus" to project.syncStatus
        )
        if (!project.deletedAtIso.isNullOrBlank()) map["deletedAt"] = project.deletedAtIso
        return JSONObject(NexusJson.stringify(map))
    }

    fun mediaToContractJson(userId: String, media: NexusMediaItem): JSONObject = JSONObject(
        NexusJson.stringify(
            NexusJson.obj(
                "schemaVersion" to SCHEMA_VERSION,
                "recordType" to "media",
                "mediaId" to media.id,
                "ownerId" to userId,
                "mediaType" to media.mediaType,
                "title" to media.title,
                "prompt" to media.prompt,
                "mimeType" to media.mimeType,
                "storageRef" to media.storageRef,
                "localPath" to media.localPath,
                "durationMs" to media.durationMs,
                "providerMetadata" to NexusJson.obj("providerId" to media.providerId),
                "syncVersion" to media.syncVersion,
                "syncStatus" to media.syncStatus
            )
        )
    )

    fun buildEcosystemBundleJson(
        userId: String,
        sessions: List<Pair<ChatSession, List<ChatMessage>>>,
        memories: List<MemoryEntry>,
        projects: List<NexusProject>,
        mediaItems: List<NexusMediaItem>
    ): String {
        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("ecosystem", "NEXUS_AI")
            put("platformOrigin", "android")
            put("exportedAt", isoNowUtc())
            put("userId", userId)
            put("conversations", org.json.JSONArray().apply {
                sessions.forEach { (s, msgs) -> put(conversationToContractJson(userId, s, msgs)) }
            })
            put("memories", org.json.JSONArray().apply {
                memories.forEach { mem -> put(memoryToContractJson(userId, mem)) }
            })
            put("projects", org.json.JSONArray().apply {
                projects.forEach { proj -> put(projectToContractJson(userId, proj)) }
            })
            put("mediaItems", org.json.JSONArray().apply {
                mediaItems.forEach { med -> put(mediaToContractJson(userId, med)) }
            })
        }
        return root.toString(2)
    }

    // =========================================================================
    // LIVE STAGE 3 HTTPS APIs (STRICT HTTPS + SSRF + AUTH BOUNDARY)
    // =========================================================================

    suspend fun probeSyncServerHealth(rawUrl: String): Result<String> {
        return defaultClient.probeHealth(rawUrl).map { (schema, serverTime) ->
            "Healthy (schema $schema · $serverTime)"
        }
    }

    suspend fun verifyBackendReadiness(rawUrl: String): BackendReadinessReport =
        defaultClient.verifyBackendReadiness(rawUrl)

    suspend fun fetchProviders(rawUrl: String): ProviderRegistryReport =
        defaultClient.fetchProviders(rawUrl)

    suspend fun pullRecordsPaginated(
        rawUrl: String,
        sinceIso: String?,
        recordTypes: List<String> = listOf("conversation", "memory", "project", "media"),
        pageLimit: Int = 50,
        includeDeleted: Boolean = true
    ): SyncPullReport = defaultClient.pullRecordsPaginated(rawUrl, sinceIso, recordTypes, pageLimit, includeDeleted)

    suspend fun pushQueuedOperations(
        context: Context,
        rawUrl: String,
        userId: String
    ): SyncPushReport {
        val queue = loadOfflineQueue(context, userId)
        if (queue.isEmpty()) {
            return SyncPushReport(
                success = true,
                syncedCount = 0,
                remainingQueued = 0,
                conflicts = emptyList(),
                statusMessage = "Offline sync queue is empty; all local changes persisted in Firestore."
            )
        }
        val (report, doneIds) = defaultClient.pushOperations(rawUrl, userId, queue)
        if (doneIds.isNotEmpty()) {
            val remaining = queue.filterNot { it.opId in doneIds }
            saveOfflineQueue(context, remaining, userId)
        }
        return report
    }

    suspend fun uploadMediaFile(
        rawUrl: String,
        mediaId: String,
        mediaType: String,
        file: File,
        mimeType: String
    ): Result<MediaTransferResult> {
        if (!file.exists() || !file.isFile) {
            return Result.failure(IllegalArgumentException("Local media file does not exist."))
        }
        if (file.length() > MAX_MEDIA_SYNC_BYTES) {
            return Result.failure(IllegalArgumentException("Media file exceeds 50 MiB sync cap."))
        }
        val bytes = withContext(Dispatchers.IO) { file.readBytes() }
        return defaultClient.uploadMedia(rawUrl, mediaId, mediaType, file.name, mimeType, bytes)
    }

    suspend fun downloadMediaToFile(
        rawUrl: String,
        mediaId: String,
        expectedSha256: String?,
        destFile: File
    ): Result<MediaTransferResult> = defaultClient.downloadMedia(rawUrl, mediaId, expectedSha256, destFile)

    suspend fun deleteRemoteMedia(rawUrl: String, mediaId: String): Result<Unit> =
        defaultClient.deleteRemoteMedia(rawUrl, mediaId)

    internal fun parseConflicts(rawBody: String): List<SyncConflictItem> = runCatching {
        val json = NexusJson.parseObject(rawBody)
        val arr = json.list("conflicts") ?: return emptyList()
        buildList {
            for (cAny in arr) {
                @Suppress("UNCHECKED_CAST")
                val c = cAny as? Map<String, Any?> ?: continue
                val remotePayloadMap = c.obj("remotePayload")
                add(
                    SyncConflictItem(
                        recordType = c.str("recordType", "project"),
                        recordId = c.str("recordId", ""),
                        title = c.str("title", "Record Conflict"),
                        localVersion = c.long("localVersion", 1L),
                        remoteVersion = c.long("remoteVersion", 2L),
                        remoteUpdatedAt = c.str("remoteUpdatedAt", ""),
                        remoteSummary = c.str("remoteSummary", "Remote copy has newer edits."),
                        remoteChecksumSha256 = c.str("remoteChecksumSha256", ""),
                        remotePayloadJson = remotePayloadMap?.let { NexusJson.stringify(it) }.orEmpty()
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}
