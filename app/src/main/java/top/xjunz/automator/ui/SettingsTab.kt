package top.xjunz.automator.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import org.json.JSONArray
import top.xjunz.automator.app.AutomatorViewModel
import top.xjunz.automator.app.ConfigStore
import top.xjunz.automator.engine.CustomRule
import top.xjunz.automator.engine.SkipConfig

@Composable
fun SettingsTab(
    contentPadding: PaddingValues,
    viewModel: AutomatorViewModel,
    fallbackRunning: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = CouiPageDefaults.themeColors()
    val scrollState = rememberScrollState()

    var configVersion by remember { mutableIntStateOf(0) }
    val cfg = remember(configVersion) { ConfigStore.load() }

    // Dialog states
    var showWindowDialog by remember { mutableStateOf(false) }
    var showKeywordsDialog by remember { mutableStateOf(false) }
    var kwInput by remember { mutableStateOf("") }
    var rxInput by remember { mutableStateOf("") }

    var showWhitelistDialog by remember { mutableStateOf(false) }
    var wlPkgInput by remember { mutableStateOf("") }

    var showAddRuleDialog by remember { mutableStateOf(false) }
    var ruleName by remember { mutableStateOf("") }
    var rulePkg by remember { mutableStateOf("") }
    var ruleAct by remember { mutableStateOf("") }
    var ruleViewId by remember { mutableStateOf("") }
    var ruleText by remember { mutableStateOf("") }
    var ruleDesc by remember { mutableStateOf("") }

    var showRulesListDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importJsonInput by remember { mutableStateOf("") }

    var showDiagDialog by remember { mutableStateOf(false) }
    var diagText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .couiVerticalScroll(scrollState)
            .padding(contentPadding)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Engine & Anti-mistouch Group
        Group(
            title = "识别与防误触策略",
            colors = colors
        ) {
            Item(
                summary = {
                    Text(
                        text = if (cfg.launchWindowSeconds <= 0) "全时段监听（可能增加常规页面误触）"
                        else "切换应用或亮屏后 ${cfg.launchWindowSeconds} 秒内触发",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                trailing = {
                    Text(
                        text = if (cfg.launchWindowSeconds <= 0) "不限" else "${cfg.launchWindowSeconds} 秒",
                        kind = CouiTextKind.ItemTitle,
                        color = CouiTheme.colorScheme.accent
                    )
                },
                onClick = { showWindowDialog = true }
            ) {
                Text(text = "启动窗口期过滤", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider()
            Item(
                summary = {
                    Text(
                        text = "同时识别图标按钮的无障碍描述文本（显著提升命中率）",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                trailing = {
                    Switch(
                        checked = cfg.matchContentDesc,
                        onCheckedChange = { checked ->
                            ConfigStore.save(cfg.copy(matchContentDesc = checked))
                            configVersion++
                        }
                    )
                }
            ) {
                Text(text = "匹配 contentDescription", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider()
            Item(
                summary = {
                    Text(
                        text = "关键词 ${cfg.keywords.size} 个 · 倒计时正则 ${cfg.regexPatterns.size} 条",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                onClick = {
                    kwInput = cfg.keywords.joinToString(", ")
                    rxInput = cfg.regexPatterns.joinToString("\n")
                    showKeywordsDialog = true
                }
            ) {
                Text(text = "关键词与倒计时正则", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider()
            Item(
                summary = {
                    Text(
                        text = "已配置 ${cfg.appModes.size} 个应用策略（也可在「统计」页点击应用一键设置）",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                onClick = {
                    wlPkgInput = ""
                    showWhitelistDialog = true
                }
            ) {
                Text(text = "应用黑白名单管理", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
        }

        // 2. Precision Rules Group
        Group(
            title = "精准规则引擎（兼容 GKD 子集）",
            footer = "支持按包名 + Activity + ViewId / 文本 / 描述精准匹配纯图标广告。",
            colors = colors
        ) {
            Item(
                summary = {
                    Text(
                        text = "手动添加单条精准规则",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                onClick = {
                    ruleName = ""; rulePkg = ""; ruleAct = ""
                    ruleViewId = ""; ruleText = ""; ruleDesc = ""
                    showAddRuleDialog = true
                }
            ) {
                Text(text = "新增精准规则", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider()
            Item(
                summary = {
                    Text(
                        text = "已加载 ${cfg.customRules.size} 条（启用 ${cfg.customRules.count { it.enabled }} 条）",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                onClick = { showRulesListDialog = true }
            ) {
                Text(text = "查看与管理规则", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider()
            Item(
                summary = {
                    Text(
                        text = "粘贴原生 JSON 或 GKD 规则 JSON 批量导入",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                onClick = {
                    importJsonInput = ""
                    showImportDialog = true
                }
            ) {
                Text(text = "导入 JSON / GKD 规则", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider()
            Item(
                summary = {
                    Text(
                        text = "复制全部规则 JSON 到系统剪贴板",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("AutoSkip Rules", ConfigStore.exportRulesJson()))
                    onToast("已导出 ${cfg.customRules.size} 条规则到剪贴板")
                }
            ) {
                Text(text = "导出规则到剪贴板", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
        }

        // 3. Fallback & Diagnostics Group
        Group(
            title = "双通道兜底与诊断",
            colors = colors
        ) {
            Item(
                summary = {
                    Text(
                        text = if (fallbackRunning) "运行中（Shizuku 活跃时自动让位）"
                        else "未开启（Shizuku 不可用或 UiAutomation 冲突时可启用）",
                        kind = CouiTextKind.ItemSummary,
                        color = if (fallbackRunning) CouiTheme.colorScheme.accent else colors.summary
                    )
                },
                onClick = onOpenAccessibilitySettings
            ) {
                Text(text = "无障碍兜底模式", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider()
            Item(
                summary = {
                    Text(
                        text = "查看最近 30 条真实应用的跳过与未通过原因掩码",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                onClick = {
                    diagText = formatDiagnostics(viewModel.getDiagnosticsJson())
                    showDiagDialog = true
                }
            ) {
                Text(text = "实时跳过判定诊断日志", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
        }
    }

    // Launch Window Dialog
    Dialog(
        visible = showWindowDialog,
        onDismissRequest = { showWindowDialog = false },
        title = "选择启动窗口期",
        confirmAction = CouiDialogAction("8 秒（推荐）", onClick = {
            ConfigStore.save(cfg.copy(launchWindowSeconds = 8))
            configVersion++
            showWindowDialog = false
        }, style = CouiDialogActionStyle.Primary),
        neutralAction = CouiDialogAction("15 秒", onClick = {
            ConfigStore.save(cfg.copy(launchWindowSeconds = 15))
            configVersion++
            showWindowDialog = false
        }),
        dismissAction = CouiDialogAction("不限（全时段）", onClick = {
            ConfigStore.save(cfg.copy(launchWindowSeconds = 0))
            configVersion++
            showWindowDialog = false
        })
    )

    // Keywords Dialog
    Dialog(
        visible = showKeywordsDialog,
        onDismissRequest = { showKeywordsDialog = false },
        title = "关键词与倒计时正则",
        confirmAction = CouiDialogAction("保存", onClick = {
            val kw = kwInput.split(",", "，").map { it.trim() }.filter { it.isNotEmpty() }
            val rx = rxInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
            ConfigStore.save(cfg.copy(keywords = kw.ifEmpty { SkipConfig.DEFAULT_KEYWORDS }, regexPatterns = rx))
            configVersion++
            onToast("已保存并同步到服务")
            showKeywordsDialog = false
        }, style = CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", onClick = { showKeywordsDialog = false })
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CouiInputBox(value = kwInput, onValueChange = { kwInput = it }, placeholder = "关键词（逗号分隔）")
            CouiInputBox(value = rxInput, onValueChange = { rxInput = it }, placeholder = "倒计时正则（每行一条）", minLines = 3)
        }
    }

    // Whitelist Dialog
    Dialog(
        visible = showWhitelistDialog,
        onDismissRequest = { showWhitelistDialog = false },
        title = "添加应用策略",
        message = if (cfg.appModes.isEmpty()) "输入包名加入白名单禁用，或清空所有已配置策略。"
        else "已配置：\n" + cfg.appModes.entries.joinToString("\n") { (p, m) ->
            val t = if (m == SkipConfig.MODE_WHITELIST_DISABLE) "[禁用]" else "[始终]"
            "$t $p"
        },
        confirmAction = CouiDialogAction("加入白名单", onClick = {
            val pkg = wlPkgInput.trim()
            if (pkg.isNotEmpty()) {
                ConfigStore.setAppMode(pkg, SkipConfig.MODE_WHITELIST_DISABLE)
                configVersion++
                onToast("已禁用 $pkg")
            }
            showWhitelistDialog = false
        }, style = CouiDialogActionStyle.Primary),
        neutralAction = CouiDialogAction("清空全部", onClick = {
            ConfigStore.save(cfg.copy(appModes = emptyMap()))
            configVersion++
            onToast("已清空所有单应用策略")
            showWhitelistDialog = false
        }),
        dismissAction = CouiDialogAction("取消", onClick = { showWhitelistDialog = false })
    ) {
        CouiInputBox(value = wlPkgInput, onValueChange = { wlPkgInput = it }, placeholder = "输入应用包名，如 com.tencent.mm")
    }

    // Add Rule Dialog
    Dialog(
        visible = showAddRuleDialog,
        onDismissRequest = { showAddRuleDialog = false },
        title = "新增精准规则",
        confirmAction = CouiDialogAction("保存", onClick = {
            val pkg = rulePkg.trim()
            val vid = ruleViewId.trim().ifBlank { null }
            val txt = ruleText.trim().ifBlank { null }
            val dsc = ruleDesc.trim().ifBlank { null }
            if (pkg.isEmpty() || (vid == null && txt == null && dsc == null)) {
                onToast("请填写包名及至少一项匹配条件")
            } else {
                ConfigStore.addRule(
                    CustomRule(
                        name = ruleName.trim().ifBlank { pkg },
                        packageName = pkg,
                        activityName = ruleAct.trim().ifBlank { null },
                        viewId = vid,
                        text = txt,
                        contentDesc = dsc
                    )
                )
                configVersion++
                onToast("已添加规则")
                showAddRuleDialog = false
            }
        }, style = CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", onClick = { showAddRuleDialog = false })
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CouiInputBox(ruleName, { ruleName = it }, "规则名称")
            CouiInputBox(rulePkg, { rulePkg = it }, "包名（必填）")
            CouiInputBox(ruleAct, { ruleAct = it }, "Activity 后缀（可选）")
            CouiInputBox(ruleViewId, { ruleViewId = it }, "ViewId（可选）")
            CouiInputBox(ruleText, { ruleText = it }, "文本或 regex:正则（可选）")
            CouiInputBox(ruleDesc, { ruleDesc = it }, "contentDescription（可选）")
        }
    }

    // Rules List Dialog
    Dialog(
        visible = showRulesListDialog,
        onDismissRequest = { showRulesListDialog = false },
        title = "已加载精准规则（${cfg.customRules.size} 条）",
        message = if (cfg.customRules.isEmpty()) "暂无自定义规则。"
        else cfg.customRules.joinToString("\n\n") { r ->
            val st = if (r.enabled) "✅" else "⏸"
            "$st ${r.name}\n${r.packageName} | id=${r.viewId ?: "-"} | text=${r.text ?: "-"} | desc=${r.contentDesc ?: "-"}"
        },
        confirmAction = CouiDialogAction("关闭", onClick = { showRulesListDialog = false }),
        neutralAction = if (cfg.customRules.isNotEmpty()) CouiDialogAction("清空规则", onClick = {
            ConfigStore.save(cfg.copy(customRules = emptyList()))
            configVersion++
            onToast("已清空所有精准规则")
            showRulesListDialog = false
        }) else null
    )

    // Import Rules Dialog
    Dialog(
        visible = showImportDialog,
        onDismissRequest = { showImportDialog = false },
        title = "导入 JSON / GKD 规则",
        confirmAction = CouiDialogAction("导入", onClick = {
            runCatching {
                val n = ConfigStore.importRules(importJsonInput)
                configVersion++
                onToast(if (n > 0) "成功导入 $n 条规则" else "未解析到有效规则")
                showImportDialog = false
            }.onFailure {
                onToast("JSON 解析失败: ${it.message}")
            }
        }, style = CouiDialogActionStyle.Primary),
        dismissAction = CouiDialogAction("取消", onClick = { showImportDialog = false })
    ) {
        CouiInputBox(importJsonInput, { importJsonInput = it }, "粘贴 JSON 或 GKD 规则内容", minLines = 4)
    }

    // Diagnostics Dialog
    Dialog(
        visible = showDiagDialog,
        onDismissRequest = { showDiagDialog = false },
        title = "实时跳过判定诊断",
        message = diagText,
        confirmAction = CouiDialogAction("复制日志", onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("AutoSkip Diagnostics", diagText))
            onToast("已复制到剪贴板")
            showDiagDialog = false
        }),
        dismissAction = CouiDialogAction("关闭", onClick = { showDiagDialog = false })
    )
}

@Composable
private fun CouiInputBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    minLines: Int = 1
) {
    val colors = CouiPageDefaults.themeColors()
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        minLines = minLines,
        textStyle = TextStyle(color = colors.title, fontSize = 14.sp),
        cursorBrush = SolidColor(CouiTheme.colorScheme.accent),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.summary.copy(alpha = 0.1f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        decorationBox = { inner ->
            if (value.isEmpty()) {
                Text(text = placeholder, kind = CouiTextKind.ItemSummary, color = colors.summary)
            }
            inner()
        }
    )
}

private fun formatDiagnostics(raw: String): String {
    return runCatching {
        val arr = JSONArray(raw)
        if (arr.length() == 0) {
            "暂无近期诊断记录。\n请先启动服务，并打开几个带开屏广告的应用后再来查看。"
        } else {
            buildString {
                for (i in arr.length() - 1 downTo 0) {
                    val o = arr.getJSONObject(i)
                    val icon = if (o.optBoolean("passed")) "✅ 跳过" else "❌ 未通过"
                    append("$icon ${o.optString("timestamp")}\n")
                    append("包名: ${o.optString("packageName")}\n")
                    val act = o.optString("activityName")
                    if (act.isNotBlank()) append("页面: $act\n")
                    val txt = o.optString("text")
                    if (txt.isNotBlank()) append("文本: $txt\n")
                    val rule = o.optString("ruleName")
                    if (rule.isNotBlank()) append("规则: $rule\n")
                    append("原因: ${o.optString("reason")}\n\n")
                }
            }.trim()
        }
    }.getOrElse { "读取诊断失败: ${it.message}" }
}
