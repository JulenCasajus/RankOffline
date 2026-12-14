package org.rankoffline.app

import android.content.Context
import android.util.Log
import java.io.File
import java.time.Instant
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Mirrors app events to Logcat and a local, bounded journal visible in Developer settings. */
internal object AppLog {
    private val inlineWhitespace = Regex("[\\r\\n\\t]+")
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "rankoffline-diagnostics").apply { isDaemon = true }
    }
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()
    @Volatile private var store: LocalAppLogStore? = null
    private var crashHandlerInstalled = false

    @Synchronized
    fun initialize(context: Context) {
        store = LocalAppLogStore(File(context.noBackupFilesDir, "diagnostics"))
        if (!crashHandlerInstalled) {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                val frames = error.stackTrace.take(3).joinToString(" | ") { it.toString() }
                runCatching { store?.append("${Instant.now()} FATAL RankOfflineCrash: " +
                    "thread=${thread.name} ${error.javaClass.simpleName} at $frames") }
                if (previous != null) previous.uncaughtException(thread, error) else throw error
            }
            crashHandlerInstalled = true
        }
        i("RankOfflineApp", "process started version=${BuildConfig.VERSION_NAME}")
    }

    fun d(tag: String, message: String, failure: Throwable? = null) = record(Log.DEBUG, tag, message, failure)
    fun i(tag: String, message: String, failure: Throwable? = null) = record(Log.INFO, tag, message, failure)
    fun w(tag: String, message: String, failure: Throwable? = null) = record(Log.WARN, tag, message, failure)
    fun e(tag: String, message: String, failure: Throwable? = null) = record(Log.ERROR, tag, message, failure)

    private fun record(priority: Int, tag: String, message: String, failure: Throwable?): Int {
        val result = runCatching {
            if (failure == null) Log.println(priority, tag, message)
            else when (priority) {
                Log.ERROR -> Log.e(tag, message, failure)
                Log.WARN -> Log.w(tag, message, failure)
                Log.INFO -> Log.i(tag, message, failure)
                else -> Log.d(tag, message, failure)
            }
        }.getOrDefault(0)
        val level = when (priority) {
            Log.ERROR -> "ERROR"
            Log.WARN -> "WARN"
            Log.INFO -> "INFO"
            else -> "DEBUG"
        }
        // Avoid exception messages: they can contain URLs, file paths or user input.
        val detail = failure?.let { error ->
            val frames = error.stackTrace.take(3).joinToString(" | ") { it.toString() }
            " [${error.javaClass.simpleName} at $frames]"
        }.orEmpty()
        val safeMessage = message.replace(inlineWhitespace, " ").take(700)
        val line = "${Instant.now()} $level $tag: $safeMessage$detail"
        writer.execute {
            runCatching { store?.append(line) }
                .onFailure { Log.w("RankOfflineApp", "Could not save diagnostic log") }
            _revision.value += 1
        }
        return result
    }

    /** Called off the main thread; queued writes are included in the snapshot. */
    fun readRecent(): List<String> = writer.submit<List<String>> {
        runCatching { store?.readRecent() ?: emptyList() }.getOrDefault(emptyList())
    }.get()
}
