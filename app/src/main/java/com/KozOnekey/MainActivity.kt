package com.KozOnekey

import android.content.Context
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.KozOnekey.effects.liquidGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import kotlinx.coroutines.Job
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import com.KozOnekey.components.LiquidGlassBottomBar
import com.KozOnekey.components.LiquidGlassStatusBar
import com.KozOnekey.components.OpenSourceCreditsDialog
import com.KozOnekey.components.DonateDialog
import com.KozOnekey.components.UpdateDialog
import com.KozOnekey.components.WallpaperAdjustDialog
import com.KozOnekey.effects.AmbientFluidBackground
import com.KozOnekey.effects.ProvideDeviceTilt
import com.KozOnekey.effects.overscrollHapticFeedback
import com.KozOnekey.effects.rememberHapticFeedback
import com.KozOnekey.models.HeroAnimationType
import com.KozOnekey.models.WallpaperConfig
import com.KozOnekey.RootState
import com.KozOnekey.RunStore
import com.KozOnekey.components.GlassDialog
import com.KozOnekey.components.GlassDialogActionButton
import com.KozOnekey.components.GlassDialogActionRow
import com.KozOnekey.screens.durationText
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import com.KozOnekey.Shell
import com.KozOnekey.screens.HomeScreen
import com.KozOnekey.screens.LogsScreen
import com.KozOnekey.screens.RootScreen
import com.KozOnekey.screens.VersionPickerDialog
import com.KozOnekey.screens.SettingsScreen
import com.KozOnekey.theme.BackgroundMode
import com.KozOnekey.theme.LiquidGlassTheme
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.KozOnekey.effects.createProgressiveTopBlurEffect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sin

/** 赞赏码主动提示的门槛：累计 5 次临时 Root 成功记录后，首次打开界面提示一次。 */
private const val DONATE_PROMPT_MIN_OK = 5

/**
 * =============================================================================
 * 【主界面：Pager + 玻璃底栏 + 顶部渐弱磨砂】
 * =============================================================================
 * 四个页面（主页 / 提权 / 日志 / 设置）由 HorizontalPager 承载，
 * 底栏与状态栏的玻璃效果由本项目的 effects/ 与 components/ 实现：
 *
 * 1. 【顶部状态栏分离式无级高斯渐弱磨砂】：
 *    - 实现在 [ProgressiveBlur.kt]：拆成水平 + 垂直两个 1D 线性采样 Pass；
 *    - 连续平滑的高斯扩散，避免稀疏采样出现的重影；
 *    - 衰减区高度 statusBarPadding + 38dp，页面标题留白 statusBarPadding + 26dp。
 *
 * 2. 【液态玻璃悬浮底栏】：
 *    - 实现在 [LiquidGlassBottomBar.kt]；
 *    - 长按横向滑动无级切换（Scrubbing），页面与滑块药丸 1:1 跟随；
 *    - 内置触觉反馈与双向连续联动。
 *
 * 3. 【零重组运动模糊页面容器】：
 *    - 在 RenderNode 绘制层 (graphicsLayer) 按滑动速度施加定向高斯模糊。
 *
 * 备份说明（改页面/改底栏时的三个常量）：
 * - 页数：`rememberPagerState(pageCount = { 4 })`；
 * - 底栏条目：LiquidGlassBottomBar 内的 `items` 列表；
 * - 顶部虚化范围：`fadeZoneHeight` 与 `maxRadiusPx`。
 * =============================================================================
 */
class MainActivity : ComponentActivity() {

    /**
     * 排查“白屏/闪退”用：未捕获异常栈落到应用外部目录 crash-last.txt，
     * 然后交回系统默认处理器（不改变崩溃行为）。文件可用文件管理器在
     * Android/data/com.koz301/files/ 下取到。
     */
    private fun installCrashLogger() {
        try {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { t, e ->
                val body = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(java.util.Date()) + "\nthread=" + t.name + "\n" +
                    android.util.Log.getStackTraceString(e)
                // 私有目录优先：不需要任何权限，应用自己一定读得到，
                // 下次打开「日志」页会自动导入成一条记录（见 RootState.importCrashLogOnce）。
                try {
                    java.io.File(filesDir, "crash-last.txt").writeText(body, Charsets.UTF_8)
                } catch (_: Throwable) {
                }
                // 外部目录留一份，方便用文件管理器直接取出。
                try {
                    val dir = getExternalFilesDir(null) ?: filesDir
                    java.io.File(dir, "crash-last.txt").writeText(body, Charsets.UTF_8)
                } catch (_: Throwable) {
                }
                previous?.uncaughtException(t, e)
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * 白屏（Activity 已起但界面一直没画出来）时留一份状态快照，便于定位是
     * 主线程卡死、Compose 异常还是绑定服务阻塞。只写诊断文件，不改变交互。
     */
    private fun installUiWatchdog() {
        try {
            val drawn = java.util.concurrent.atomic.AtomicBoolean(false)
            window.decorView.viewTreeObserver.addOnDrawListener { drawn.set(true) }
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (!drawn.get()) {
                    try {
                        val dir = getExternalFilesDir(null) ?: filesDir
                        java.io.File(dir, "ui-not-drawn.txt").writeText(
                            "ui-not-drawn at " +
                                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                                    .format(java.util.Date()) +
                                "\nmainThreadBlocked=" + (android.os.Looper.getMainLooper().thread.state) +
                                "\n",
                            Charsets.UTF_8
                        )
                    } catch (_: Throwable) {
                    }
                }
            }, 12000L)
        } catch (_: Throwable) {
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        installUiWatchdog()
        if (!SignatureCheck.verify(applicationContext)) {
            setContent {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0B0F19)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "非官方版本，已停止运行",
                        color = Color(0xFFE2E8F0),
                        fontSize = 18.sp
                    )
                }
            }
            return
        }
        Shell.init(applicationContext)
        // 沉浸式边到边布局
        enableEdgeToEdge()

        setContent {
            val appContext = LocalContext.current
            val rootState = remember { RootState.get(appContext) }
            LaunchedEffect(Unit) {
                rootState.hostTaskId = this@MainActivity.taskId
                rootState.tryConnectBuiltInOnAppLaunch()
            }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                rootState.syncBuiltInUiState()
                rootState.refresh()
            }

            // 提权运行中按返回键：在首页回到桌面/后台继续跑，不退出 App。
            // 非首页（如 Root 运行页）优先走下面的预测性返回：飞回首页。
            BackHandler(enabled = rootState.running) {
                this@MainActivity.moveTaskToBack(true)
            }

