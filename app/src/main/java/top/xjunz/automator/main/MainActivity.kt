package top.xjunz.automator.main

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.FileProvider
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider.MANAGER_APPLICATION_ID
import top.xjunz.automator.R
import top.xjunz.automator.app.AutomatorViewModel
import top.xjunz.automator.app.LOG_FILE_NAME
import top.xjunz.automator.test.TestActivity
import top.xjunz.automator.ui.AutoSkipApp

class MainActivity : ComponentActivity() {
    private val viewModel by lazy { AutomatorViewModel.get() }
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
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        if (!viewModel.initialized) viewModel.init()

        setContent {
            AutoSkipApp(
                viewModel = viewModel,
                onRequestPermission = { requestPermission() },
                onShizukuAction = { performShizukuAction() },
                onOpenTest = { testAvailability() },
                onDumpLog = { dumpLog() },
                onOpenAccessibilitySettings = {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }.onFailure {
                        toast("无法打开系统无障碍设置")
                    }
                },
                onToast = { toast(it) }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.syncShizukuInstallationState()
        viewModel.updateGranted()
        viewModel.updateSkippingCount()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        super.onDestroy()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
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
            packageManager.getLaunchIntentForPackage(MANAGER_APPLICATION_ID)?.let {
                startActivity(it)
            }
        } else {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)), null))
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
                viewModel.peekExistingService()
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

    private fun dumpLog() {
        viewModel.dumpLog()
        if (!logFile.exists()) {
            toast(getString(R.string.no_log))
            return
        }
        val uri = FileProvider.getUriForFile(this, "top.xjunz.automator.provider.file", logFile)
        val intent = Intent(Intent.ACTION_SEND)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .setType("text/plain")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, null))
    }
}
