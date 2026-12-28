package top.xjunz.automator.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import top.xjunz.automator.app.AutomatorViewModel
import top.xjunz.automator.app.ConfigStore
import top.xjunz.automator.databinding.ActivitySettingsBinding
import top.xjunz.automator.engine.CustomRule
import top.xjunz.automator.engine.SkipConfig
import top.xjunz.automator.service.FallbackAccessibilityService

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        initActions()
        refreshSummary()
    }

    override fun onResume() {
        super.onResume()
        refreshSummary()
    }

    private fun refreshSummary() {
        val cfg = ConfigStore.load()
        binding.btnLaunchWindow.text = if (cfg.launchWindowSeconds <= 0) "不限" else "${cfg.launchWindowSeconds} 秒"
        binding.tvWindowSummary.text = if (cfg.launchWindowSeconds <= 0) {
            "全时段持续监听（可能增加常规页面误触概率）"
        } else {
            "切换应用或亮屏后 ${cfg.launchWindowSeconds} 秒内触发（防误触）"
        }
        binding.switchContentDesc.isChecked = cfg.matchContentDesc
        binding.tvRulesSummary.text = "当前已加载 ${cfg.customRules.size} 条精准规则（已启用 ${cfg.customRules.count { it.enabled }} 条）"

        val fallbackOn = FallbackAccessibilityService.instance != null
        binding.tvAccessibilityStatus.text = if (fallbackOn) {
            "无障碍兜底状态：运行中（Shizuku 运行时会自动让位避免重复点击）"
        } else {
            "无障碍兜底状态：未开启（仅在 Shizuku 不可用或 UiAutomation 冲突时需要）"
        }
    }

    private fun initActions() {
        binding.btnLaunchWindow.setOnClickListener {
            val labels = arrayOf("不限（始终监听）", "5 秒", "8 秒（推荐）", "10 秒", "15 秒")
            val values = intArrayOf(0, 5, 8, 10, 15)
            val current = ConfigStore.load().launchWindowSeconds
            val idx = values.indexOf(current).let { if (it < 0) 2 else it }
            MaterialAlertDialogBuilder(this)
                .setTitle("选择启动窗口期")
                .setSingleChoiceItems(labels, idx) { dialog, which ->
                    val cfg = ConfigStore.load()
                    ConfigStore.save(cfg.copy(launchWindowSeconds = values[which]))
                    refreshSummary()
                    dialog.dismiss()
                }
                .show()
        }

        binding.switchContentDesc.setOnCheckedChangeListener { _, isChecked ->
            val cfg = ConfigStore.load()
            if (cfg.matchContentDesc != isChecked) {
                ConfigStore.save(cfg.copy(matchContentDesc = isChecked))
            }
        }

        binding.btnEditKeywords.setOnClickListener { showKeywordsDialog() }
        binding.btnManageWhitelist.setOnClickListener { showWhitelistDialog() }
        binding.btnAddRule.setOnClickListener { showAddRuleDialog() }
        binding.btnManageRules.setOnClickListener { showManageRulesDialog() }
        binding.btnImportRules.setOnClickListener { showImportRulesDialog() }
        binding.btnExportRules.setOnClickListener { exportRulesToClipboard() }
        binding.btnOpenAccessibility.setOnClickListener {
            runCatching {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }.onFailure {
                toast("无法打开系统无障碍设置")
            }
        }
        binding.btnViewDiagnostics.setOnClickListener { showDiagnosticsDialog() }
    }

    private fun showKeywordsDialog() {
        val cfg = ConfigStore.load()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etKeywords = EditText(this).apply {
            hint = "跳过关键词（英文逗号分隔）"
            setText(cfg.keywords.joinToString(", "))
        }
        val etRegex = EditText(this).apply {
            hint = "倒计时正则（每行一条）"
            minLines = 3
            setText(cfg.regexPatterns.joinToString("\n"))
        }
        container.addView(etKeywords)
        container.addView(etRegex)

        MaterialAlertDialogBuilder(this)
            .setTitle("关键词与倒计时正则")
            .setView(container)
            .setPositiveButton("保存") { _, _ ->
                val kw = etKeywords.text.toString().split(",", "，").map { it.trim() }.filter { it.isNotEmpty() }
                val rx = etRegex.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }
                ConfigStore.save(
                    cfg.copy(
                        keywords = kw.ifEmpty { SkipConfig.DEFAULT_KEYWORDS },
                        regexPatterns = rx
                    )
                )
                toast("已保存并同步到服务")
            }
            .setNeutralButton("恢复默认") { _, _ ->
                ConfigStore.save(
                    cfg.copy(
                        keywords = SkipConfig.DEFAULT_KEYWORDS,
                        regexPatterns = SkipConfig.DEFAULT_REGEX
                    )
                )
                toast("已恢复默认关键词")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showWhitelistDialog() {
        val cfg = ConfigStore.load()
        val entries = cfg.appModes.entries.toList()
        val items = entries.map { (pkg, mode) ->
            val tag = when (mode) {
                SkipConfig.MODE_WHITELIST_DISABLE -> "[白名单禁用]"
                SkipConfig.MODE_ALWAYS_ACTIVE -> "[始终生效]"
                else -> "[默认]"
            }
            "$tag $pkg"
        }.toTypedArray()

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("应用跳过策略（点击移除）")
            .setPositiveButton("手动添加包名") { _, _ -> showAddAppModeDialog() }
            .setNegativeButton("关闭", null)

        if (items.isEmpty()) {
            builder.setMessage("暂未配置单应用策略。\n提示：你也可以在「统计数据」点击任意应用一键加入白名单。")
        } else {
            builder.setItems(items) { _, which ->
                val pkg = entries[which].key
                ConfigStore.setAppMode(pkg, SkipConfig.MODE_DEFAULT)
                toast("已恢复 $pkg 为默认策略")
            }
        }
        builder.show()
    }

    private fun showAddAppModeDialog() {
        val etPkg = EditText(this).apply {
            hint = "输入应用包名，例如 com.tencent.mm"
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            addView(etPkg)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("添加应用到白名单/始终生效")
            .setView(container)
            .setPositiveButton("加入白名单禁用") { _, _ ->
                val pkg = etPkg.text.toString().trim()
                if (pkg.isNotEmpty()) {
                    ConfigStore.setAppMode(pkg, SkipConfig.MODE_WHITELIST_DISABLE)
                    toast("已禁用 $pkg")
                }
            }
            .setNeutralButton("设为始终生效") { _, _ ->
                val pkg = etPkg.text.toString().trim()
                if (pkg.isNotEmpty()) {
                    ConfigStore.setAppMode(pkg, SkipConfig.MODE_ALWAYS_ACTIVE)
                    toast("已设为始终生效: $pkg")
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showAddRuleDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 8)
        }
        val etName = EditText(this).apply { hint = "规则名称（如：某App纯图标跳过）" }
        val etPkg = EditText(this).apply { hint = "目标包名（必填，如 com.example.app）" }
        val etAct = EditText(this).apply { hint = "Activity 后缀（可选，如 .SplashActivity）" }
        val etViewId = EditText(this).apply { hint = "ViewId（可选，如 skip_btn）" }
        val etText = EditText(this).apply { hint = "文本或 regex:正则（可选）" }
        val etDesc = EditText(this).apply { hint = "contentDescription 描述（可选）" }
        listOf(etName, etPkg, etAct, etViewId, etText, etDesc).forEach { container.addView(it) }

        MaterialAlertDialogBuilder(this)
            .setTitle("新增精准规则")
            .setView(container)
            .setPositiveButton("保存") { _, _ ->
                val pkg = etPkg.text.toString().trim()
                val viewId = etViewId.text.toString().trim().ifBlank { null }
                val text = etText.text.toString().trim().ifBlank { null }
                val desc = etDesc.text.toString().trim().ifBlank { null }
                if (pkg.isEmpty() || (viewId == null && text == null && desc == null)) {
                    toast("请至少填写包名和一项匹配条件（ViewId/文本/描述）")
                    return@setPositiveButton
                }
                val rule = CustomRule(
                    name = etName.text.toString().trim().ifBlank { pkg },
                    packageName = pkg,
                    activityName = etAct.text.toString().trim().ifBlank { null },
                    viewId = viewId,
                    text = text,
                    contentDesc = desc
                )
                ConfigStore.addRule(rule)
                refreshSummary()
                toast("已添加规则: ${rule.name}")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showManageRulesDialog() {
        val rules = ConfigStore.load().customRules
        if (rules.isEmpty()) {
            toast("暂无自定义规则")
            return
        }
        val items = rules.map { r ->
            val state = if (r.enabled) "✓" else "✕"
            val cond = listOfNotNull(
                r.viewId?.let { "id=$it" },
                r.text?.let { "text=$it" },
                r.contentDesc?.let { "desc=$it" }
            ).joinToString(" ")
            "[$state] ${r.name}\n${r.packageName} ($cond)"
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle("规则列表（点击切换或删除）")
            .setItems(items) { _, which ->
                val rule = rules[which]
                MaterialAlertDialogBuilder(this)
                    .setTitle(rule.name)
                    .setMessage("包名: ${rule.packageName}\nActivity: ${rule.activityName ?: "不限"}\nViewId: ${rule.viewId ?: "-"}\nText: ${rule.text ?: "-"}\nDesc: ${rule.contentDesc ?: "-"}")
                    .setPositiveButton(if (rule.enabled) "禁用" else "启用") { _, _ ->
                        ConfigStore.toggleRule(rule.id, !rule.enabled)
                        refreshSummary()
                    }
                    .setNegativeButton("删除") { _, _ ->
                        ConfigStore.deleteRule(rule.id)
                        refreshSummary()
                        toast("已删除规则")
                    }
                    .setNeutralButton(android.R.string.cancel, null)
                    .show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showImportRulesDialog() {
        val etJson = EditText(this).apply {
            hint = "粘贴原生 JSON 规则或 GKD 规则 JSON"
            minLines = 5
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 8)
            addView(etJson)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("导入精准规则 (JSON / GKD 子集)")
            .setView(container)
            .setPositiveButton("导入") { _, _ ->
                runCatching {
                    val count = ConfigStore.importRules(etJson.text.toString())
                    refreshSummary()
                    if (count > 0) toast("成功导入 $count 条规则")
                    else toast("未解析到有效规则")
                }.onFailure {
                    toast("JSON 格式错误: ${it.message}")
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun exportRulesToClipboard() {
        val json = ConfigStore.exportRulesJson()
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AutoSkip Rules", json))
        toast("已导出 ${ConfigStore.load().customRules.size} 条规则到剪贴板")
    }

    private fun showDiagnosticsDialog() {
        val raw = AutomatorViewModel.get().getDiagnosticsJson()
        val text = runCatching {
            val arr = JSONArray(raw)
            if (arr.length() == 0) {
                "暂无近期诊断记录。\n请先启动服务，并打开几个带开屏广告的应用后再来查看。"
            } else {
                buildString {
                    for (i in arr.length() - 1 downTo 0) {
                        val o = arr.getJSONObject(i)
                        val icon = if (o.optBoolean("passed")) "✅ 跳过" else "❌ 未通过"
                        append("$icon  ${o.optString("timestamp")}\n")
                        append("包名: ${o.optString("packageName")}\n")
                        val act = o.optString("activityName")
                        if (act.isNotBlank()) append("页面: $act\n")
                        val txt = o.optString("text")
                        if (txt.isNotBlank()) append("文本: $txt\n")
                        val rule = o.optString("ruleName")
                        if (rule.isNotBlank()) append("规则: $rule\n")
                        append("原因: ${o.optString("reason")}\n")
                        append("────────────────────\n")
                    }
                }
            }
        }.getOrElse { "读取诊断失败: ${it.message}" }

        MaterialAlertDialogBuilder(this)
            .setTitle("实时跳过判定诊断（最近 30 条）")
            .setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton("复制") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("AutoSkip Diagnostics", text))
                toast("已复制到剪贴板")
            }
            .show()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
