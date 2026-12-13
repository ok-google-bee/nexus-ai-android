package com.example.android

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Installs a sanitized uncaught exception logger stored privately in filesDir/crash_reports/
 * with bearer tokens, email addresses, and full filesystem paths redacted.
 */
object NexusCrashHandler {
    private const val CRASH_DIR = "crash_reports"
    private const val CRASH_FILE = "latest_crash.txt"
    private const val MAX_REPORT_CHARS = 8_000

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appCtx = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val report = formatSanitizedCrashReport(
                    threadName = thread.name,
                    throwable = throwable,
                    versionName = BuildConfig.VERSION_NAME,
                    versionCode = BuildConfig.VERSION_CODE,
                    sdkInt = Build.VERSION.SDK_INT
                )
                val dir = File(appCtx.filesDir, CRASH_DIR).apply { if (!exists()) mkdirs() }
                File(dir, CRASH_FILE).writeText(report, Charsets.UTF_8)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun formatSanitizedCrashReport(
        threadName: String,
        throwable: Throwable,
        versionName: String = "1.1.0",
        versionCode: Int = 2,
        sdkInt: Int = 0
    ): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val rawTrace = sw.toString()
        val sanitized = sanitizeCrashText(rawTrace)
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return buildString {
            appendLine("NEXUS AI Sanitized Crash Report")
            appendLine("Timestamp (UTC): ${fmt.format(Date())}")
            appendLine("App Version: $versionName (Build $versionCode)")
            appendLine("Android API: $sdkInt · Thread: ${threadName.take(40)}")
            appendLine("Exception: ${throwable::class.java.name}")
            appendLine("Message: ${sanitizeCrashText(throwable.message.orEmpty())}")
            appendLine("--- Stack Trace ---")
            append(sanitized)
        }.take(MAX_REPORT_CHARS)
    }

    internal fun sanitizeCrashText(input: String): String {
        return input
            .replace(Regex("""Bearer\s+[A-Za-z0-9\-._~+/]+=*""", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
            .replace(Regex("""AIza[0-9A-Za-z\-_]{20,}"""), "[API_KEY_REDACTED]")
            .replace(Regex("""[a-zA-Z0-9._%+\-]+@[a-zA-Z0-9.\-]+\.[a-zA-Z]{2,}"""), "[EMAIL_REDACTED]")
            .replace(Regex("""/(?:data|storage|sdcard|Users)/[^\s:)]+"""), "/[PATH_REDACTED]")
    }

    fun readLatestCrashReport(context: Context): String? {
        val file = File(File(context.applicationContext.filesDir, CRASH_DIR), CRASH_FILE)
        if (!file.exists()) return null
        return runCatching { file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() } }.getOrNull()
    }

    fun clearCrashReport(context: Context) {
        val file = File(File(context.applicationContext.filesDir, CRASH_DIR), CRASH_FILE)
        runCatching { if (file.exists()) file.delete() }
    }
}
