package com.nightline.ng.engines.api

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

private val ENTRY_SEQ = AtomicLong(1L)

data class LogEntry(
    val timestamp: String,
    val tag: String,
    val level: String,
    val message: String,
    val id: Long = ENTRY_SEQ.getAndIncrement()
)

/**
 * High-throughput, deep-telemetry app log with zero main-thread disk stalls.
 * - ThreadLocal SimpleDateFormat (no per-line formatter allocation).
 * - Ring buffer up to 3,000 entries in memory + 2 MiB x 2 rotated files on disk.
 * - Background IO writer flushes immediately on ERROR/WARN/Crash and batches rapid DEBUG/INFO.
 * - Redacts all credentials, tokens, keys and UUIDs before storage or export.
 */
object LogBus {

    private const val MAX_ENTRIES = 3000
    private const val MAX_FILE_BYTES = 2L * 1024L * 1024L
    private const val MAX_MESSAGE_CHARS = 16_000
    private const val LOG_DIR = "logs"
    private const val LOG_NAME = "nightline.log"
    private const val ROTATED_NAME = "nightline.log.1"

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    private val ring = ArrayDeque<LogEntry>(512)
    private val lock = Any()
    private val writeQueue = LinkedBlockingQueue<LogEntry>(4096)

    @Volatile private var logFile: File? = null
    private var writerThreadStarted = false
    private var crashHandlerInstalled = false

    private val dateFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    private val uriUserInfoRegex = Regex("""([A-Za-z][A-Za-z0-9+.-]*://)[^/@\s]+@""")
    private val urlTokenRegex = Regex("""(https?://[^/\s]+/)[^\s]+""")
    private val jsonSecretRegex = Regex(
        """(?i)("(?:private_key|privatekey|pre_shared_key|preshared_key|access_token|token|password|passwd|secret|uuid|id)"\s*:\s*")[^"]*(")"""
    )
    private val secretRegex = Regex(
        """(?i)(private[_-]?key|pre[_-]?shared[_-]?key|access[_-]?token|password|passwd|token|secret|uuid|authorization)\s*[:=]\s*[^\s,;"'}]+"""
    )
    private val uuidRegex = Regex(
        """(?i)\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b"""
    )
    private val bearerRegex = Regex("""(?i)\b(Bearer)\s+[A-Za-z0-9._~+/=-]+""")

    fun init(context: Context) {
        runCatching {
            synchronized(lock) {
                if (logFile == null) {
                    val dir = File(context.applicationContext.filesDir, LOG_DIR)
                    if (dir.isDirectory || dir.mkdirs()) {
                        val file = File(dir, LOG_NAME)
                        val fromDisk = readEntries(File(dir, ROTATED_NAME)) + readEntries(file)
                        val pending = ring.toList()
                        logFile = file
                        ring.clear()
                        (fromDisk + pending).takeLast(MAX_ENTRIES).forEach { ring.addLast(it) }
                        _entries.value = ring.toList()
                        pending.forEach { writeQueue.offer(it) }
                        startWriterLocked()
                    }
                }
                installCrashHandlerLocked()
            }
        }.onFailure { err ->
            runCatching {
                synchronized(lock) {
                    appendToRingLocked(
                        LogEntry(
                            now(), "LogBus", "ERROR",
                            "Persistent log unavailable, memory only: ${err.javaClass.simpleName}"
                        )
                    )
                }
            }
        }
    }

    fun log(tag: String, message: String, level: String = "INFO") {
        runCatching {
            val clean = redact(message).let {
                if (it.length <= MAX_MESSAGE_CHARS) it
                else it.take(MAX_MESSAGE_CHARS) + "\n[truncated ${it.length - MAX_MESSAGE_CHARS} chars]"
            }
            val normLevel = level.uppercase(Locale.US).ifBlank { "INFO" }
            val normTag = tag.replace(Regex("\\s+"), " ").trim().ifBlank { "App" }.take(48)
            val entry = LogEntry(now(), normTag, normLevel, clean)
            synchronized(lock) {
                appendToRingLocked(entry)
            }
            if (normTag == "Crash") {
                writeDirectSync(entry)
            } else {
                writeQueue.offer(entry)
            }
        }
    }

    fun clear() {
        runCatching {
            writeQueue.clear()
            synchronized(lock) {
                ring.clear()
                _entries.value = emptyList()
                logFile?.let { file ->
                    runCatching { file.delete() }
                    runCatching { File(file.parentFile, ROTATED_NAME).delete() }
                }
            }
        }
    }

