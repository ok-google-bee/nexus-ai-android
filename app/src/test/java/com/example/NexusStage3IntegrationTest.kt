package com.example

import com.example.data.model.IntegrationCheckStatus
import com.example.data.model.OfflineSyncOp
import com.example.sync.NexusJson
import com.example.sync.NexusJson.bool
import com.example.sync.NexusJson.int
import com.example.sync.NexusJson.list
import com.example.sync.NexusJson.long
import com.example.sync.NexusJson.obj
import com.example.sync.NexusJson.optStrOrNull
import com.example.sync.NexusJson.str
import com.example.sync.NexusStage3IntegrationRunner
import com.example.sync.NexusSyncClient
import com.example.sync.NexusSyncEngine
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class NexusStage3IntegrationTest {

    private lateinit var tempDir: File
    private lateinit var server: Stage3ReferenceServer
    private lateinit var baseUrl: String

    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("nexus_stage3_test").toFile()
        server = Stage3ReferenceServer(validToken = "valid-firebase-id-token", testUid = "uid_android_tester")
        server.start()
        baseUrl = server.baseUrl
    }

    @After
    fun tearDown() {
        server.stop()
        tempDir.deleteRecursively()
    }

    @Test
    fun readinessGate_neverFabricatesSuccessWhenUnconfiguredOrUnauthenticatedOrUnreachable() = runTest {
        val queueFile = File(tempDir, "queue.json")
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }

        // 1. Unconfigured URL
        val noUrlClient = NexusSyncClient(okHttp, { "valid-firebase-id-token" }, strictHttpsAndSsrf = false)
        val noUrlReport = noUrlClient.verifyBackendReadiness("")
        assertFalse(noUrlReport.configured)
        assertFalse(noUrlReport.isEnabled)
        assertTrue(noUrlReport.missingConfigurations.isNotEmpty())

        // Suite run on unconfigured URL must block checks 1..8 while verifying local offline queue (9)
        val (suiteReadiness, suiteChecks) = NexusStage3IntegrationRunner.runLiveSuiteWithFiles(
            rawUrl = "",
            userId = "uid_android_tester",
            client = noUrlClient,
            queueFile = queueFile,
            cacheDir = cacheDir,
            onProgress = { _, _ -> }
        )
        assertFalse(suiteReadiness.isEnabled)
        assertEquals(9, suiteChecks.size)
        assertTrue(suiteChecks.subList(0, 8).all { it.status == IntegrationCheckStatus.BLOCKED || it.status == IntegrationCheckStatus.FAILED })
        assertEquals(IntegrationCheckStatus.PASSED, suiteChecks[8].status)

        // 2. Unreachable port
        val closedPort = ServerSocket(0).use { it.localPort }
        val unreachableReport = noUrlClient.verifyBackendReadiness("http://127.0.0.1:$closedPort")
        assertTrue(unreachableReport.configured)
        assertFalse(unreachableReport.healthOk)
        assertFalse(unreachableReport.isEnabled)

        // 3. Healthy server, missing auth token
        val noAuthClient = NexusSyncClient(okHttp, { null }, strictHttpsAndSsrf = false)
        val noAuthReport = noAuthClient.verifyBackendReadiness(baseUrl)
        assertTrue(noAuthReport.healthOk)
        assertFalse(noAuthReport.authOk)
        assertFalse(noAuthReport.isEnabled)
        assertTrue(noAuthReport.missingConfigurations.any { it.contains("Google", ignoreCase = true) })

        // 4. Healthy server, rejected Firebase ID token
        val badAuthClient = NexusSyncClient(okHttp, { "invalid-token" }, strictHttpsAndSsrf = false)
        val badAuthReport = badAuthClient.verifyBackendReadiness(baseUrl)
        assertTrue(badAuthReport.healthOk)
        assertFalse(badAuthReport.authOk)
        assertFalse(badAuthReport.isEnabled)
        assertTrue(badAuthReport.missingConfigurations.any { it.contains("rejected", ignoreCase = true) })
    }

    @Test
    fun fullStage3IntegrationSuite_passesAllNineChecksEndToEnd() = runTest {
        val queueFile = File(tempDir, "nexus_offline_queue.json")
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val client = NexusSyncClient(okHttp, { "valid-firebase-id-token" }, strictHttpsAndSsrf = false)

        val (readiness, results) = NexusStage3IntegrationRunner.runLiveSuiteWithFiles(
            rawUrl = baseUrl,
            userId = "uid_android_tester",
            client = client,
            queueFile = queueFile,
            cacheDir = cacheDir,
            onProgress = { _, _ -> }
        )

        assertTrue("Expected readiness.isEnabled=true, got: ${readiness.statusMessage}", readiness.isEnabled)
        assertEquals(9, results.size)
        for (check in results) {
            assertEquals(
                "Expected PASSED for ${check.name}, got ${check.status}: ${check.details} / ${check.missingConfig}",
                IntegrationCheckStatus.PASSED,
                check.status
            )
        }
        // Verify server saw idempotent retry duplicate, media transfer + cleanup, and conflict check
        assertTrue(server.idempotentHits.get() >= 3)
        assertTrue(server.mediaBlobs.isEmpty())
    }

    @Test
    fun syncClient_refreshesExpiredTokenOn401AndRetries() = runTest {
        val refreshCalls = AtomicInteger(0)
        val refreshingClient = NexusSyncClient(
            httpClient = okHttp,
            tokenProvider = { forceRefresh ->
                if (forceRefresh) {
                    refreshCalls.incrementAndGet()
                    "valid-firebase-id-token"
                } else {
                    "expired-token"
                }
            },
            strictHttpsAndSsrf = false
        )

        val readiness = refreshingClient.verifyBackendReadiness(baseUrl)
        assertTrue(readiness.isEnabled)
        assertTrue(refreshCalls.get() >= 1)

        val op = OfflineSyncOp(
            opId = UUID.randomUUID().toString(),
            recordType = "memory",
            recordId = "mem_refresh_1",
            action = "upsert",
            version = 1L,
            updatedAtIso = NexusSyncEngine.isoNowUtc(),
            payloadJson = NexusJson.stringify(NexusJson.obj("memoryId" to "mem_refresh_1", "content" to "Token refresh check"))
        )
        val (pushRep, doneIds) = refreshingClient.pushOperations(baseUrl, "uid_android_tester", listOf(op))
        assertTrue(pushRep.success)
        assertTrue(op.opId in doneIds)

        val payloadBytes = "Hello Stage 3 Media".toByteArray(Charsets.UTF_8)
        val upRes = refreshingClient.uploadMedia(baseUrl, "med_refresh_1", "document", "note.txt", "text/plain", payloadBytes)
        assertTrue(upRes.isSuccess)
        val dlFile = File(tempDir, "downloaded_note.txt")
        val dlRes = refreshingClient.downloadMedia(baseUrl, "med_refresh_1", upRes.getOrThrow().checksumSha256, dlFile)
        assertTrue(dlRes.isSuccess)
        assertArrayEquals(payloadBytes, dlFile.readBytes())
    }

    @Test
    fun syncClient_handlesPaginatedPullAndDetectsSha256Tamper() = runTest {
        val client = NexusSyncClient(okHttp, { "valid-firebase-id-token" }, strictHttpsAndSsrf = false)
        val ops = (1..5).map { idx ->
            OfflineSyncOp(
                opId = "op_page_$idx",
                recordType = "project",
                recordId = "proj_page_$idx",
                action = "upsert",
                version = 1L,
                updatedAtIso = NexusSyncEngine.isoNowUtc(),
                payloadJson = NexusJson.stringify(
                    NexusJson.obj(
                        "projectId" to "proj_page_$idx",
                        "name" to "Paginated Project $idx"
                    )
                )
            )
        }
        val (pushRep, doneIds) = client.pushOperations(baseUrl, "uid_android_tester", ops)
        assertTrue(pushRep.success)
        assertEquals(5, doneIds.size)

        val pullRep = client.pullRecordsPaginated(
            rawUrl = baseUrl,
            sinceIso = null,
            recordTypes = listOf("project"),
            pageLimit = 2
        )
        assertTrue(pullRep.success)
        assertEquals(3, pullRep.pagesFetched)
        assertEquals(5, pullRep.records.size)
        assertTrue(pullRep.records.all { it.checksumVerified })

        // Inject server-side checksum mismatch to confirm tamper detection
        server.corruptNextPullChecksum = true
        val tamperedPull = client.pullRecordsPaginated(
            rawUrl = baseUrl,
            sinceIso = null,
            recordTypes = listOf("project"),
            pageLimit = 10
        )
        assertTrue(tamperedPull.success)
        assertTrue(tamperedPull.records.any { !it.checksumVerified })
    }

    @Test
    fun productionSyncEngine_enforcesStrictHttpsAndBlocksLocalhostOrPrivateIp() = runTest {
        val blockedUrls = listOf(
            "http://sync.nexus.example",
            "https://localhost:8443",
            "https://127.0.0.1:8443",
            "https://10.0.0.10/api",
            "https://192.168.1.10/api",
            "https://169.254.169.254/latest",
            baseUrl
        )
        for (url in blockedUrls) {
            val report = NexusSyncEngine.verifyBackendReadiness(url)
            assertFalse("Expected $url to be blocked by strict production gate", report.isEnabled)
            assertFalse("Expected $url endpointValid=false", report.endpointValid)
        }
    }

    /**
     * Stateful in-process Stage 3 Reference Backend implementing NEXUS_ECOSYSTEM_CONTRACT.md wire semantics.
     */
    private class Stage3ReferenceServer(
        private val validToken: String,
        private val testUid: String
    ) {
        private data class StoredRecord(
            val recordType: String,
            val recordId: String,
            val userId: String,
            val version: Long,
            val updatedAt: String,
            val deletedAt: String?,
            val payload: Map<String, Any?>,
            val checksumSha256: String
        )

        private data class StoredMedia(
            val mediaId: String,
            val mimeType: String,
            val expectedChecksum: String,
            var bytes: ByteArray? = null,
            var completed: Boolean = false
        )

        private lateinit var httpServer: HttpServer
        private val records = ConcurrentHashMap<String, StoredRecord>()
        private val idempotencyCache = ConcurrentHashMap<String, String>()
        val mediaBlobs = ConcurrentHashMap<String, StoredMedia>()
        val idempotentHits = AtomicInteger(0)
        @Volatile var corruptNextPullChecksum = false

        val baseUrl: String
            get() = "http://127.0.0.1:${httpServer.address.port}"

        fun start() {
            httpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
            httpServer.executor = Executors.newCachedThreadPool()
            httpServer.createContext("/") { ex -> handle(ex) }
            httpServer.start()
        }

        fun stop() {
            httpServer.stop(0)
        }

        private fun handle(ex: HttpExchange) {
            try {
                val path = ex.requestURI.path.orEmpty()
                val method = ex.requestMethod.uppercase()
                when {
                    method == "GET" && path == "/api/v1/health" -> {
                        sendJson(ex, 200, NexusJson.obj(
                            "status" to "ok",
                            "schemaVersion" to "1.0",
                            "serverTime" to NexusSyncEngine.isoNowUtc()
                        ))
                    }
                    method == "GET" && path == "/api/v1/providers" -> {
                        sendJson(ex, 200, NexusJson.obj(
                            "schemaVersion" to "1.0",
                            "registryUpdatedAt" to NexusSyncEngine.isoNowUtc(),
                            "providers" to listOf(
                                NexusJson.obj(
                                    "providerId" to "firebase_ai_logic",
                                    "requiresBilling" to false,
                                    "models" to listOf(
                                        NexusJson.obj(
                                            "modelId" to "gemini-4-hydrogen",
                                            "displayName" to "Gemini 4 Hydrogen",
                                            "tier" to "free",
                                            "requiresBlaze" to false,
                                            "contextWindowTokens" to 1_000_000,
                                            "capabilities" to listOf("streaming", "multimodal", "json")
                                        )
                                    )
                                ),
                                NexusJson.obj(
                                    "providerId" to "codex_cloud_bridge",
                                    "requiresBilling" to true,
                                    "models" to listOf(
                                        NexusJson.obj(
                                            "modelId" to "nexus-pro-reasoning",
                                            "displayName" to "NEXUS Pro Reasoning",
                                            "tier" to "blaze_required",
                                            "requiresBlaze" to true,
                                            "contextWindowTokens" to 256_000,
                                            "capabilities" to listOf("reasoning", "coding")
                                        )
                                    )
                                )
                            )
                        ))
                    }
                    method == "POST" && path == "/api/v1/sync/pull" -> {
                        if (!isAuthorized(ex)) return sendAuthError(ex)
                        handlePull(ex)
                    }
                    method == "POST" && path == "/api/v1/sync/push" -> {
                        if (!isAuthorized(ex)) return sendAuthError(ex)
                        handlePush(ex)
                    }
                    method == "POST" && path == "/api/v1/media/upload-init" -> {
                        if (!isAuthorized(ex)) return sendAuthError(ex)
                        handleMediaUploadInit(ex)
                    }
                    method == "PUT" && path.startsWith("/api/v1/media/") && path.endsWith("/blob") -> {
                        val mediaId = path.removePrefix("/api/v1/media/").removeSuffix("/blob")
                        handleMediaBlobPut(ex, mediaId)
                    }
                    method == "POST" && path.startsWith("/api/v1/media/") && path.endsWith("/complete") -> {
                        if (!isAuthorized(ex)) return sendAuthError(ex)
                        val mediaId = path.removePrefix("/api/v1/media/").removeSuffix("/complete")
                        handleMediaComplete(ex, mediaId)
                    }
                    method == "GET" && path.startsWith("/api/v1/media/") && path.endsWith("/download") -> {
                        if (!isAuthorized(ex)) return sendAuthError(ex)
                        val mediaId = path.removePrefix("/api/v1/media/").removeSuffix("/download")
                        handleMediaDownload(ex, mediaId)
                    }
                    method == "DELETE" && path.startsWith("/api/v1/media/") -> {
                        if (!isAuthorized(ex)) return sendAuthError(ex)
                        val mediaId = path.removePrefix("/api/v1/media/")
                        mediaBlobs.remove(mediaId)
                        sendJson(ex, 200, NexusJson.obj("deleted" to true, "mediaId" to mediaId))
                    }
                    else -> sendJson(ex, 404, NexusJson.obj("error" to NexusJson.obj("message" to "Unknown endpoint $method $path")))
                }
            } catch (t: Throwable) {
                sendJson(ex, 500, NexusJson.obj("error" to NexusJson.obj("message" to (t.message ?: "Internal server error"))))
            }
        }

        private fun isAuthorized(ex: HttpExchange): Boolean {
            val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
            return auth == "Bearer $validToken"
        }

        private fun sendAuthError(ex: HttpExchange) {
            sendJson(ex, 401, NexusJson.obj("error" to NexusJson.obj("code" to "UNAUTHENTICATED", "message" to "Invalid or expired Firebase ID token")))
        }

        private fun handlePull(ex: HttpExchange) {
            val body = NexusJson.parseObject(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            val types = body.list("recordTypes").orEmpty().mapNotNull { it as? String }.toSet()
            val includeDeleted = body.bool("includeDeleted", true)
            val limit = body.int("limit", 50).coerceIn(1, 200)
            val offset = body.optStrOrNull("cursor")?.toIntOrNull()?.coerceAtLeast(0) ?: 0

            val filtered = records.values
                .filter { it.userId == testUid }
                .filter { types.isEmpty() || it.recordType in types }
                .filter { includeDeleted || it.deletedAt == null }
                .sortedBy { "${it.recordType}:${it.recordId}" }

            val slice = filtered.drop(offset).take(limit)
            val hasMore = offset + slice.size < filtered.size
            val nextCursor = if (hasMore) (offset + slice.size).toString() else null

            val corruptNow = corruptNextPullChecksum
            if (corruptNow) corruptNextPullChecksum = false

            val outRecords = slice.mapIndexed { idx, rec ->
                val checksum = if (corruptNow && idx == 0) "0".repeat(64) else rec.checksumSha256
                NexusJson.obj(
                    "recordType" to rec.recordType,
                    "recordId" to rec.recordId,
                    "userId" to rec.userId,
                    "version" to rec.version,
                    "updatedAt" to rec.updatedAt,
                    "deletedAt" to rec.deletedAt,
                    "checksumSha256" to checksum,
                    "payload" to rec.payload
                )
            }

            sendJson(ex, 200, NexusJson.obj(
                "schemaVersion" to "1.0",
                "serverTime" to NexusSyncEngine.isoNowUtc(),
                "serverWatermarkIso" to NexusSyncEngine.isoNowUtc(),
                "hasMore" to hasMore,
                "nextCursor" to nextCursor,
                "records" to outRecords
            ))
        }

        private fun handlePush(ex: HttpExchange) {
            val rawBody = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val req = NexusJson.parseObject(rawBody)
            val idempKey = ex.requestHeaders.getFirst("Idempotency-Key")
                ?.takeIf { it.isNotBlank() }
                ?: req.optStrOrNull("idempotencyKey").orEmpty()

            if (idempKey.isNotBlank() && idempotencyCache.containsKey(idempKey)) {
                idempotentHits.incrementAndGet()
                val cached = NexusJson.parseObject(idempotencyCache[idempKey]!!)
                val dupOps = cached.list("applied").orEmpty()
                sendJson(ex, 200, NexusJson.obj(
                    "schemaVersion" to "1.0",
                    "serverTime" to NexusSyncEngine.isoNowUtc(),
                    "applied" to emptyList<Any>(),
                    "duplicates" to dupOps,
                    "conflicts" to emptyList<Any>(),
                    "rejected" to emptyList<Any>()
                ))
                return
            }

            val ops = req.list("operations").orEmpty()
            val applied = mutableListOf<Map<String, Any?>>()
            val conflicts = mutableListOf<Map<String, Any?>>()
            val rejected = mutableListOf<Map<String, Any?>>()

            for (opAny in ops) {
                @Suppress("UNCHECKED_CAST")
                val op = opAny as? Map<String, Any?> ?: continue
                val opId = op.str("opId")
                val recordType = op.str("recordType")
                val recordId = op.str("recordId")
                val action = op.str("action", "upsert")
                val baseVersion = op.long("baseVersion", 1L)
                val payload = op.obj("payload").orEmpty()
                val expectedSha = op.str("checksumSha256")
                val computedSha = NexusSyncEngine.sha256Hex(NexusJson.stringify(payload))

                if (expectedSha.isNotBlank() && expectedSha != computedSha) {
                    rejected.add(NexusJson.obj("opId" to opId, "recordType" to recordType, "recordId" to recordId, "message" to "SHA-256 mismatch"))
                    continue
                }

                val key = "$recordType:$recordId"
                val existing = records[key]
                if (existing != null && action != "delete" && baseVersion < existing.version) {
                    conflicts.add(NexusJson.obj(
                        "recordType" to recordType,
                        "recordId" to recordId,
                        "title" to payload.str("name", payload.str("title", recordId)),
                        "localVersion" to baseVersion,
                        "remoteVersion" to existing.version,
                        "remoteUpdatedAt" to existing.updatedAt,
                        "remoteSummary" to "Server version is v${existing.version}",
                        "remoteChecksumSha256" to existing.checksumSha256,
                        "remotePayload" to existing.payload
                    ))
                    continue
                }

                val newVersion = (existing?.version ?: 0L) + 1L
                val now = NexusSyncEngine.isoNowUtc()
                val deletedAt = if (action == "delete") payload.optStrOrNull("deletedAt") ?: now else null
                records[key] = StoredRecord(
                    recordType = recordType,
                    recordId = recordId,
                    userId = testUid,
                    version = newVersion,
                    updatedAt = now,
                    deletedAt = deletedAt,
                    payload = payload,
                    checksumSha256 = computedSha
                )
                applied.add(NexusJson.obj("opId" to opId, "recordType" to recordType, "recordId" to recordId, "newVersion" to newVersion))
            }

            val respMap = NexusJson.obj(
                "schemaVersion" to "1.0",
                "serverTime" to NexusSyncEngine.isoNowUtc(),
                "applied" to applied,
                "duplicates" to emptyList<Any>(),
                "conflicts" to conflicts,
                "rejected" to rejected
            )
            if (idempKey.isNotBlank() && conflicts.isEmpty() && rejected.isEmpty()) {
                idempotencyCache[idempKey] = NexusJson.stringify(respMap)
            }
            val code = if (conflicts.isNotEmpty()) 409 else 200
            sendJson(ex, code, respMap)
        }

        private fun handleMediaUploadInit(ex: HttpExchange) {
            val req = NexusJson.parseObject(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            val mediaId = req.str("mediaId")
            val mimeType = req.str("mimeType", "application/octet-stream")
            val fileName = req.str("fileName", "blob.bin")
            val checksum = req.str("checksumSha256")
            mediaBlobs[mediaId] = StoredMedia(mediaId, mimeType, checksum)
            sendJson(ex, 200, NexusJson.obj(
                "mediaId" to mediaId,
                "storageRef" to "nexus://media/$testUid/$mediaId/$fileName",
                "alreadyExists" to false,
                "uploadMethod" to "PUT",
                "uploadUrl" to "/api/v1/media/$mediaId/blob"
            ))
        }

        private fun handleMediaBlobPut(ex: HttpExchange, mediaId: String) {
            val stored = mediaBlobs[mediaId] ?: return sendJson(ex, 404, NexusJson.obj("error" to NexusJson.obj("message" to "Media init not found")))
            val bytes = ex.requestBody.readBytes()
            val headerSha = ex.requestHeaders.getFirst("X-Nexus-Checksum-Sha256").orEmpty()
            val actualSha = NexusSyncEngine.sha256Hex(bytes)
            if (headerSha.isNotBlank() && headerSha != actualSha) {
                return sendJson(ex, 400, NexusJson.obj("error" to NexusJson.obj("message" to "Blob SHA-256 mismatch")))
            }
            stored.bytes = bytes
            sendJson(ex, 200, NexusJson.obj("ok" to true, "sizeBytes" to bytes.size))
        }

        private fun handleMediaComplete(ex: HttpExchange, mediaId: String) {
            val stored = mediaBlobs[mediaId] ?: return sendJson(ex, 404, NexusJson.obj("error" to NexusJson.obj("message" to "Media not found")))
            val bytes = stored.bytes ?: return sendJson(ex, 400, NexusJson.obj("error" to NexusJson.obj("message" to "Blob not uploaded")))
            if (NexusSyncEngine.sha256Hex(bytes) != stored.expectedChecksum) {
                return sendJson(ex, 400, NexusJson.obj("error" to NexusJson.obj("message" to "Checksum verification failed on complete")))
            }
            stored.completed = true
            sendJson(ex, 200, NexusJson.obj(
                "mediaId" to mediaId,
                "storageRef" to "nexus://media/$testUid/$mediaId",
                "checksumSha256" to stored.expectedChecksum
            ))
        }

        private fun handleMediaDownload(ex: HttpExchange, mediaId: String) {
            val stored = mediaBlobs[mediaId]
            val bytes = stored?.bytes
            if (stored == null || !stored.completed || bytes == null) {
                return sendJson(ex, 404, NexusJson.obj("error" to NexusJson.obj("message" to "Media not found")))
            }
            ex.responseHeaders.add("Content-Type", stored.mimeType)
            ex.responseHeaders.add("ETag", "\"${stored.expectedChecksum}\"")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }

        private fun sendJson(ex: HttpExchange, status: Int, payload: Map<String, Any?>) {
            val bytes = NexusJson.stringify(payload).toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
    }
}
