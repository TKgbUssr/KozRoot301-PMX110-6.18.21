package com.KozOnekey

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Compose-facing state holder for the root engine + device information.
 * All updates happen on the main thread (RootEngine posts its callbacks there).
 */
class RootState(context: Context) {
    companion object {
        @Volatile
        private var instance: RootState? = null

        /** 进程内单例：Activity 重建时保留运行/日志状态 */
        fun get(ctx: Context): RootState =
            instance ?: synchronized(this) {
                instance ?: RootState(ctx.applicationContext).also { instance = it }
            }
    }

    private val ctx = context.applicationContext
    private val ui = Handler(Looper.getMainLooper())
    /** 日志文件按顺序后台写，避免主线程逐条 open/append/close。 */
    private val logWriter = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "koz-log-writer").apply { isDaemon = true }
    }

    private fun getLocalizedString(resId: Int, vararg args: Any): String {
        return try {
            // 复用已构造的 Prefs 实例：Prefs 构造会做 SharedPreferences commit 探测
            // 与外部备份读取，不能每次取词都在主线程重建。
            val c = I18n.applyLocaleContext(ctx, prefs.appLanguage)
            if (args.isEmpty()) c.getString(resId) else c.getString(resId, *args)
        } catch (_: Throwable) {
            if (args.isEmpty()) ctx.getString(resId) else ctx.getString(resId, *args)
        }
    }

    var statusText by mutableStateOf("检测中 ...")
        private set
    var statusLevel by mutableIntStateOf(0)   // 0 idle / 1 running / 2 ok / 3 fail
        private set
    var statusHint by mutableStateOf("正在检测 Shell 通道 ...")
        private set
    var running by mutableStateOf(false)
        private set

    private var managerWatch: Thread? = null
    /** MainActivity 的 taskId：把整个任务移回前台，避免新建 Activity 重置页面 */
    @Volatile var hostTaskId: Int = -1
    private val managerPkgs = setOf(
        "com.rifsxd.ksunext", "kqvdie.zeykvw.hpbcyd", "me.weishu.kernelsu",
        "com.sukisu.ultra", "com.sukisu.nova", "pewhkk.neduyw.pgwdfo",
        "me.yuki.fina", "com.resukisu.resukisu", "org.rouyashiki.yukisu"
    )

    /** 链路运行期间若有管理器被拉起抢到前台，把 KozRoot 拉回来 */
    private fun startManagerForegroundWatch() {
        if (managerWatch?.isAlive == true) return
        managerWatch = Thread {
            var graceUntil = 0L
            var pendingBack = false
            while (true) {
                if (!running && graceUntil == 0L)
                    graceUntil = android.os.SystemClock.elapsedRealtime() + 15_000L
                if (!running && android.os.SystemClock.elapsedRealtime() > graceUntil) break
                try {
                    var focus = Shell.exec(
                        "dumpsys window displays 2>/dev/null | grep -m1 -E 'mCurrentFocus|mFocusedApp'"
                    )
                    if (focus.isEmpty()) {
                        focus = Shell.exec(
                            "dumpsys activity activities 2>/dev/null | grep -m1 -E 'mResumedActivity|topResumedActivity'"
                        )
                    }
                    val hit = managerPkgs.firstOrNull { focus.contains(it) }
                    if (hit != null) {
                        // 只把已有任务移到前台：不要新建 Activity，否则会回主页并丢状态。
                        var moved = false
                        val tid = hostTaskId
                        if (tid > 0) {
                            try {
                                val am = ctx.getSystemService(
                                    android.content.Context.ACTIVITY_SERVICE
                                ) as? android.app.ActivityManager
                                am?.moveTaskToFront(tid, 0)
                                moved = am != null
                            } catch (_: Throwable) {
                                moved = false
                            }
                        }
                        Shell.exec("echo \"\$(cut -d' ' -f1 /proc/uptime 2>/dev/null) watch-hit $hit moved=$moved\" >> /data/local/tmp/koztiming.log 2>/dev/null")
                        pendingBack = true
                    } else if (pendingBack && focus.contains(ctx.packageName)) {
                        pendingBack = false
                        Shell.exec("echo \"\$(cut -d' ' -f1 /proc/uptime 2>/dev/null) watch-back\" >> /data/local/tmp/koztiming.log 2>/dev/null")
                    }
                } catch (_: Throwable) {
                }
                try {
                    Thread.sleep(400L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }.apply { isDaemon = true; start() }
    }

    var logText by mutableStateOf("")
        private set
    var lastOk by mutableStateOf<Boolean?>(null)
        private set
    var lastSeconds by mutableLongStateOf(0L)
        private set
    var recordsVersion by mutableIntStateOf(0)
        private set
    /** 内核残留提示弹窗 */
    var residueDialogVisible by mutableStateOf(false)
        private set
    var residueTimerCount by mutableIntStateOf(0)
        private set
    var residueExploitCount by mutableIntStateOf(0)
        private set

    /** 框架软重启确认弹窗 */
    var showSoftRebootDialog by mutableStateOf(false)
    /** 当前运行链路的 5 个阶段名（由引擎下发，固定为 CVE-2026-99491） */
    var stageNamesOverride by mutableStateOf<List<String>?>(null)
        private set

    val stageStates = mutableStateListOf(0, 0, 0, 0, 0, 0)
    val stageExtras = mutableStateListOf<String?>(null, null, null, null, null, null)

    var devModel by mutableStateOf(Build.MODEL ?: "读取中 ...")
    var devKernel by mutableStateOf(System.getProperty("os.version") ?: "读取中 ...")
    var devSystem by mutableStateOf("读取中 ...")
    var devSelinux by mutableStateOf("读取中 ...")
    var devFingerprint by mutableStateOf("")
    val prefs = Prefs(ctx)

    var defaultShellBridge by mutableStateOf(prefs.defaultShellBridge)
        private set

    var rememberShellBridgeChoice by mutableStateOf(prefs.rememberShellBridgeChoice)
        private set

    fun updateDefaultShellBridge(bridge: String) {
        defaultShellBridge = bridge
        prefs.defaultShellBridge = bridge
        Shell.setUserBridgePreference(
            when (bridge) {
                "SHIZUKU" -> Shell.BridgeType.SHIZUKU
                "STELLAR" -> Shell.BridgeType.STELLAR
                else -> Shell.BridgeType.AUTO
            }
        )
        refresh()
    }

    fun updateRememberShellBridgeChoice(remember: Boolean) {
        rememberShellBridgeChoice = remember
        prefs.rememberShellBridgeChoice = remember
    }

    var stellarConnected by mutableStateOf<Boolean?>(null)
    var stellarInstalled by mutableStateOf<Boolean?>(null)
    var shizukuInstalled by mutableStateOf(false)
    var shizukuConnected by mutableStateOf(false)

    // ---- 内置无线调试通道（HSSkyBoy/Shizuku 协议栈）与开机自动提权状态 ----
    var builtInPaired by mutableStateOf(com.KozOnekey.adb.BuiltInAdbChannel.isPaired(ctx))
        private set
    var builtInConnected by mutableStateOf(com.KozOnekey.adb.BuiltInAdbChannel.isReady())
        private set
    var builtInState by mutableStateOf(com.KozOnekey.adb.BuiltInAdbChannel.connectionState)
        private set
    var builtInEndpoint by mutableStateOf(
        com.KozOnekey.adb.BuiltInAdbChannel.connectedHost?.let { h ->
            val p = com.KozOnekey.adb.BuiltInAdbChannel.connectedPort
            if (p > 0) "$h:$p" else ""
        } ?: ""
    )
        private set
    var builtInPairingStatus by mutableStateOf(com.KozOnekey.adb.BuiltInAdbChannel.pairingStatusMessage)
        private set
    var builtInHasWriteSecure by mutableStateOf(com.KozOnekey.adb.BuiltInAdbChannel.hasWriteSecureSettings(ctx))
        private set
    var preferBuiltInBridge by mutableStateOf(prefs.preferBuiltInBridge)
        private set
    var autoRootOnBoot by mutableStateOf(prefs.autoRootOnBoot)
        private set
    /** 连续两次提权中断后自动停用了开机自动提权，首次打开 App 时提示 */
    var autoRootGuardDialogVisible by mutableStateOf(false)
        private set
    var autoRootFollowSelected by mutableStateOf(prefs.autoRootFollowSelected)
        private set
    var autoRootManagerId by mutableIntStateOf(
        if (prefs.autoRootFollowSelected) RootManager.selected(ctx).id
        else if (prefs.autoRootManagerId in 0..RootManager.values().lastIndex) prefs.autoRootManagerId
        else RootManager.selected(ctx).id
    )
        private set
    var autoRootManagerVer by mutableStateOf(
        if (prefs.autoRootFollowSelected) prefs.getManagerVersion(RootManager.selected(ctx))
        else prefs.autoRootManagerVer?.takeIf { it.isNotEmpty() }
            ?: prefs.getManagerVersion(
                if (prefs.autoRootManagerId in 0..RootManager.values().lastIndex)
                    RootManager.fromId(prefs.autoRootManagerId)
                else RootManager.selected(ctx)
            )
    )
        private set
    var liveActivityEnabled by mutableStateOf(prefs.liveActivityEnabled)
        private set
    var canPostPromoted by mutableStateOf(LiveCloudNotifier.canPostPromoted(ctx))
        private set

    fun syncBuiltInUiState() {
        val apply = {
            builtInPaired = com.KozOnekey.adb.BuiltInAdbChannel.isPaired(ctx)
            builtInConnected = com.KozOnekey.adb.BuiltInAdbChannel.isReady()
            builtInState = com.KozOnekey.adb.BuiltInAdbChannel.connectionState
            builtInEndpoint = com.KozOnekey.adb.BuiltInAdbChannel.connectedHost?.let { h ->
                val p = com.KozOnekey.adb.BuiltInAdbChannel.connectedPort
                if (p > 0) "$h:$p" else ""
            } ?: ""
            builtInPairingStatus = com.KozOnekey.adb.BuiltInAdbChannel.pairingStatusMessage
            builtInHasWriteSecure = com.KozOnekey.adb.BuiltInAdbChannel.hasWriteSecureSettings(ctx)
            preferBuiltInBridge = Prefs(ctx).preferBuiltInBridge
            autoRootOnBoot = Prefs(ctx).autoRootOnBoot
            liveActivityEnabled = Prefs(ctx).liveActivityEnabled
            canPostPromoted = LiveCloudNotifier.canPostPromoted(ctx)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply() else ui.post(apply)
    }

    @Volatile
    private var appLaunchBuiltInAttempted = false

    fun tryConnectBuiltInOnAppLaunch() {
        if (!preferBuiltInBridge || appLaunchBuiltInAttempted) return
        appLaunchBuiltInAttempted = true
        if (com.KozOnekey.adb.BuiltInAdbChannel.isReady()) {
            syncBuiltInUiState()
            uiMessage = getLocalizedString(R.string.adv_toast_connected)
            refresh()
            return
        }
        connectBuiltInWithBanner(showSuccessBanner = true)
    }

    fun connectBuiltInWithBanner(showSuccessBanner: Boolean = true) {
        com.KozOnekey.adb.BuiltInAdbChannel.connectAsync(ctx, 7_500L) { res ->
            syncBuiltInUiState()
            when (res.outcome) {
                com.KozOnekey.adb.BuiltInAdbChannel.ConnectOutcome.CONNECTED -> {
                    if (showSuccessBanner) uiMessage = getLocalizedString(R.string.adv_toast_connected)
                }
                com.KozOnekey.adb.BuiltInAdbChannel.ConnectOutcome.NO_WIFI -> {
                    uiMessage = getLocalizedString(R.string.adv_toast_no_wifi)
                }
                com.KozOnekey.adb.BuiltInAdbChannel.ConnectOutcome.NOT_PAIRED -> {
                    uiMessage = getLocalizedString(R.string.adv_toast_not_paired)
                }
                com.KozOnekey.adb.BuiltInAdbChannel.ConnectOutcome.NEED_LOCAL_NET_PERMISSION -> {
                    uiMessage = getLocalizedString(R.string.adv_toast_need_local_net)
                }
                com.KozOnekey.adb.BuiltInAdbChannel.ConnectOutcome.WIRELESS_DISABLED_OR_UNREACHABLE -> {
                    uiMessage = getLocalizedString(R.string.adv_toast_unreachable)
                }
                com.KozOnekey.adb.BuiltInAdbChannel.ConnectOutcome.AUTH_FAILED -> {
                    uiMessage = getLocalizedString(R.string.adv_toast_auth_failed)
                }
            }
            refresh()
        }
    }

    fun updatePreferBuiltInBridge(enabled: Boolean) {
        preferBuiltInBridge = enabled
        Prefs(ctx).preferBuiltInBridge = enabled
        Shell.setPreferBuiltInBridge(enabled)
        if (enabled) {
            connectBuiltInWithBanner(showSuccessBanner = true)
        } else {
            refresh()
        }
    }

    fun updateAutoRootOnBoot(enabled: Boolean) {
        if (enabled && !com.KozOnekey.adb.BuiltInAdbChannel.isPaired(ctx)) {
            uiMessage = getLocalizedString(R.string.adv_toast_pair_first)
            return
        }
        autoRootOnBoot = enabled
        val p = Prefs(ctx)
        p.autoRootOnBoot = enabled
        if (enabled) {
            // 用户重新启用：清掉连续中断计数与“已自动停用”标记
            p.autoRootInterruptCount = 0
            p.autoRootGuardTripped = false
            p.autoRootGuardNoticeShown = true
            autoRootGuardDialogVisible = false
        }
        if (enabled && autoRootFollowSelected) {
            updateAutoRootTarget(selectedManager, getVersionFor(selectedManager))
        }
        com.KozOnekey.adb.BuiltInAdbChannel.syncBootReceiverState(ctx)
        uiMessage = getLocalizedString(
            if (enabled) R.string.adv_toast_autoboot_on else R.string.adv_toast_autoboot_off
        )
    }

    /** 关闭“已自动停用开机自动提权”提示；reenable=true 时顺便重新打开开关 */
    fun dismissAutoRootGuardDialog(reenable: Boolean) {
        Prefs(ctx).autoRootGuardNoticeShown = true
        autoRootGuardDialogVisible = false
        if (reenable) updateAutoRootOnBoot(true)
    }

    fun updateAutoRootFollowSelected(enabled: Boolean) {
        autoRootFollowSelected = enabled
        Prefs(ctx).autoRootFollowSelected = enabled
        if (enabled) {
            updateAutoRootTarget(selectedManager, getVersionFor(selectedManager))
        }
    }

    fun updateAutoRootTarget(mgr: RootManager, ver: String) {
        autoRootManagerId = mgr.id
        autoRootManagerVer = ver
        val p = Prefs(ctx)
        p.autoRootManagerId = mgr.id
        p.autoRootManagerVer = ver
    }

    fun clearBuiltInPairing() {
        com.KozOnekey.adb.BuiltInAdbChannel.clearPairing(ctx)
        syncBuiltInUiState()
        uiMessage = getLocalizedString(R.string.adv_toast_pairing_deleted)
        refresh()
    }

    fun updateLiveActivityEnabled(enabled: Boolean) {
        liveActivityEnabled = enabled
        Prefs(ctx).liveActivityEnabled = enabled
        canPostPromoted = LiveCloudNotifier.canPostPromoted(ctx)
    }

    fun previewLiveCloudCapsule() {
        if (LiveCloudNotifier.postPreviewCapsule(ctx)) {
            uiMessage = getLocalizedString(R.string.adv_toast_livecloud_preview)
        } else {
            uiMessage = getLocalizedString(R.string.adv_toast_livecloud_need_notif)
        }
    }

    val shellBridgeName: String
        get() {
            if (preferBuiltInBridge && builtInConnected) {
                return getLocalizedString(R.string.bridge_builtin_name)
            }
            return when (defaultShellBridge) {
                "SHIZUKU" -> "Shizuku"
                "STELLAR" -> "Stellar"
                else -> {
                    val sz = shizukuConnected
                    val st = Shell.isStellarReady()
                    val bi = builtInConnected
                    when {
                        sz && st -> "Shizuku + Stellar"
                        sz -> "Shizuku"
                        st -> "Stellar"
                        bi -> getLocalizedString(R.string.bridge_builtin_name)
                        shizukuInstalled && Shell.isPackageInstalled(ctx, Shell.STELLAR_PKG) -> "Shizuku / Stellar"
                        shizukuInstalled -> "Shizuku"
                        Shell.isPackageInstalled(ctx, Shell.STELLAR_PKG) -> "Stellar"
                        builtInPaired -> getLocalizedString(R.string.bridge_builtin_name)
                        else -> "Shell"
                    }
                }
            }
        }

    fun getShellServiceTitle(context: Context): String {
        val suffix = context.getString(R.string.home_spec_service_suffix)
        return "$shellBridgeName $suffix"
    }

    var managerPresent by mutableStateOf<Boolean?>(null)
    /** 提权成功后按钮显示“提权成功 · 点击打开管理器”（点过之后恢复“重新检测 / 修复”） */
    var postRootOpenPrompt by mutableStateOf(false)
        private set
    /** 当前选中的管理器（下次提权使用） */
    var selectedManager by mutableStateOf(RootManager.selected(ctx))
        private set


    /** 各管理器所选版本持久化映射 */
    var managerVersions by mutableStateOf(
        RootManager.values().associateWith { m -> Prefs(ctx).getManagerVersion(m) }
    )
        private set

    fun getVersionFor(m: RootManager): String {
        return managerVersions[m] ?: m.defaultVersion
    }

    /** 切换并记忆选定管理器的版本 */
    fun selectManagerVersion(m: RootManager, version: String) {
        if (running) return
        val current = managerVersions.toMutableMap()
        current[m] = version
        managerVersions = current
        Prefs(ctx).setManagerVersion(m, version)
        selectManager(m)
    }

    /** 「选择版本」玻璃弹窗的宿主状态：由 MainActivity 顶层渲染（才拿得到 backdrop 模糊层） */
    var versionPickerManager by mutableStateOf<RootManager?>(null)
        private set

    fun openVersionPicker(m: RootManager) {
        if (!running) versionPickerManager = m
    }

    fun dismissVersionPicker() {
        versionPickerManager = null
    }

    /** 删除内置配对信息确认弹窗 */
    var deletePairingDialogVisible by mutableStateOf(false)
    /** 配对通知权限引导弹窗 */
    var pairingNotifDialogVisible by mutableStateOf(false)

    var managerUpdateDialogVisible by mutableStateOf(false)
    var managerDowngradeDialogVisible by mutableStateOf(false)
    var pendingManager by mutableStateOf<RootManager?>(null)
    var pendingVersion by mutableStateOf<RootManager.VersionEntry?>(null)
    var installedManagerPkg by mutableStateOf("")
    var installedManagerVerName by mutableStateOf("")
    var installedManagerVerCode by mutableLongStateOf(0L)
    var managerOperationBusy by mutableStateOf(false)
    var managerOperationMsg by mutableStateOf("")

    private fun compareVersionStr(v1: String, v2: String): Int {
        try {
            val s1 = v1.trim().trimStart('v', 'V').split("-")[0].split(".")
            val s2 = v2.trim().trimStart('v', 'V').split("-")[0].split(".")
            val maxLen = maxOf(s1.size, s2.size)
            for (i in 0 until maxLen) {
                val p1 = s1.getOrNull(i)?.toIntOrNull() ?: 0
                val p2 = s2.getOrNull(i)?.toIntOrNull() ?: 0
                if (p1 != p2) return p1.compareTo(p2)
            }
        } catch (_: Throwable) {
        }
        return 0
    }

    private fun isInstalledVersionOlder(
        m: RootManager,
        ver: RootManager.VersionEntry,
        pkg: String,
        vName: String,
        vCode: Long
    ): Boolean {
        // 每个管理器只内置一条版本线，直接和所选版本比；SukiSU 只有一个包（Nova），
        // 版本号格式和其它家不同，不做"旧版/降级"判断（安装走统一自动安装流程）。
        if (m == RootManager.SUKISU_ULTRA) return false
        if (vName.isEmpty()) return false
        return compareVersionStr(vName, ver.versionCodeStr) < 0
    }

    private fun isInstalledVersionHigher(
        m: RootManager,
        ver: RootManager.VersionEntry,
        pkg: String,
        vName: String,
        vCode: Long
    ): Boolean {
        if (m == RootManager.SUKISU_ULTRA) return false
        if (vName.isEmpty()) return false
        return compareVersionStr(vName, ver.versionCodeStr) > 0
    }

    /** 检测当前管理器安装版本并做针对性弹窗/切换 */
    fun checkAndSelectManagerVersion(m: RootManager, ver: RootManager.VersionEntry) {
        if (running) return
        // 版本感知：只查该版本线对应的包（SukiSU-Nova / SukiSU-Ultra 是不同 App）。
        // 目标版本对应的 App 没安装时直接切换选择，不做“版本较旧/降级”比较；
        // 安装交给提权链路里的统一自动安装（和其他管理器一致）。
        val installedPkg = RootManager.installedPackage(ctx, m, ver.versionCodeStr)
        if (installedPkg == null) {
            selectManagerVersion(m, ver.versionCodeStr)
            return
        }
        // 非内置管理器只能探测/选择，不能由本应用提供安装包；不做更新/降级弹窗。
        if (!m.hasBundledManager()) {
            selectManagerVersion(m, ver.versionCodeStr)
            return
        }

        val (vName, vCode) = try {
            val pi = ctx.packageManager.getPackageInfo(installedPkg, 0)
            val name = pi.versionName ?: ""
            val code = pi.longVersionCode
            Pair(name, code)
        } catch (_: Throwable) {
            Pair("", 0L)
        }

        installedManagerPkg = installedPkg
        installedManagerVerName = vName
        installedManagerVerCode = vCode
        pendingManager = m
        pendingVersion = ver
        managerOperationMsg = ""
        managerOperationBusy = false

        if (ver.isLatest) {
            if (isInstalledVersionOlder(m, ver, installedPkg, vName, vCode)) {
                managerUpdateDialogVisible = true
            } else {
                selectManagerVersion(m, ver.versionCodeStr)
            }
        } else {
            if (isInstalledVersionHigher(m, ver, installedPkg, vName, vCode)) {
                managerDowngradeDialogVisible = true
            } else {
                selectManagerVersion(m, ver.versionCodeStr)
            }
        }
    }

    fun dismissManagerVersionDialogs(applySelection: Boolean = false) {
        val m = pendingManager
        val ver = pendingVersion
        if (applySelection && m != null && ver != null) {
            selectManagerVersion(m, ver.versionCodeStr)
        }
        managerUpdateDialogVisible = false
        managerDowngradeDialogVisible = false
        managerOperationBusy = false
        managerOperationMsg = ""
        pendingManager = null
        pendingVersion = null
    }

    /** 拉起系统安装器（全新 App 的后台静默安装会被 ColorOS 拦截挂起，必须走用户确认的安装器） */
    private fun launchSystemInstallerForAsset(assetName: String): Boolean {
        return try {
            val apkDir = java.io.File(ctx.cacheDir, "install_apks")
            apkDir.mkdirs()
            // 固定文件名，避免每次安装都留一个几十 MB 的 APK；顺手清掉旧版遗留的时间戳文件
            apkDir.listFiles()?.forEach { f ->
                if (f.name != "manager-install.apk" &&
                    System.currentTimeMillis() - f.lastModified() > 3_600_000L
                ) {
                    f.delete()
                }
            }
            val out = java.io.File(apkDir, "manager-install.apk")
            ctx.assets.open(assetName).use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                ctx, ctx.packageName + ".fileprovider", out
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 等待用户在系统安装器中完成安装（轮询包是否存在） */
    private fun waitForPackageInstalled(pkg: String, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (RootManager.isPackageInstalled(ctx, pkg)) return true
            try {
                Thread.sleep(700L)
            } catch (_: InterruptedException) {
                return false
            }
        }
        return RootManager.isPackageInstalled(ctx, pkg)
    }

    private fun bundledManagerAsset(m: RootManager, ver: String): String? {
        val asset = m.getManagerAsset(ver)
        if (asset == null) {
            managerOperationBusy = false
            managerOperationMsg = "本应用未内置 ${m.getTitleForVersion(ver)} 管理器安装包；请从官方渠道安装后再选择它。"
            return null
        }
        return asset
    }

    fun performManagerUpdate() {
        val m = pendingManager ?: return
        val ver = pendingVersion ?: return
        val assetName = bundledManagerAsset(m, ver.versionCodeStr) ?: return
        managerOperationBusy = true
        managerOperationMsg = "正在准备安装包 ..."
        Thread {
            try {
                val targetPkg = m.getBearerPackage(ver.versionCodeStr)
                if (!Shell.ready()) {
                    if (launchSystemInstallerForAsset(assetName)) {
                        ui.post {
                            managerOperationBusy = false
                            managerOperationMsg = "已拉起系统应用安装器"
                            selectManagerVersion(m, ver.versionCodeStr)
                            ui.postDelayed({ dismissManagerVersionDialogs(false) }, 1000)
                        }
                    } else {
                        ui.post {
                            managerOperationBusy = false
                            managerOperationMsg = "✗ 启动系统安装器失败"
                        }
                    }
                    return@Thread
                }
                val copied = copyAssetToWork(assetName)
                if (!copied) {
                    ui.post {
                        managerOperationBusy = false
                        managerOperationMsg = "✗ 安装包写入 ${RootEngine.WORK} 失败"
                    }
                    return@Thread
                }
                val remote = RootEngine.WORK + "/" + assetName.substringAfterLast('/')
                Shell.exec("chmod 644 $remote")
                val ok: Boolean
                var res = ""
                if (RootManager.isPackageInstalled(ctx, targetPkg)) {
                    ui.post { managerOperationMsg = "正在通过 Shell 静默更新安装 ..." }
                    res = Shell.exec("pm install -r -d $remote 2>&1").trim()
                    ok = res.contains("Success") || RootManager.isPackageInstalled(ctx, targetPkg)
                } else {
                    ui.post { managerOperationMsg = "新 App 需在系统安装器中确认，已拉起安装器 ..." }
                    ok = launchSystemInstallerForAsset(assetName) &&
                        waitForPackageInstalled(targetPkg, 180000L)
                }
                ui.post {
                    managerOperationBusy = false
                    if (ok) {
                        managerOperationMsg = "✓ 安装成功"
                        selectManagerVersion(m, ver.versionCodeStr)
                        ui.postDelayed({ dismissManagerVersionDialogs(false) }, 800)
                    } else {
                        managerOperationMsg = "✗ 安装返回: $res\n若签名冲突请选择【卸载并重装】"
                    }
                }
            } catch (t: Throwable) {
                ui.post {
                    managerOperationBusy = false
                    managerOperationMsg = "✗ 更新异常: ${t.message}"
                }
            }
        }.start()
    }

    fun performManagerDowngrade() {
        val m = pendingManager ?: return
        val ver = pendingVersion ?: return
        val assetName = bundledManagerAsset(m, ver.versionCodeStr) ?: return
        if (!Shell.ready()) {
            managerOperationMsg = "需要 Shell 桥（Shizuku 或 Stellar）执行降级；建议先在桌面卸载。"
            return
        }
        managerOperationBusy = true
        managerOperationMsg = "正在尝试降级安装 (pm install -r -d) ..."
        Thread {
            try {
                val copied = copyAssetToWork(assetName)
                if (!copied) {
                    ui.post {
                        managerOperationBusy = false
                        managerOperationMsg = "✗ 安装包写入 ${RootEngine.WORK} 失败"
                    }
                    return@Thread
                }
                val remote = RootEngine.WORK + "/" + assetName.substringAfterLast('/')
                Shell.exec("chmod 644 $remote")
                val res = Shell.exec("pm install -r -d $remote 2>&1").trim()
                val ok = res.contains("Success")
                ui.post {
                    managerOperationBusy = false
                    if (ok) {
                        managerOperationMsg = "✓ 降级成功"
                        selectManagerVersion(m, ver.versionCodeStr)
                        ui.postDelayed({ dismissManagerVersionDialogs(false) }, 800)
                    } else {
                        managerOperationMsg = "✗ 降级被系统拦截: $res\n建议点击【卸载并重装】彻底解决冲突"
                    }
                }
            } catch (t: Throwable) {
                ui.post {
                    managerOperationBusy = false
                    managerOperationMsg = "✗ 降级异常: ${t.message}"
                }
            }
        }.start()
    }

    fun performManagerUninstallAndReinstall() {
        val m = pendingManager ?: return
        val ver = pendingVersion ?: return
        val assetName = bundledManagerAsset(m, ver.versionCodeStr) ?: return
        val targetPkg = m.getBearerPackage(ver.versionCodeStr)
        val pkg = installedManagerPkg.ifEmpty {
            RootManager.installedPackage(ctx, m, ver.versionCodeStr)
                ?: RootManager.installedPackage(ctx, m)
        } ?: targetPkg
        if (!Shell.ready()) {
            managerOperationMsg = "需要 Shell 桥（Shizuku 或 Stellar）执行静默重装；建议手动卸载后在 App 内点更新。"
            return
        }
        managerOperationBusy = true
        managerOperationMsg = "正在通过 Shell 卸载旧版管理器 ($pkg) ..."
        Thread {
            try {
                val copied = copyAssetToWork(assetName)
                if (!copied) {
                    ui.post {
                        managerOperationBusy = false
                        managerOperationMsg = "✗ 安装包写入 ${RootEngine.WORK} 失败"
                    }
                    return@Thread
                }
                val remote = RootEngine.WORK + "/" + assetName.substringAfterLast('/')
                Shell.exec("chmod 644 $remote")
                val unRes = Shell.exec("pm uninstall $pkg 2>&1").trim()
                ui.post { managerOperationMsg = "已卸载 ($unRes)，正在重新安装目标版本 ..." }
                var ok = false
                var failMsg = ""
                if (RootManager.isPackageInstalled(ctx, targetPkg)) {
                    ok = true
                } else if (launchSystemInstallerForAsset(assetName)) {
                    ui.post { managerOperationMsg = "已拉起系统安装器，请点「安装」..." }
                    ok = waitForPackageInstalled(targetPkg, 180000L)
                    if (!ok) failMsg = "系统安装器未完成安装（超时）"
                } else {
                    failMsg = "拉起系统安装器失败"
                }
                if (!ok) {
                    val inRes = Shell.execTimeout("pm install $remote 2>&1", 30).trim()
                    ok = inRes.contains("Success") || RootManager.isPackageInstalled(ctx, targetPkg)
                    if (!ok && inRes.isNotEmpty()) failMsg = inRes
                }
                ui.post {
                    managerOperationBusy = false
                    if (ok) {
                        managerOperationMsg = "✓ 卸载并重装完成"
                        selectManagerVersion(m, ver.versionCodeStr)
                        ui.postDelayed({ dismissManagerVersionDialogs(false) }, 800)
                    } else {
                        managerOperationMsg = "✗ 重装失败: $failMsg"
                    }
                }
            } catch (t: Throwable) {
                ui.post {
                    managerOperationBusy = false
                    managerOperationMsg = "✗ 操作异常: ${t.message}"
                }
            }
        }.start()
    }


    /** 当前链路：CVE-2026-99491 real_cred */
    val selectedChain = RootChain.CVE_99491
    /** 当前实际生效的管理器（最近一次成功提权 / 已加载模块） */
    var activeManager by mutableStateOf<RootManager?>(null)
        private set

    /** 当前管理器显示名（未提权时显示选中的名称与版本） */
    val managerName: String get() {
        val m = activeManager ?: selectedManager
        val ver = if (activeManager != null) {
            Prefs(ctx).lastManagerVersion ?: getVersionFor(m)
        } else {
            getVersionFor(m)
        }
        val title = m.getTitleForVersion(ver)
        return "$title $ver"
    }

    /** 选择管理器（运行中禁止切换）。
     *
     * 所有管理器都允许选择：载荷会按设备上真正安装、且带 libksud 的管理器
     * 自动挑选（日志里会写 `[!] manager X not usable; using Y`），界面上的
     * 选择只是“期望值”。因此这里不做硬性拦截，只把“本机没装、也没有内置
     * 安装包”的管理器标浅并提示。 */
    @Suppress("UNUSED_PARAMETER")
    fun managerAvailable(m: RootManager): Boolean = true

    /** 本机已安装该管理器，或本应用自带它的安装包 → 大概率可用（只影响外观提示） */
    fun managerDetected(m: RootManager): Boolean =
        m.hasBundledManager() || RootManager.anyInstalled(ctx, m)

    fun selectManager(m: RootManager) {
        if (running) return
        if (!managerAvailable(m)) return
        selectedManager = m
        RootManager.setSelected(ctx, m)
        if (autoRootFollowSelected) {
            updateAutoRootTarget(m, getVersionFor(m))
        }
        val ver = getVersionFor(m)
        managerPresent = RootManager.installedPackage(ctx, m, ver) != null
        if (managerPresent == false && !m.hasBundledManager()) {
            uiMessage = "未检测到 ${m.getTitleForVersion(ver)}；提权时链路会自动探测本机已安装的管理器"
        }
        if (rooted && activeManager != null && activeManager != m) {
            val act = activeManager!!
            val actVer = Prefs(ctx).lastManagerVersion ?: getVersionFor(act)
            uiMessage = "当前由 ${act.getTitleForVersion(actVer)} 提权；切换管理器需重启后重新提权"
        }
    }

    /** 本 boot 已触发提示：取消 */
    fun residueCancel() {
        residueDialogVisible = false
    }

    /** 本 boot 已触发提示：重启手机 */
    fun residueReboot() {
        residueDialogVisible = false
        Thread {
            try {
                if (Shell.ready()) {
                    Shell.exec("su -c reboot 2>/dev/null; svc power reboot 2>/dev/null; reboot 2>/dev/null")
                }
            } catch (_: Throwable) {
            }
        }.start()
    }

    /** 打开当前生效（或选中）的管理器 */
    fun openManager() {
        postRootOpenPrompt = false
        val target = activeManager ?: selectedManager
        val ver = if (activeManager != null) {
            Prefs(ctx).lastManagerVersion ?: getVersionFor(target)
        } else {
            getVersionFor(target)
        }
        // 已提权过：优先打开本次实际注册的管理器包（任意版本线/伪装版都可能）
        val savedPkg = Prefs(ctx).lastManagerPkg
        val allPkgs = target.getVersions()
            .flatMap { v -> target.getPackagesForVersion(v.versionCodeStr).toList() }
            .toSet()
        val pkg = if (activeManager != null && savedPkg != null &&
            allPkgs.contains(savedPkg) &&
            RootManager.isPackageInstalled(ctx, savedPkg)
        ) {
            savedPkg
        } else {
            RootManager.installedPackage(ctx, target, ver)
        }
        if (pkg == null) {
            uiMessage = "请先安装 " + target.getTitleForVersion(ver) + " 管理器"
            return
        }
        try {
            val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
            } else {
                uiMessage = target.getTitleForVersion(ver) + " 管理器无法打开"
            }
        } catch (_: Throwable) {
            uiMessage = target.getTitleForVersion(ver) + " 管理器无法打开"
        }
    }
    var rooted by mutableStateOf(false)
        private set
    var selinuxPermissiveAfterRoot by mutableStateOf(false)
    var uiMessage by mutableStateOf<String?>(null)
        private set

    /**
     * 框架软重启（安全重启 Zygote 服务）：
     * 在临时 Root 环境下使各类已启用的模块即刻生效。
     * 仅重启应用层与系统服务，不重启 Linux 内核，不丢失临时 Root，
     * 且避免触发 ColorOS 15/17 上 Userspace Reboot 导致的 apexd-failed 崩溃。
     */
    fun softReboot() {
        if (running) return
        // 软重启前清掉自动提权/成功窗口的流体云通知，避免它跨 userspace 重启残留。
        runCatching {
            ctx.getSystemService(android.app.NotificationManager::class.java)
                ?.cancel(com.KozOnekey.autoboot.BootAutoRootService.NOTIFICATION_ID)
        }
        Thread {
            appendLogLine("---- 框架软重启（安全重启 Zygote）----")
            appendLogLine("正在发送框架软重启指令（生效各类模块，保持临时 Root）...")
            ui.post {
                uiMessage = "正在执行框架软重启..."
            }
            val err = softRebootBlocking()
            ui.post {
                if (err != null) {
                    appendLogLine("✗ 框架软重启未完成: $err")
                    uiMessage = err
                } else {
                    appendLogLine("✓ 框架软重启指令已发送，Zygote 服务正在重启...")
                    uiMessage = "框架服务重启中，请稍候..."
                }
            }
        }.start()
    }

    /**
     * 框架软重启（通过 /data/adb/ksud soft-reboot 完整触发 stop -> post-fs-data -> start -> services -> boot-completed），
     * 使 Zygisk / LSPosed 等模块真正加载并保持临时 Root；若 ksud 缺失或跳过则安全回退 ctl.restart zygote。
     */
    fun softRebootBlocking(): String? {
        val srScript = "#! /system/bin/sh\n" +
            "echo SRSTART >/data/local/tmp/koz_sr_marker.log\n" +
            "SR_LOG=/data/local/tmp/koz_soft_reboot.log\n" +
            "rm -f \"\$SR_LOG\" 2>/dev/null\n" +
            "chmod 755 /data/adb/ksud 2>/dev/null\n" +
            "USED_KSUD=0\n" +
            "if [ -x /data/adb/ksud ]; then\n" +
            "  timeout 45 /data/adb/ksud soft-reboot >\"\$SR_LOG\" 2>&1\n" +
            "  KRC=\$?\n" +
            "  if [ \$KRC -eq 0 ] && ! grep -q 'skip soft_reboot' \"\$SR_LOG\" 2>/dev/null; then USED_KSUD=1; fi\n" +
            "  if [ \"\$USED_KSUD\" = \"0\" ]; then echo \"ksud soft-reboot rc=\$KRC -> full reboot fallback\" >>\"\$SR_LOG\" 2>/dev/null; fi\n" +
            "fi\n" +
            "if [ \"\$USED_KSUD\" = \"0\" ]; then sleep 10; /system/bin/reboot 2>/dev/null; fi\n"
        val scriptPath = try {
            java.io.File(ctx.cacheDir, "koz_sr.sh").apply { writeText(srScript) }.absolutePath
        } catch (t: Throwable) {
            return "无法写入软重启脚本: " + t.message
        }
        val marker = "/data/local/tmp/koz_sr_marker.log"

        // 直接 su：同步执行脚本。部分管理器会在 su 客户端退出后回收后台子进程，
        // 所以脚本不能后台化；它会阻塞到 ksud 完成（约 20~30 秒），随后框架重启、
        // 本应用进程随之结束。
        if (execDirectSuIdOk()) {
            try {
                val p = Runtime.getRuntime().exec(arrayOf("su", "-M", "-c", "sh " + scriptPath))
                val fin = p.waitFor(90, java.util.concurrent.TimeUnit.SECONDS)
                if (!fin) runCatching { p.destroyForcibly() }
                android.util.Log.i(
                    "KozSoftReboot",
                    "direct script finished=" + fin + " rc=" + (if (fin) p.exitValue() else -999)
                )
                if (fin && p.exitValue() == 0) return null
            } catch (t: Throwable) {
                android.util.Log.i("KozSoftReboot", "direct script threw " + t)
            }
        }

        // Shell 通道：同样同步执行；没有 su 时再试 /system/bin/ksud。
        if (Shell.ready()) {
            val idOut = Shell.exec("su -c id 2>/dev/null")
            if (idOut.contains("uid=0")) {
                Shell.exec("su -M -c " + Shell.shellQuote("sh " + scriptPath))
                Thread.sleep(1500)
                if (Shell.exec("cat $marker 2>/dev/null").contains("SRSTART")) return null
            }
            if (Shell.exec("test -x /system/bin/ksud && echo YES 2>/dev/null").contains("YES")) {
                Shell.exec(
                    "nohup sh -c 'sleep 0.3; /system/bin/ksud soft-reboot " +
                        "> /data/local/tmp/koz_soft_reboot.log 2>&1' " +
                        ">/dev/null 2>&1 </dev/null &"
                )
                return null
            }
        }

        return "未检测到可用的 root 权限通道，无法执行框架软重启（请在管理器中授权 KozRoot 或重启后重新提权）"
    }

    private fun execDirectSuIdOk(): Boolean {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
            val finished = p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) {
                runCatching { p.destroyForcibly() }
                false
            } else {
                p.exitValue() == 0 && p.inputStream.bufferedReader().readText().contains("uid=0")
            }
        } catch (_: Throwable) {
            false
        }
    }

    // ================= 本次开机 root / 实际管理器识别 =================
    // 引擎写 /data/local/tmp/cve99491/manager_active：boot_id / manager_type / manager_pkg / version。
    private data class RootMarker(val bootId: String, val manager: RootManager, val pkg: String, val version: String = "")

    private fun readRootMarker(): RootMarker? {
        if (!Shell.ready()) return null
        return try {
            val curBoot = Shell.exec("cat /proc/sys/kernel/random/boot_id 2>/dev/null").trim()
            if (curBoot.isEmpty()) return null
            val raw = Shell.exec("cat /data/local/tmp/cve99491/manager_active 2>/dev/null").trim()
            if (raw.isEmpty()) return null
            val lines = raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size < 3) return null
            if (lines[0] != curBoot) return null
            val type = lines[1].toIntOrNull() ?: return null
            RootMarker(lines[0], RootManager.fromId(type), lines[2],
                if (lines.size >= 4) lines[3] else "")
        } catch (_: Throwable) {
            null
        }
    }

    /** 本次开机真实生效的管理器：boot 标记优先，其次探测/上次记录，最后选中项 */
    private fun detectActiveManager(): RootManager {
        val marker = readRootMarker()
        if (marker != null) {
            if (RootManager.installed(ctx, marker.manager)) return marker.manager
            for (m in RootManager.values()) {
                if (m.packages.contains(marker.pkg) && RootManager.installed(ctx, m)) return m
            }
            return marker.manager
        }
        return RootManager.last(ctx)?.takeIf { RootManager.installed(ctx, it) }
            ?: RootManager.active(ctx)
    }

    /** 当前生效管理器的"实际"版本：优先用上次成功记录的版本，避免被"下次选择"串掉 */
    private fun activeManagerVersion(m: RootManager): String {
        val lv = Prefs(ctx).lastManagerVersion
        if (m == RootManager.last(ctx) && !lv.isNullOrEmpty()) return lv
        val mv = readRootMarker()?.takeIf { it.manager == m }?.version
        if (!mv.isNullOrEmpty()) return mv
        return Prefs(ctx).getManagerVersion(m)
    }

    /** 成功返回 null，失败返回给用户看的原因。必须在后台线程调用。 */

    fun notifyMessage(msg: String) {
        uiMessage = msg
    }

    /** 收集诊断文本（可在无 Shell 时退化为只含 App 记录）。 */
    private fun buildDiagnosticText(): String {
        val sb = StringBuilder()
        fun section(title: String, cmd: String, timeout: Int = 20) {
            sb.append("\n===== ").append(title).append(" =====\n")
            try {
                sb.append(Shell.execTimeout(cmd, timeout).trim()).append('\n')
            } catch (t: Throwable) {
                sb.append("ERROR: ").append(t).append('\n')
            }
        }

        sb.append("KozRoot 301 diagnostic\n")
        sb.append("version=").append(BuildConfig.VERSION_NAME)
            .append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
        sb.append("package=").append(ctx.packageName).append('\n')
        sb.append("time=").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
        sb.append("shell_ready=").append(Shell.ready()).append('\n')

        section("device", "getprop ro.product.model; getprop ro.build.display.id; " +
                "getprop ro.build.version.release; getprop ro.build.version.sdk; " +
                "uname -r; getconf PAGE_SIZE; id; getenforce; " +
                "cat /proc/self/attr/current 2>/dev/null")
        section("sysctl", "for f in modules_disabled kptr_restrict dmesg_restrict " +
                "unprivileged_bpf_disabled perf_event_paranoid randomize_va_space; do " +
                "printf '%s=' \$f; cat /proc/sys/kernel/\$f 2>&1; done; " +
                "echo '--- modules ---'; ls /sys/module 2>/dev/null | wc -l; " +
                "cat /proc/sys/kernel/modprobe 2>&1")
        section("self", "dumpsys package com.koz301 2>/dev/null | grep -E 'versionCode=|versionName=|lastUpdateTime=|codePath=|dataDir=' ; " +
                "echo '--- path ---'; pm path com.koz301 2>&1; " +
                "echo '--- users ---'; pm list users 2>&1; " +
                "echo '--- chain ---'; stat -c '%s %y' /data/local/tmp/cve99491/kozchain 2>&1; " +
                "sha256sum /data/local/tmp/cve99491/kozchain 2>&1")
        section("boot", "getprop ro.boot.bootreason; getprop ro.boot.bootloader; " +
                "getprop ro.boot.verifiedbootstate; getprop sys.boot.reason; " +
                "cat /proc/sys/kernel/random/boot_id")
        section("cmdline", "cat /proc/cmdline 2>&1; " +
                "echo '--- kasan/mte ---'; " +
                "cat /proc/cmdline 2>/dev/null | tr ' ' '\\n' | grep -Ei 'kasan|mte|nokaslr' ; " +
                "echo '--- canaries ---'; " +
                "cat /proc/sys/kernel/hung_task_timeout_secs 2>&1; " +
                "cat /proc/sys/kernel/perf_event_paranoid 2>&1")
        section("input", "echo '--- /dev/input ---'; ls -l /dev/input 2>&1; " +
                "echo '--- hid devices ---'; ls -l /sys/bus/hid/devices 2>&1; " +
                "echo '--- wacom driver ---'; ls -l /sys/bus/hid/drivers/wacom 2>&1; " +
                "echo '--- input devices ---'; cat /proc/bus/input/devices 2>&1 | head -240", 25)
        section("managers", "pm list packages | grep -Ei 'kernelsu|sukisu|fina|baka|yuki|resuki' ; " +
                "for p in me.weishu.kernelsu com.rifsxd.ksunext com.sukisu.ultra com.sukisu.nova " +
                "me.yuki.fina com.resukisu.resukisu org.rouyashiki.yukisu; do " +
                "pm path \$p 2>/dev/null | sed \"s|^|\$p |\"; done")
        section("workdir", "ls -la /data/local/tmp/cve99491 2>&1; " +
                "echo '--- PARKED ---'; cat /data/local/tmp/cve99491/PARKED 2>&1; " +
                "echo '--- exp.bootid ---'; cat /data/local/tmp/cve99491/exp.bootid 2>&1; " +
                "echo '--- auto_armed ---'; cat /data/local/tmp/cve99491/auto_armed 2>&1; " +
                "echo '--- manager_active ---'; cat /data/local/tmp/cve99491/manager_active 2>&1")
        section("last_exp_size", "wc -c /data/local/tmp/cve99491/last_exp.log 2>&1")
        section("last_exp_work", "tail -400 /data/local/tmp/cve99491/last_exp.log 2>&1")
        section("exp2_log", "tail -250 /data/local/tmp/cve99491/exp2.log 2>&1")
        section("last_exp_public", "tail -400 /sdcard/Download/KozRoot/last_exp.log 2>&1")
        section("pstore_before", "wc -c /data/local/tmp/cve99491/pstore_before.txt 2>&1; " +
                "tail -500 /data/local/tmp/cve99491/pstore_before.txt 2>&1")
        section("dmesg_before", "wc -c /data/local/tmp/cve99491/dmesg_before.txt 2>&1; " +
                "tail -300 /data/local/tmp/cve99491/dmesg_before.txt 2>&1")
        section("crash_summary", "echo bootreason=\$(getprop ro.boot.bootreason); " +
                "for f in /data/local/tmp/cve99491/pstore_before.txt /data/local/tmp/cve99491/dmesg_before.txt; do " +
                "echo \"===== \$f =====\"; " +
                "grep -a -n -E 'Kernel panic|BUG:|WARNING:|Unable to handle|Call trace|Oops|panic_on_warn|oplus|root_check|kernelsu|Unknown symbol|disagrees about version|module verification' \"\$f\" 2>&1 | tail -120; done", 20)
        section("pstore", "ls -l /sys/fs/pstore 2>&1; " +
                "for f in /sys/fs/pstore/*; do echo \"--- \$f ---\"; tail -400 \"\$f\" 2>&1; done", 30)
        section("last_kmsg", "cat /proc/last_kmsg 2>&1 | tail -400", 20)
        section("dmesg", "dmesg 2>&1 | tail -300", 20)

        sb.append("\n===== app run records =====\n")
        try {
            RunStore.list(ctx).take(3).forEach { r ->
                sb.append("\n--- ").append(r.file.name).append(" ok=").append(r.ok)
                    .append(" seconds=").append(r.seconds).append(" ---\n")
                sb.append(RunStore.readLog(r)).append('\n')
            }
        } catch (t: Throwable) {
            sb.append("ERROR: ").append(t).append('\n')
        }
        return sb.toString()
    }

    private fun writeDiagnosticToDownload(text: String): String? {
        if (!Shell.ready()) return null
        return try {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val dir = "/sdcard/Download/KozRoot"
            val path = "$dir/KozRoot_diag_$ts.txt"
            Shell.execTimeout("mkdir -p $dir 2>/dev/null", 10)
            if (Shell.writeFile(path, java.io.ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))) path else null
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 内核适配信息（诊断包的一部分）：uname / 页大小 / build id / fingerprint /
     * /proc/version，并把内核 BTF（`/sys/kernel/btf/vmlinux`）复制到 Download，
     * 换内核/系统更新后顺着诊断包一起发作者即可适配新的构建号。只本地写盘，不联网。
     * 必须在工作线程调用。
     */
    private fun exportKernelArtifacts(): String {
        if (!Shell.ready()) return "Shell 未连接，跳过内核适配信息"
        val dir = "/sdcard/Download/KozRoot"
        val cmd = "mkdir -p $dir 2>/dev/null; " +
            "{ uname -r; getconf PAGE_SIZE; getprop ro.build.display.id; " +
            "getprop ro.build.fingerprint; } > $dir/kernel.txt 2>&1; " +
            "head -c 300 /proc/version >> $dir/kernel.txt 2>&1; " +
            "ls -l /sys/kernel/btf/vmlinux >> $dir/kernel.txt 2>&1; " +
            "cp -f /sys/kernel/btf/vmlinux $dir/vmlinux.btf 2>>$dir/kernel.txt; " +
            "cp -f /proc/config.gz $dir/koz_kernel_config.gz 2>/dev/null; " +
            "ls -l $dir/kernel.txt $dir/vmlinux.btf 2>&1"
        return try {
            Shell.execTimeout(cmd, 180).trim()
        } catch (t: Throwable) {
            "ERR: " + t
        }
    }

    /** 手动导出诊断包：只写 Download 并拉起系统分享，不联网。 */
    fun exportDiagnostic() {
        if (running) {
            uiMessage = "提权运行中，先等结束"
            return
        }
        if (!Shell.ready()) {
            uiMessage = "需要先连接 Shizuku / Stellar 才能导出诊断包"
            return
        }
        Thread {
            // 诊断包顺手带上内核适配信息（kernel.txt + vmlinux.btf），
            // 换内核后不用再单独点一个按钮。
            val kernelInfo = exportKernelArtifacts()
            val text = buildDiagnosticText() +
                "\n===== kernel adapt export =====\n" + kernelInfo + "\n"
            val path = writeDiagnosticToDownload(text)
            ui.post {
                if (path != null) {
                    uiMessage = "诊断包已导出: $path（含 vmlinux.btf）"
                } else {
                    uiMessage = "诊断包本地写入失败，已打开分享"
                }
                ShareUtil.shareText(ctx, "KozRoot 诊断包", text, preferFile = true)
            }
        }.start()
    }

    fun clearUiMessage() {
        uiMessage = null
    }

    fun refreshRecords() {
        recordsVersion++
    }

    val stepsDone: Int get() = (0 until (stageNamesOverride?.size ?: selectedChain.stageCount())).count { stageStates[it] == 2 }

    // Home 页每次重组都会读 recordCount；RunStore.list() 会打开/解析最多 50 个记录文件，
    // 必须按 recordsVersion 缓存，不能每个 getter 都读盘。
    private var recordCountCache = 0
    private var recordCountCacheVersion = -1
    val recordCount: Int
        get() {
            val v = recordsVersion
            if (recordCountCacheVersion != v) {
                recordCountCache = RunStore.list(ctx).size
                recordCountCacheVersion = v
            }
            return recordCountCache
        }

    private var logFile: java.io.File? = null

    init {
        Shell.setUserBridgePreference(
            when (prefs.defaultShellBridge) {
                "SHIZUKU" -> Shell.BridgeType.SHIZUKU
                "STELLAR" -> Shell.BridgeType.STELLAR
                else -> Shell.BridgeType.AUTO
            }
        )
        Shell.addStateChangeListener {
            refresh()
        }
        com.KozOnekey.adb.BuiltInAdbChannel.addListener(object : com.KozOnekey.adb.BuiltInAdbChannel.StateListener {
            override fun onBuiltInStateChanged() {
                syncBuiltInUiState()
                refresh()
            }
        })
        // 设置写盘探测：UID 与旧数据目录不匹配时（keep-data 重装后）会写不进去；
        // Prefs 会自动切到外部备份并尝试重建，不要求用户清数据。
        if (!Prefs(ctx).isWritable()) {
            uiMessage = "内部设置存储异常，已自动切换到外部备份；" +
                    "运行一次提权成功后会自动修复内部存储。"
        }
        // 不再强制回退到内置 KernelSU：管理器是否可用由载荷在设备上探测
        // （koz_ksu_detect 会挑真正带 libksud 的那个），这里只刷新一次提示状态。
        managerPresent = RootManager.installedPackage(
            ctx, selectedManager, getVersionFor(selectedManager)
        ) != null
        // 把上次 panic / 重启时没来得及保存的运行日志恢复成失败记录
        if (RunStore.recoverInterrupted(ctx) > 0) {
            recordsVersion = 1
        }
        // 连续两次中断后自动关掉了开机自动提权：首次打开 App 时告知用户
        if (prefs.autoRootGuardTripped && !prefs.autoRootGuardNoticeShown) {
            autoRootGuardDialogVisible = true
        }
        // 上次运行被划掉/进程被杀时，手动流体云会永远停在“处理中”。新进程
        // 启动时没有在跑就先清掉，避免通知栏留一条永远不结束的胶囊。
        if (!running) LiveCloudNotifier.cancelManualRootLive(ctx)
    }

    // 显式标注类型：监听器回调里要读 engine.managerPkg / engine.managerVersion
    // 来同步“实际使用的管理器”，不标注类型会触发初始化递归的类型推断报错。
    private val engine: RootEngine = RootEngine(ctx, object : RootEngine.Listener {
        override fun onLog(line: String) {
            logText += line
            // 增量日志的写盘放单线程队列，主线程只做内存追加（避免运行期卡顿/ANR）。
            val f = logFile
            if (f != null) {
                logWriter.execute {
                    RunStore.appendLog(f, line)
                }
            }
        }

        override fun onStage(idx: Int, state: Int, extra: String?) {
            if (idx in 0..5) {
                stageStates[idx] = state
                stageExtras[idx] = extra
            }
            val names = stageNamesOverride ?: selectedChain.stageNames.toList()
            val stageTitle = names.getOrElse(idx) { "" }
            val bootCb = autoRootProgressCb
            if (bootCb != null) {
                bootCb.invoke(idx, names.size, stageTitle, extra)
            } else if (state == 1) {
                LiveCloudNotifier.updateManualRootStage(ctx, idx, names.size, stageTitle, extra)
            }
            if (idx == 3 && state == 1) startManagerForegroundWatch()
        }

        override fun onStagesReset() {
            for (i in 0..5) {
                stageStates[i] = 0
                stageExtras[i] = null
            }
        }

        override fun onStagePlan(names: Array<String>) {
            stageNamesOverride = names.toList()
        }

        override fun onStatus(state: Int, text: String) {
            statusLevel = state
            statusText = when (state) {
                2 -> "提权成功"
                3 -> when {
                    text.contains("Stellar") -> "未连接"
                    text.contains("内核") -> "内核不符"
                    text.contains("设备") -> "设备不符"
                    text.contains("payload") -> "文件失败"
                    else -> "失败"
                }
                1 -> "运行中"
                else -> text
            }
            statusHint = when (state) {
                2 -> "重启失效"
                3 -> "看日志"
                1 -> "执行中"
                else -> "等待"
            }
        }

        override fun onState(r: Boolean) {
            running = r
        }

        override fun onResidueWarning(timerActive: Int, exploitCount: Int) {
            residueTimerCount = timerActive
            residueExploitCount = exploitCount
            residueDialogVisible = true
        }

        override fun onFinished(ok: Boolean, log: String, seconds: Long) {
            // 注意：本回调运行在 UI 线程（引擎用 ui.post 派发）。Shell.exec 是
            // 跨进程阻塞调用（通道异常时还可能重试/恢复数秒），不能放在主线程，
            // 否则收尾瞬间可能 ANR。计时写入放后台线程即可。
            Thread {
                try {
                    Shell.exec("echo \"\$(cut -d' ' -f1 /proc/uptime 2>/dev/null) finished ok=$ok seconds=$seconds\" >> /data/local/tmp/koztiming.log 2>/dev/null")
                } catch (_: Throwable) {
                }
            }.start()
            residueDialogVisible = false
            lastOk = ok
            lastSeconds = seconds
            logText = log
            statusLevel = if (ok) 2 else 3
            if (ok) {
                statusText = "提权成功"
                statusHint = "重启失效"
            } else if (statusText != "未连接" && statusText != "未安装") {
                statusText = "失败"
                statusHint = "看日志"
            }
            if (ok) {
                rooted = true
                postRootOpenPrompt = true
                // 以载荷真正 late-load 的管理器为准：用户选的管理器没装时链路会
                // 自动降级到设备上已安装的那个，界面/标记/“打开管理器”都要跟着它。
                val requestedVer = startingManagerVersion.ifEmpty {
                    Prefs(ctx).getManagerVersion(startingManager)
                }
                val enginePkg: String = engine.managerPkg.orEmpty()
                val engineVer: String = engine.managerVersion.orEmpty()
                val usedPkg: String = if (enginePkg.isNotEmpty()) enginePkg else (
                        RootManager.installedPackage(ctx, startingManager, requestedVer)
                            ?: startingManager.getBearerPackage(requestedVer)
                        )
                val usedMgr: RootManager = RootManager.fromPackage(usedPkg) ?: startingManager
                val ver: String = RootManager.versionForPackage(usedPkg)
                    ?: engineVer.ifEmpty { requestedVer }
                activeManager = usedMgr
                managerPresent = RootManager.installedPackage(ctx, usedMgr, ver) != null
                // Prefs 写入内部是 commit()（同步落盘）+ 外部备份写，不能在主线程做。
                Thread {
                    try {
                        RootManager.setLast(ctx, usedMgr)
                        Prefs(ctx).lastManagerPkg = usedPkg
                        Prefs(ctx).lastManagerVersion = ver
                        val now = System.currentTimeMillis()
                        val prefs = Prefs(ctx)
                        prefs.lastSuccessAt = now
                        prefs.lastSuccessBootWall = now - android.os.SystemClock.elapsedRealtime()
                        val bc = prefs.currentBootCount()
                        if (bc > 0) prefs.lastSuccessBootCount = bc
                        prefs.lastSuccessBootId = prefs.currentKernelBootId()
                    } catch (_: Throwable) {
                    }
                }.start()
            }
            // 运行记录落盘放到日志写线程，保证排在本次所有增量日志之后，且不阻塞主线程。
            val finishedLogFile = logFile
            logFile = null
            logWriter.execute {
                RunStore.save(ctx, ok, seconds, log)
                try {
                    finishedLogFile?.delete()
                } catch (_: Throwable) {
                }
            }
            recordsVersion++
            if (ok) {
                uiMessage = getLocalizedString(R.string.root_status_success)
                // 提权成功一次即清零“连续中断”计数
                runCatching {
                    val p = Prefs(ctx)
                    p.autoRootInterruptCount = 0
                    p.autoRootGuardTripped = false
                }
                Thread {
                    val se = try {
                        Shell.exec("getenforce").trim()
                    } catch (_: Throwable) {
                        ""
                    }
                    com.KozOnekey.adb.BuiltInAdbChannel.grantPermanentPermissionsViaRoot(ctx)
                    val wsGranted = com.KozOnekey.adb.BuiltInAdbChannel.hasWriteSecureSettings(ctx)
                    ui.post {
                        builtInHasWriteSecure = wsGranted
                        if (se.contains("Permissive")) {
                            selinuxPermissiveAfterRoot = true
                            uiMessage = "若 SELinux 为宽容，请手动恢复"
                        }
                    }
                }.start()
            } else {
                uiMessage = getLocalizedString(R.string.logs_detail_title_fail)
            }
            val doneCb = autoRootCompleteCb
            autoRootProgressCb = null
            autoRootCompleteCb = null
            if (doneCb != null) {
                doneCb.invoke(ok, seconds)
            } else {
                val mgrVer = startingManagerVersion.ifEmpty { Prefs(ctx).getManagerVersion(startingManager) }
                LiveCloudNotifier.finishManualRootLive(
                    ctx,
                    ok,
                    startingManager.getTitleForVersion(mgrVer),
                    seconds
                )
                if (ok && !com.KozOnekey.autoboot.BootAutoRootService.isActive()) {
                    // 手动补跑成功：清掉上一次开机自动提权留下的“失败”胶囊，
                    // 否则真实成功与通知栏状态会一直矛盾。
                    runCatching {
                        ctx.getSystemService(android.app.NotificationManager::class.java)
                            ?.cancel(com.KozOnekey.autoboot.BootAutoRootService.NOTIFICATION_ID)
                    }
                }
            }
        }
    })

    private var startingManager: RootManager = RootManager.KERNELSU_NEXT
    private var startingManagerVersion: String = ""
    @Volatile
    private var autoRootProgressCb: ((Int, Int, String, String?) -> Unit)? = null
    @Volatile
    private var autoRootCompleteCb: ((Boolean, Long) -> Unit)? = null

    fun startAutoRoot(
        mgr: RootManager,
        ver: String,
        onProgress: (Int, Int, String, String?) -> Unit,
        onComplete: (Boolean, Long) -> Unit
    ): Boolean {
        if (running || engine.isRunning()) return false
        startingManager = mgr
        startingManagerVersion = ver
        autoRootProgressCb = onProgress
        autoRootCompleteCb = onComplete
        val prepareUi = {
            lastOk = null
            logText = ""
            rooted = false
            postRootOpenPrompt = false
            selinuxPermissiveAfterRoot = false
            for (i in 0..5) {
                stageStates[i] = 0
                stageExtras[i] = null
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) prepareUi() else ui.post(prepareUi)
        logFile = RunStore.newInProgress(ctx, System.currentTimeMillis())
        try { Shell.execTimeout("rm -f " + RootEngine.WORK + "/last_exp.log 2>/dev/null", 5) } catch (_: Throwable) {}
        val started = engine.start(mgr, ver, true)
        if (!started) {
            autoRootProgressCb = null
            autoRootCompleteCb = null
        }
        return started
    }

    private val startingFlag = java.util.concurrent.atomic.AtomicBoolean(false)

    fun start() {
        if (running || engine.isRunning()) return
        // 连点保护：start() 现在是异步的，两个线程同时进来会各跑一遍 startNow。
        if (!startingFlag.compareAndSet(false, true)) return
        // Shell 探测/命令全部可能阻塞（内置无线调试会做 mDNS 发现，最长 6~12s），
        // 绝不能放在点击回调（主线程）里：PKX110 上实测连续三次 ANR，
        // 主线程卡在 BuiltInAdbChannel.discoverConnectEndpoint 的 latch 上，
        // 5s 后系统直接判"无响应"并杀掉应用。
        Thread({
            try {
                startNow()
            } catch (t: Throwable) {
                // 任何未预料的异常都不许把整个界面带走：写日志、存崩溃栈、给提示。
                val stack = android.util.Log.getStackTraceString(t)
                ui.post {
                    running = false
                    statusLevel = 3
                    statusText = "失败"
                    statusHint = "看日志"
                    logText += "[崩溃] 启动提权失败: " + t + "\n" + stack + "\n"
                    uiMessage = "启动失败：" + (t.message ?: t.javaClass.simpleName)
                }
                saveCrashSnapshot("start", stack)
            } finally {
                startingFlag.set(false)
            }
        }, "koz-start").start()
    }

    /** 在工作线程里执行：所有 Shell 探测都可能阻塞，状态更新统一投回主线程。 */
    private fun startNow() {
        if (running || engine.isRunning()) return
        // 已经有可用 root：不再重跑 exploit，只清理残留 + 检测状态 / 修复管理器
        if (rooted) {
            val act = activeManager
            if (act != null && act != selectedManager) {
                ui.post {
                    uiMessage = "当前由 " + act.getTitleForVersion(Prefs(ctx).getManagerVersion(act)) +
                        " 提权；切换管理器需重启后重新提权"
                }
            }
            recheckAndRepair()
            return
        }
        if (!Shell.ready()) {
            if (preferBuiltInBridge && com.KozOnekey.adb.BuiltInAdbChannel.isPaired(ctx)) {
                val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
                ui.post {
                    statusLevel = 3
                    statusText = "未连接"
                    statusHint = "内置通道"
                    logText += "[$ts] 正在尝试连接内置无线调试通道 ...\n"
                }
                connectBuiltInWithBanner(showSuccessBanner = true)
                return
            }
            val szInst = shizukuInstalled
            val stInst = stellarInstalled == true
            if (!szInst && !stInst) {
                ui.post {
                    statusLevel = 3
                    statusText = "未安装"
                    statusHint = "请先安装"
                    uiMessage = getLocalizedString(R.string.home_spec_install_shell_service)
                }
                return
            }
            val activeBridge = Shell.getActiveBridge()
            if (activeBridge == Shell.BridgeType.STELLAR && Shell.isStellarAvailable() && Shell.requestStellarPermission(1002)) {
                ui.post { uiMessage = getLocalizedString(R.string.home_shell_requesting_permission) }
                return
            }
            val shizukuWaitingAuth = activeBridge == Shell.BridgeType.SHIZUKU && Shell.isShizukuAvailable()
            val sName = shellBridgeName
            val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            ui.post {
                statusLevel = 3
                statusText = "未连接"
                statusHint = if (shizukuWaitingAuth) "去授权" else "去开服务"
                if (shizukuWaitingAuth) {
                    logText += "[$ts] ✗ $sName 未授权，正在跳转并申请权限 ...\n"
                    logText += "请在弹出的权限窗口中允许 KozRoot，或在 Shizuku 已授权应用中开启；\n"
                } else {
                    logText += "[$ts] ✗ $sName 未连接，正在打开服务 ...\n"
                    logText += "请在 $sName 里用「无线调试 / Root 启动」把服务启动起来，并授权 KozRoot；\n"
                }
                logText += "完成授权后回到本应用，状态会自动刷新，再点一次「开始提权」。\n"
            }
            Shell.recover(0L)
            return
        }
        startEngineNow(null)
    }

    private fun startEngineNow(@Suppress("UNUSED_PARAMETER") localPath: String?) {
        logFile = RunStore.newInProgress(ctx, System.currentTimeMillis())
        startingManager = selectedManager
        startingManagerVersion = Prefs(ctx).getManagerVersion(selectedManager)
        autoRootProgressCb = null
        autoRootCompleteCb = null
        ui.post {
            lastOk = null
            logText = ""
            rooted = false
            postRootOpenPrompt = false
            selinuxPermissiveAfterRoot = false
            for (i in 0..5) {
                stageStates[i] = 0
                stageExtras[i] = null
            }
        }
        LiveCloudNotifier.startManualRootLive(ctx)
        // last_exp.log 的清理由引擎在 doFlow() 里做，别再在主线程上跑一次 shell。
        engine.start(selectedManager)
    }

    private fun appendLogLine(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val l = "[" + ts + "] " + line + "\n"
        RunStore.appendLog(logFile, l)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            logText += l
        } else {
            ui.post { logText += l }
        }
    }

    private fun copyAssetToWork(name: String): Boolean {
        return try {
            Shell.exec("mkdir -p ${RootEngine.WORK} && chmod 755 ${RootEngine.WORK} 2>/dev/null")
            ctx.assets.open(name).use { input ->
                Shell.writeFile(RootEngine.WORK + "/" + name.substringAfterLast('/'), input)
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** 已有 root：检测模块/管理器状态；若管理器被卸载则尝试安装内置包。 */
    private fun recheckAndRepair() {
        if (!Shell.ready()) {
            uiMessage = getShellServiceTitle(ctx) + " 未连接"
            return
        }
        running = true
        statusLevel = 1
        statusText = "检测中"
        statusHint = "检查模块与管理器"
        logText = ""
        logFile = RunStore.newInProgress(ctx, System.currentTimeMillis())
        Thread {
            try {
                appendLogLine("---- 检测本机状态 ----")
                val probe = Shell.probeRoot(true)
                val sameBoot = Prefs(ctx).isSameBootSinceLastSuccess()
                val rootMarker = readRootMarker()
                val su = Shell.execTimeout("timeout 5 su -c id 2>&1", 12).trim()
                val modDesc = when {
                    probe.ksuSysfs -> "已加载（sysfs 可见）"
                    probe.hasLiveMarker() || sameBoot -> "已生效（sysfs 已被管理器隐藏）"
                    else -> "未检测到"
                }
                appendLogLine("内核模块: $modDesc")
                appendLogLine("su(shell): " + su.ifEmpty { "(当前 shell 未单独授权 su)" })
                val isRoot = su.contains("uid=0") || probe.hasLiveMarker() || sameBoot || rootMarker != null

                appendLogLine("---- 管理器检测 ----")
                val act = detectActiveManager()
                ui.post { activeManager = act }
                appendLogLine("当前生效管理器: " + act.getTitleForVersion(activeManagerVersion(act)))
                appendLogLine("已选择(下次使用): " +
                    selectedManager.getTitleForVersion(Prefs(ctx).getManagerVersion(selectedManager)))
                var anyMgr = false
                for (m in RootManager.values()) {
                    for (v in m.getVersions()) {
                        val p = RootManager.installedPackage(ctx, m, v.versionCodeStr) ?: continue
                        anyMgr = true
                        val ver = Shell.exec(
                            "dumpsys package " + p + " 2>/dev/null | grep -m1 versionName"
                        ).trim().replace("versionName=", "")
                        appendLogLine(
                            "已安装: " + m.getTitleForVersion(v.versionCodeStr) + " " +
                                (if (ver.isNotEmpty()) ver else v.versionCodeStr) + " (" + p + ")"
                        )
                    }
                }
                if (!anyMgr) appendLogLine("已安装: 无")

                var mgrOk = true
                val mgrVer = activeManagerVersion(act)
                val installedMgrPkg = RootManager.installedPackage(ctx, act, mgrVer)
                mgrOk = installedMgrPkg != null
                if (!mgrOk) {
                    appendLogLine(act.getTitleForVersion(mgrVer) + " 管理器不在，尝试安装 ...")
                    val asset = act.getManagerAsset(mgrVer)
                    if (asset == null) {
                        appendLogLine("✗ 本应用未内置该管理器安装包，请手动安装")
                    } else if (launchSystemInstallerForAsset(asset)) {
                        appendLogLine("已拉起系统安装器，请在弹窗中点「安装」...")
                        mgrOk = waitForPackageInstalled(act.getBearerPackage(mgrVer), 180000L)
                        appendLogLine(if (mgrOk) "✓ 管理器安装完成" else "✗ 等待安装超时")
                    } else {
                        appendLogLine("✗ 拉起系统安装器失败")
                    }
                } else {
                    appendLogLine(act.getTitleForVersion(mgrVer) + " 管理器已安装")
                }
                appendLogLine("---- 完成 ----")

                ui.post {
                    rooted = isRoot
                    managerPresent = mgrOk
                    running = false
                    statusLevel = if (isRoot) 2 else 3
                    statusText = if (isRoot) "提权成功" else "未 ROOT"
                    statusHint = if (isRoot) "重启失效" else "看日志"
                    uiMessage = when {
                        isRoot && !mgrOk -> "提权正常，管理器安装失败"
                        isRoot -> "提权正常，已检查模块与管理器"
                        else -> "未检测到 root"
                    }
                    logFile?.delete()
                    logFile = null
                }
            } catch (_: Throwable) {
                ui.post {
                    running = false
                    statusLevel = 3
                    statusText = "失败"
                    statusHint = "看日志"
                    uiMessage = "检测失败"
                    logFile?.delete()
                    logFile = null
                }
            }
        }.start()
    }


    private val refreshing = java.util.concurrent.atomic.AtomicBoolean(false)
    /** 每次进程生命周期内只纠正一次“被软重启打断但 root 其实已生效”的记录 */
    private var reconciledInterrupted = false
    /** 每次进程生命周期内只导入一次上次 exp 实时日志 */
    private var expLogImported = false
    /** 每次进程生命周期内只导入一次上次崩溃栈 */
    private var crashLogImported = false

    /**
     * 把崩溃栈存到应用私有目录：`MainActivity` 的未捕获异常处理器会写
     * `filesDir/crash-last.txt`，`start()` 自己捕获到的异常也写这里。
     * 下次启动时由 [importCrashLogOnce] 导入成一条日志记录，用户不必连电脑。
     */
    private fun saveCrashSnapshot(where: String, stack: String) {
        try {
            val f = java.io.File(ctx.filesDir, "crash-last.txt")
            f.writeText(
                "WHERE=" + where + "\n" +
                    "TIME=" + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()) + "\n" +
                    stack,
                Charsets.UTF_8
            )
        } catch (_: Throwable) {
        }
    }

    /** 上次运行崩溃过的话，把栈导入「日志」页（不需要 Shell）。 */
    private fun importCrashLogOnce() {
        if (crashLogImported) return
        crashLogImported = true
        try {
            val f = java.io.File(ctx.filesDir, "crash-last.txt")
            if (!f.isFile) return
            val text = f.readText(Charsets.UTF_8).trim()
            f.delete()
            if (text.isEmpty()) return
            val sig = text.length.toString() + "-" + text.hashCode()
            val sp = ctx.getSharedPreferences("kozroot_prefs", Context.MODE_PRIVATE)
            if (sp.getString("last_crash_import_sig", "") == sig) return
            sp.edit().putString("last_crash_import_sig", sig).apply()
            RunStore.save(ctx, false, 0L, "[上次崩溃]\n" + text)
            ui.post { recordsVersion++ }
        } catch (_: Throwable) {
        }
    }

    /**
     * 内核阶段 panic / 重启时 App 来不及保存 exp 输出；引擎已把 exp stdout 实时写到
     * /sdcard/Download/KozRoot/last_exp.log。这里在 Shell 可用后导入成一条日志记录，
     * 用户不需要 adb 就能在「日志」页看到中断前 exp 停在哪一行。
     */
    private fun importExpLogOnce() {
        if (expLogImported || !Shell.ready()) return
        expLogImported = true
        try {
            val publicLog = "/sdcard/Download/KozRoot/last_exp.log"
            val workLog = "/data/local/tmp/cve99491/last_exp.log"
            var usedLog = publicLog
            var log = Shell.execTimeout("cat $publicLog 2>/dev/null", 30).trim()
            if (log.isEmpty()) {
                usedLog = workLog
                log = Shell.execTimeout("cat $workLog 2>/dev/null", 30).trim()
            }
            if (log.isEmpty()) return
            // 只有这次 exp 输出没有对应的运行记录（内核阶段中断、App 来不及落盘）才导入，
            // 否则一次成功提权后会被重复记成一条失败。
            val mtimeSec = Shell.execTimeout("stat -c %Y $usedLog 2>/dev/null", 10)
                .trim().toLongOrNull() ?: 0L
            val newest = RunStore.list(ctx).firstOrNull()
            if (newest != null && mtimeSec > 0L && newest.file.lastModified() >= mtimeSec * 1000L) {
                return
            }
            val sig = log.length.toString() + "-" + log.hashCode()
            val sp = ctx.getSharedPreferences("kozroot_prefs", Context.MODE_PRIVATE)
            if (sp.getString("last_exp_import_sig", "") == sig) return
            sp.edit().putString("last_exp_import_sig", sig).apply()
            RunStore.save(ctx, false, 0L, "[exp 实时日志 · 上次内核阶段中断前]\n" + log)
            ui.post { recordsVersion++ }
        } catch (_: Throwable) {
        }
    }

    fun refresh() {
        if (running) return
        if (!refreshing.compareAndSet(false, true)) return
        Thread {
            try {
                // Never call Shell.exec() when the Stellar binder is absent: its retry
                // logic would auto-launch Stellar (the app would "jump" there on start).
                // 上次崩溃的栈不需要 Shell 就能读，先导入再探测通道
                importCrashLogOnce()
                val ready = Shell.ready()
                if (ready) importExpLogOnce()
                val model = Build.MODEL
                val kernel = System.getProperty("os.version") ?: "-"
                val rel = Build.VERSION.RELEASE
                val sdk = Build.VERSION.SDK_INT
                val prefs = Prefs(ctx)
                val sameBoot = prefs.isSameBootSinceLastSuccess()
                val bootMarker = readRootMarker()
                var isRooted = false
                var probe: Shell.RootProbe? = null
                val se: String
                if (ready) {
                    val p = Shell.probeRoot(false)
                    probe = p
                    se = when {
                        p.selinux == "未授权" -> "未授权"
                        p.channelError -> "未知"
                        p.selinux.isEmpty() -> "未知"
                        else -> p.selinux
                    }
                    isRooted = p.hasLiveMarker() || sameBoot || bootMarker != null
                } else {
                    val directProbe = Shell.probeRootViaDirectSu()
                    if (directProbe != null && !directProbe.channelError && directProbe.hasLiveMarker()) {
                        probe = directProbe
                        se = directProbe.selinux.ifEmpty { "未知" }
                        isRooted = true
                    } else {
                        se = "未检测"
                        isRooted = sameBoot || bootMarker != null
                    }
                }
                if (isRooted) {
                    val markerVer = bootMarker?.version
                    if (!markerVer.isNullOrEmpty() && prefs.lastManagerVersion != markerVer) {
                        prefs.lastManagerVersion = markerVer
                    }
                }
                if (isRooted && !reconciledInterrupted) {
                    reconciledInterrupted = true
                    // 收尾阶段被 userspace reboot 打断时，运行记录会被标成失败；
                    // 但当前 root 已生效 → 把该中断记录纠正为成功并注明原因。
                    val fixed = RunStore.reconcileInterruptedWithLiveRoot(ctx)
                    if (fixed > 0) {
                        ui.post { recordsVersion++ }
                    }
                }
                val szApk = Shell.isPackageInstalled(ctx, Shell.SHIZUKU_PKG)
                val stApk = Shell.isPackageInstalled(ctx, Shell.STELLAR_PKG)
                val szReady = Shell.isShizukuReady()
                val stReady = Shell.isStellarReady()
                val biPaired = com.KozOnekey.adb.BuiltInAdbChannel.isPaired(ctx)
                val biReady = com.KozOnekey.adb.BuiltInAdbChannel.isReady()
                val biWriteSecure = com.KozOnekey.adb.BuiltInAdbChannel.hasWriteSecureSettings(ctx)
                val biEndpoint = com.KozOnekey.adb.BuiltInAdbChannel.connectedHost?.let { h ->
                    val p = com.KozOnekey.adb.BuiltInAdbChannel.connectedPort
                    if (p > 0) "$h:$p" else ""
                } ?: ""
                val anyReady = szReady || stReady || biReady
                val activeBridgeReady = when {
                    preferBuiltInBridge && biReady -> true
                    defaultShellBridge == "SHIZUKU" -> szReady
                    defaultShellBridge == "STELLAR" -> stReady
                    else -> anyReady
                }
                android.util.Log.d("KozRootState", "refresh bg: ready=$ready, szApk=$szApk, stApk=$stApk, szReady=$szReady, stReady=$stReady, anyReady=$anyReady, activeBridgeReady=$activeBridgeReady")
                val activeMgr = if (isRooted) {
                    bootMarker?.manager
                        ?: probe?.stageManagerType?.takeIf { it in 0..5 }?.let { RootManager.fromId(it) }
                        ?: RootManager.last(ctx)?.takeIf { RootManager.installed(ctx, it) }
                        ?: RootManager.active(ctx)
                } else null
                if (isRooted && probe?.hasLiveMarker() == true && !sameBoot) {
                    val now = System.currentTimeMillis()
                    prefs.lastSuccessAt = now
                    prefs.lastSuccessBootWall = now - android.os.SystemClock.elapsedRealtime()
                    val bc = prefs.currentBootCount()
                    if (bc > 0) prefs.lastSuccessBootCount = bc
                    prefs.lastSuccessBootId = prefs.currentKernelBootId()
                    if (activeMgr != null && RootManager.last(ctx) == null) {
                        RootManager.setLast(ctx, activeMgr)
                    }
                } else if (isRooted && sameBoot && prefs.lastSuccessBootCount <= 0) {
                    val bc = prefs.currentBootCount()
                    if (bc > 0) prefs.lastSuccessBootCount = bc
                    prefs.lastSuccessBootId = prefs.currentKernelBootId()
                }
                val finalBiWriteSecure = if (isRooted && biPaired && !biWriteSecure) {
                    com.KozOnekey.adb.BuiltInAdbChannel.grantPermanentPermissionsViaRoot(ctx)
                    com.KozOnekey.adb.BuiltInAdbChannel.hasWriteSecureSettings(ctx)
                } else {
                    biWriteSecure
                }
                val selectedMgr = RootManager.selected(ctx)
                val mgrNow = activeMgr ?: selectedMgr
                val activeVer = if (activeMgr != null) Prefs(ctx).lastManagerVersion else null
                val mgrPresentNow = if (activeMgr != null && activeVer != null &&
                    RootManager.installedPackage(ctx, activeMgr, activeVer) != null
                ) {
                    true
                } else {
                    RootManager.installedPackage(
                        ctx, mgrNow, Prefs(ctx).getManagerVersion(mgrNow)
                    ) != null
                }
                ui.post {
                    if (running) return@post
                    devModel = model
                    devKernel = kernel
                    devSystem = "Android " + rel + " · SDK " + sdk
                    devSelinux = se
                    devFingerprint = Build.FINGERPRINT
                    stellarConnected = activeBridgeReady
                    stellarInstalled = stApk || szApk || biPaired
                    shizukuInstalled = szApk
                    shizukuConnected = szReady
                    builtInPaired = biPaired
                    builtInConnected = biReady
                    builtInHasWriteSecure = finalBiWriteSecure
                    builtInEndpoint = biEndpoint
                    builtInState = com.KozOnekey.adb.BuiltInAdbChannel.connectionState
                    activeManager = activeMgr
                    selectedManager = selectedMgr
                    managerPresent = mgrPresentNow
                    stageNamesOverride = null
                    rooted = isRooted
                    if (isRooted) {
                        for (i in 0..5) {
                            stageStates[i] = 2
                        }
                    }
                    refreshIdleStatus()
                }
            } finally {
                refreshing.set(false)
            }
        }.start()
    }

    private fun refreshIdleStatus() {
        if (running) return
        android.util.Log.d("KozRootState", "refreshIdleStatus: rooted=$rooted, stellarConnected=$stellarConnected, lastOk=$lastOk")
        if (rooted) {
            statusLevel = 2
            statusText = "提权成功"
            statusHint = "重启失效"
            return
        }
        when (stellarConnected) {
            true -> {
                if (lastOk == false) {
                    statusLevel = 3
                    statusText = "失败"
                    statusHint = "看日志"
                } else {
                    statusLevel = 0
                    statusText = "就绪"
                    statusHint = "可以开始"
                }
            }
            false -> {
                statusLevel = 3
                statusText = "未连接"
                statusHint = "请先连接"
            }
            else -> {
                statusLevel = 0
                statusText = "检测中"
                statusHint = "检测中"
            }
        }
    }
}
