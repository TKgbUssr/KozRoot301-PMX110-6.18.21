package com.KozOnekey.adb

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import com.KozOnekey.I18n
import com.KozOnekey.LiveCloudNotifier
import com.KozOnekey.MainActivity
import com.KozOnekey.Prefs
import com.KozOnekey.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.net.ConnectException

/**
 * Foreground service that discovers the system `_adb-tls-pairing._tcp` service,
 * shows a notification with RemoteInput for the 6-digit pairing code,
 * and completes SPAKE2/TLS pairing via HSSkyBoy/Shizuku's libadb.so stack.
 */
class BuiltInPairingService : Service() {

    companion object {
        const val CHANNEL_ID = "koz_adb_pairing"
        const val CHANNEL_INPUT_ID = "koz_adb_pairing_input_v2"
        const val NOTIFICATION_ID = 4201
        const val INPUT_NOTIFICATION_ID = 4202

        private const val TAG = "KozBuiltInPairSvc"
        private const val ACTION_START = "com.KozOnekey.adb.PAIR_START"
        private const val ACTION_STOP = "com.KozOnekey.adb.PAIR_STOP"
        private const val ACTION_REPLY = "com.KozOnekey.adb.PAIR_REPLY"
        private const val ACTION_SUBMIT_CODE = "com.KozOnekey.adb.PAIR_SUBMIT_CODE"
        private const val REMOTE_INPUT_KEY = "pairing_code"
        private const val EXTRA_HOST = "pairing_host"
        private const val EXTRA_PORT = "pairing_port"
        private const val EXTRA_CODE = "pairing_raw_code"
        private const val PAIRING_TIMEOUT_MS = 15_000L
        private const val SEARCH_HINT_MS = 12_000L

        private const val REQ_REPLY = 101
        private const val REQ_STOP = 102
        private const val REQ_RETRY = 103
        private const val REQ_OPEN = 104
        private const val REQ_DIALOG = 105

        fun startIntent(context: Context): Intent =
            Intent(context, BuiltInPairingService::class.java).setAction(ACTION_START)

        fun stopIntent(context: Context): Intent =
            Intent(context, BuiltInPairingService::class.java).setAction(ACTION_STOP)

        fun submitCodeIntent(context: Context, code: String, host: String?, port: Int): Intent =
            Intent(context, BuiltInPairingService::class.java)
                .setAction(ACTION_SUBMIT_CODE)
                .putExtra(EXTRA_CODE, code)
                .apply {
                    if (!host.isNullOrBlank()) putExtra(EXTRA_HOST, host)
                    if (port in 1..65535) putExtra(EXTRA_PORT, port)
                }

        private fun replyIntent(context: Context, host: String, port: Int): Intent =
            Intent(context, BuiltInPairingService::class.java)
                .setAction(ACTION_REPLY)
                .putExtra(EXTRA_HOST, host)
                .putExtra(EXTRA_PORT, port)
    }

    private var adbMdns: AdbMdns? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var searching = false
    @Volatile
    private var resolvedHost: String = "127.0.0.1"
    @Volatile
    private var resolvedPort: Int = -1
    @Volatile
    private var pendingManualCode: String? = null

    /** 搜索超过 [SEARCH_HINT_MS] 还没发现配对服务时，把通知正文换成可操作的提示。 */
    private val searchHintHandler = Handler(Looper.getMainLooper())
    private val searchHintRunnable = Runnable {
        if (!searching || resolvedPort in 1..65535) return@Runnable
        Log.w(TAG, "pairing service not found after ${SEARCH_HINT_MS}ms")
        BuiltInAdbChannel.updatePairingStatus(
            loc(R.string.adv_pairing_status_search_timeout),
            isPairing = true
        )
        promoteForeground(NOTIFICATION_ID, buildSearchingNotification(timeoutHint = true))
    }

    private fun scheduleSearchHint() {
        searchHintHandler.removeCallbacks(searchHintRunnable)
        searchHintHandler.postDelayed(searchHintRunnable, SEARCH_HINT_MS)
    }

    private fun cancelSearchHint() {
        searchHintHandler.removeCallbacks(searchHintRunnable)
    }

