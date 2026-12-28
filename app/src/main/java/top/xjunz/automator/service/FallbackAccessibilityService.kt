package top.xjunz.automator.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import androidx.lifecycle.MutableLiveData
import top.xjunz.automator.OnCheckResultListener
import top.xjunz.automator.app.AutomatorApp
import top.xjunz.automator.app.AutomatorViewModel
import top.xjunz.automator.app.COUNT_FILE_NAME
import top.xjunz.automator.app.ConfigStore
import top.xjunz.automator.app.RECORD_FILE_NAME
import top.xjunz.automator.engine.SkipConfig
import top.xjunz.automator.engine.SkipEngine
import top.xjunz.automator.model.Record
import top.xjunz.automator.model.Result
import top.xjunz.automator.util.Records
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Optional standard AccessibilityService fallback when Shizuku is unavailable or UiAutomation is occupied.
 * Shares the exact same [SkipEngine] and [SkipConfig] as the Shizuku UserService.
 */
class FallbackAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val checkResult = Result()
    private var records: Records? = null
    private var skippingCount = 0
    private var dirtySkips = 0
    private var flushScheduled = false

    private val launcherPackage by lazy {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
    }

    private val engine by lazy {
        SkipEngine(
            hostPackageName = packageName,
            launcherPackageProvider = { launcherPackage },
            screenBoundsProvider = { Rect(0, 0, AutomatorApp.getScreenWidth(), AutomatorApp.getScreenHeight()) }
        )
    }

    private val clickInjector = object : SkipEngine.ClickInjector {
        override fun injectClick(rect: Rect) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
                    .build()
                dispatchGesture(gesture, null, null)
            }
        }

        override fun postDelayed(delayMs: Long, runnable: Runnable) {
            handler.postDelayed(runnable, delayMs)
        }
    }

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON) {
                engine.notifyScreenOn()
            }
        }
    }

    private val flushRunnable = Runnable {
        flushScheduled = false
        flushStats()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        startTimestamp = System.currentTimeMillis()
        engine.updateConfig(ConfigStore.load())
        loadStats()
        isRunningLive.postValue(true)
        AutomatorTileService.requestTileUpdate(this)
        registerReceiver(screenOnReceiver, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        // Avoid double-skipping if Shizuku service is already actively running
        if (AutomatorViewModel.get().isRunning.value == true) return
        val skipped = engine.processEvent(
            event = event,
            rootNodeProvider = { rootInActiveWindow },
            result = checkResult,
            injector = clickInjector
        )
        if (skipped) {
            skippingCount++
            records?.putResult(checkResult)
            AutomatorViewModel.get().skippingTimes.postValue(skippingCount)
            dirtySkips++
            if (dirtySkips >= 5) {
                handler.removeCallbacks(flushRunnable)
                flushScheduled = false
                flushStats()
            } else if (!flushScheduled) {
                flushScheduled = true
                handler.postDelayed(flushRunnable, 30_000L)
            }
        }
    }

    override fun onInterrupt() {
        flushStats()
    }

    override fun onDestroy() {
        flushStats()
        runCatching { unregisterReceiver(screenOnReceiver) }
        instance = null
        startTimestamp = -1L
        isRunningLive.postValue(false)
        AutomatorTileService.requestTileUpdate(this)
        super.onDestroy()
    }

    private fun loadStats() {
        runCatching {
            val countFile = getFileStreamPath(COUNT_FILE_NAME)
            if (countFile.exists()) {
                FileInputStream(countFile).bufferedReader().useLines {
                    skippingCount = it.firstOrNull()?.toIntOrNull() ?: 0
                }
            }
            val recFile = getFileStreamPath(RECORD_FILE_NAME)
            if (!recFile.exists()) recFile.createNewFile()
            FileInputStream(recFile).use { fis ->
                records = Records(fis.fd).apply {
                    runCatching { parse() }
                }
            }
            val parsed = records?.getRecordCount() ?: 0
            if (parsed > skippingCount) skippingCount = parsed
        }
    }

    private fun flushStats() {
        dirtySkips = 0
        runCatching {
            FileOutputStream(getFileStreamPath(COUNT_FILE_NAME), false).bufferedWriter().use {
                it.write(skippingCount.toString())
            }
            val recs = records ?: return
            if (!recs.isEmpty()) {
                FileOutputStream(getFileStreamPath(RECORD_FILE_NAME), false).bufferedWriter().use { w ->
                    recs.forEach { r ->
                        w.write(r.toString())
                        w.newLine()
                    }
                }
            }
        }
    }

    fun performStandaloneCheck(listener: OnCheckResultListener) {
        handler.post {
            val result = Result()
            runCatching {
                engine.standaloneCheck(rootInActiveWindow, result)
            }.onFailure {
                result.maskReason(Result.REASON_ERROR)
            }
            runCatching { listener.onCheckResult(result) }
        }
    }

    fun getCurrentRecords(): MutableList<Record> = records?.asList() ?: mutableListOf()

    fun getCurrentDiagnosticsJson(): String = engine.getDiagnosticsJson()

    companion object {
        @Volatile
        var instance: FallbackAccessibilityService? = null
            private set

        @Volatile
        var startTimestamp: Long = -1L
            private set

        val isRunningLive = MutableLiveData(false)

        fun updateConfig(config: SkipConfig) {
            instance?.engine?.updateConfig(config)
        }
    }
}
