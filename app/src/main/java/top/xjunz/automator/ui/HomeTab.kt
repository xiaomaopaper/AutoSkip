package top.xjunz.automator.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.Dialog
import com.itos.coui.icon.Icon
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.delay
import rikka.sui.Sui
import top.xjunz.automator.BuildConfig
import top.xjunz.automator.app.AutomatorViewModel
import top.xjunz.automator.autostart.enableShizukuAutoStart
import top.xjunz.automator.autostart.isAutoStartEnabled
import top.xjunz.automator.autostart.isShizukuAutoStartEnabled
import top.xjunz.automator.autostart.setAutoStartComponentEnable

@Composable
fun HomeTab(
    contentPadding: PaddingValues,
    viewModel: AutomatorViewModel,
    isAvailable: Boolean,
    isGranted: Boolean,
    isRunning: Boolean,
    isBinding: Boolean,
    isInstalled: Boolean,
    fallbackRunning: Boolean,
    skippingTimes: Int,
    onToggleService: () -> Unit,
    onRequestPermission: () -> Unit,
    onShizukuAction: () -> Unit,
    onOpenTest: () -> Unit,
    onDumpLog: () -> Unit,
    onToast: (String) -> Unit
) {
    val colors = CouiPageDefaults.themeColors()
    val scrollState = rememberScrollState()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var autoStartOn by remember { mutableStateOf(isAutoStartEnabled()) }
    var showAboutDialog by remember { mutableStateOf(false) }

    LaunchedEffect(isRunning, fallbackRunning) {
        while (isRunning || fallbackRunning) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val startTs = viewModel.getEffectiveStartTimestamp()
    val durationText = if ((isRunning || fallbackRunning) && startTs > 0) {
        val elapsed = (nowMs - startTs).coerceAtLeast(0L)
        String.format("已运行 %02d:%02d:%02d · 累计跳过 %d 次", elapsed / 3_600_000, elapsed / 60_000 % 60, elapsed / 1000 % 60, skippingTimes)
    } else if (isAvailable && isGranted) {
        "Shizuku 已就绪 · 累计跳过 $skippingTimes 次"
    } else {
        "请先激活 Shizuku，或在「设置」中开启无障碍兜底"
    }

    val statusTitle = when {
        isRunning -> "Shizuku 服务运行中"
        isBinding -> "正在连接远程服务…"
        fallbackRunning -> "无障碍兜底运行中"
        else -> "服务未启动"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .couiVerticalScroll(scrollState)
            .padding(contentPadding)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Primary Status Card
        Group(
            title = "运行状态",
            colors = colors
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = statusTitle,
                            kind = CouiTextKind.ItemTitle,
                            color = if (isRunning || fallbackRunning) CouiTheme.colorScheme.accent else colors.title
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = durationText,
                            kind = CouiTextKind.ItemSummary,
                            color = colors.summary
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = isRunning || (!isBinding && isAvailable && isGranted),
                    style = if (isRunning) CouiButtonStyle.Secondary else CouiButtonStyle.Primary,
                    onClick = onToggleService
                ) {
                    Text(
                        text = if (isRunning) "停止服务" else "启动服务",
                        kind = CouiTextKind.Button,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 2. Shizuku / Sui Card
        Group(
            title = "Shizuku / Sui 授权",
            footer = "支持 Shizuku、Stellar (Shizuku 模式) 与 Sui Root 直连，无需常驻无障碍服务。",
            colors = colors
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                val shizukuStatus = when {
                    isAvailable && isGranted -> "已连接并获得授权"
                    isAvailable -> "已检测到服务，等待授权"
                    isInstalled -> "未启动 Shizuku / Stellar 服务"
                    else -> "未检测到 Shizuku 客户端"
                }
                Text(
                    text = shizukuStatus,
                    kind = CouiTextKind.ItemTitle,
                    color = colors.title
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = isAvailable && !isGranted,
                        style = if (isAvailable && !isGranted) CouiButtonStyle.Primary else CouiButtonStyle.Secondary,
                        onClick = onRequestPermission
                    ) {
                        Text(
                            text = if (isGranted) "已授权" else "申请授权",
                            kind = CouiTextKind.Button,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        modifier = Modifier.weight(1f),
                        style = CouiButtonStyle.Secondary,
                        onClick = onShizukuAction
                    ) {
                        Text(
                            text = if (isInstalled) "打开 Shizuku" else "下载 Shizuku",
                            kind = CouiTextKind.Button,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 3. Tools & Info Group
        Group(
            title = "工具与服务",
            colors = colors
        ) {
            Item(
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.BugReport,
                        contentDescription = null,
                        tint = CouiTheme.colorScheme.accent,
                        modifier = Modifier.size(22.dp)
                    )
                },
                summary = {
                    Text(
                        text = "拖动测试模拟「跳过」按钮，验证当前引擎是否正常工作",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                onClick = onOpenTest
            ) {
                Text(text = "可用性测试", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider()
            Item(
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.PowerSettingsNew,
                        contentDescription = null,
                        tint = CouiTheme.colorScheme.accent,
                        modifier = Modifier.size(22.dp)
                    )
                },
                summary = {
                    Text(
                        text = "Root / Sui 环境下开机自动拉起跳过服务",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                trailing = {
                    Switch(
                        checked = autoStartOn,
                        onCheckedChange = { checked ->
                            if (!checked) {
                                setAutoStartComponentEnable(false)
                                autoStartOn = false
                            } else {
                                if (Sui.isSui() || isShizukuAutoStartEnabled() || enableShizukuAutoStart()) {
                                    setAutoStartComponentEnable(true)
                                    autoStartOn = isAutoStartEnabled()
                                } else {
                                    onToast("请先在 Shizuku 中开启「开机启动」")
                                    onShizukuAction()
                                }
                            }
                        }
                    )
                }
            ) {
                Text(text = "开机自启", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider()
            Item(
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.Description,
                        contentDescription = null,
                        tint = CouiTheme.colorScheme.accent,
                        modifier = Modifier.size(22.dp)
                    )
                },
                summary = {
                    Text(
                        text = "将远程服务运行日志分享或保存用于排查",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                onClick = onDumpLog
            ) {
                Text(text = "导出运行日志", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
            Divider()
            Item(
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = CouiTheme.colorScheme.accent,
                        modifier = Modifier.size(22.dp)
                    )
                },
                summary = {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME} · ColorOS 17 凝光液态玻璃版",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                },
                onClick = { showAboutDialog = true }
            ) {
                Text(text = "关于自动跳过", kind = CouiTextKind.ItemTitle, color = colors.title)
            }
        }
    }

    Dialog(
        visible = showAboutDialog,
        onDismissRequest = { showAboutDialog = false },
        title = "自动跳过 v${BuildConfig.VERSION_NAME}",
        message = "基于 xjunz/AutoSkip 深度重构升级：\n• Shizuku v13.1.5 / Sui / 无障碍双通道\n• 增量节流落盘，防杀进程丢统计\n• 启动窗口期 + 黑白名单 + 精准规则（兼容 GKD 子集）\n• COUI-Kit ColorOS 17 凝光视效与悬浮液态玻璃底栏",
        confirmAction = CouiDialogAction("确定", onClick = { showAboutDialog = false })
    )
}
