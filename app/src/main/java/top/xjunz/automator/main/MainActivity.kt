package top.xjunz.automator.main

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider.MANAGER_APPLICATION_ID
import rikka.sui.Sui
import top.xjunz.automator.BuildConfig
import top.xjunz.automator.FEEDBACK_GROUP_URL
import top.xjunz.automator.R
import top.xjunz.automator.app.AutomatorViewModel
import top.xjunz.automator.app.LOG_FILE_NAME
import top.xjunz.automator.autostart.enableShizukuAutoStart
import top.xjunz.automator.autostart.isAutoStartEnabled
import top.xjunz.automator.autostart.isShizukuAutoStartEnabled
import top.xjunz.automator.autostart.setAutoStartComponentEnable
import top.xjunz.automator.databinding.ActivityMainBinding
import top.xjunz.automator.service.FallbackAccessibilityService
import top.xjunz.automator.settings.SettingsActivity
import top.xjunz.automator.stats.StatsActivity
import top.xjunz.automator.test.TestActivity
import top.xjunz.automator.util.sendMailTo
import top.xjunz.automator.util.setTooltip
import top.xjunz.automator.util.viewUrl

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val viewModel by lazy { AutomatorViewModel.get() }
    private val mainHandler by lazy { Handler(mainLooper) }
    private val logFile by lazy { getFileStreamPath(LOG_FILE_NAME) }

    companion object {
        const val SHIZUKU_PERMISSION_REQUEST_CODE = 13
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            viewModel.isGranted.value = granted
            if (granted) {
                viewModel.peekExistingService()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        applyEdgeToEdgeInsets()
        initViews()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        mainHandler.removeCallbacks(updateDurationTask)
        super.onDestroy()
    }

    private fun applyEdgeToEdgeInsets() {
        val baseScrollTop = binding.scrollView.paddingTop
        val baseScrollBottom = binding.scrollView.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.topBar.updatePadding(top = sysBars.top)
            binding.scrollView.updatePadding(
                top = baseScrollTop + sysBars.top,
                bottom = baseScrollBottom + sysBars.bottom
            )
            insets
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.data?.host == "about") {
            AboutFragment().show(supportFragmentManager, "about")
        }
    }

    private fun refreshServiceUi() {
        val shizukuAvailable = viewModel.isAvailable.value == true
        val shizukuGranted = viewModel.isGranted.value == true
        val shizukuRunning = viewModel.isRunning.value == true
        val bindingNow = viewModel.isBinding.value == true
        val fallbackRunning = FallbackAccessibilityService.instance != null
        val shizukuReady = shizukuAvailable && shizukuGranted

        binding.tvServiceStatus.setText(
            when {
                shizukuRunning -> R.string.service_is_running
                bindingNow -> R.string.service_connecting
                fallbackRunning -> R.string.service_accessibility_running
                else -> R.string.service_not_started
            }
        )

        binding.btnRun.isActivated = shizukuRunning
        binding.btnRun.isEnabled = shizukuRunning || (!bindingNow && shizukuReady)
        binding.btnRun.setText(if (shizukuRunning) R.string.stop_spaced else R.string.run_spaced)

        binding.btnActivate.isEnabled = shizukuAvailable && !shizukuGranted
        binding.btnActivate.setText(if (shizukuGranted) R.string.activated_spaced else R.string.activate_spaced)

        val installed = viewModel.isInstalled.value == true
        binding.btnShizukuAction.isActivated = installed
        binding.btnShizukuAction.setText(
            if (installed) R.string.launch_shizuku_client else R.string.install_shizuku
        )

        mainHandler.removeCallbacks(updateDurationTask)
        if (shizukuRunning || fallbackRunning) {
            mainHandler.post(updateDurationTask)
        } else {
            binding.tvCaptionStatus.setText(
                if (shizukuReady) R.string.hint_start_service else R.string.pls_activate_service
            )
        }
    }

    private val popupMenu by lazy {
        PopupMenu(this, binding.ibMenu, Gravity.NO_GRAVITY).apply {
            menuInflater.inflate(R.menu.main, menu)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    R.id.item_dump_log -> {
                        viewModel.dumpLog()
                        if (!logFile.exists()) {
                            toast(getString(R.string.no_log))
                            return@setOnMenuItemClickListener true
                        }
                        val uri = FileProvider.getUriForFile(
                            this@MainActivity,
                            "top.xjunz.automator.provider.file", logFile
                        )
                        val intent = Intent(Intent.ACTION_SEND)
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .setType("text/plain")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        startActivity(Intent.createChooser(intent, null))
                    }
                    R.id.item_auto_start -> if (it.isChecked) {
                        setAutoStartComponentEnable(false)
                    } else {
                        if (Sui.isSui()) {
                            setAutoStartComponentEnable(true)
                        } else {
                            if (isShizukuAutoStartEnabled() || enableShizukuAutoStart()) {
                                setAutoStartComponentEnable(true)
                            } else {
                                toast(getString(R.string.pls_turn_on_shizuku_auto_start))
                                launchShizukuManager()
                            }
                        }
                        it.isChecked = isAutoStartEnabled()
                    }
                    R.id.item_feedback_email -> {
                        viewModel.dumpLog()
                        val uri = if (logFile.exists()) {
                            FileProvider.getUriForFile(this@MainActivity, "top.xjunz.automator.provider.file", logFile)
                        } else null
                        sendMailTo(this@MainActivity, uri)
                    }
                    R.id.item_feedback_group -> viewUrl(this@MainActivity, FEEDBACK_GROUP_URL)
                    R.id.item_feedback_issues -> viewUrl(this@MainActivity, "https://github.com/xjunz/AutoSkip/issues")
                    R.id.item_about -> AboutFragment().show(supportFragmentManager, "about")
                }
                true
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initViews() {
        TopBarController(binding.topBar, binding.scrollView).init()
        binding.ibMenu.setTooltip(getString(R.string.more))
        binding.ibMenu.setOnClickListener {
            popupMenu.menu.findItem(R.id.item_auto_start).isChecked = isAutoStartEnabled()
            popupMenu.show()
        }
        binding.ibMenu.setOnTouchListener(popupMenu.dragToOpenListener)

        binding.tvIntroToShizuku.movementMethod = LinkMovementMethod.getInstance()
        binding.tvIntroMRestriction.movementMethod = LinkMovementMethod.getInstance()
        binding.tvCaptionMore.movementMethod = LinkMovementMethod.getInstance()

        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.M) {
            binding.rlMRestriction.isVisible = true
        }

        binding.btnRun.setOnClickListener { viewModel.toggleService() }
        binding.btnActivate.setOnClickListener { requestPermission() }
        binding.btnShizukuAction.setOnClickListener { performShizukuAction() }
        binding.cardSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.cardTest.setOnClickListener { testAvailability() }
        binding.cardStats.setOnClickListener { showRecords() }

        viewModel.apply {
            isGranted.observe(this@MainActivity) { refreshServiceUi() }
            isRunning.observe(this@MainActivity) { refreshServiceUi() }
            isAvailable.observe(this@MainActivity) { refreshServiceUi() }
            isBinding.observe(this@MainActivity) { refreshServiceUi() }
            isInstalled.observe(this@MainActivity) { refreshServiceUi() }
            skippingTimes.observe(this@MainActivity) { count ->
                val safe = count ?: 0
                binding.tvCaptionStats.text = getString(R.string.format_total_count, safe)
                binding.ivStatsArrow.isVisible = safe > 0
            }
            error.observe(this@MainActivity) {
                if (it != null) {
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle(R.string.error_occurred)
                        .setPositiveButton(android.R.string.ok, null)
                        .setMessage(it.message ?: it.stackTraceToString())
                        .show()
                    error.value = null
                }
            }
            isAutoStarted.observe(this@MainActivity) {
                if (it == true) {
                    toast(
                        if (isRunning.value == true) getString(R.string.auto_started_for_u)
                        else getString(R.string.auto_starting_for_u)
                    )
                    isAutoStarted.value = null
                }
            }
            if (!initialized) init()
        }
        FallbackAccessibilityService.isRunningLive.observe(this) { refreshServiceUi() }
    }

    override fun onResume() {
        super.onResume()
        viewModel.syncShizukuInstallationState()
        viewModel.updateGranted()
        viewModel.updateSkippingCount()
        refreshServiceUi()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private val updateDurationTask = object : Runnable {
        override fun run() {
            val startTs = viewModel.getEffectiveStartTimestamp()
            if (startTs > 0) {
                val elapsed = (System.currentTimeMillis() - startTs).coerceAtLeast(0L)
                binding.tvCaptionStatus.text = String.format(
                    getString(R.string.format_running_duration),
                    elapsed / 3_600_000, elapsed / 60_000 % 60, elapsed / 1000 % 60
                )
            }
            mainHandler.postDelayed(this, 1000)
        }
    }

    private val downloadUrl by lazy {
        val locale = resources.configuration.locales[0]
        when (locale.script) {
            "Hans" -> "https://shizuku.rikka.app/zh-hans/download/"
            "Hant" -> "https://shizuku.rikka.app/zh-hant/download/"
            else -> "https://shizuku.rikka.app/download/"
        }
    }

    private fun performShizukuAction() {
        if (viewModel.isInstalled.value == true) {
            launchShizukuManager()
        } else {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)), null))
        }
    }

    private fun launchShizukuManager() {
        packageManager.getLaunchIntentForPackage(MANAGER_APPLICATION_ID)?.let {
            startActivity(it)
        }
    }

    private fun requestPermission() {
        if (Shizuku.shouldShowRequestPermissionRationale()) {
            toast(getString(R.string.pls_grant_manually))
        } else {
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_DENIED) {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            } else {
                viewModel.isGranted.value = true
            }
        }
    }

    private fun testAvailability() {
        if (viewModel.isServiceAlive()) {
            startActivity(Intent(this, TestActivity::class.java))
        } else {
            toast(getString(R.string.pls_start_service))
        }
    }

    private fun showRecords() {
        if ((viewModel.skippingTimes.value ?: 0) > 0) {
            startActivity(Intent(this, StatsActivity::class.java))
        }
    }
}
