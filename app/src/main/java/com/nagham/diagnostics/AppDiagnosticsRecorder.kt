package com.nagham.diagnostics

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.nagham.videoplayer.CrashLogger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Samples the live main-thread stack from a watchdog thread; it does not infer a cause from elapsed time alone. */
object AppDiagnosticsRecorder {
    private const val LOG_FILE_NAME = "diagnostics_log.txt"
    private const val POLL_MS = 90L
    private const val LOG_RATE_LIMIT_MS = 650L
    private const val MAX_LOG_BYTES = 1_048_576L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainThread = Looper.getMainLooper().thread
    private val watchdog = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "Nagham-Jank-Watchdog").apply { isDaemon = true }
    }
    private val writer = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Nagham-Diagnostics-IO").apply { isDaemon = true }
    }
    private val timestampFormatter = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }
    private val probeQueued = AtomicBoolean(false)
    private val lastJankLogAtMs = AtomicLong(0L)
    private val fileLock = Any()

    @Volatile private var appContext: Context? = null
    @Volatile private var running = false
    @Volatile private var lastMainResponseAtMs = SystemClock.uptimeMillis()
    @Volatile private var lastUserAction = "لا يوجد تفاعل مسجل"
    @Volatile private var lastUserActionAtMs = 0L
    private var monitorTask: ScheduledFuture<*>? = null

    fun recordUserAction(context: Context, action: String) {
        appContext = context.applicationContext
        lastUserAction = action.take(240)
        lastUserActionAtMs = SystemClock.uptimeMillis()
    }

    fun recordEvent(context: Context, category: String, message: String, throwable: Throwable? = null) {
        if (!com.naghambest.hd.CrashHandler.isEnabled(context)) return
        val app = context.applicationContext
        val detail = if (throwable != null) message + "\n" + throwable.stackTraceToString() else message
        runCatching {
            writer.execute {
                val timestamp = timestampFormatter.get().format(Date())
                val fingerprint = ErrorLogFingerprint.create(category, detail)
                val entry = "[$timestamp] [$category] [fp:$fingerprint] $detail\n"
                synchronized(fileLock) {
                    runCatching {
                        val file = getLogFile(app)
                        val oldEntries = if (file.exists()) ErrorLogFingerprint.splitEntries(file.readText(Charsets.UTF_8)) else emptyList()
                        val retained = oldEntries.filterNot { ErrorLogFingerprint.fromEntry(it) == fingerprint }
                        file.writeText((retained + entry.trim()).joinToString("\n") + "\n", Charsets.UTF_8)
                        if (file.length() > MAX_LOG_BYTES) {
                            val tail = file.readLines(Charsets.UTF_8).takeLast(2_000).joinToString("\n")
                            file.writeText(tail + "\n", Charsets.UTF_8)
                        }
                    }
                }
                if (throwable != null) CrashLogger.record(app, category, throwable)
                else CrashLogger.recordMessage(app, category, message)
            }
        }
    }

    @Synchronized
    fun startMainThreadJankMonitor(context: Context, thresholdMs: Long = 120L) {
        if (!com.naghambest.hd.CrashHandler.isEnabled(context)) return
        if (running) return
        appContext = context.applicationContext
        running = true
        lastMainResponseAtMs = SystemClock.uptimeMillis()
        monitorTask = watchdog.scheduleAtFixedRate({
            if (!running) return@scheduleAtFixedRate
            if (probeQueued.compareAndSet(false, true)) {
                mainHandler.post {
                    lastMainResponseAtMs = SystemClock.uptimeMillis()
                    probeQueued.set(false)
                }
            }
            val now = SystemClock.uptimeMillis()
            val stalledFor = now - lastMainResponseAtMs
            if (stalledFor < thresholdMs + POLL_MS) return@scheduleAtFixedRate
            val previous = lastJankLogAtMs.get()
            if (now - previous < LOG_RATE_LIMIT_MS || !lastJankLogAtMs.compareAndSet(previous, now)) return@scheduleAtFixedRate

            // Capture several live stacks while the main thread is stalled.
            val samples = ArrayList<Array<StackTraceElement>>(5)
            repeat(5) { index ->
                samples.add(mainThread.stackTrace)
                if (index < 4) {
                    try {
                        Thread.sleep(35L)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
            }

            val appFrames = samples.flatMap { it.asList() }.filter {
                (it.className.startsWith("com.naghambest.hd") || it.className.startsWith("com.nagham.")) &&
                    !it.className.startsWith("com.nagham.diagnostics.AppDiagnosticsRecorder")
            }

            val frameCounts = appFrames.groupingBy {
                "${it.className}.${it.methodName}(${it.fileName ?: "Unknown"}:${it.lineNumber})"
            }.eachCount()

            val rankedFrames = frameCounts.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { it.key })
                .take(35)

            val topFrame = rankedFrames.firstOrNull()?.let {
                "${it.key} [تكرر في ${it.value}/5 عينات]"
            } ?: "لم تظهر دالة من كود التطبيق في عينات Stack Trace"

            val actionAge = if (lastUserActionAtMs > 0L) now - lastUserActionAtMs else -1L
            val actionText = if (actionAge >= 0L) {
                "$lastUserAction (قبل ${actionAge}ms)"
            } else {
                lastUserAction
            }

            val sampleDetails = samples.mapIndexed { index, stack ->
                val frames = stack
                    .filterNot {
                        it.className == "android.os.MessageQueue" &&
                            it.methodName == "nativePollOnce"
                    }
                    .take(70)
                    .joinToString("\n") {
                        "  at ${it.className}.${it.methodName}(${it.fileName ?: "Unknown"}:${it.lineNumber})"
                    }

                "العينة ${index + 1}/5:\n" +
                    frames.ifBlank { "  لا توجد إطارات متاحة." }
            }.joinToString("\n\n")

            val detail = buildString {
                append("تأخر الخيط الرئيسي: ${stalledFor}ms\n")
                append("آخر تفاعل للمستخدم: $actionText\n")
                append("أكثر إطار تطبيق تكراراً: $topFrame\n")
                append("الإطارات المرتبة حسب تكرار ظهورها:\n")
                rankedFrames.forEach {
                    append("  ${it.key} — ${it.value}/5 عينات\n")
                }
                append("\nعينات Stack Trace الحية:\n")
                append(sampleDetails)
                append("\n\nتنبيه: تكرار الإطار يزيد قوة الدليل على موضع الانشغال، لكنه لا يثبت وحده السبب الجذري إذا كان الانتظار داخل Android أو Media3 أو طبقة أصلية.")
            }
            appContext?.let { recordEvent(it, "MAIN_THREAD_JANK", detail) }
        }, POLL_MS, POLL_MS, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    fun stopMainThreadJankMonitor() {
        running = false
        monitorTask?.cancel(false)
        monitorTask = null
        probeQueued.set(false)
    }

    fun getLogFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "diagnostics")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, LOG_FILE_NAME)
    }

    fun readLogs(context: Context): String = runCatching {
        val file = getLogFile(context)
        if (file.exists()) file.readText(Charsets.UTF_8) else ""
    }.getOrDefault("")

    fun deleteLogEntry(context: Context, entry: String): Boolean = synchronized(fileLock) {
        val file = getLogFile(context)
        if (!file.exists()) return@synchronized false
        val lines = file.readLines(Charsets.UTF_8)
        val entries = mutableListOf<String>()
        val current = StringBuilder()
        lines.forEach { line ->
            if (line.startsWith("[") && line.contains("] [")) {
                if (current.isNotEmpty()) entries += current.toString().trim()
                current.setLength(0)
            }
            if (current.isNotEmpty()) current.append('\n')
            current.append(line)
        }
        if (current.isNotEmpty()) entries += current.toString().trim()
        val updated = entries.filterNot { it == entry.trim() }
        if (updated.size == entries.size) false
        else { file.writeText(updated.joinToString("\n") + if (updated.isEmpty()) "" else "\n", Charsets.UTF_8); true }
    }

    fun clearLogs(context: Context) = synchronized(fileLock) {
        val file = getLogFile(context)
        runCatching { if (file.exists()) file.writeText("", Charsets.UTF_8) }
        Unit
    }
}
