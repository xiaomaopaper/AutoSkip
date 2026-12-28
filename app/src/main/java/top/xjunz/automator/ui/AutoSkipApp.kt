package top.xjunz.automator.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.Dialog
import com.itos.coui.icon.Icon
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Scaffold
import com.itos.coui.navigation.CouiNavigationBarAction
import com.itos.coui.navigation.CouiNavigationBarDefaults
import com.itos.coui.navigation.CouiNavigationItem
import com.itos.coui.navigation.NavigationBar
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import com.itos.coui.theme.LocalCouiTextStyle
import com.itos.coui.topappbar.TopAppBar
import kotlinx.coroutines.launch
import top.xjunz.automator.app.AutomatorViewModel
import top.xjunz.automator.service.FallbackAccessibilityService

@Composable
fun <T> LiveData<T>.observeAsStateCompat(initial: T): T {
    var state by remember { mutableStateOf(value ?: initial) }
    DisposableEffect(this) {
        val observer = Observer<T> { newVal ->
            state = newVal ?: initial
        }
        observeForever(observer)
        onDispose { removeObserver(observer) }
    }
    return state
}

@Composable
fun AutoSkipApp(
    viewModel: AutomatorViewModel,
    onRequestPermission: () -> Unit,
    onShizukuAction: () -> Unit,
    onOpenTest: () -> Unit,
    onDumpLog: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onToast: (String) -> Unit
) {
    val destinations = remember {
        listOf(
            CouiNavigationItem(
                title = "主页",
                icon = Icons.Outlined.Home,
                selectedIcon = Icons.Filled.Home
            ),
            CouiNavigationItem(
                title = "统计",
                icon = Icons.Outlined.BarChart,
                selectedIcon = Icons.Filled.BarChart
            ),
            CouiNavigationItem(
                title = "设置",
                icon = Icons.Outlined.Settings,
                selectedIcon = Icons.Filled.Settings
            )
        )
    }

    val pagerState = rememberPagerState(initialPage = 0) { destinations.size }
    val scope = rememberCoroutineScope()

    val isAvailable = viewModel.isAvailable.observeAsStateCompat(false)
    val isGranted = viewModel.isGranted.observeAsStateCompat(false)
    val isRunning = viewModel.isRunning.observeAsStateCompat(false)
    val isBinding = viewModel.isBinding.observeAsStateCompat(false)
    val isInstalled = viewModel.isInstalled.observeAsStateCompat(false)
    val skippingTimes = viewModel.skippingTimes.observeAsStateCompat(0)
    val fallbackRunning = FallbackAccessibilityService.isRunningLive.observeAsStateCompat(false)
    val lastError = viewModel.error.observeAsStateCompat(null)

    var showErrorDialog by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    if (lastError != null && !showErrorDialog) {
        errorMessage = lastError.message ?: lastError.stackTraceToString()
        showErrorDialog = true
        viewModel.error.value = null
    }

    val pageTitles = remember { listOf("自动跳过", "统计数据", "引擎与设置") }
    val shizukuReady = isAvailable && isGranted

    CouiTheme {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = {
                        BasicText(
                            text = pageTitles[pagerState.currentPage.coerceIn(0, pageTitles.lastIndex)],
                            style = LocalCouiTextStyle.current
                        )
                    }
                )
            },
            bottomBar = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    NavigationBar(
                        items = destinations,
                        selectedIndex = pagerState.targetPage,
                        showSelectionIndicator = true,
                        pagerState = pagerState,
                        rightAction = CouiNavigationBarAction(
                            icon = if (isRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                            contentDescription = if (isRunning) "停止服务" else "启动服务",
                            visible = shizukuReady || isRunning,
                            onClick = { viewModel.toggleService() },
                            style = if (isRunning) {
                                CouiNavigationBarDefaults.coloredActionStyle()
                            } else {
                                CouiNavigationBarDefaults.transparentActionStyle()
                            }
                        ),
                        onSelection = { idx ->
                            scope.launch { pagerState.animateScrollToPage(idx) }
                        }
                    )
                } else {
                    LegacyCapsuleBottomBar(
                        items = destinations,
                        selectedIndex = pagerState.currentPage,
                        onSelect = { idx ->
                            scope.launch { pagerState.animateScrollToPage(idx) }
                        }
                    )
                }
            }
        ) { contentPadding ->
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .consumeWindowInsets(contentPadding),
                beyondViewportPageCount = 1
            ) { page ->
                when (page) {
                    0 -> HomeTab(
                        contentPadding = contentPadding,
                        viewModel = viewModel,
                        isAvailable = isAvailable,
                        isGranted = isGranted,
                        isRunning = isRunning,
                        isBinding = isBinding,
                        isInstalled = isInstalled,
                        fallbackRunning = fallbackRunning,
                        skippingTimes = skippingTimes,
                        onToggleService = { viewModel.toggleService() },
                        onRequestPermission = onRequestPermission,
                        onShizukuAction = onShizukuAction,
                        onOpenTest = onOpenTest,
                        onDumpLog = onDumpLog,
                        onToast = onToast
                    )
                    1 -> StatsTab(
                        contentPadding = contentPadding,
                        viewModel = viewModel,
                        skippingTimes = skippingTimes,
                        onToast = onToast
                    )
                    2 -> SettingsTab(
                        contentPadding = contentPadding,
                        viewModel = viewModel,
                        fallbackRunning = fallbackRunning,
                        onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                        onToast = onToast
                    )
                }
            }
        }

        Dialog(
            visible = showErrorDialog,
            onDismissRequest = { showErrorDialog = false },
            title = "发生错误",
            message = errorMessage,
            confirmAction = CouiDialogAction("确定", onClick = { showErrorDialog = false })
        )
    }
}

@Composable
private fun LegacyCapsuleBottomBar(
    items: List<CouiNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val colors = CouiPageDefaults.themeColors()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(32.dp))
                .background(colors.card.copy(alpha = 0.92f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { idx, item ->
                val selected = idx == selectedIndex
                val tint = if (selected) CouiTheme.colorScheme.accent else colors.summary
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .background(if (selected) CouiTheme.colorScheme.accent.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelect(idx) }
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = if (selected) (item.selectedIcon ?: item.icon) else item.icon,
                        contentDescription = item.title,
                        tint = tint,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.title,
                        kind = CouiTextKind.ItemSummary,
                        color = tint
                    )
                }
            }
        }
    }
}
