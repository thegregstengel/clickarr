package net.clickarr

import android.app.Application
import android.util.Log as AndroidLog
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import java.util.concurrent.Executors
import javax.inject.Inject
import net.clickarr.core.common.Log
import net.clickarr.core.common.Redact
import net.clickarr.core.common.RollingLogFile
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

@HiltAndroidApp
class ClickarrApplication : Application(), SingletonImageLoader.Factory {
    @Inject
    lateinit var okHttp: OkHttpClient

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

    /** Share the app's OkHttp pool and cap image memory/disk caches for low-RAM TV sticks. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { okHttp }))
        }
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context, IMAGE_MEM_PERCENT)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(File(cacheDir, "image_cache").toOkioPath())
                .maxSizeBytes(IMAGE_DISK_BYTES)
                .build()
        }
        .build()

    companion object {
        private const val DIAGNOSTICS_LOG_FILE = "clickarr-diagnostics.log"
        private const val IMAGE_MEM_PERCENT = 0.18
        private const val IMAGE_DISK_BYTES = 50L * 1024L * 1024L
    }
}
