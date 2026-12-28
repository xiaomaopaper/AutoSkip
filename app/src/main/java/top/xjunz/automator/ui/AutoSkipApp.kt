package top.xjunz.automator.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Scaffold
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
            LiquidGlassTabItem(
                title = "主页",
                icon = Icons.Outlined.Home,
                selectedIcon = Icons.Filled.Home
            ),
            LiquidGlassTabItem(
                title = "统计",
                icon = Icons.Outlined.BarChart,
                selectedIcon = Icons.Filled.BarChart
            ),
            LiquidGlassTabItem(
                title = "设置",
                icon = Icons.Outlined.Settings,
                selectedIcon = Icons.Filled.Settings
            )
        )
    }

    val pagerState = rememberPagerState(initialPage = 0) { destinations.size }
    val scope = rememberCoroutineScope()
    val backdropLayer = rememberGraphicsLayer()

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
        val pageBg = CouiTheme.colorScheme.background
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
                LiquidGlassBottomBar(
                    items = destinations,
                    pagerState = pagerState,
                    backdropLayer = backdropLayer,
                    showActionButton = shizukuReady || isRunning,
                    isActionActive = isRunning,
                    actionIcon = if (isRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                    actionContentDescription = if (isRunning) "停止服务" else "启动服务",
                    onSelectTab = { idx ->
                        scope.launch { pagerState.animateScrollToPage(idx) }
                    },
                    onActionClick = { viewModel.toggleService() }
                )
            }
        ) { contentPadding ->
            // Record full-screen content viewport into backdropLayer for real-time AGSL Liquid Glass refraction
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(pageBg)
                    .drawWithContent {
                        backdropLayer.record {
                            this@drawWithContent.drawContent()
                        }
                        drawContent()
                    }
            ) {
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
