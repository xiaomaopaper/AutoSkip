package top.xjunz.automator.ui

import androidx.compose.foundation.Image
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.itos.coui.button.Button
import com.itos.coui.button.CouiButtonStyle
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.xjunz.automator.app.AutomatorViewModel
import top.xjunz.automator.app.ConfigStore
import top.xjunz.automator.app.RECORD_FILE_NAME
import top.xjunz.automator.engine.SkipConfig
import top.xjunz.automator.model.Record
import top.xjunz.automator.stats.model.RecordWrapper
import top.xjunz.automator.util.Records
import top.xjunz.automator.util.formatTime
import java.io.FileInputStream

private data class StatsRowUi(
    val record: Record,
    val label: String,
    val icon: ImageBitmap?,
    val mode: Int
)

@Composable
fun StatsTab(
    contentPadding: PaddingValues,
    viewModel: AutomatorViewModel,
    skippingTimes: Int,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = CouiPageDefaults.themeColors()
    val scrollState = rememberScrollState()

    var sortMode by remember { mutableIntStateOf(0) } // 0=count, 1=latest, 2=name
    var rows by remember { mutableStateOf<List<StatsRowUi>>(emptyList()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var selectedRow by remember { mutableStateOf<StatsRowUi?>(null) }

    LaunchedEffect(skippingTimes, sortMode, refreshTick) {
        val loaded = withContext(Dispatchers.IO) {
            val raw: List<Record> = viewModel.getRecordListFromRemote() ?: run {
                val file = context.getFileStreamPath(RECORD_FILE_NAME)
                if (file.exists()) {
                    runCatching {
                        FileInputStream(file).use { fis -> Records(fis.fd).parse().asList() }
                    }.getOrDefault(emptyList())
                } else emptyList()
            }
            val list = raw.map { rec ->
                val wrapper = RecordWrapper(rec)
                val label = runCatching { wrapper.getLabel() }.getOrNull()?.takeIf { it.isNotBlank() } ?: rec.pkgName
                val bmp = runCatching { wrapper.loadIcon()?.asImageBitmap() }.getOrNull()
                StatsRowUi(
                    record = rec,
                    label = label,
                    icon = bmp,
                    mode = ConfigStore.getAppMode(rec.pkgName)
                )
            }
            when (sortMode) {
                1 -> list.sortedByDescending { it.record.latestTimestamp }
                2 -> list.sortedBy { it.label.lowercase() }
                else -> list.sortedByDescending { it.record.count }
            }
        }
        rows = loaded
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .couiVerticalScroll(scrollState)
            .padding(contentPadding)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Group(
            title = "跳过概览",
            colors = colors
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Text(
                    text = "累计已跳过 $skippingTimes 次（覆盖 ${rows.size} 个应用）",
                    kind = CouiTextKind.ItemTitle,
                    color = colors.title
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("按次数", "按最近", "按名称").forEachIndexed { idx, label ->
                        Button(
                            modifier = Modifier.weight(1f),
                            style = if (sortMode == idx) CouiButtonStyle.Primary else CouiButtonStyle.Secondary,
                            onClick = { sortMode = idx }
                        ) {
                            Text(text = label, kind = CouiTextKind.Button)
                        }
                    }
                }
            }
        }

        if (rows.isEmpty()) {
            Group(title = "应用记录", colors = colors) {
                Item {
                    Text(
                        text = "暂无跳过记录，启动服务并打开带开屏广告的应用后将自动统计。",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.summary
                    )
                }
            }
        } else {
            Group(
                title = "应用记录（点击可一键切换白名单）",
                colors = colors
            ) {
                rows.forEachIndexed { index, row ->
                    if (index > 0) Divider()
                    val modeTag = when (row.mode) {
                        SkipConfig.MODE_WHITELIST_DISABLE -> " · 白名单禁用"
                        SkipConfig.MODE_ALWAYS_ACTIVE -> " · 始终生效"
                        else -> ""
                    }
                    Item(
                        icon = row.icon?.let { bmp ->
                            {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = row.label,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        },
                        iconSize = 36.dp,
                        summary = {
                            Text(
                                text = "最近: ${formatTime(row.record.latestTimestamp)}$modeTag",
                                kind = CouiTextKind.ItemSummary,
                                color = if (row.mode == SkipConfig.MODE_WHITELIST_DISABLE) CouiTheme.colorScheme.accent else colors.summary
                            )
                        },
                        trailing = {
                            Text(
                                text = "${row.record.count} 次",
                                kind = CouiTextKind.ItemTitle,
                                color = CouiTheme.colorScheme.accent
                            )
                        },
                        onClick = { selectedRow = row }
                    ) {
                        Text(text = row.label, kind = CouiTextKind.ItemTitle, color = colors.title)
                    }
                }
            }
        }
    }

    val target = selectedRow
    Dialog(
        visible = target != null,
        onDismissRequest = { selectedRow = null },
        title = target?.label ?: "",
        message = target?.let {
            "包名：${it.record.pkgName}\n累计跳过：${it.record.count} 次\n识别文本：${it.record.text ?: "-"}\n\n选择该应用的跳过策略："
        },
        confirmAction = CouiDialogAction("白名单禁用", onClick = {
            target?.let {
                ConfigStore.setAppMode(it.record.pkgName, SkipConfig.MODE_WHITELIST_DISABLE)
                onToast("已加入白名单：${it.label}")
                refreshTick++
            }
            selectedRow = null
        }),
        neutralAction = CouiDialogAction("始终生效", onClick = {
            target?.let {
                ConfigStore.setAppMode(it.record.pkgName, SkipConfig.MODE_ALWAYS_ACTIVE)
                onToast("已设为始终生效：${it.label}")
                refreshTick++
            }
            selectedRow = null
        }),
        dismissAction = CouiDialogAction("默认启动期", onClick = {
            target?.let {
                ConfigStore.setAppMode(it.record.pkgName, SkipConfig.MODE_DEFAULT)
                onToast("已恢复默认策略：${it.label}")
                refreshTick++
            }
            selectedRow = null
        })
    )
}
