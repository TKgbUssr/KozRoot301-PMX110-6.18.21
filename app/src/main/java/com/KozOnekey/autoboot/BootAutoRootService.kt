package com.KozOnekey.autoboot

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.KozOnekey.BootDirectPrefs
import com.KozOnekey.I18n
import com.KozOnekey.KozApplication
import com.KozOnekey.LiveCloudNotifier
import com.KozOnekey.MainActivity
import com.KozOnekey.Prefs
import com.KozOnekey.R
import com.KozOnekey.RootManager
import com.KozOnekey.RootState
import com.KozOnekey.RunStore
import com.KozOnekey.Shell
import com.KozOnekey.adb.BuiltInAdbChannel
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Foreground service executing automated boot wireless ADB connection and temporary rooting.
 * - Detects if device is already rooted on this boot and self-terminates immediately if so.
 * - Shows step-by-step progress notifications while connecting ADB and running root chain.
 * - On success, keeps alive up to 5 minutes for the notification Soft Reboot button,
 *   then automatically releases background process to save battery.
 */
class BootAutoRootService : Service() {

    companion object {
        const val CHANNEL_PROGRESS = "koz_autoboot_progress_v2"
        const val CHANNEL_RESULT = "koz_autoboot_result_v2"
        const val NOTIFICATION_ID = 4301
        const val ACTION_USER_STOP_BG = "com.KozOnekey.autoboot.USER_STOP_BG"

        private const val ACTION_BOOT_START = "com.KozOnekey.autoboot.BOOT_START"
        private const val TAG = "KozBootAutoRoot"
        private const val FIVE_MINUTES_MS = 5 * 60_000L

        private const val REQ_OPEN_APP = 301
        private const val REQ_SOFT_REBOOT = 302
        private const val REQ_STOP_BG = 303
        private const val REQ_RETRY = 304

        private val serviceRunning = AtomicBoolean(false)

        fun isActive(): Boolean = serviceRunning.get()

        fun startIntent(context: Context): Intent =
            Intent(context, BootAutoRootService::class.java).setAction(ACTION_BOOT_START)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var cancelled = false
    private var autoKillRunnable: Runnable? = null
    private var lastProgressNotifyAt = 0L

    private fun loc(resId: Int, vararg args: Any): String {
        return try {
            if (!BootDirectPrefs.isUserUnlocked(this)) {
                return if (args.isEmpty()) getString(resId) else getString(resId, *args)
            }
            val c = I18n.applyLocaleContext(this, Prefs(this).appLanguage)
            if (args.isEmpty()) c.getString(resId) else c.getString(resId, *args)
        } catch (_: Throwable) {
            if (args.isEmpty()) getString(resId) else getString(resId, *args)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        runCatching {
            nm.deleteNotificationChannel("koz_autoboot_progress")
            nm.deleteNotificationChannel("koz_autoboot_result")
        }
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROGRESS,
                loc(R.string.autoboot_channel_progress),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RESULT,
                loc(R.string.autoboot_channel_result),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(true)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_USER_STOP_BG) {
            cancelled = true
            cancelAutoKillTimer()
            Shell.setForceBuiltInSession(false)
            stopForegroundCompat(remove = true)
            stopSelf()
            killBackgroundProcessIfIdle(250L)
            return START_NOT_STICKY
        }

        // 框架软重启（ksud soft-reboot）只重启 userspace，内核 boot_id 不变。
        // 此时临时 Root 仍然有效，不需要再准备自动提权，更不能先弹流体云进度通知。
        val alreadyRootedThisBoot = runCatching {
            BootDirectPrefs.isSameBootSinceLastSuccess(this) || hasWorldReadableLiveMarker()
        }.getOrDefault(false)
        if (alreadyRootedThisBoot) {
            Log.i(TAG, "Already rooted in this kernel boot; suppressing auto-root + notification")
            stopForegroundCompat(remove = true)
            runCatching { getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
            stopSelf()
            return START_NOT_STICKY
        }

        val initialNotif = buildProgressNotification(
            title = loc(R.string.autoboot_notif_title),
            text = loc(R.string.autoboot_step_checking),
            progress = 0,
            indeterminate = true
        )
        promoteForeground(initialNotif)

        if (!serviceRunning.compareAndSet(false, true)) {
            Log.i(TAG, "BootAutoRootService already running, skipping duplicate trigger")
            return START_NOT_STICKY
        }

        cancelled = false
        Thread({ runBootAutoRootFlow() }, "koz-autoboot-worker").start()
        return START_NOT_STICKY
    }

    private fun promoteForeground(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "startForeground failed: ${t.message}")
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat(remove: Boolean) {
        runCatching {
            stopForeground(if (remove) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
        }
    }

    private fun updateProgress(
        text: String,
        progress: Int,
        indeterminate: Boolean = false,
        force: Boolean = false
    ) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && now - lastProgressNotifyAt < 450L) return
        lastProgressNotifyAt = now
        val n = buildProgressNotification(
            title = loc(R.string.autoboot_notif_title),
            text = text,
            progress = progress,
            indeterminate = indeterminate
        )
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n)
    }

