package top.xjunz.automator.stats

import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import top.xjunz.automator.R
import top.xjunz.automator.app.AutomatorApp
import top.xjunz.automator.app.ConfigStore
import top.xjunz.automator.databinding.FragmentDetailBinding
import top.xjunz.automator.engine.SkipConfig
import top.xjunz.automator.model.Record
import top.xjunz.automator.stats.model.RecordWrapper
import top.xjunz.automator.util.formatTime
import top.xjunz.automator.util.setVisible

class DetailFragment : DialogFragment() {
    private lateinit var binding: FragmentDetailBinding
    private val vm by lazy {
        ViewModelProvider(requireActivity())[DetailViewModel::class.java]
    }
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    class DetailViewModel : ViewModel() {
        lateinit var record: Record
        lateinit var wrapper: RecordWrapper
        var appIcon: Drawable? = null
        lateinit var appName: CharSequence
        fun setRecordWrapper(wrapper: RecordWrapper) {
            this.wrapper = wrapper
            this.record = wrapper.source
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, R.style.Base_Dialog)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        binding = FragmentDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initViews()
        handler.postDelayed({ initDummyFrame() }, 200)
    }

    private fun modeLabel(mode: Int): String = when (mode) {
        SkipConfig.MODE_WHITELIST_DISABLE -> getString(R.string.app_mode_whitelist)
        SkipConfig.MODE_ALWAYS_ACTIVE -> getString(R.string.app_mode_always)
        else -> getString(R.string.app_mode_default)
    }

    private fun initViews() {
        binding.apply {
            tvAppName.text = vm.appName
            vm.appIcon?.let { ivAppIcon.setImageDrawable(it) }
            tvPkgName.text = vm.record.pkgName
            if (vm.record.firstTimestamp > 0) {
                tvStartTime.text = getString(R.string.format_first_time, formatTime(vm.record.firstTimestamp))
            } else {
                tvStartTime.setVisible(false)
            }
            if (vm.record.latestTimestamp > 0) {
                tvEndTime.text = getString(R.string.format_latest_time, formatTime(vm.record.latestTimestamp))
                if (vm.record.firstTimestamp > 0) {
                    tvDuration.text = vm.wrapper.getFormattedDuration()
                    tvAveCount.text = getString(R.string.format_count_per_day, vm.wrapper.getFrequencyPerDay())
                } else {
                    tvAveCount.setVisible(false)
                    tvDuration.setVisible(false)
                }
            } else {
                tvEndTime.setVisible(false)
                tvAveCount.setVisible(false)
            }
            tvCount.text = getString(R.string.format_total_count, vm.record.count)

            // One-tap per-app mode / whitelist switcher
            val currentMode = ConfigStore.getAppMode(vm.record.pkgName)
            btnAppMode.text = modeLabel(currentMode)
            btnAppMode.setOnClickListener {
                val options = arrayOf(
                    getString(R.string.app_mode_default),
                    getString(R.string.app_mode_whitelist),
                    getString(R.string.app_mode_always)
                )
                val modes = intArrayOf(
                    SkipConfig.MODE_DEFAULT,
                    SkipConfig.MODE_WHITELIST_DISABLE,
                    SkipConfig.MODE_ALWAYS_ACTIVE
                )
                val checked = modes.indexOf(ConfigStore.getAppMode(vm.record.pkgName)).coerceAtLeast(0)
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.app_mode_title)
                    .setSingleChoiceItems(options, checked) { dialog, which ->
                        val chosen = modes[which]
                        ConfigStore.setAppMode(vm.record.pkgName, chosen)
                        btnAppMode.text = modeLabel(chosen)
                        Toast.makeText(requireContext(), "已切换：${options[which]}", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                    .show()
            }
        }
    }

    private fun initDummyFrame() {
        if (!isAdded) return
        val rect = vm.record.portraitBounds ?: vm.record.landscapeBounds ?: return
        binding.run {
            val dummyCloseupShrinkRatio = 3 / 4f
            dummyFrameCloseup.apply {
                visibility = View.VISIBLE
                layoutParams = layoutParams.apply {
                    height = (AutomatorApp.getScreenHeight() / 4f).toInt()
                }
                post {
                    if (!isAdded) return@post
                    dummyTargetCloseup.apply {
                        visibility = View.VISIBLE
                        width = (rect.width() * dummyCloseupShrinkRatio).toInt()
                        height = (rect.height() * dummyCloseupShrinkRatio).toInt()
                        text = vm.record.text
                        startCountDown()
                        if (rect.centerY() < AutomatorApp.getScreenHeight() / 2) {
                            dummyFrameCloseup.setBackgroundResource(R.drawable.bg_frame_closeup_top)
                            x = (dummyFrameCloseup.width - rect.width() * dummyCloseupShrinkRatio -
                                    (AutomatorApp.getScreenWidth() - rect.right) * dummyCloseupShrinkRatio)
                            y = rect.top.toFloat() * dummyCloseupShrinkRatio
                        } else {
                            dummyFrameCloseup.setBackgroundResource(R.drawable.bg_frame_closeup_bottom)
                            x = dummyFrameCloseup.width - rect.width() * dummyCloseupShrinkRatio -
                                    (AutomatorApp.getScreenWidth() - rect.right) * dummyCloseupShrinkRatio
                            y = dummyFrameCloseup.height - rect.height() * dummyCloseupShrinkRatio -
                                    (AutomatorApp.getScreenHeight() - rect.bottom) * dummyCloseupShrinkRatio
                        }
                    }
                }
            }
        }
    }

    private var countDownRunnable: Runnable? = null
    private fun startCountDown() {
        vm.record.text?.run {
            var countdown = -1
            var index = -1
            forEachIndexed { i, char ->
                if (char in '0'..'9') {
                    index = i
                    countdown = char.digitToInt()
                    return@forEachIndexed
                }
            }
            if (countdown < 0) return
            val initialCountDown = countdown
            countDownRunnable = object : Runnable {
                override fun run() {
                    if (!isAdded) return
                    countdown -= 1
                    if (countdown <= 0) countdown = initialCountDown
                    binding.dummyTargetCloseup.text = replaceRange(index, index + 1, countdown.toString())
                    handler.postDelayed(this, 1000)
                }
            }
            handler.postDelayed(countDownRunnable!!, 1000)
        }
    }

    override fun onDestroyView() {
        countDownRunnable?.let { handler.removeCallbacks(it) }
        super.onDestroyView()
    }
}
