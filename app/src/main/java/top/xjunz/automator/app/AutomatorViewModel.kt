package top.xjunz.automator.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider.MANAGER_APPLICATION_ID
import top.xjunz.automator.AutomatorConnection
import top.xjunz.automator.BuildConfig
import top.xjunz.automator.IAutomatorConnection
import top.xjunz.automator.OnCheckResultListener
import top.xjunz.automator.model.Record
import top.xjunz.automator.service.AutomatorTileService
import top.xjunz.automator.service.FallbackAccessibilityService
import java.io.FileInputStream
import java.util.concurrent.TimeoutException

/**
 * Application-scoped ViewModel managing Shizuku UserService (with coroutines, Shizuku v13 peekUserService)
 * and unifying status/diagnostics with [FallbackAccessibilityService].
 */
class AutomatorViewModel(val app: Application) : AndroidViewModel(app) {
    private val tag = "Automator"
    var initialized = false

    fun init() {
        if (initialized) return
        initialized = true
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        runCatching {
            app.registerReceiver(screenOnReceiver, IntentFilter(Intent.ACTION_SCREEN_ON))
        }
        readSkippingCount()
    }

    companion object {
        const val BINDING_SERVICE_TIMEOUT_MILLS = 5000L
        private const val SERVICE_TAG = "automator_v2"
        fun get(): AutomatorViewModel {
            return ViewModelProvider(
                AutomatorApp.me,
                ViewModelProvider.AndroidViewModelFactory.getInstance(AutomatorApp.me)
            )[AutomatorViewModel::class.java]
        }
    }

    val isGranted = MutableLiveData(false)
    val isRunning = MutableLiveData(false)
    val isBinding = MutableLiveData(false)
    val isAvailable = MutableLiveData(false)
    val isInstalled = MutableLiveData(false)
    val isAutoStarted = MutableLiveData<Boolean?>()
    val error = MutableLiveData<Throwable?>()
    val skippingTimes = MutableLiveData(0)

    var serviceStartTimestamp = -1L

