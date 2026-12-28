package top.xjunz.automator.autostart

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import top.xjunz.automator.app.AutomatorViewModel

class AutoStarter : BroadcastReceiver() {

    private val oneShotBinderReceivedListener = object : Shizuku.OnBinderReceivedListener {
        override fun onBinderReceived() {
            AutomatorViewModel.get().run {
                runCatching {
                    app.openFileOutput("on_boot", Context.MODE_PRIVATE).bufferedWriter().use { w ->
                        w.write("binder received\n")
                        val granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                        w.write("permission granted: $granted\n")
                        w.write("is_binding: ${isBinding.value}\n")
                        w.write("is_running: ${isRunning.value}\n")
                        if (granted && isBinding.value != true && isRunning.value != true) {
                            w.write("starting service...\n")
                            toggleService()
                            isAutoStarted.postValue(true)
                        }
                    }
                }
            }
            Shizuku.removeBinderReceivedListener(this)
        }
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED || intent?.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            Shizuku.addBinderReceivedListenerSticky(oneShotBinderReceivedListener)
        }
    }
}