    private fun loc(resId: Int, vararg args: Any): String {
        return try {
            val c = I18n.applyLocaleContext(this, Prefs(this).appLanguage)
            if (args.isEmpty()) c.getString(resId) else c.getString(resId, *args)
        } catch (_: Throwable) {
            if (args.isEmpty()) getString(resId) else getString(resId, *args)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                loc(R.string.adv_pairing_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_INPUT_ID,
                loc(R.string.adv_pairing_channel_input_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
    }

    private fun promoteForeground(notifId: Int, notification: Notification) {
        val nm = getSystemService(NotificationManager::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    notifId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(notifId, notification)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "startForeground failed: ${t.message}")
            nm.notify(notifId, notification)
        }
        val otherId = if (notifId == INPUT_NOTIFICATION_ID) NOTIFICATION_ID else INPUT_NOTIFICATION_ID
        runCatching { nm.cancel(otherId) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        when (action) {
            ACTION_START -> {
                resolvedPort = -1
                pendingManualCode = null
                startSearch()
                BuiltInAdbChannel.updatePairingStatus(loc(R.string.adv_pairing_status_searching), isPairing = true)
                promoteForeground(NOTIFICATION_ID, buildSearchingNotification())
                scheduleSearchHint()
            }
            ACTION_REPLY, ACTION_SUBMIT_CODE -> {
                val rawCode = if (action == ACTION_REPLY) {
                    RemoteInput.getResultsFromIntent(intent)
                        ?.getCharSequence(REMOTE_INPUT_KEY)?.toString()?.trim() ?: ""
                } else {
                    intent.getStringExtra(EXTRA_CODE)?.trim() ?: ""
                }
                val code = rawCode.filter { it.isDigit() }.take(6)
                val host = intent.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() } ?: resolvedHost
                val port = intent.getIntExtra(EXTRA_PORT, resolvedPort).let {
                    if (it in 1..65535) it else resolvedPort
                }
                if (code.length == 6 && port in 1..65535) {
                    pendingManualCode = null
                    performPairing(code, host, port)
                    promoteForeground(NOTIFICATION_ID, buildWorkingNotification())
                } else if (code.length == 6) {
                    pendingManualCode = code
                    startSearch()
                    BuiltInAdbChannel.updatePairingStatus(loc(R.string.adv_pairing_status_searching), isPairing = true)
                    promoteForeground(NOTIFICATION_ID, buildSearchingNotification())
                    scheduleSearchHint()
                } else {
                    startSearch()
                    promoteForeground(NOTIFICATION_ID, buildSearchingNotification())
                    scheduleSearchHint()
                }
            }
            ACTION_STOP -> {
                pendingManualCode = null
                resolvedPort = -1
                cancelSearchHint()
                stopSearch()
                BuiltInAdbChannel.updatePairingStatus("", isPairing = false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                val nm = getSystemService(NotificationManager::class.java)
                runCatching {
                    nm.cancel(NOTIFICATION_ID)
                    nm.cancel(INPUT_NOTIFICATION_ID)
                }
                stopSelf()
            }
            else -> return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun startSearch() {
        if (searching) return
        searching = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        adbMdns = AdbMdns(this, AdbMdns.TLS_PAIRING) { res ->
            if (!res.isValid) return@AdbMdns
            resolvedHost = res.host
            resolvedPort = res.port
            Log.i(TAG, "Pairing service resolved: ${res.host}:${res.port}")
            cancelSearchHint()
            BuiltInAdbChannel.updatePairingTarget(res.host, res.port)
            val queuedCode = pendingManualCode
            if (!queuedCode.isNullOrEmpty()) {
                pendingManualCode = null
                performPairing(queuedCode, res.host, res.port)
                promoteForeground(NOTIFICATION_ID, buildWorkingNotification())
                return@AdbMdns
            }
            BuiltInAdbChannel.updatePairingStatus(
                loc(R.string.adv_pairing_status_found_fmt, res.port),
                isPairing = true
            )
            promoteForeground(INPUT_NOTIFICATION_ID, buildInputNotification(res.host, res.port))
        }.apply { start() }
    }

    @SuppressLint("NewApi")
    private fun stopSearch() {
        if (!searching) return
        searching = false
        runCatching { adbMdns?.stop() }
        adbMdns = null
    }

    private fun performPairing(code: String, host: String, port: Int) {
        cancelSearchHint()
        stopSearch()
        BuiltInAdbChannel.updatePairingStatus(loc(R.string.adv_pairing_status_verifying), isPairing = true)
        serviceScope.launch {
            val key = try {
                BuiltInAdbChannel.getOrCreateKey(applicationContext)
            } catch (t: Throwable) {
                handleResult(false, t)
                return@launch
            }
            runCatching {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    throw AdbException("Android 11+ required")
                }
                withTimeout(PAIRING_TIMEOUT_MS) {
                    AdbPairingClient(host, port, code, key).use { client ->
                        client.start()
                    }
                }
            }.onSuccess { ok ->
                handleResult(ok, null)
            }.onFailure { err ->
                handleResult(false, err)
            }
        }
    }

    private fun handleResult(success: Boolean, error: Throwable?) {
        cancelSearchHint()
        stopForeground(STOP_FOREGROUND_DETACH)
        val nm = getSystemService(NotificationManager::class.java)
        runCatching { nm.cancel(INPUT_NOTIFICATION_ID) }
        val openPending = PendingIntent.getActivity(
            this,
            REQ_OPEN,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (success) {
            BuiltInAdbChannel.markPairedSuccess(applicationContext)
            // Immediately establish connection once paired so WRITE_SECURE_SETTINGS can be auto-granted.
            val connRes = BuiltInAdbChannel.connectBlocking(applicationContext, 6_000L)
            val bodyText = if (connRes.success) {
                loc(R.string.adv_pairing_notif_ok_connected)
            } else {
                loc(R.string.adv_pairing_notif_ok_body)
            }
            LiveCloudNotifier.postSuccessCapsuleAndAutoCancel(
                context = this,
                notifId = NOTIFICATION_ID,
                channelId = CHANNEL_ID,
                title = loc(R.string.adv_pairing_notif_ok_title),
                text = bodyText,
                shortText = loc(R.string.livecloud_short_pair_ok),
                contentIntent = openPending,
                autoCancelMs = LiveCloudNotifier.SUCCESS_AUTO_DISMISS_MS
            )
        } else {
            val reason = when (error) {
                is AdbInvalidPairingCodeException -> loc(R.string.adv_pairing_err_wrong_code)
                is ConnectException, is TimeoutCancellationException -> loc(R.string.adv_pairing_err_timeout)
                is AdbKeyException -> loc(R.string.adv_pairing_err_key)
                else -> error?.message ?: loc(R.string.adv_pairing_err_unknown)
            }
            BuiltInAdbChannel.updatePairingStatus(loc(R.string.adv_pairing_status_fail_fmt, reason), isPairing = false)
            val retryPending = PendingIntent.getService(
                this,
                REQ_RETRY,
                startIntent(this),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_koz)
                .setContentTitle(loc(R.string.adv_pairing_notif_fail_title))
                .setContentText(reason)
                .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
                .setContentIntent(openPending)
                .addAction(0, loc(R.string.adv_pairing_action_retry), retryPending)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIFICATION_ID, n)
        }
        stopSelf()
    }

    private fun dialogPendingIntent(host: String?, port: Int): PendingIntent =
        PendingIntent.getActivity(
            this,
            REQ_DIALOG,
            PairingCodeDialogActivity.createIntent(this, host, port),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun buildSearchingNotification(timeoutHint: Boolean = false): Notification {
        val stopPending = PendingIntent.getService(
            this,
            REQ_STOP,
            stopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val dialogPending = dialogPendingIntent(null, -1)
        return LiveCloudNotifier.buildProgressNotification(
            context = this,
            channelId = CHANNEL_ID,
            title = loc(R.string.adv_pairing_notif_searching_title),
            text = loc(
                if (timeoutHint) R.string.adv_pairing_notif_searching_hint
                else R.string.adv_pairing_notif_searching_body
            ),
            shortText = loc(R.string.livecloud_short_pair_search),
            progress = 15,
            indeterminate = true,
            contentIntent = dialogPending,
            onlyAlertOnce = true,
            actions = listOf(
                LiveCloudNotifier.ActionSpec(
                    title = loc(R.string.adv_pairing_action_stop),
                    pendingIntent = stopPending
                )
            )
        )
    }

    private fun buildInputNotification(host: String, port: Int): Notification {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPending = PendingIntent.getForegroundService(
            this,
            REQ_REPLY,
            replyIntent(this, host, port),
            flags
        )
        val dialogPending = dialogPendingIntent(host, port)
        // 通知里只保留「输入配对码」这一项（内联 RemoteInput 回复）。
        // 点通知本体仍会打开同一个输入框，作为 ColorOS 折叠内联回复时的兜底。
        val remoteInput = androidx.core.app.RemoteInput.Builder(REMOTE_INPUT_KEY)
            .setLabel(loc(R.string.adv_pairing_input_hint))
            .build()
        val replyAction = NotificationCompat.Action.Builder(
            0,
            loc(R.string.adv_pairing_action_enter_code),
            replyPending
        ).addRemoteInput(remoteInput).build()
        val body = loc(R.string.adv_pairing_notif_found_body_fmt, port)
        return NotificationCompat.Builder(this, CHANNEL_INPUT_ID)
            .setSmallIcon(R.drawable.ic_stat_koz)
            .setContentTitle(loc(R.string.adv_pairing_notif_found_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOnlyAlertOnce(false)
            .setOngoing(true)
            .setContentIntent(dialogPending)
            .addAction(replyAction)
            .build()
    }

    private fun buildWorkingNotification(): Notification {
        return LiveCloudNotifier.buildProgressNotification(
            context = this,
            channelId = CHANNEL_ID,
            title = loc(R.string.adv_pairing_notif_working_title),
            text = loc(R.string.adv_pairing_status_verifying),
            shortText = loc(R.string.livecloud_short_pair_verify),
            progress = 65,
            indeterminate = true,
            contentIntent = LiveCloudNotifier.openAppIntent(this),
            onlyAlertOnce = true
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        cancelSearchHint()
        stopSearch()
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