    private var pfds = arrayOfNulls<ParcelFileDescriptor>(3)
    private var pendingBindDeferred: CompletableDeferred<Boolean>? = null
    private var automatorService: IAutomatorConnection? = null

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON) {
                whenServiceIsAlive { notifyScreenOn() }
            }
        }
    }

    fun isAnyBackendRunning(): Boolean {
        return isRunning.value == true || FallbackAccessibilityService.instance != null
    }

    fun getEffectiveStartTimestamp(): Long {
        if (isRunning.value == true && serviceStartTimestamp > 0) return serviceStartTimestamp
        if (FallbackAccessibilityService.instance != null) return FallbackAccessibilityService.startTimestamp
        return -1L
    }

    fun syncShizukuInstallationState() {
        isInstalled.value = runCatching {
            app.packageManager.getApplicationInfo(MANAGER_APPLICATION_ID, 0)
        }.isSuccess
    }

    private val userServiceStandaloneProcessArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, AutomatorConnection::class.java.name))
            .daemon(true)
            .tag(SERVICE_TAG)
            .processNameSuffix("service")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val deathRecipient: IBinder.DeathRecipient by lazy {
        IBinder.DeathRecipient {
            Log.i(tag, "Remote service binder died")
            automatorService = null
            isRunning.postValue(false)
            AutomatorTileService.requestTileUpdate(app)
            runCatching {
                Shizuku.unbindUserService(userServiceStandaloneProcessArgs, userServiceConnection, false)
            }
        }
    }

    private val userServiceConnection by lazy {
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                var success = false
                if (binder != null && binder.pingBinder()) {
                    val service = IAutomatorConnection.Stub.asInterface(binder)
                    automatorService = service
                    try {
                        Log.i(tag, service.sayHello())
                        val initErr = service.lastError
                        if (!initErr.isNullOrBlank()) {
                            error.postValue(IllegalStateException(initErr))
                            runCatching {
                                Shizuku.unbindUserService(userServiceStandaloneProcessArgs, this, true)
                            }
                            automatorService = null
                        } else {
                            binder.linkToDeath(deathRecipient, 0)
                            service.updateConfig(ConfigStore.load().toJson())
                            if (!service.isMonitoring) {
                                service.setBasicEnvInfo(AutomatorApp.getBasicEnvInfo())
                                initFileDescriptors()
                                service.setFileDescriptors(pfds)
                                service.startMonitoring()
                                Log.i(tag, "Monitoring started successfully")
                            }
                            skippingTimes.postValue(service.skippingCount)
                            serviceStartTimestamp = service.startTimestamp
                            isRunning.postValue(true)
                            AutomatorTileService.requestTileUpdate(app)
                            success = true
                        }
                    } catch (t: Throwable) {
                        t.printStackTrace()
                        error.postValue(t)
                        automatorService = null
                    }
                }
                isBinding.postValue(false)
                pendingBindDeferred?.complete(success)
                pendingBindDeferred = null
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                automatorService = null
                isRunning.postValue(false)
                AutomatorTileService.requestTileUpdate(app)
            }
        }
    }

    /**
     * Shizuku v13+: peek existing UserService without spawning legacy `ps`/`kill` shell processes.
     */
    fun peekExistingService() = viewModelScope.launch {
        if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return@launch
        isBinding.value = true
        val aliveVersion = withContext(Dispatchers.IO) {
            runCatching {
                Shizuku.peekUserService(userServiceStandaloneProcessArgs, userServiceConnection)
            }.getOrDefault(-1)
        }
        if (aliveVersion >= 0) {
            bindServiceInternal(silent = true)
        } else {
            isRunning.value = false
            isBinding.value = false
        }
    }

    fun bindService() = viewModelScope.launch {
        bindServiceInternal(silent = false)
    }

    private suspend fun bindServiceInternal(silent: Boolean) {
        isBinding.value = true
        val deferred = CompletableDeferred<Boolean>()
        pendingBindDeferred = deferred
        try {
            Shizuku.bindUserService(userServiceStandaloneProcessArgs, userServiceConnection)
            val ok = withTimeout(BINDING_SERVICE_TIMEOUT_MILLS) {
                deferred.await()
            }
            if (!ok && !silent && error.value == null) {
                error.value = IllegalStateException("未能连接到远程服务，请检查 Shizuku 状态")
            }
        } catch (e: TimeoutCancellationException) {
            pendingBindDeferred = null
            isBinding.value = false
            if (!silent) {
                error.value = TimeoutException("连接远程服务超时（${BINDING_SERVICE_TIMEOUT_MILLS}ms）")
            }
        } catch (t: Throwable) {
            pendingBindDeferred = null
            isBinding.value = false
            if (!silent) {
                error.value = t
            }
        }
    }

    fun toggleService() {
        if (isRunning.value == true) {
            whenServiceIsAlive { flushData() }
            runCatching {
                Shizuku.unbindUserService(userServiceStandaloneProcessArgs, userServiceConnection, true)
            }
            automatorService = null
            isRunning.value = false
            AutomatorTileService.requestTileUpdate(app)
        } else {
            bindService()
        }
    }

    fun readSkippingCount() = viewModelScope.launch {
        val times = withContext(Dispatchers.IO) {
            val file = app.getFileStreamPath(COUNT_FILE_NAME)
            if (file.exists()) {
                runCatching {
                    FileInputStream(file).bufferedReader().useLines {
                        it.firstOrNull()?.toIntOrNull() ?: 0
                    }
                }.getOrDefault(0)
            } else 0
        }
        skippingTimes.value = times
    }

    private fun initFileDescriptors() {
        val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
        pfds[0] = ParcelFileDescriptor.open(app.getFileStreamPath(COUNT_FILE_NAME), mode)
        pfds[1] = ParcelFileDescriptor.open(app.getFileStreamPath(LOG_FILE_NAME), mode)
        pfds[2] = ParcelFileDescriptor.open(app.getFileStreamPath(RECORD_FILE_NAME), mode)
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        isAvailable.postValue(true)
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        isGranted.postValue(granted)
        if (granted) {
            peekExistingService()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        isAvailable.postValue(false)
        isRunning.postValue(false)
        automatorService = null
        AutomatorTileService.requestTileUpdate(app)
    }

    fun isServiceAlive(): Boolean {
        return (automatorService?.asBinder()?.pingBinder() == true) ||
                FallbackAccessibilityService.instance != null
    }

    private inline fun whenServiceIsAlive(block: IAutomatorConnection.() -> Unit) {
        val svc = automatorService ?: return
        if (svc.asBinder().pingBinder()) {
            try {
                block(svc)
            } catch (t: Throwable) {
                error.postValue(t)
            }
        }
    }

    fun pushConfigToRemote(configJson: String) = whenServiceIsAlive {
        updateConfig(configJson)
    }

    fun dumpLog() = whenServiceIsAlive {
        flushData()
        persistLog()
    }

    fun launchStandaloneCheck(listener: OnCheckResultListener) {
        if (automatorService?.asBinder()?.pingBinder() == true) {
            whenServiceIsAlive { standaloneCheck(listener) }
        } else {
            FallbackAccessibilityService.instance?.performStandaloneCheck(listener)
        }
    }

    fun updateSkippingCount() {
        if (automatorService?.asBinder()?.pingBinder() == true) {
            whenServiceIsAlive {
                skippingTimes.postValue(skippingCount)
            }
        } else {
            readSkippingCount()
        }
    }

    fun updateGranted() {
        if (Shizuku.pingBinder()) {
            isAvailable.value = true
            isGranted.value = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } else {
            isAvailable.value = false
        }
    }

    fun getRecordListFromRemote(): MutableList<Record>? {
        if (automatorService?.asBinder()?.pingBinder() == true) {
            whenServiceIsAlive {
                return records
            }
        }
        return FallbackAccessibilityService.instance?.getCurrentRecords()
    }

    fun getDiagnosticsJson(): String {
        if (automatorService?.asBinder()?.pingBinder() == true) {
            whenServiceIsAlive {
                return diagnosticsJson ?: "[]"
            }
        }
        return FallbackAccessibilityService.instance?.getCurrentDiagnosticsJson() ?: "[]"
    }
}