            // ---------- persistent preferences ----------
            val prefs = remember { Prefs(appContext) }
            var appLanguage by remember { mutableStateOf(prefs.appLanguage) }
            LaunchedEffect(appLanguage) {
                prefs.appLanguage = appLanguage
                I18n.updateAppLocale(appContext, appLanguage)
            }
            var bannerText by remember { mutableStateOf<String?>(null) }
            var bannerTick by remember { mutableIntStateOf(0) }
            // “自动停用”弹窗要等首帧内容画进 backdrop 再显示，否则冷启动时
            // 玻璃卡片取不到背景样本，会变成透明/无虚化。
            var guardDialogUiReady by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(700L)
                guardDialogUiReady = true
            }
            var logDialogBannerVisible by remember { mutableStateOf(false) }
            var logDialogBannerText by remember { mutableStateOf("") }
            var logDialogBannerTick by remember { mutableIntStateOf(0) }
            var selectedLogRecord by remember { mutableStateOf<RunStore.RunRecord?>(null) }
            var displayedLogRecord by remember { mutableStateOf<RunStore.RunRecord?>(null) }
            var showClearRecordsConfirm by remember { mutableStateOf(false) }
            var showBridgeSelectDialog by remember { mutableStateOf(false) }
            var dialogSelectedBridge by remember { mutableStateOf(rootState.defaultShellBridge) }
            var dialogRememberChoice by remember { mutableStateOf(rootState.rememberShellBridgeChoice) }
            val showBanner: (String) -> Unit = { msg ->
                bannerText = msg
                bannerTick++
            }
            LaunchedEffect(bannerText, bannerTick) {
                if (bannerText != null) {
                    delay(2400)
                    bannerText = null
                }
            }
            LaunchedEffect(logDialogBannerVisible, logDialogBannerTick) {
                if (logDialogBannerVisible) {
                    delay(2200)
                    logDialogBannerVisible = false
                }
            }
            LaunchedEffect(selectedLogRecord) {
                if (selectedLogRecord == null) {
                    logDialogBannerVisible = false
                }
            }
            LaunchedEffect(rootState.uiMessage) {
                rootState.uiMessage?.let {
                    showBanner(it)
                    rootState.clearUiMessage()
                }
            }

            // ---------- 更新检查（GitHub + 镜像多源） ----------
            var isUpdateDialogOpen by remember { mutableStateOf(false) }
            var updateChecking by remember { mutableStateOf(false) }
            var updateResult by remember { mutableStateOf<UpdateChecker.Result?>(null) }
            var updateFastest by remember { mutableStateOf<UpdateChecker.Fastest?>(null) }
            var updateProbing by remember { mutableStateOf(false) }
            var updatePendingOpen by remember { mutableStateOf(false) }
            val updateDownloadOpenedMsg = stringResource(R.string.update_download_opened)
            val updateDownloadFailedMsg = stringResource(R.string.update_download_failed)
            val updateSkipDoneMsg = stringResource(R.string.update_skip_done)
            val updateProbingMsg = stringResource(R.string.update_banner_probing)
            val updateOpenedFmt = stringResource(R.string.update_banner_opened_fmt)

            // 用测速胜出的源打开下载；测速全失败时退回原来的候选列表。
            fun openFastest(rel: UpdateChecker.Release, fast: UpdateChecker.Fastest?) {
                updatePendingOpen = false
                if (fast != null && UpdateChecker.openUrl(appContext, fast.url)) {
                    showBanner(String.format(updateOpenedFmt, UpdateChecker.describe(fast)))
                } else if (UpdateChecker.openDownload(appContext, rel)) {
                    showBanner(updateDownloadOpenedMsg)
                } else {
                    showBanner(updateDownloadFailedMsg)
                }
            }

            // GitHub 直连与各镜像并发测速（各取 96 KB 样本），选速度最快的。
            fun startSpeedProbe(rel: UpdateChecker.Release, openAfter: Boolean) {
                updatePendingOpen = openAfter
                if (updateProbing) return
                updateProbing = true
                UpdateChecker.pickFastest(rel) { best ->
                    updateProbing = false
                    updateFastest = best
                    if (updatePendingOpen) openFastest(rel, best)
                }
            }

            fun runUpdateCheck(manual: Boolean) {
                if (updateChecking) return
                updateChecking = true
                updateResult = null
                updateFastest = null
                updateProbing = false
                updatePendingOpen = false
                if (manual) isUpdateDialogOpen = true
                val p = prefs
                UpdateChecker.check(appContext) { res ->
                    updateChecking = false
                    updateResult = res
                    p.lastUpdateCheckAt = System.currentTimeMillis()
                    p.updateCheckVersionCode = BuildConfig.VERSION_CODE
                    val rel = res.release
                    val fresh = res.ok && rel != null &&
                        UpdateChecker.isNewer(rel.tag, BuildConfig.VERSION_NAME)
                    val skipped = rel != null && rel.tag == p.skippedUpdateTag
                    // 手动检查一定显示结果；启动检查只在新版本、且用户没点过“不再提醒”时弹窗
                    if (manual || (fresh && !skipped)) {
                        isUpdateDialogOpen = true
                    }
                    // 有新版本就先把各源速度测出来，弹窗里直接显示“下载源”
                    if (fresh && rel != null && (manual || !skipped)) {
                        startSpeedProbe(rel, openAfter = false)
                    }
                }
            }

            // 每次回到前台都尝试检查更新：5 分钟内不重复；刚装上新版本（versionCode 变了）
            // 时立即查一次；提权运行中不打扰。
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                if (rootState.running) return@LifecycleEventEffect
                val p = Prefs(appContext)
                if (!p.updateCheckEnabled) return@LifecycleEventEffect
                val interval = 5L * 60 * 1000
                val recent = System.currentTimeMillis() - p.lastUpdateCheckAt < interval
                val versionChanged = p.updateCheckVersionCode != BuildConfig.VERSION_CODE
                if (recent && !versionChanged) return@LifecycleEventEffect
                runUpdateCheck(manual = false)
            }

            // 系统与应用主题状态
            val systemDark = isSystemInDarkTheme()
            // 默认深色；用户可切换浅色或跟随系统
            var themeMode by remember { mutableIntStateOf(prefs.themeMode) }
            val isDark = when (themeMode) {
                1 -> false
                2 -> true
                else -> systemDark
            }

            // 动态响应深浅色切换，确保浅色模式下状态栏文字为深色，深色模式下为浅色
            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    }
                )
                onDispose {}
            }
            var backgroundMode by remember {
                mutableStateOf(
                    runCatching { BackgroundMode.valueOf(prefs.backgroundMode) }
                        .getOrDefault(BackgroundMode.LIQUID_GLASS)
                )
            }
            var wallpaperConfig by remember {
                mutableStateOf(
                    WallpaperConfig(
                        uri = prefs.wallpaperUri?.let { Uri.parse(it) },
                        presetId = prefs.wallpaperPreset,
                        blurRadius = prefs.wallpaperBlur,
                        dimAlpha = prefs.wallpaperDim,
                        scaleMode = prefs.wallpaperScale
                    )
                )
            }
            var heroAnimationType by remember {
                mutableStateOf(
                    runCatching { HeroAnimationType.valueOf(prefs.heroAnimation) }
                        .getOrDefault(HeroAnimationType.CLASSIC_RADAR)
                )
            }
            var heroCardAlpha by remember { mutableFloatStateOf(prefs.heroAlpha) }
            var heroCardHeight by remember { mutableFloatStateOf(prefs.heroCardHeight) }
            var isPredictiveBackEnabled by remember { mutableStateOf(prefs.predictiveBack) }

            LaunchedEffect(themeMode) { prefs.themeMode = themeMode }
            LaunchedEffect(backgroundMode) { prefs.backgroundMode = backgroundMode.name }
            LaunchedEffect(heroAnimationType) { prefs.heroAnimation = heroAnimationType.name }
            LaunchedEffect(heroCardAlpha) { prefs.heroAlpha = heroCardAlpha }
            LaunchedEffect(heroCardHeight) { prefs.heroCardHeight = heroCardHeight }
            LaunchedEffect(isPredictiveBackEnabled) { prefs.predictiveBack = isPredictiveBackEnabled }
            // 旧版本存的是 content:// URI，重启后可能失去读取权限：复制到私有目录再保存
            LaunchedEffect(Unit) {
                val wc = wallpaperConfig
                if (wc.uri != null && wc.uri.scheme == "content") {
                    val copied = withContext(Dispatchers.IO) {
                        runCatching {
                            val dir = java.io.File(appContext.filesDir, "wallpaper").apply { mkdirs() }
                            val f = java.io.File(dir, "custom_wallpaper.img")
                            appContext.contentResolver.openInputStream(wc.uri)?.use { input ->
                                f.outputStream().use { output -> input.copyTo(output) }
                            }
                            Uri.fromFile(f)
                        }.getOrNull()
                    }
                    if (copied != null) {
                        wallpaperConfig = wc.copy(uri = copied)
                    }
                }
            }
            LaunchedEffect(wallpaperConfig) {
                prefs.wallpaperUri = wallpaperConfig.uri?.toString()
                prefs.wallpaperPreset = wallpaperConfig.presetId
                prefs.wallpaperBlur = wallpaperConfig.blurRadius
                prefs.wallpaperDim = wallpaperConfig.dimAlpha
                prefs.wallpaperScale = wallpaperConfig.scaleMode
            }
            var isCreditsDialogOpen by remember { mutableStateOf(false) }
            var isWallpaperStudioOpen by remember { mutableStateOf(false) }
            var isDonateDialogOpen by remember { mutableStateOf(false) }

            val appAeroBlurRadius by animateFloatAsState(
                targetValue = if (isCreditsDialogOpen || isWallpaperStudioOpen || isDonateDialogOpen || isUpdateDialogOpen || selectedLogRecord != null || showClearRecordsConfirm || showBridgeSelectDialog || rootState.residueDialogVisible || rootState.showSoftRebootDialog || rootState.managerUpdateDialogVisible || rootState.managerDowngradeDialogVisible || rootState.versionPickerManager != null || rootState.pairingNotifDialogVisible || rootState.deletePairingDialogVisible || rootState.autoRootGuardDialogVisible) 36f else 0f,
                animationSpec = spring(
                    stiffness = Spring.StiffnessMediumLow,
                    dampingRatio = Spring.DampingRatioNoBouncy
                ),
                label = "appAeroBlur"
            )

            // 4个核心模块选项卡 Pager 控制器
            var savedPageIndex by rememberSaveable { mutableIntStateOf(0) }
        val pagerState = rememberPagerState(initialPage = savedPageIndex, pageCount = { 4 })
        LaunchedEffect(pagerState.currentPage) { savedPageIndex = pagerState.currentPage }
            val coroutineScope = rememberCoroutineScope()

            // 离开设置页时，自动关闭可能开启的弹窗
            LaunchedEffect(pagerState.currentPage) {
                if (pagerState.currentPage != 3) {
                    isWallpaperStudioOpen = false
                    isCreditsDialogOpen = false
                    isDonateDialogOpen = false
                }
            }

            // ---------- 赞赏提示：累计 5 次临时 Root 成功后，首次打开界面主动弹一次 ----------
            // 只主动弹一次：先落盘“已提示”再展示，进程被杀/强制停止也不会重复弹；
            // 用户从设置里自己打开赞赏码不影响这个标记，二者互不干扰。
            LaunchedEffect(Unit) {
                if (prefs.donatePromptShown) return@LaunchedEffect
                val okCount = withContext(Dispatchers.IO) {
                    runCatching { RunStore.list(appContext).count { it.ok } }.getOrDefault(0)
                }
                if (okCount < DONATE_PROMPT_MIN_OK) return@LaunchedEffect
                // 避开正在进行的提权 / 其它弹窗；最多等 20 秒，等不到就留到下次启动
                var waited = 0L
                while (waited < 20_000L) {
                    val busy = rootState.running || isUpdateDialogOpen || isCreditsDialogOpen ||
                        isWallpaperStudioOpen || selectedLogRecord != null || showClearRecordsConfirm ||
                        showBridgeSelectDialog || rootState.residueDialogVisible ||
                        rootState.showSoftRebootDialog || rootState.versionPickerManager != null ||
                        rootState.pairingNotifDialogVisible || rootState.deletePairingDialogVisible ||
                        rootState.autoRootGuardDialogVisible
                    if (!busy) break
                    delay(500)
                    waited += 500
                }
                if (waited >= 20_000L) return@LaunchedEffect
                delay(1200)
                withContext(Dispatchers.IO) { prefs.donatePromptShown = true }
                isDonateDialogOpen = true
            }

            // 跨选项卡物理全景飞越导航控制器（越过中间每一个页面平滑飞掠，绝无跳帧）
            var pageFlightJob by remember { mutableStateOf<Job?>(null) }
            var flightStartPage by remember { mutableFloatStateOf(0f) }
            var flightTargetPage by remember { mutableFloatStateOf(0f) }
            var isFlightActive by remember { mutableStateOf(false) }

            val navigateFlyToPage: (Int) -> Unit = { targetIndex ->
                pageFlightJob?.cancel()
                val startFloat = pagerState.currentPage + pagerState.currentPageOffsetFraction
                val targetFloat = targetIndex.toFloat()
                val distance = abs(targetFloat - startFloat)
                if (distance > 0.005f) {
                    flightStartPage = startFloat
                    flightTargetPage = targetFloat
                    isFlightActive = true

                    // 距离自适应物理飞跃时长（1页约 270ms，3页约 410ms）：轻盈利落，帧帧相扣绝不跳页
                    val duration = (200 + distance * 70).toInt().coerceIn(220, 420)
                    val durationNanos = duration * 1_000_000L
                    val easing = FastOutSlowInEasing

                    pageFlightJob = coroutineScope.launch {
                        try {
                            val startTime = withFrameNanos { it }
                            while (true) {
                                val frameTime = withFrameNanos { it }
                                val playTime = (frameTime - startTime).coerceAtLeast(0L)
                                val fraction = (playTime.toFloat() / durationNanos).coerceIn(0f, 1f)
                                val eased = easing.transform(fraction)
                                val currentVal = startFloat + (targetFloat - startFloat) * eased
                                val targetPage = kotlin.math.round(currentVal).toInt().coerceIn(0, 3)
                                val offset = (currentVal - targetPage).coerceIn(-0.5f, 0.5f)
                                pagerState.scrollToPage(targetPage, offset)
                                if (fraction >= 1f) break
                            }
                            pagerState.scrollToPage(targetIndex, 0f)
                        } finally {
                            isFlightActive = false
                        }
                    }
                }
            }

            // Android 原生预测性返回手势：在子页面返回首页（Tab 0）。
            // 运行中在 Root 页按返回也应“飞回首页”（这是产品预期行为），
            // 首页再按返回才由上面的 BackHandler 切到后台继续跑。
            if (isPredictiveBackEnabled && pagerState.currentPage > 0 && !isCreditsDialogOpen && !isWallpaperStudioOpen && selectedLogRecord == null && !showClearRecordsConfirm && !showBridgeSelectDialog && !rootState.residueDialogVisible && !rootState.showSoftRebootDialog && !rootState.managerUpdateDialogVisible && !rootState.managerDowngradeDialogVisible && rootState.versionPickerManager == null && !rootState.pairingNotifDialogVisible && !rootState.deletePairingDialogVisible) {
                PredictiveBackHandler(enabled = true) { progressFlow ->
                    try {
                        progressFlow.collect {
                            // 收集系统原生预测返回进度
                        }
                        navigateFlyToPage(0)
                    } catch (e: Exception) {
                        // 手势撤销或中断
                    }
                }
            }

            // 采用 derivedStateOf 仅使底栏滑块响应浮点偏移，彻底避免全屏幕 Root 发生每帧重复重组
            val continuousPage by remember {
                derivedStateOf {
                    pagerState.currentPage + pagerState.currentPageOffsetFraction
                }
            }

            // 捕获页面内容真实图层，提供底层内容到液态玻璃底栏的高保真物理折射与模糊
            val contentBackdrop = rememberLayerBackdrop()

            // 计算顶部状态栏无感渐弱高斯虚化参数与硬件滤镜
            val density = LocalDensity.current
            val statusBarPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding().let {
                if (it > 20.dp) it else 48.dp
            }
            val fadeZoneHeight = statusBarPadding + 38.dp
            val fadeHeightPx = with(density) { fadeZoneHeight.toPx() }
            val maxRadiusPx = with(density) { 18.dp.toPx() }

            val screenWidthPx = androidx.compose.ui.platform.LocalContext.current
                .resources.displayMetrics.widthPixels.toFloat()

            // 分离式（水平+垂直）可变半径高斯磨砂：逐像素连续采样，无离散重影
            val rawProgressiveTopBlur = remember(fadeHeightPx, maxRadiusPx, screenWidthPx) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && fadeHeightPx > 0f) {
                    createProgressiveTopBlurEffect(
                        fadeHeightPx = fadeHeightPx,
                        maxRadiusPx = maxRadiusPx,
                        widthPx = screenWidthPx
                    )
                } else null
            }
            val progressiveTopBlurEffect = remember(rawProgressiveTopBlur) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    rawProgressiveTopBlur?.asComposeRenderEffect()
                } else null
            }

            val localizedContext = remember(appContext, appLanguage) {
                I18n.applyLocaleContext(appContext, appLanguage)
            }

            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalActivityResultRegistryOwner provides this@MainActivity
            ) {
            ProvideDeviceTilt(
                enabled = !rootState.running && backgroundMode != BackgroundMode.MINIMAL_CLEAN
            ) {
            LiquidGlassTheme(darkTheme = isDark) {
                // 环境流体全屏动态背景
                AmbientFluidBackground(
                    mode = backgroundMode,
                    wallpaperConfig = wallpaperConfig,
                    isDark = isDark
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        // 主界面图层（含全页面 Pager 与液态玻璃底栏），弹窗开启时在保留顶部渐弱虚化基底的同时平滑叠加全屏虚化，彻底杜绝顶部虚化瞬失跳变
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        if (appAeroBlurRadius > 0.5f) {
                                            val qRadius = ((appAeroBlurRadius * 2f).toInt() / 2f).coerceAtLeast(0.5f)
                                            val fullBlur = android.graphics.RenderEffect.createBlurEffect(
                                                qRadius,
                                                qRadius,
                                                android.graphics.Shader.TileMode.CLAMP
                                            )
                                            renderEffect = if (rawProgressiveTopBlur != null) {
                                                android.graphics.RenderEffect.createChainEffect(
                                                    fullBlur,
                                                    rawProgressiveTopBlur
                                                ).asComposeRenderEffect()
                                            } else {
                                                fullBlur.asComposeRenderEffect()
                                            }
                                        } else {
                                            renderEffect = progressiveTopBlurEffect
                                        }
                                    }
                                }
                        ) {
                        // -----------------------------------------------------------------
                        // 【主屏水平滑动页面容器 (HorizontalPager)】
                        // 承载 4 大页面，并在 Layer 绘制阶段直接叠加原生硬件加速的横向运动模糊滤镜
                        // -----------------------------------------------------------------
                        HorizontalPager(
                            state = pagerState,
                            beyondViewportPageCount = 4, // 预载全量 4 个页面，跨页面（如 0 到 3）跳转时彻底消除临时重组与测量卡顿
                            modifier = Modifier
                                .fillMaxSize()
                                .layerBackdrop(contentBackdrop)
                                .graphicsLayer {
                                    // Android 12+ (API 31+) 原生硬件加速动态运动模糊渲染
                                    // 彻底消除卡顿优化：在 RenderNode 绘制层直接读取滑动进度，不触发任何 Compose 重组
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (pagerState.isScrollInProgress || isFlightActive)) {
                                        val currentPos = pagerState.currentPage + pagerState.currentPageOffsetFraction
                                        val rawBlur: Float = if (isFlightActive) {
                                            // 点击底栏跨页飞掠：以全程物理位移解算正弦钟形包络曲线（在中点速度最高处模糊最浓烈，两端平滑收敛）
                                            val flightSpan = abs(flightTargetPage - flightStartPage)
                                            val progress = if (flightSpan > 0.001f) {
                                                ((currentPos - flightStartPage) / (flightTargetPage - flightStartPage)).coerceIn(0f, 1f)
                                            } else 0f
                                            val bell = sin(progress * Math.PI.toFloat()).coerceIn(0f, 1f)
                                            bell * 22f // 飞跃时拥有强烈的流动感与动态模糊
                                        } else {
                                            // 用户手指直接横向滑屏
                                            val bell = sin(abs(pagerState.currentPageOffsetFraction) * Math.PI.toFloat()).coerceIn(0f, 1f)
                                            bell * 16f
                                        }

                                        if (rawBlur > 0.8f) {
                                            // 0.5dp 精度量化步长，避免极微小的浮点波动引起 Skia 着色器频繁重编
                                            val quantizedBlurX = ((rawBlur * 2f).toInt() / 2f).coerceIn(1f, 26f)
                                            renderEffect = android.graphics.RenderEffect.createBlurEffect(
                                                quantizedBlurX,
                                                0.01f, // 垂直方向设为极小值 0.01f（必须大于0避免系统抛出异常），呈现纯正横向定向光学运动模糊
                                                android.graphics.Shader.TileMode.CLAMP
                                            ).asComposeRenderEffect()
                                        } else {
                                            renderEffect = null
                                        }
                                    } else {
                                        renderEffect = null
                                    }
                                }
                        ) { pageIndex ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clipToBounds()
                            ) {
                                when (pageIndex) {
                                    0 -> {
                                        val installShellHint = stringResource(R.string.home_spec_install_shell_service)
                                        HomeScreen(
                                        backgroundMode = backgroundMode,
                                        isDark = isDark,
                                        state = rootState,
                                        heroAnimationType = heroAnimationType,
                                        onHeroAnimationTypeChange = { heroAnimationType = it },
                                        heroCardAlpha = heroCardAlpha,
                                        onHeroCardAlphaChange = { heroCardAlpha = it },
                                        heroCardHeight = heroCardHeight,
                                        onHeroCardHeightChange = { heroCardHeight = it },
                                        onNavigateToRoot = { navigateFlyToPage(1) },
                                        onNavigateToLogs = { navigateFlyToPage(2) },
                                        onOpenManager = {
                                            rootState.openManager()
                                        },
                                        onOpenStellar = {
                                            if (rootState.preferBuiltInBridge) {
                                                rootState.connectBuiltInWithBanner(showSuccessBanner = true)
                                            } else {
                                                val hasShizuku = rootState.shizukuInstalled
                                                val hasStellar = Shell.isPackageInstalled(appContext, Shell.STELLAR_PKG)
                                                when {
                                                    hasShizuku && hasStellar -> {
                                                        if (rootState.rememberShellBridgeChoice) {
                                                            activateShellBridge(appContext, rootState.defaultShellBridge, showBanner)
                                                        } else {
                                                            dialogSelectedBridge = if (rootState.defaultShellBridge == "STELLAR") "STELLAR" else "SHIZUKU"
                                                            dialogRememberChoice = rootState.rememberShellBridgeChoice
                                                            showBridgeSelectDialog = true
                                                        }
                                                    }
                                                    hasShizuku -> activateShellBridge(appContext, "SHIZUKU", showBanner)
                                                    hasStellar -> activateShellBridge(appContext, "STELLAR", showBanner)
                                                    rootState.builtInPaired -> rootState.connectBuiltInWithBanner(showSuccessBanner = true)
                                                    else -> showBanner(installShellHint)
                                                }
                                            }
                                        },
                                        onShowBanner = showBanner
                                    )
                                    }
                                    1 -> RootScreen(
                                        state = rootState,
                                        backgroundMode = backgroundMode,
                                        isDark = isDark,
                                        onOpenManager = {
                                            rootState.openManager()
                                        }
                                    )
                                    2 -> LogsScreen(
                                        state = rootState,
                                        backgroundMode = backgroundMode,
                                        isDark = isDark,
                                        onOpenLog = {
                                            displayedLogRecord = it
                                            selectedLogRecord = it
                                        },
                                        onRequestClear = { showClearRecordsConfirm = true }
                                    )
                                    3 -> SettingsScreen(
                                        state = rootState,
                                        currentMode = backgroundMode,
                                        onModeChange = { backgroundMode = it },
                                        wallpaperConfig = wallpaperConfig,
                                        onWallpaperConfigChange = { wallpaperConfig = it },
                                        heroAnimationType = heroAnimationType,
                                        onHeroAnimationTypeChange = { heroAnimationType = it },
                                        heroCardAlpha = heroCardAlpha,
                                        onHeroCardAlphaChange = { heroCardAlpha = it },
                                        heroCardHeight = heroCardHeight,
                                        onHeroCardHeightChange = { heroCardHeight = it },
                                        isDark = isDark,
                                        themeMode = themeMode,
                                        onThemeModeChange = { themeMode = it },
                                        appLanguage = appLanguage,
                                        onAppLanguageChange = { appLanguage = it },
                                        isPredictiveBackEnabled = isPredictiveBackEnabled,
                                        onPredictiveBackToggle = { isPredictiveBackEnabled = it },
                                        onOpenCreditsDialog = { isCreditsDialogOpen = true },
                                        onCheckUpdate = { runUpdateCheck(manual = true) },
                                        onOpenDonateDialog = { isDonateDialogOpen = true },
                                        isCurrentPage = (pagerState.currentPage == 3),
                                        isWallpaperStudioOpen = isWallpaperStudioOpen,
                                        onOpenWallpaperStudio = { isWallpaperStudioOpen = true }
                                    )
                                }
                            }
                        }

                        // -----------------------------------------------------------------
                        // 【悬浮苹果液态玻璃底栏 (Floating Liquid Glass Bottom Bar)】
                        // 支持长按滑动、真实机械触觉反馈与连续联动
                        // -----------------------------------------------------------------
                        LiquidGlassBottomBar(
                            selectedIndex = pagerState.currentPage,
                            selectedFraction = continuousPage,
                            onTabSelected = { targetIndex ->
                                navigateFlyToPage(targetIndex)
                            },
                            // 底栏长按/拖拽时实时向 Pager 传递无级连续坐标，让页面跟着手指一起动
                            onScrubbing = { floatPage ->
                                pageFlightJob?.cancel()
                                coroutineScope.launch {
                                    val nearest = kotlin.math.round(floatPage).toInt().coerceIn(0, 3)
                                    val pageOffset = (floatPage - nearest).coerceIn(-0.5f, 0.5f)
                                    pagerState.scrollToPage(nearest, pageOffset)
                                }
                            },
                            // 拖拽释放时自然吸附回弹至目标选项卡
                            onScrubRelease = { finalTab ->
                                navigateFlyToPage(finalTab)
                            },
                            backgroundMode = backgroundMode,
                            isDark = isDark,
                            backdrop = contentBackdrop,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                        )

                        // -----------------------------------------------------------------
                        // 【顶部悬浮液态玻璃状态栏透景条 (Liquid Glass Status Bar)】
                        // 覆盖状态栏区域，对经过其下方的滑动页面卡片实施真实硬件高斯虚化与光学透镜折射
                        // -----------------------------------------------------------------
                        LiquidGlassStatusBar(
                            isDark = isDark,
                            backdrop = contentBackdrop,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )

                        }

                        // 【最顶层弹窗图层 (Top-Level Modal Layer)】
                        // 处于全屏最上方，绝对覆盖底栏、页面与一切背景
                        OpenSourceCreditsDialog(
                            isOpen = isCreditsDialogOpen,
                            isDark = isDark,
                            backdrop = contentBackdrop,
                            onDismiss = { isCreditsDialogOpen = false }
                        )

                        WallpaperAdjustDialog(
                            isOpen = isWallpaperStudioOpen,
                            currentConfig = wallpaperConfig,
                            isDark = isDark,
                            isNativeFluidActive = (backgroundMode == BackgroundMode.LIQUID_GLASS),
                            backdrop = contentBackdrop,
                            onDismiss = { isWallpaperStudioOpen = false },
                            onApply = { newConfig ->
                                wallpaperConfig = newConfig
                                backgroundMode = if (newConfig.uri == null && newConfig.presetId == com.KozOnekey.components.PRESET_DEFAULT_FLUID) {
                                    BackgroundMode.LIQUID_GLASS
                                } else {
                                    BackgroundMode.CUSTOM_WALLPAPER
                                }
                            },
                            onReset = {
                                wallpaperConfig = WallpaperConfig()
                                backgroundMode = BackgroundMode.LIQUID_GLASS
                            }
                        )

                        // ---- 更新检查弹窗（同款玻璃窗口：预测性返回 + backdrop 虚化 + 弹簧动画） ----
                        UpdateDialog(
                            visible = isUpdateDialogOpen,
                            isDark = isDark,
                            checking = updateChecking,
                            result = updateResult,
                            currentVersion = BuildConfig.VERSION_NAME,
                            onDismiss = { isUpdateDialogOpen = false },
                            onDownload = { rel ->
                                val fast = updateFastest
                                if (fast != null) {
                                    openFastest(rel, fast)
                                } else {
                                    showBanner(updateProbingMsg)
                                    startSpeedProbe(rel, openAfter = true)
                                }
                            },
                            downloadSource = updateFastest?.let { UpdateChecker.describe(it) },
                            downloadProbing = updateProbing,
                            onSkipRemind = { rel ->
                                prefs.skippedUpdateTag = rel.tag
                                isUpdateDialogOpen = false
                                showBanner(updateSkipDoneMsg)
                            },
                            onRetry = { runUpdateCheck(manual = true) },
                            backdrop = contentBackdrop
                        )

                        // ---- 赞赏支持（同款玻璃弹窗，二维码白底卡片） ----
                        DonateDialog(
                            visible = isDonateDialogOpen,
                            isDark = isDark,
                            onDismiss = { isDonateDialogOpen = false },
                            backdrop = contentBackdrop
                        )

                        // ---- 版本选择（与开源致谢/日志详情同款居中玻璃弹窗 + backdrop 虚化） ----
    // 始终保留在组合中，交给 GlassDialog 内部的 AnimatedVisibility 播放进入/退出动画
    val versionPickMgr = rootState.versionPickerManager
    VersionPickerDialog(
        visible = versionPickMgr != null,
        state = rootState,
        m = versionPickMgr ?: rootState.selectedManager,
        isDark = isDark,
        backdrop = contentBackdrop,
        onDismiss = { rootState.dismissVersionPicker() }
    )

    // ---- 运行日志详情（与开源致谢同款：同层 overlay + backdrop 虚化） ----
                        val logDialogRec = displayedLogRecord
                        if (logDialogRec != null) {
                            val rec = logDialogRec
                            val logText = remember(rec) { RunStore.readLog(rec) }
                            val logDialogHaptic = rememberHapticFeedback()
                            val copiedMsg = stringResource(R.string.common_copied)
                            GlassDialog(
                                visible = selectedLogRecord != null,
                                isDark = isDark,
                                icon = if (rec.ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                iconTint = if (rec.ok) Color(0xFF10B981) else Color(0xFFEF4444),
                                title = if (rec.ok) stringResource(R.string.logs_detail_title_ok) else stringResource(R.string.logs_detail_title_fail),
                                subtitle = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                                    .format(java.util.Date(rec.time)) + " · " + durationText(LocalContext.current, rec.seconds, rec.estimated),
                                onDismiss = { selectedLogRecord = null },
                                backdrop = contentBackdrop
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(360.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (isDark) Color(0x33000000) else Color(0x0A000000))
                                        .overscrollHapticFeedback(logDialogHaptic)
                                        .verticalScroll(rememberScrollState())
                                        .padding(12.dp)
                                ) {
                                    Text(
                                        text = logText,
                                        fontSize = 10.sp,
                                        lineHeight = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
                                    )
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                GlassDialogActionRow {
                                    GlassDialogActionButton(stringResource(R.string.common_copy), isDark) {
                                        val cm = appContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                            as android.content.ClipboardManager
                                        cm.setPrimaryClip(android.content.ClipData.newPlainText("KozRoot-log", logText))
                                        logDialogBannerText = copiedMsg
                                        logDialogBannerVisible = true
                                        logDialogBannerTick++
                                    }
                                    GlassDialogActionButton(stringResource(R.string.common_export), isDark) {
                                        ShareUtil.shareText(appContext, "KozRoot 运行日志", logText)
                                    }
                                    GlassDialogActionButton(stringResource(R.string.common_delete), isDark, danger = true) {
                                        rec.file.delete()
                                        rootState.refreshRecords()
                                        selectedLogRecord = null
                                    }
                                }
                            }
                        }

                        // ---- 清除运行记录确认（同款玻璃窗口） ----
                        GlassDialog(
                            visible = showClearRecordsConfirm,
                            isDark = isDark,
                            icon = Icons.Rounded.DeleteOutline,
                            iconTint = Color(0xFFEF4444),
                            title = stringResource(R.string.logs_clear_confirm_title),
                            subtitle = stringResource(R.string.logs_clear_confirm_sub),
                            onDismiss = { showClearRecordsConfirm = false },
                            backdrop = contentBackdrop
                        ) {
                            Text(
                                text = stringResource(R.string.logs_clear_confirm_msg),
                                fontSize = 13.sp,
                                color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF334155)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            GlassDialogActionRow {
                                GlassDialogActionButton(stringResource(R.string.common_cancel), isDark) { showClearRecordsConfirm = false }
                                GlassDialogActionButton(stringResource(R.string.common_delete), isDark, danger = true) {
                                    RunStore.deleteAll(appContext)
                                    rootState.refreshRecords()
                                    showClearRecordsConfirm = false
                                }
                            }
                        }

                        // ---- 内核残留提示（与日志/致谢同款液态玻璃弹窗） ----
                        GlassDialog(
                            visible = rootState.residueDialogVisible,
                            isDark = isDark,
                            icon = Icons.Rounded.WarningAmber,
                            iconTint = Color(0xFFF59E0B),
                            title = stringResource(R.string.residue_title),
                            subtitle = stringResource(R.string.residue_subtitle),
                            onDismiss = { rootState.residueCancel() },
                            backdrop = contentBackdrop
                        ) {
                            Text(
                                text = stringResource(R.string.residue_timer, rootState.residueTimerCount),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.residue_exploit, rootState.residueExploitCount),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.residue_desc),
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            GlassDialogActionRow {
                                GlassDialogActionButton(stringResource(R.string.residue_btn_reboot), isDark) { rootState.residueReboot() }
                                GlassDialogActionButton(stringResource(R.string.residue_btn_cancel), isDark) { rootState.residueCancel() }
                            }
                        }

                        // ---- 框架软重启确认弹窗（顶层悬浮，享受硬件级 contentBackdrop 虚化折射且绝不崩溃） ----
                        GlassDialog(
                            visible = rootState.showSoftRebootDialog,
                            isDark = isDark,
                            icon = Icons.Rounded.Refresh,
                            iconTint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                            title = stringResource(R.string.soft_reboot_dialog_title),
                            subtitle = stringResource(R.string.soft_reboot_dialog_sub),
                            onDismiss = { rootState.showSoftRebootDialog = false },
                            backdrop = contentBackdrop
                        ) {
                            Text(
                                text = stringResource(R.string.soft_reboot_dialog_content),
                                color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569),
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp
                            )
                            Spacer(modifier = Modifier.height(18.dp))
                            GlassDialogActionRow {
                                GlassDialogActionButton(stringResource(R.string.common_cancel), isDark) {
                                    rootState.showSoftRebootDialog = false
                                }
                                GlassDialogActionButton(stringResource(R.string.soft_reboot_btn_confirm), isDark) {
                                    rootState.showSoftRebootDialog = false
                                    rootState.softReboot()
                                }
                            }
                        }

                        // ---- Shell 权限桥选择弹窗（当 Shizuku 与 Stellar 同时存在且未记住选择时弹出） ----
                        GlassDialog(
                            visible = showBridgeSelectDialog,
                            isDark = isDark,
                            icon = Icons.Rounded.AccountTree,
                            iconTint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                            title = stringResource(R.string.dialog_select_shell_title),
                            subtitle = stringResource(R.string.dialog_select_shell_subtitle),
                            onDismiss = { showBridgeSelectDialog = false },
                            backdrop = contentBackdrop
                        ) {
                            val haptic = rememberHapticFeedback()
                            val shizukuStatus = if (Shell.isShizukuGranted()) {
                                stringResource(R.string.bridge_status_connected_granted)
                            } else if (Shell.isShizukuAvailable()) {
                                stringResource(R.string.bridge_status_running_pending)
                            } else {
                                stringResource(R.string.bridge_status_not_running)
                            }
                            val stellarStatus = if (Shell.isStellarGranted()) {
                                stringResource(R.string.bridge_status_connected_granted)
                            } else if (Shell.isStellarAvailable()) {
                                stringResource(R.string.bridge_status_running_pending)
                            } else {
                                stringResource(R.string.bridge_status_not_running)
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                BridgeOptionCard(
                                    title = "Shizuku",
                                    subtitle = shizukuStatus,
                                    isSelected = (dialogSelectedBridge == "SHIZUKU"),
                                    isDark = isDark,
                                    onClick = {
                                        haptic.perform(com.KozOnekey.effects.HapticType.CLICK)
                                        dialogSelectedBridge = "SHIZUKU"
                                    }
                                )

                                BridgeOptionCard(
                                    title = "Stellar",
                                    subtitle = stellarStatus,
                                    isSelected = (dialogSelectedBridge == "STELLAR"),
                                    isDark = isDark,
                                    onClick = {
                                        haptic.perform(com.KozOnekey.effects.HapticType.CLICK)
                                        dialogSelectedBridge = "STELLAR"
                                    }
                                )
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        haptic.perform(com.KozOnekey.effects.HapticType.CLICK)
                                        dialogRememberChoice = !dialogRememberChoice
                                    }
                                    .padding(vertical = 4.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val checkBorder = if (dialogRememberChoice) {
                                    if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
                                } else {
                                    if (isDark) Color(0xFF475569) else Color(0xFFCBD5E1)
                                }
                                val checkBg = if (dialogRememberChoice) {
                                    if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
                                } else {
                                    Color.Transparent
                                }

                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(checkBg)
                                        .border(1.5.dp, checkBorder, RoundedCornerShape(6.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (dialogRememberChoice) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(10.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.dialog_bridge_remember_title),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
                                    )
                                    Text(
                                        text = stringResource(R.string.dialog_bridge_remember_sub),
                                        fontSize = 11.sp,
                                        color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(18.dp))

                            GlassDialogActionRow {
                                GlassDialogActionButton(stringResource(R.string.common_cancel), isDark) {
                                    showBridgeSelectDialog = false
                                }
                                GlassDialogActionButton(stringResource(R.string.common_confirm), isDark) {
                                    showBridgeSelectDialog = false
                                    rootState.updateRememberShellBridgeChoice(dialogRememberChoice)
                                    rootState.updateDefaultShellBridge(dialogSelectedBridge)
                                    activateShellBridge(appContext, dialogSelectedBridge, showBanner)
                                }
                            }
                        }

                        // ---- 发现新版管理器更新提示弹窗（应用统一液态玻璃风格） ----
                        GlassDialog(
                            visible = rootState.managerUpdateDialogVisible,
                            isDark = isDark,
                            icon = Icons.Rounded.SystemUpdate,
                            iconTint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                            title = "发现新版管理器",
                            subtitle = "${rootState.pendingManager?.displayName ?: ""} · ${rootState.pendingVersion?.title ?: ""} ${rootState.pendingVersion?.versionCodeStr ?: ""}",
                            onDismiss = { rootState.dismissManagerVersionDialogs(applySelection = false) },
                            backdrop = contentBackdrop
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isDark) Color(0x14FFFFFF) else Color(0x0A000000))
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column {
                                        Text(
                                            text = "当前已安装",
                                            fontSize = 11.sp,
                                            color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = rootState.installedManagerVerName.ifEmpty { "旧版" },
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowForward,
                                        contentDescription = null,
                                        tint = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = "目标新版本",
                                            fontSize = 11.sp,
                                            color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "${rootState.pendingVersion?.versionCodeStr ?: "新版"}",
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF10B981)
                                        )
                                    }
                                }

                                Text(
                                    text = "检测到设备当前安装的版本较旧。是否立即将管理器更新至新版本？",
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569)
                                )

                                if (rootState.managerOperationMsg.isNotEmpty()) {
                                    Text(
                                        text = rootState.managerOperationMsg,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (rootState.managerOperationMsg.startsWith("✓")) Color(0xFF10B981) else Color(0xFFEF4444)
                                    )
                                }

                                Spacer(modifier = Modifier.height(6.dp))

                                GlassDialogActionRow {
                                    GlassDialogActionButton(
                                        text = "暂不更新",
                                        isDark = isDark,
                                        onClick = { rootState.dismissManagerVersionDialogs(applySelection = true) }
                                    )
                                    GlassDialogActionButton(
                                        text = if (rootState.managerOperationBusy) "正在更新..." else "立即更新",
                                        isDark = isDark,
                                        onClick = { if (!rootState.managerOperationBusy) rootState.performManagerUpdate() }
                                    )
                                }
                            }
                        }

                        // ---- 管理器版本过高冲突弹窗（应用统一液态玻璃风格） ----
                        GlassDialog(
                            visible = rootState.managerDowngradeDialogVisible,
                            isDark = isDark,
                            icon = Icons.Rounded.WarningAmber,
                            iconTint = Color(0xFFF59E0B),
                            title = "管理器版本过高",
                            subtitle = "${rootState.pendingManager?.displayName ?: ""} · 目标旧版: ${rootState.pendingVersion?.title ?: ""} ${rootState.pendingVersion?.versionCodeStr ?: ""}",
                            onDismiss = { rootState.dismissManagerVersionDialogs(applySelection = false) },
                            backdrop = contentBackdrop
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isDark) Color(0x14FFFFFF) else Color(0x0A000000))
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column {
                                        Text(
                                            text = "当前已安装 (较高)",
                                            fontSize = 11.sp,
                                            color = Color(0xFFF59E0B)
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = rootState.installedManagerVerName.ifEmpty { "新版本" },
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowBack,
                                        contentDescription = null,
                                        tint = Color(0xFFF59E0B),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = "目标旧版本",
                                            fontSize = 11.sp,
                                            color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "${rootState.pendingVersion?.versionCodeStr ?: "旧版"}",
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
                                        )
                                    }
                                }

                                Text(
                                    text = "当前安装的管理器版本高于目标旧版。Android 系统限制常规覆盖安装降级，请选择处理方式：",
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569)
                                )

                                if (rootState.managerOperationMsg.isNotEmpty()) {
                                    Text(
                                        text = rootState.managerOperationMsg,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (rootState.managerOperationMsg.startsWith("✓")) Color(0xFF10B981) else Color(0xFFEF4444)
                                    )
                                }

                                Spacer(modifier = Modifier.height(6.dp))

                                GlassDialogActionRow {
                                    GlassDialogActionButton(
                                        text = "取消",
                                        isDark = isDark,
                                        onClick = { rootState.dismissManagerVersionDialogs(applySelection = false) }
                                    )
                                    GlassDialogActionButton(
                                        text = if (rootState.managerOperationBusy) "正在降级..." else "尝试降级",
                                        isDark = isDark,
                                        onClick = { if (!rootState.managerOperationBusy) rootState.performManagerDowngrade() }
                                    )
                                    GlassDialogActionButton(
                                        text = if (rootState.managerOperationBusy) "处理中..." else "卸载并重装",
                                        isDark = isDark,
                                        danger = true,
                                        onClick = { if (!rootState.managerOperationBusy) rootState.performManagerUninstallAndReinstall() }
                                    )
                                }
                            }
                        }

                        // ---- 配对前引导开启通知权限弹窗 ----
                        GlassDialog(
                            visible = rootState.pairingNotifDialogVisible,
                            isDark = isDark,
                            icon = Icons.Rounded.WarningAmber,
                            iconTint = Color(0xFFF59E0B),
                            title = stringResource(R.string.adv_dialog_notif_title),
                            subtitle = stringResource(R.string.adv_dialog_notif_sub),
                            onDismiss = { rootState.pairingNotifDialogVisible = false },
                            backdrop = contentBackdrop
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    text = stringResource(R.string.adv_dialog_notif_body),
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569)
                                )
                                GlassDialogActionRow {
                                    GlassDialogActionButton(
                                        text = stringResource(R.string.common_cancel),
                                        isDark = isDark,
                                        onClick = { rootState.pairingNotifDialogVisible = false }
                                    )
                                    GlassDialogActionButton(
                                        text = stringResource(R.string.adv_dialog_notif_btn_go),
                                        isDark = isDark,
                                        onClick = {
                                            rootState.pairingNotifDialogVisible = false
                                            com.KozOnekey.adb.BuiltInAdbChannel.openAppNotificationSettings(appContext)
                                        }
                                    )
                                }
                            }
                        }

                        // ---- 删除内置无线调试配对信息确认弹窗 ----
                        GlassDialog(
                            visible = rootState.deletePairingDialogVisible,
                            isDark = isDark,
                            icon = Icons.Rounded.DeleteOutline,
                            iconTint = Color(0xFFEF4444),
                            title = stringResource(R.string.adv_dialog_del_title),
                            subtitle = stringResource(R.string.adv_dialog_del_sub),
                            onDismiss = { rootState.deletePairingDialogVisible = false },
                            backdrop = contentBackdrop
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    text = stringResource(R.string.adv_dialog_del_body),
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569)
                                )
                                GlassDialogActionRow {
                                    GlassDialogActionButton(
                                        text = stringResource(R.string.common_cancel),
                                        isDark = isDark,
                                        onClick = { rootState.deletePairingDialogVisible = false }
                                    )
                                    GlassDialogActionButton(
                                        text = stringResource(R.string.adv_dialog_del_confirm),
                                        isDark = isDark,
                                        danger = true,
                                        onClick = {
                                            rootState.deletePairingDialogVisible = false
                                            rootState.clearBuiltInPairing()
                                        }
                                    )
                                }
                            }
                        }

                        // ---- 连续两次提权中断后自动停用开机自动提权的提示（同款玻璃弹窗 + backdrop 虚化） ----
                        GlassDialog(
                            visible = rootState.autoRootGuardDialogVisible && guardDialogUiReady,
                            isDark = isDark,
                            icon = Icons.Rounded.WarningAmber,
                            iconTint = Color(0xFFF59E0B),
                            title = stringResource(R.string.autoboot_guard_dialog_title),
                            subtitle = stringResource(R.string.autoboot_guard_dialog_sub),
                            onDismiss = { rootState.dismissAutoRootGuardDialog(false) },
                            backdrop = contentBackdrop
                        ) {
                            Text(
                                text = stringResource(R.string.autoboot_guard_dialog_content),
                                color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF475569),
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp
                            )
                            Spacer(modifier = Modifier.height(18.dp))
                            GlassDialogActionRow {
                                GlassDialogActionButton(stringResource(R.string.autoboot_guard_btn_later), isDark) {
                                    rootState.dismissAutoRootGuardDialog(false)
                                }
                                GlassDialogActionButton(stringResource(R.string.autoboot_guard_btn_reenable), isDark) {
                                    rootState.dismissAutoRootGuardDialog(true)
                                }
                            }
                        }

                        // 单条运行日志详情窗口专属置顶轻提示：位于最高图层，直接从屏幕最下方滑入（不按底栏高度偏移）
                        AnimatedVisibility(
                            visible = logDialogBannerVisible && selectedLogRecord != null,
                            enter = fadeIn(animationSpec = tween(180)) + slideInVertically(
                                animationSpec = spring(
                                    stiffness = Spring.StiffnessMediumLow,
                                    dampingRatio = Spring.DampingRatioNoBouncy
                                ),
                                initialOffsetY = { fullHeight -> (fullHeight * 1.8f).toInt() }
                            ),
                            exit = fadeOut(animationSpec = tween(160)) + slideOutVertically(
                                animationSpec = tween(180),
                                targetOffsetY = { fullHeight -> (fullHeight * 1.8f).toInt() }
                            ),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 16.dp, start = 20.dp, end = 20.dp)
                        ) {
                            BannerView(text = logDialogBannerText, isDark = isDark)
                        }

                        // 主轻提示条：放在弹窗图层最上方，避免被下载/更新弹窗的 backdrop 虚化盖住
                        AnimatedVisibility(
                            visible = bannerText != null,
                            enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 104.dp, start = 20.dp, end = 20.dp)
                        ) {
                            BannerView(text = bannerText ?: "", isDark = isDark)
                        }
                    }
                }
            }
            }
            }
        }
    }
}