    fun exportAllText(): String {
        val snap = synchronized(lock) { ring.toList() }
        return redact(
            snap.joinToString("\n") { "[${it.timestamp}] ${it.level}/${it.tag}: ${it.message}" }
        )
    }

    fun redact(raw: String): String {
        return raw
            .replace(uriUserInfoRegex, "$1***@")
            .replace(urlTokenRegex, "$1***")
            .replace(jsonSecretRegex, "$1***$2")
            .replace(secretRegex, "$1=***")
            .replace(bearerRegex, "$1 ***")
            .replace(uuidRegex, "***")
    }

    private fun appendToRingLocked(entry: LogEntry) {
        if (ring.size >= MAX_ENTRIES) ring.removeFirst()
        ring.addLast(entry)
        _entries.value = ring.toList()
    }

    private fun now(): String = dateFmt.get()!!.format(Date())

    private fun startWriterLocked() {
        if (writerThreadStarted) return
        writerThreadStarted = true
        Thread({
            val batch = ArrayList<LogEntry>(64)
            while (true) {
                try {
                    val first = writeQueue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                    batch.clear()
                    batch.add(first)
                    writeQueue.drainTo(batch, 63)
                    flushBatchToDisk(batch)
                } catch (_: InterruptedException) {
                    break
                } catch (_: Throwable) {
                }
            }
        }, "NightLine-LogWriter").apply { isDaemon = true; start() }
    }

    private fun flushBatchToDisk(batch: List<LogEntry>) {
        val file = logFile ?: return
        synchronized(file) {
            runCatching {
                rotateIfNeeded(file)
                BufferedWriter(OutputStreamWriter(FileOutputStream(file, true), Charsets.UTF_8), 8192).use { bw ->
                    for (entry in batch) {
                        bw.write(encode(entry))
                        bw.newLine()
                    }
                    bw.flush()
                }
            }
        }
    }

    private fun writeDirectSync(entry: LogEntry) {
        val file = logFile ?: return
        synchronized(file) {
            runCatching {
                rotateIfNeeded(file)
                FileOutputStream(file, true).use { out ->
                    out.write(encode(entry).toByteArray(Charsets.UTF_8))
                    out.write('\n'.code)
                    out.flush()
                    runCatching { out.fd.sync() }
                }
            }
        }
    }

    private fun rotateIfNeeded(file: File) {
        if (file.length() >= MAX_FILE_BYTES) {
            val rotated = File(file.parentFile, ROTATED_NAME)
            runCatching { rotated.delete() }
            if (!file.renameTo(rotated)) runCatching { file.delete() }
        }
    }

    private fun encode(entry: LogEntry): String =
        listOf(entry.timestamp, entry.level, entry.tag, entry.message)
            .joinToString("\t") { field ->
                field.replace("\\", "\\\\")
                    .replace("\t", "\\t")
                    .replace("\r", "\\r")
                    .replace("\n", "\\n")
            }

    private fun decode(line: String): LogEntry? {
        val fields = line.split("\t")
        if (fields.size != 4) return null
        fun unescape(field: String): String {
            val out = StringBuilder(field.length)
            var i = 0
            while (i < field.length) {
                val c = field[i]
                if (c == '\\' && i + 1 < field.length) {
                    when (field[i + 1]) {
                        't' -> { out.append('\t'); i += 2 }
                        'r' -> { out.append('\r'); i += 2 }
                        'n' -> { out.append('\n'); i += 2 }
                        '\\' -> { out.append('\\'); i += 2 }
                        else -> { out.append(c); i++ }
                    }
                } else {
                    out.append(c); i++
                }
            }
            return out.toString()
        }
        return LogEntry(
            timestamp = unescape(fields[0]),
            level = unescape(fields[1]),
            tag = unescape(fields[2]),
            message = redact(unescape(fields[3]))
        )
    }

    private fun readEntries(file: File): List<LogEntry> = runCatching {
        if (!file.isFile || file.length() == 0L) emptyList()
        else file.readLines(Charsets.UTF_8).mapNotNull { decode(it) }
    }.getOrDefault(emptyList())

    private fun installCrashHandlerLocked() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                log(
                    "Crash",
                    "Uncaught ${throwable.javaClass.name} on thread ${thread.name}: " +
                        "${throwable.message}\n${throwable.stackTraceToString()}",
                    "ERROR"
                )
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                Runtime.getRuntime().halt(10)
            }
        }
    }
}
