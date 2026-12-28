package top.xjunz.automator

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.app.UiAutomationConnection
import android.app.UiAutomationHidden
import android.content.pm.IPackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.SEEK_SET
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import dev.rikka.tools.refine.Refine
import rikka.shizuku.SystemServiceHelper
import top.xjunz.automator.engine.SkipConfig
import top.xjunz.automator.engine.SkipEngine
import top.xjunz.automator.model.Record
import top.xjunz.automator.model.Result
import top.xjunz.automator.util.Records
import top.xjunz.automator.util.formatCurrentTime
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.LinkedList
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService implementation of [IAutomatorConnection].
 * Runs in shell/root process via Shizuku or Sui.
 */
class AutomatorConnection : IAutomatorConnection.Stub() {

    companion object {
        private const val APPLICATION_ID = "top.xjunz.automator"
        const val TAG = "automator"
        const val MAX_RECORD_COUNT: Short = 500
        private const val FLUSH_SKIP_THRESHOLD = 5
        private const val FLUSH_INTERVAL_MS = 30_000L
    }

    private var uiAutomationHidden: UiAutomationHidden? = null
    private val uiAutomation: UiAutomation? by lazy {
        uiAutomationHidden?.let { Refine.unsafeCast<UiAutomation>(it) }
    }
    private val handlerThread = HandlerThread("AutomatorHandlerThread")
    private val handler by lazy { Handler(handlerThread.looper) }

    private var serviceStartTimestamp = -1L
    private var skippingCount = 0
    private var dirtySkips = 0
    private var flushScheduled = false
    private var lastInitError: String? = null

    private var countFileDescriptor: ParcelFileDescriptor? = null
    private var logFileDescriptor: ParcelFileDescriptor? = null
    private var recordFileDescriptor: ParcelFileDescriptor? = null

    private val recordQueue = LinkedList<String>()
    private var firstCheckRecordIndex = -1
    private var records: Records? = null
    private var monitoring: Boolean = false

    private val launcherName by lazy {
        runCatching {
            IPackageManager.Stub.asInterface(SystemServiceHelper.getSystemService("package"))
                ?.getHomeActivities(arrayListOf())?.packageName
        }.getOrNull()
    }

    private val engine by lazy {
        SkipEngine(
            hostPackageName = APPLICATION_ID,
            launcherPackageProvider = { launcherName },
            onLog = { log(it) }
        )
    }

    private val clickInjector = object : SkipEngine.ClickInjector {
        override fun injectClick(rect: Rect) {
            injectFingerClickEvent(rect)
        }

        override fun postDelayed(delayMs: Long, runnable: Runnable) {
            handler.postDelayed(runnable, delayMs)
        }
    }

    private val throttledFlushRunnable = Runnable {
        flushScheduled = false
        flushDataInternal()
    }

    init {
        try {
            log("========Start Connecting========")
            log(sayHello())
            handlerThread.start()
            val hidden = UiAutomationHidden(handlerThread.looper, UiAutomationConnection())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                hidden.connect(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            } else {
                hidden.connect()
            }
            uiAutomationHidden = hidden
            log("UiAutomation connected at ${formatCurrentTime()}")
        } catch (t: Throwable) {
            lastInitError = if (t is IllegalStateException || t.message?.contains("UiAutomation", ignoreCase = true) == true) {
                "UiAutomation 已被其他应用占用（系统全局仅允许一个 UiAutomation）。请关闭冲突工具，或在主界面切换「无障碍兜底模式」。\n\n详情: ${t.message}"
            } else {
                "UiAutomation 初始化失败: ${t.message}\n${t.stackTraceToString()}"
            }
            dumpError(t)
        }

        Runtime.getRuntime().addShutdownHook(Thread {
            log("Service is shutting down at ${formatCurrentTime()}.")
            flushDataInternal()
            persistLog()
        })
    }

    private fun log(any: Any?, queued: Boolean = true) {
        val text = any?.toString() ?: "null"
        Log.i(TAG, text)
        if (queued) {
            synchronized(recordQueue) {
                recordQueue.add(text)
                if (recordQueue.size > MAX_RECORD_COUNT) {
                    if (firstCheckRecordIndex >= 0 && firstCheckRecordIndex < recordQueue.size) {
                        recordQueue.removeAt(firstCheckRecordIndex)
                    } else {
                        recordQueue.removeFirst()
                    }
                }
            }
        }
    }