    private fun hasStaleAutoArmed(): Boolean {
        return runCatching {
            val armed = File("/data/local/tmp/cve99491/auto_armed")
            val bootFile = File("/proc/sys/kernel/random/boot_id")
            if (!armed.isFile || !bootFile.isFile) return@runCatching false
            val saved = armed.readText().trim()
            val cur = bootFile.readText().trim()
            saved.isNotEmpty() && cur.isNotEmpty() && saved != cur
        }.getOrDefault(false)
    }

    private fun hasWorldReadableLiveMarker(): Boolean {
        return runCatching {
            val marker = File("/data/local/tmp/cve99491/manager_active")
            val bootFile = File("/proc/sys/kernel/random/boot_id")
            if (!marker.isFile || !bootFile.isFile) return@runCatching false
            val line1 = marker.bufferedReader().use { it.readLine()?.trim() } ?: ""
            val bootId = bootFile.readText().trim()
            bootId.isNotEmpty() && line1 == bootId
        }.getOrDefault(false)
    }

    private fun runBootAutoRootFlow() {
        var stayAliveForSoftRebootWindow = false
        try {
            // Stage A pre-check works even during Direct Boot (before CE storage unlock).
            if (BootDirectPrefs.isUserUnlocked(this)) {
                KozApplication.ensureCeInitialized(this)
                val prefs = Prefs(this)
                if (!prefs.autoRootOnBoot || !BuiltInAdbChannel.isPaired(this)) {
                    stopSelfSilentlyAndKill(0L)
                    return
                }
                if (prefs.isSameBootSinceLastSuccess() || hasWorldReadableLiveMarker() ||
                    Shell.probeRootViaDirectSu()?.hasLiveMarker() == true
                ) {
                    Log.i(TAG, "Already rooted (Stage A check), stopping and killing background process.")
                    syncAlreadyRootedPrefs(prefs)
                    stopSelfSilentlyAndKill(200L)
                    return
                }
            } else {
                if (!BootDirectPrefs.isAutoRootEnabled(this) || !BootDirectPrefs.isAdbPaired(this)) {
                    stopSelfSilentlyAndKill(0L)
                    return
                }
                if (BootDirectPrefs.isSameBootSinceLastSuccess(this) || hasWorldReadableLiveMarker()) {
                    Log.i(TAG, "Already rooted (DirectBoot Stage A), stopping.")
                    stopSelfSilentlyAndKill(200L)
                    return
                }
            }

            // Wait until screen unlocked & CE storage ready (required on Android 11+ for wireless ADB & keystore).
            if (!waitForDeviceUnlock()) {
                stopSelfSilentlyAndKill(200L)
                return
            }
            if (cancelled) return

            KozApplication.ensureCeInitialized(this)
            val prefs = Prefs(this)
            if (!prefs.autoRootOnBoot || !BuiltInAdbChannel.isPaired(this)) {
                stopSelfSilentlyAndKill(0L)
                return
            }
            if (prefs.isSameBootSinceLastSuccess() || hasWorldReadableLiveMarker()) {
                syncAlreadyRootedPrefs(prefs)
                stopSelfSilentlyAndKill(200L)
                return
            }

            // 防重启循环：上次运行没正常结束（exp/内核阶段 panic、被 watchdog
            // 重启或进程被杀）时计入“连续中断”。只中断一次就继续本次自动提权
            // （换一个 boot 重新试）；连续两次才停用开关，并在下次打开 App 时
            // 弹窗提示（带背景虚化，复用设置里的玻璃弹窗）。
            val bootIdNow = prefs.currentKernelBootId()
            if (RunStore.hasInProgress(this) || hasStaleAutoArmed()) {
                if (prefs.autoRootInterruptBoot != bootIdNow) {
                    prefs.autoRootInterruptBoot = bootIdNow
                    prefs.autoRootInterruptCount = prefs.autoRootInterruptCount + 1
                }
                val streak = prefs.autoRootInterruptCount
                Log.w(TAG, "Previous root run did not finish (streak=$streak).")
                // 先把上次没写盘完的运行记录恢复成失败记录，避免和新记录重复
                RunStore.recoverInterrupted(this)
                if (streak >= 2) {
                    prefs.autoRootOnBoot = false
                    BootDirectPrefs.setAutoRootEnabled(this, false)
                    prefs.autoRootGuardTripped = true
                    prefs.autoRootGuardNoticeShown = false
                    postFailureNotification(loc(R.string.autoboot_fail_previous_crash), retryable = false)
                    stopSelfAndKillAfterFlush(1000L)
                    return
                }
                // streak == 1：保留开关，继续走下面的自动提权流程
            }

            updateProgress(loc(R.string.autoboot_step_connecting_adb), 5, indeterminate = true, force = true)

            // Wait up to 60s for Wi-Fi (or static tcpip port) via NetworkCallback without sleep polling.
            val hasTransport = waitForWifiOrTcpPort(timeoutMs = 60_000L)
            if (cancelled) return
            if (!hasTransport) {
                postFailureNotification(loc(R.string.autoboot_fail_no_wifi), retryable = true)
                stopSelfAndKillAfterFlush(800L)
                return
            }

            // Enable wireless ADB proactively and start mDNS connect immediately so we don't miss adbd announcements.
            if (!BuiltInAdbChannel.isWirelessAdbEnabled(this) &&
                BuiltInAdbChannel.hasWriteSecureSettings(this)
            ) {
                BuiltInAdbChannel.tryEnableWirelessAdb(this)
            }

            // Connect Built-in Wireless ADB channel with fast short backoffs as adbd & mDNS settle.
            var connected = false
            val retryDelaysMs = longArrayOf(200L, 400L, 600L, 800L)
            for (attempt in 1..5) {
                if (cancelled) return
                val res = BuiltInAdbChannel.connectBlocking(this, 6_000L)
                if (res.success) {
                    connected = true
                    break
                }
                if (attempt < 5) {
                    Thread.sleep(retryDelaysMs[attempt - 1])
                }
            }

            if (!connected) {
                val errMsg = if (!BuiltInAdbChannel.hasWriteSecureSettings(this) &&
                    !BuiltInAdbChannel.isWirelessAdbEnabled(this)
                ) {
                    loc(R.string.autoboot_fail_adb_disabled)
                } else {
                    loc(R.string.autoboot_fail_adb_connect)
                }
                postFailureNotification(errMsg, retryable = true)
                stopSelfAndKillAfterFlush(800L)
                return
            }

            Shell.setForceBuiltInSession(true)
            updateProgress(loc(R.string.autoboot_step_adb_connected), 18, indeterminate = false, force = true)

            // Stage B: Reliable kernel + boot_id marker probe now that ADB uid=2000 is available.
            val probe = Shell.probeRoot(false)
            if (Prefs(this).isSameBootSinceLastSuccess() || (!probe.channelError && probe.hasLiveMarker())) {
                Log.i(TAG, "Already rooted (Stage B probe), recording marker and killing background.")
                syncAlreadyRootedPrefs(prefs)
                Shell.setForceBuiltInSession(false)
                stopSelfSilentlyAndKill(250L)
                return
            }

            // Resolve selected auto-root manager & version (companion modules come from Prefs switches).
            val mgr = resolveAutoRootManager(prefs)
            val ver = resolveAutoRootVersion(prefs, mgr)
            updateProgress(
                loc(R.string.autoboot_step_rooting_init_fmt, mgr.getTitleForVersion(ver), ver),
                22,
                indeterminate = false,
                force = true
            )

            val doneLatch = CountDownLatch(1)
            val rootOkRef = java.util.concurrent.atomic.AtomicBoolean(false)
            val rootSecondsRef = java.util.concurrent.atomic.AtomicLong(0L)

            val rootState = RootState.get(this)
            val started = rootState.startAutoRoot(
                mgr = mgr,
                ver = ver,
                onProgress = { idx, total, stageTitle, extra ->
                    if (!cancelled) {
                        val safeTotal = total.coerceAtLeast(1)
                        val pct = (25 + ((idx + 1) * 70 / safeTotal)).coerceIn(25, 95)
                        val desc = if (!extra.isNullOrBlank()) {
                            loc(R.string.autoboot_step_rooting_extra_fmt, idx + 1, safeTotal, stageTitle, extra)
                        } else {
                            loc(R.string.autoboot_step_rooting_fmt, idx + 1, safeTotal, stageTitle)
                        }
                        updateProgress(desc, pct, indeterminate = false, force = (extra == null))
                    }
                },
                onComplete = { ok, seconds ->
                    rootOkRef.set(ok)
                    rootSecondsRef.set(seconds)
                    doneLatch.countDown()
                }
            )

            if (!started) {
                // Either RootEngine was already running or pre-check failed.
                postFailureNotification(loc(R.string.autoboot_fail_engine_busy), retryable = false)
                Shell.setForceBuiltInSession(false)
                stopSelfAndKillAfterFlush(800L)
                return
            }

            doneLatch.await(12, TimeUnit.MINUTES)
            if (cancelled) return

            val rootOk = rootOkRef.get()
            val rootSeconds = rootSecondsRef.get()

            if (rootOk) {
                stayAliveForSoftRebootWindow = true
                handleRootSuccess(mgr, ver, rootSeconds)
            } else {
                // 引擎可能因为通道没回传结束标记而报失败，但载荷其实已经跑完。
                // 判定失败前用独立探针复核一次，不给已经 root 的机器贴“提权失败”。
                val liveProbe = runCatching { Shell.probeRoot(false) }.getOrNull()
                if (liveProbe != null && !liveProbe.channelError && liveProbe.hasLiveMarker()) {
                    Log.w(TAG, "Engine reported failure but root is live; reporting success.")
                    stayAliveForSoftRebootWindow = true
                    handleRootSuccess(mgr, ver, rootSeconds)
                } else {
                    Shell.setForceBuiltInSession(false)
                    postFailureNotification(loc(R.string.autoboot_fail_root_fmt, rootSeconds), retryable = true)
                    stopSelfAndKillAfterFlush(1600L)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "BootAutoRootService error", t)
            Shell.setForceBuiltInSession(false)
            postFailureNotification(t.message ?: loc(R.string.common_failed), retryable = true)
            stopSelfAndKillAfterFlush(1000L)
        } finally {
            if (!stayAliveForSoftRebootWindow) {
                serviceRunning.set(false)
            }
        }
    }

    private fun handleRootSuccess(mgr: RootManager, ver: String, seconds: Long) {
        val expiresAt = System.currentTimeMillis() + FIVE_MINUTES_MS
        val mgrLabel = "${mgr.getTitleForVersion(ver)} $ver"

        val notif = buildSuccessWindowNotification(mgrLabel, seconds, expiresAt)
        promoteForeground(notif)

        cancelAutoKillTimer()
        val cleanupRunnable = Runnable {
            Log.i(TAG, "5-minute post-root soft-reboot window expired; releasing background.")
            serviceRunning.set(false)
            Shell.setForceBuiltInSession(false)

            // Replace notification without Soft Reboot button so stale action cannot confuse user.
            val expiredNotif = buildExpiredSuccessNotification(mgrLabel, seconds)
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, expiredNotif)

            stopForegroundCompat(remove = false)
            stopSelf()
            killBackgroundProcessIfIdle(500L)
        }
        autoKillRunnable = cleanupRunnable
        mainHandler.postDelayed(cleanupRunnable, FIVE_MINUTES_MS)
    }

