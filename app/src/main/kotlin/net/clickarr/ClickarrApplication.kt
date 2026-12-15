package net.clickarr

import android.app.Application
import android.util.Log as AndroidLog
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import java.util.concurrent.Executors
import net.clickarr.core.common.Log
import net.clickarr.core.common.Redact
import net.clickarr.core.common.RollingLogFile

@HiltAndroidApp
class ClickarrApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Log.sink = Log.Sink { level, tag, message, throwable ->
            val priority = when (level) {
                Log.Level.VERBOSE -> AndroidLog.VERBOSE
                Log.Level.DEBUG -> AndroidLog.DEBUG
                Log.Level.INFO -> AndroidLog.INFO
                Log.Level.WARN -> AndroidLog.WARN
                Log.Level.ERROR -> AndroidLog.ERROR
            }
            val text = if (throwable == null) message else "$message\n${Redact.apply(AndroidLog.getStackTraceString(throwable))}"
            AndroidLog.println(priority, "Clickarr/$tag", text)
        }
        Log.minLevel = if (BuildConfig.DEBUG) Log.Level.VERBOSE else Log.Level.INFO
        val logFile = RollingLogFile(File(cacheDir, DIAGNOSTICS_LOG_FILE))
        val logExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "clickarr-log").apply { isDaemon = true }
        }
        logExecutor.execute {
            Log.seed(logFile.load())
            // Clean up any downloaded update APK left behind after an install or cancelled update.
            runCatching { File(cacheDir, "updates/clickarr-update.apk").delete() }
        }
        Log.entryListener = { entry -> logExecutor.execute { logFile.append(entry) } }
    }

    companion object {
        private const val DIAGNOSTICS_LOG_FILE = "clickarr-diagnostics.log"
    }
}