private fun activateShellBridge(
    ctx: Context,
    bridge: String,
    showBanner: (String) -> Unit
) {
    when (bridge) {
        "SHIZUKU" -> {
            if (Shell.isShizukuGranted()) {
                showBanner(String.format(ctx.getString(R.string.home_shell_service_connected_banner), "Shizuku"))
                return
            }
            val jumped = Shell.openShizukuAndRequestPermission(ctx, 1001)
            if (jumped) {
                showBanner(String.format(ctx.getString(R.string.home_shell_service_opening_banner), "Shizuku"))
            } else if (Shell.isShizukuAvailable()) {
                showBanner(ctx.getString(R.string.home_shell_requesting_permission))
            }
        }
        "STELLAR" -> {
            if (Shell.isStellarGranted()) {
                showBanner(String.format(ctx.getString(R.string.home_shell_service_connected_banner), "Stellar"))
            } else if (Shell.isStellarAvailable()) {
                Shell.requestStellarPermission(1002)
                showBanner(ctx.getString(R.string.home_shell_requesting_permission))
            } else {
                Shell.launchApp(ctx, Shell.STELLAR_PKG)
                showBanner(String.format(ctx.getString(R.string.home_shell_service_opening_banner), "Stellar"))
            }
        }
        else -> {
            if (Shell.ready()) {
                showBanner(String.format(ctx.getString(R.string.home_shell_service_connected_banner), Shell.getActiveBridgeName()))
            } else if (Shell.isStellarAvailable() && !Shell.isShizukuAvailable()) {
                Shell.requestStellarPermission(1002)
                showBanner(ctx.getString(R.string.home_shell_requesting_permission))
            } else {
                activateShellBridge(ctx, "SHIZUKU", showBanner)
            }
        }
    }
}

@Composable
private fun BannerView(text: String, isDark: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(
                shape = RoundedCornerShape(18.dp),
                tintColor = if (isDark) Color(0xE61E293B) else Color(0xF2FFFFFF),
                borderWidth = 0.dp,
                elevation = 8.dp,
                isDark = isDark
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = Color(0xFF60A5FA),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(9.dp))
            Text(
                text = text,
                fontSize = 13.sp,
                color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
            )
        }
    }
}

@Composable
private fun BridgeOptionCard(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val activeColor = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
    val bgColor = if (isSelected) {
        activeColor.copy(alpha = if (isDark) 0.18f else 0.10f)
    } else {
        if (isDark) Color(0x1AFFFFFF) else Color(0x0A000000)
    }
    val borderColor = if (isSelected) {
        activeColor.copy(alpha = 0.55f)
    } else {
        if (isDark) Color(0x1FFFFFFF) else Color(0x14000000)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                color = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
            )
        }

        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(if (isSelected) activeColor else Color.Transparent)
                .border(
                    1.5.dp,
                    if (isSelected) activeColor else (if (isDark) Color(0xFF475569) else Color(0xFFCBD5E1)),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}