    private fun cancelAutoKillTimer() {
        autoKillRunnable?.let { mainHandler.removeCallbacks(it) }
        autoKillRunnable = null
    }

    private fun waitForDeviceUnlock(): Boolean {
        val km = getSystemService(KeyguardManager::class.java)
        val alreadyReady = !km.isDeviceLocked && !km.isKeyguardLocked && BootDirectPrefs.isUserUnlocked(this)
        if (alreadyReady) return true

        updateProgress(loc(R.string.autoboot_step_wait_unlock), 2, indeterminate = true, force = true)
        val latch = CountDownLatch(1)
        val unlockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val action = intent.action
                if (Intent.ACTION_USER_PRESENT == action || Intent.ACTION_USER_UNLOCKED == action) {
                    if (!km.isDeviceLocked && !km.isKeyguardLocked && BootDirectPrefs.isUserUnlocked(this@BootAutoRootService)) {
                        latch.countDown()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_USER_UNLOCKED)
        }
        ContextCompat.registerReceiver(
            this,
            unlockReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        return try {
            val deadline = android.os.SystemClock.elapsedRealtime() + 10 * 60_000L
            while (!cancelled && (km.isDeviceLocked || km.isKeyguardLocked || !BootDirectPrefs.isUserUnlocked(this))) {
                val left = deadline - android.os.SystemClock.elapsedRealtime()
                if (left <= 0L) return false
                latch.await(left.coerceAtMost(400L), TimeUnit.MILLISECONDS)
            }
            !cancelled
        } finally {
            runCatching { unregisterReceiver(unlockReceiver) }
        }
    }

    private fun waitForWifiOrTcpPort(timeoutMs: Long): Boolean {
        if (BuiltInAdbChannel.getSystemAdbTcpPort() in 1..65535 ||
            BuiltInAdbChannel.hasWifiTransport(this)
        ) {
            return true
        }
        updateProgress(loc(R.string.autoboot_step_wait_wifi), 4, indeterminate = true, force = true)
        val cm = getSystemService(ConnectivityManager::class.java)
        val latch = CountDownLatch(1)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                latch.countDown()
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    latch.countDown()
                }
            }
        }
        var registered = false
        if (cm != null) {
            runCatching {
                val req = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build()
                cm.registerNetworkCallback(req, callback)
                registered = true
            }
        }
        return try {
            val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
            while (!cancelled) {
                if (BuiltInAdbChannel.getSystemAdbTcpPort() in 1..65535 ||
                    BuiltInAdbChannel.hasWifiTransport(this)
                ) {
                    return true
                }
                val left = deadline - android.os.SystemClock.elapsedRealtime()
                if (left <= 0L) return false
                latch.await(left.coerceAtMost(500L), TimeUnit.MILLISECONDS)
            }
            false
        } finally {
            if (registered) {
                runCatching { cm?.unregisterNetworkCallback(callback) }
            }
        }
    }

    private fun resolveAutoRootManager(prefs: Prefs): RootManager {
        if (prefs.autoRootFollowSelected) {
            return RootManager.selected(this)
        }
        val id = prefs.autoRootManagerId
        return if (id in 0..RootManager.values().lastIndex) {
            RootManager.fromId(id)
        } else {
            RootManager.selected(this)
        }
    }

    private fun resolveAutoRootVersion(prefs: Prefs, mgr: RootManager): String {
        if (prefs.autoRootFollowSelected) {
            return prefs.getManagerVersion(mgr)
        }
        val valid = mgr.getVersions().map { it.versionCodeStr }
        val saved = prefs.autoRootManagerVer
        if (!saved.isNullOrEmpty() && saved in valid) return saved
        return prefs.getManagerVersion(mgr)
    }

    private fun syncAlreadyRootedPrefs(prefs: Prefs) {
        val now = System.currentTimeMillis()
        prefs.lastSuccessAt = now
        prefs.lastSuccessBootWall = now - android.os.SystemClock.elapsedRealtime()
        val bc = prefs.currentBootCount()
        if (bc > 0) prefs.lastSuccessBootCount = bc
        prefs.lastSuccessBootId = prefs.currentKernelBootId()
    }

    private fun buildProgressNotification(
        title: String,
        text: String,
        progress: Int,
        indeterminate: Boolean
    ): Notification {
        val stopPending = PendingIntent.getBroadcast(
            this,
            REQ_STOP_BG,
            Intent(this, AutoRootActionReceiver::class.java).setAction(AutoRootActionReceiver.ACTION_STOP_BG),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val shortText = when {
            progress <= 0 && indeterminate -> loc(R.string.livecloud_short_root_init)
            progress <= 10 -> loc(R.string.livecloud_short_connecting)
            else -> loc(R.string.livecloud_short_root_pct_fmt, progress.coerceIn(0, 100))
        }
        return LiveCloudNotifier.buildProgressNotification(
            context = this,
            channelId = CHANNEL_PROGRESS,
            title = title,
            text = text,
            shortText = shortText,
            progress = progress,
            indeterminate = indeterminate,
            contentIntent = openAppPendingIntent(),
            onlyAlertOnce = true,
            stageCount = 5,
            actions = listOf(
                LiveCloudNotifier.ActionSpec(
                    title = loc(R.string.autoboot_action_cancel),
                    pendingIntent = stopPending
                )
            )
        )
    }

    private fun buildSuccessWindowNotification(
        mgrLabel: String,
        seconds: Long,
        expiresAt: Long
    ): Notification {
        val title = loc(R.string.autoboot_ok_title_fmt, seconds)
        val text = loc(R.string.autoboot_ok_body_fmt, mgrLabel)
        val softRebootPending = PendingIntent.getBroadcast(
            this,
            REQ_SOFT_REBOOT,
            Intent(this, AutoRootActionReceiver::class.java)
                .setAction(AutoRootActionReceiver.ACTION_SOFT_REBOOT)
                .putExtra(AutoRootActionReceiver.EXTRA_EXPIRES_AT, expiresAt),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val closePending = PendingIntent.getBroadcast(
            this,
            REQ_STOP_BG,
            Intent(this, AutoRootActionReceiver::class.java).setAction(AutoRootActionReceiver.ACTION_STOP_BG),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return LiveCloudNotifier.buildLiveActionOrCountdownNotification(
            context = this,
            channelId = CHANNEL_RESULT,
            title = title,
            text = text,
            shortText = loc(R.string.livecloud_short_soft_reboot),
            contentIntent = openAppPendingIntent(),
            onlyAlertOnce = false,
            chronometerExpiresAt = expiresAt,
            actions = listOf(
                LiveCloudNotifier.ActionSpec(
                    title = loc(R.string.autoboot_action_soft_reboot),
                    pendingIntent = softRebootPending
                ),
                LiveCloudNotifier.ActionSpec(
                    title = loc(R.string.autoboot_action_close_bg),
                    pendingIntent = closePending
                )
            )
        )
    }

    private fun buildExpiredSuccessNotification(mgrLabel: String, seconds: Long): Notification {
        val title = loc(R.string.autoboot_ok_title_fmt, seconds)
        val text = loc(R.string.autoboot_ok_expired_body_fmt, mgrLabel)
        return NotificationCompat.Builder(this, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_koz)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent())
            .build()
    }

    private fun postFailureNotification(reason: String, retryable: Boolean) {
        val retryPending = PendingIntent.getBroadcast(
            this,
            REQ_RETRY,
            Intent(this, AutoRootActionReceiver::class.java).setAction(AutoRootActionReceiver.ACTION_RETRY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_koz)
            .setContentTitle(loc(R.string.autoboot_fail_title))
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(false)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent())
        if (retryable) {
            builder.addAction(0, loc(R.string.adv_pairing_action_retry), retryPending)
        }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder.build())
    }

    private fun openAppPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun stopSelfSilentlyAndKill(delayMs: Long) {
        stopForegroundCompat(remove = true)
        runCatching { getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID) }
        stopSelf()
        killBackgroundProcessIfIdle(delayMs)
    }

    private fun stopSelfAndKillAfterFlush(delayMs: Long) {
        stopForegroundCompat(remove = false)
        stopSelf()
        killBackgroundProcessIfIdle(delayMs)
    }

    private fun killBackgroundProcessIfIdle(delayMs: Long) {
        mainHandler.postDelayed({
            if (!KozApplication.isUiForeground() && !RootState.get(applicationContext).running) {
                Log.i(TAG, "Auto-killing idle background KozRoot process to save battery.")
                Process.killProcess(Process.myPid())
                exitProcess(0)
            }
        }, delayMs)
    }

    override fun onDestroy() {
        super.onDestroy()
        cancelled = true
        cancelAutoKillTimer()
        serviceRunning.set(false)
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

