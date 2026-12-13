package com.example.android

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.R
import com.example.data.prefs.SettingsRepository
import com.example.sync.NexusSyncEngine
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

object NexusNotificationHelper {
    const val CHANNEL_ID = "nexus_tasks"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_tasks),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = context.getString(R.string.notification_channel_tasks_desc)
                }
                mgr.createNotificationChannel(ch)
            }
        }
    }

    fun notifyTaskStatus(context: Context, notificationId: Int, title: String, message: String) {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        }
    }
}

object NexusDeviceBridge {
    fun getMediaDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "nexus_media")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getCameraCaptureDir(context: Context): File {
        val dir = File(context.applicationContext.cacheDir, "camera_captures")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun isSafeMediaOrCacheFile(context: Context, file: File): Boolean {
        val canonTarget = runCatching { file.canonicalPath }.getOrNull() ?: return false
        val mediaRoot = runCatching { getMediaDir(context).canonicalPath + File.separator }.getOrNull()
        val camRoot = runCatching { getCameraCaptureDir(context).canonicalPath + File.separator }.getOrNull()
        return (mediaRoot != null && canonTarget.startsWith(mediaRoot)) ||
            (camRoot != null && canonTarget.startsWith(camRoot))
    }

    fun cleanupStaleCameraCaptures(context: Context, maxAgeMs: Long = 24L * 60L * 60L * 1000L) {
        val dir = getCameraCaptureDir(context)
        val cutoff = System.currentTimeMillis() - maxAgeMs
        dir.listFiles()?.forEach { child ->
            if (child.isFile && child.lastModified() < cutoff) {
                runCatching { child.delete() }
            }
        }
    }

    fun createCameraPhotoUri(context: Context): Pair<Uri, File> {
        val cacheDir = getCameraCaptureDir(context)
        val file = File(cacheDir, "nexus_cam_${System.currentTimeMillis()}.jpg")
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)
        return uri to file
    }

    fun saveBitmapToPrivateLibrary(context: Context, bitmap: Bitmap, prefix: String = "nexus_img"): File {
        val safePrefix = prefix.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32).ifBlank { "nexus_img" }
        val file = File(getMediaDir(context), "${safePrefix}_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return file
    }

    /**
     * Reads a content URI using a bounded 8KB streaming loop to prevent OOM on oversized files.
     * Returns null if the stream exceeds [maxBytes].
     */
    fun readUriBounded(
        context: Context,
        uri: Uri,
        fallbackMime: String? = null,
        maxBytes: Long = 20L * 1024L * 1024L
    ): com.example.data.model.PendingAttachment? {
        return runCatching {
            val resolver = context.contentResolver
            val mime = resolver.getType(uri) ?: fallbackMime ?: "application/octet-stream"
            var name = "attachment"
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = cursor.getString(idx) ?: name
                }
            }
            val bytes = resolver.openInputStream(uri)?.use { stream ->
                val buffer = java.io.ByteArrayOutputStream()
                val tmp = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = stream.read(tmp)
                    if (read == -1) break
                    total += read
                    if (total > maxBytes) return@use null
                    buffer.write(tmp, 0, read)
                }
                buffer.toByteArray()
            } ?: return null
            com.example.data.model.PendingAttachment(
                id = java.util.UUID.randomUUID().toString(),
                displayName = name.take(120),
                mimeType = mime.take(120),
                sizeBytes = bytes.size.toLong(),
                bytes = bytes
            )
        }.getOrNull()
    }

    fun exportBitmapToGallery(context: Context, bitmap: Bitmap, title: String): Result<String> {
        return try {
            val fileName = title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(40) + "_${System.currentTimeMillis()}.png"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/NEXUS_AI")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return Result.failure(IllegalStateException("Unable to create MediaStore image entry."))
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Result.success("Saved to Pictures/NEXUS_AI/$fileName")
            } else {
                val saved = saveBitmapToPrivateLibrary(context, bitmap, "export")
                Result.success("Saved to app library: ${saved.name}")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun shareText(context: Context, subject: String, text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Share via NEXUS AI"))
    }

    fun shareFile(context: Context, file: File, mimeType: String, title: String) {
        if (!file.exists() || !isSafeMediaOrCacheFile(context, file)) return
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Share $title"))
    }

    fun enqueueOneTimeSync(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<NexusSyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork("nexus_manual_sync", ExistingWorkPolicy.REPLACE, req)
    }

    fun updatePeriodicSyncSchedule(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            wm.cancelUniqueWork("nexus_periodic_sync")
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val req = PeriodicWorkRequestBuilder<NexusSyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork("nexus_periodic_sync", ExistingPeriodicWorkPolicy.UPDATE, req)
    }
}

class NexusSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val settingsRepo = SettingsRepository(applicationContext)
        val prefs = settingsRepo.preferences.first()
        val userId = Firebase.auth.currentUser?.uid ?: return Result.success()
        if (prefs.crossPlatformSyncUrl.isBlank()) return Result.success()

        val readiness = NexusSyncEngine.verifyBackendReadiness(prefs.crossPlatformSyncUrl)
        if (!readiness.isEnabled) {
            return if (!readiness.healthOk && runAttemptCount < 3) Result.retry() else Result.success()
        }

        val repo = com.example.data.firestore.LabRepository(applicationContext)
        // 1. Upload pending local media blobs ONLY when opt-in cloud media sync is enabled
        if (prefs.cloudMediaSyncEnabled) {
            val localMedia = repo.getMediaItemsOnce().filter {
                it.localPath.isNotBlank() && !it.storageRef.startsWith("nexus://") &&
                    File(it.localPath).let { f -> f.exists() && NexusDeviceBridge.isSafeMediaOrCacheFile(applicationContext, f) }
            }
            for (item in localMedia.take(5)) {
                val file = File(item.localPath)
                if (!NexusDeviceBridge.isSafeMediaOrCacheFile(applicationContext, file)) continue
                NexusSyncEngine.uploadMediaFile(
                    rawUrl = prefs.crossPlatformSyncUrl,
                    mediaId = item.id,
                    mediaType = item.mediaType,
                    file = file,
                    mimeType = item.mimeType
                ).onSuccess { uploaded ->
                    repo.updateMediaItemSyncState(
                        mediaId = item.id,
                        storageRef = uploaded.storageRef,
                        syncVersion = item.syncVersion,
                        syncStatus = "synced"
                    )
                }
            }
        }

        // 2. Push queued operations
        val pushReport = NexusSyncEngine.pushQueuedOperations(
            context = applicationContext,
            rawUrl = prefs.crossPlatformSyncUrl,
            userId = userId
        )

        // 3. Pull updates across pages and hydrate Firestore
        val pullReport = NexusSyncEngine.pullRecordsPaginated(
            rawUrl = prefs.crossPlatformSyncUrl,
            sinceIso = prefs.lastSyncWatermarkIso.ifBlank { null }
        )
        if (pullReport.success) {
            if (pullReport.records.isNotEmpty()) {
                repo.applyPulledSyncRecords(pullReport.records)
            }
            if (pullReport.serverWatermarkIso.isNotBlank()) {
                settingsRepo.setLastSyncWatermarkIso(pullReport.serverWatermarkIso)
            }
        }

        if (prefs.notificationsEnabled) {
            NexusNotificationHelper.notifyTaskStatus(
                context = applicationContext,
                notificationId = 4001,
                title = "NEXUS Background Sync",
                message = "${pushReport.statusMessage} ${pullReport.statusMessage}"
            )
        }
        return if (!pushReport.success && pushReport.conflicts.isEmpty() && runAttemptCount < 3) {
            Result.retry()
        } else {
            Result.success()
        }
    }
}