    private fun dumpResult(result: Result, queued: Boolean) {
        synchronized(recordQueue) {
            if (firstCheckRecordIndex == -1) firstCheckRecordIndex = recordQueue.size
        }
        val sb = StringBuilder()
        sb.append("========Check Result========")
            .append("\ntimestamp: ${formatCurrentTime()}")
            .append("\nresult: $result")
        if (result.passed) {
            val injectType = if (result.getInjectionType() == Result.INJECTION_ACTION) "action" else "event"
            sb.append("\nskip: count=$skippingCount, injection type=$injectType")
        }
        log(sb.toString(), queued)
    }

    private fun dumpError(t: Throwable) {
        log("========Error Occurred========")
        log(t.stackTraceToString())
    }

    override fun startMonitoring() {
        val uia = uiAutomation ?: throw IllegalStateException(lastInitError ?: "UiAutomation is not connected")
        uia.serviceInfo = uia.serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                    AccessibilityEvent.TYPE_WINDOWS_CHANGED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        val checkResult = Result()
        var lastResultHash = -1

        uia.setOnAccessibilityEventListener listener@{ event ->
            try {
                val skipped = engine.processEvent(
                    event = event,
                    rootNodeProvider = { runCatching { uia.rootInActiveWindow }.getOrNull() },
                    result = checkResult,
                    injector = clickInjector
                )
                if (skipped) {
                    skippingCount++
                    records?.putResult(checkResult)
                    dirtySkips++
                    scheduleIncrementalFlush()
                }
                if (checkResult.getReason() != Result.REASON_ILLEGAL_TARGET && checkResult.getReason() != Result.REASON_NONE) {
                    if (lastResultHash != checkResult.hashCode()) {
                        dumpResult(checkResult, true)
                        lastResultHash = checkResult.hashCode()
                    }
                }
            } catch (t: Throwable) {
                checkResult.maskReason(Result.REASON_ERROR)
                dumpError(t)
            } finally {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    @Suppress("DEPRECATION")
                    runCatching { event.recycle() }
                }
            }
        }
        serviceStartTimestamp = System.currentTimeMillis()
        monitoring = true
        log("Monitoring started at ${formatCurrentTime()}")
    }

    private fun scheduleIncrementalFlush() {
        if (dirtySkips >= FLUSH_SKIP_THRESHOLD) {
            handler.removeCallbacks(throttledFlushRunnable)
            flushScheduled = false
            handler.post { flushDataInternal() }
        } else if (!flushScheduled) {
            flushScheduled = true
            handler.postDelayed(throttledFlushRunnable, FLUSH_INTERVAL_MS)
        }
    }

    @Synchronized
    private fun flushDataInternal() {
        dirtySkips = 0
        persistSkippingCount()
        persistRecords()
    }

    override fun flushData() {
        handler.post {
            flushDataInternal()
            persistLog()
        }
    }

    override fun isMonitoring() = monitoring

    override fun sayHello() = "Hello from AutomatorConnection v2! uid=${Os.geteuid()} pid=${Os.getpid()}"

    override fun getStartTimestamp() = serviceStartTimestamp

    override fun getPid() = Os.getpid()

    override fun getSkippingCount() = skippingCount

    override fun getLastError(): String? = lastInitError

    override fun updateConfig(configJson: String?) {
        engine.updateConfig(SkipConfig.fromJson(configJson))
    }

    override fun getDiagnosticsJson(): String = engine.getDiagnosticsJson()

    override fun notifyScreenOn() {
        engine.notifyScreenOn()
    }

    override fun setFileDescriptors(pfds: Array<ParcelFileDescriptor>?) {
        check(pfds != null && pfds.size == 3)
        countFileDescriptor = pfds[0]
        logFileDescriptor = pfds[1]
        recordFileDescriptor = pfds[2]
        records = Records(recordFileDescriptor!!.fileDescriptor)
        log("File descriptors received")
        try {
            FileInputStream(countFileDescriptor!!.fileDescriptor).bufferedReader().useLines {
                skippingCount = it.firstOrNull()?.toIntOrNull() ?: 0
                log("Skipping count parsed: $skippingCount")
            }
            records?.parse()?.getRecordCount()?.also { parsedCount ->
                if (skippingCount != parsedCount && parsedCount > 0) {
                    skippingCount = parsedCount
                    log("Skipping count reconciled to $parsedCount")
                }
            }
            log("Record file parsed")
        } catch (t: Throwable) {
            if (t is Records.ParseException) {
                log(t.message)
            } else {
                dumpError(t)
            }
        }
    }

    override fun setBasicEnvInfo(info: String?) = log(info)

    override fun setSkippingCount(count: Int) {
        check(count > -1)
        skippingCount = count
    }

    override fun standaloneCheck(listener: OnCheckResultListener) {
        handler.post {
            val standaloneResult = Result()
            try {
                val root = runCatching { uiAutomation?.rootInActiveWindow }.getOrNull()
                engine.standaloneCheck(root, standaloneResult)
            } catch (t: Throwable) {
                dumpError(t)
                standaloneResult.maskReason(Result.REASON_ERROR)
            } finally {
                dumpResult(standaloneResult, !standaloneResult.passed)
                runCatching { listener.onCheckResult(standaloneResult) }
            }
        }
    }

    override fun getRecords(): MutableList<Record> = records?.asList() ?: mutableListOf()

    private fun injectFingerClickEvent(rect: Rect) {
        val uia = uiAutomation ?: return
        val downTime = SystemClock.uptimeMillis()
        val downAction = MotionEvent.obtain(
            downTime, downTime, MotionEvent.ACTION_DOWN,
            rect.exactCenterX(), rect.exactCenterY(), 0
        )
        downAction.source = InputDevice.SOURCE_TOUCHSCREEN
        uia.injectInputEvent(downAction, true)
        val upAction = MotionEvent.obtain(downAction).apply { action = MotionEvent.ACTION_UP }
        uia.injectInputEvent(upAction, true)
        upAction.recycle()
        downAction.recycle()
    }

    private fun truncate(pfd: ParcelFileDescriptor) {
        try {
            Os.ftruncate(pfd.fileDescriptor, 0)
            Os.lseek(pfd.fileDescriptor, 0, SEEK_SET)
        } catch (e: ErrnoException) {
            dumpError(e)
        }
    }

    /**
     * Write content to a ParcelFileDescriptor WITHOUT closing the underlying FD so incremental flushes work.
     */
    private fun writeToPfdKeepOpen(pfd: ParcelFileDescriptor?, content: String) {
        if (pfd == null) return
        try {
            truncate(pfd)
            val writer = OutputStreamWriter(FileOutputStream(pfd.fileDescriptor), Charsets.UTF_8)
            writer.write(content)
            writer.flush()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed writing to FD", t)
        }
    }

    override fun persistLog() {
        val snapshot = synchronized(recordQueue) {
            if (recordQueue.isEmpty()) return
            recordQueue.joinToString("\n") + "\n"
        }
        writeToPfdKeepOpen(logFileDescriptor, snapshot)
    }

    private fun persistSkippingCount() {
        if (skippingCount >= 0) {
            writeToPfdKeepOpen(countFileDescriptor, skippingCount.toString())
        }
    }

    private fun persistRecords() {
        val recs = records ?: return
        if (recs.isEmpty()) return
        val sb = StringBuilder()
        recs.forEach { record ->
            sb.append(record.toString()).append('\n')
        }
        writeToPfdKeepOpen(recordFileDescriptor, sb.toString())
    }

    override fun destroy() {
        try {
            flushDataInternal()
            persistLog()
            uiAutomationHidden?.disconnect()
        } catch (t: Throwable) {
            dumpError(t)
        } finally {
            runCatching { countFileDescriptor?.close() }
            runCatching { logFileDescriptor?.close() }
            runCatching { recordFileDescriptor?.close() }
            if (handlerThread.isAlive) {
                handlerThread.quitSafely()
            }
            exitProcess(0)
        }
    }
}
