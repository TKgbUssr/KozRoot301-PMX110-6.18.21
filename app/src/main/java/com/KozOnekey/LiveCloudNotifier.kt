package com.KozOnekey

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified helper for OPPO Fluid Cloud / Android 16+ Promoted Ongoing Live Updates.
 * - Uses native android.app.Notification.Builder + ProgressStyle + setRequestPromotedOngoing(true)
 *   on API 36+ (Android 16/17 / ColorOS 16/17), so ColorOS SystemUI promotes notifications
 *   into Fluid Cloud status bar capsules & Live Alerts automatically.
 * - Shows a dedicated promoted completion capsule on success and auto-cancels it after 5 seconds.
 * - Falls back cleanly to standard NotificationCompat.Builder on Android < 16 or when disabled.
 */
object LiveCloudNotifier {

    const val CHANNEL_LIVE_ROOT = "koz_live_root_v1"
    const val NOTIF_MANUAL_ROOT_ID = 4101
    private const val NOTIF_PREVIEW_ID = 4102
    const val SUCCESS_AUTO_DISMISS_MS = 5_000L

    private const val COLOR_SEGMENT_DONE = 0xFF2563EB.toInt()
    private const val COLOR_SEGMENT_REMAIN = 0x4D94A3B8
    private const val COLOR_POINT_MILESTONE = 0xFF38BDF8.toInt()
    private const val COLOR_SUCCESS_EMERALD = 0xFF10B981.toInt()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingAutoDismiss = ConcurrentHashMap<Int, Runnable>()

    /**
     * setRequestPromotedOngoing 是 API 36.1 才有的方法；app minSdk 29，
     * 直接链式调用会在旧系统 NoSuchMethodError。包一层并吞掉缺方法异常。
     */
    @SuppressLint("NewApi")
    private fun Notification.Builder.setRequestPromotedOngoingSafe(): Notification.Builder {
        runCatching { setRequestPromotedOngoing(true) }
        return this
    }

    data class ActionSpec(
        val title: String,
        val pendingIntent: PendingIntent,
        val remoteInputKey: String? = null,
        val remoteInputLabel: String? = null
    )

    private fun loc(context: Context, resId: Int, vararg args: Any): String {
        return try {
            if (!BootDirectPrefs.isUserUnlocked(context)) {
                return if (args.isEmpty()) context.getString(resId) else context.getString(resId, *args)
            }
            val c = I18n.applyLocaleContext(context, Prefs(context).appLanguage)
            if (args.isEmpty()) c.getString(resId) else c.getString(resId, *args)
        } catch (_: Throwable) {
            if (args.isEmpty()) context.getString(resId) else context.getString(resId, *args)
        }
    }

    private fun isLiveActivityOn(context: Context): Boolean {
        if (!BootDirectPrefs.isUserUnlocked(context)) return false
        return runCatching { Prefs(context).liveActivityEnabled }.getOrDefault(false)
    }

    fun supportsPromotedOngoing(): Boolean = Build.VERSION.SDK_INT >= 36

    fun canPostPromoted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return try {
            val nm = context.getSystemService(NotificationManager::class.java)
            NotificationManagerCompat.from(context).areNotificationsEnabled() &&
                nm.canPostPromotedNotifications()
        } catch (_: Throwable) {
            false
        }
    }

    fun ensureManualRootChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val existing = nm.getNotificationChannel(CHANNEL_LIVE_ROOT)
        if (existing != null && existing.importance >= NotificationManager.IMPORTANCE_DEFAULT) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_LIVE_ROOT,
                loc(context, R.string.livecloud_channel_root),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
    }

    fun openPromotionSettings(context: Context) {
        val pkg = context.packageName
        val candidates = listOfNotNull(
            if (Build.VERSION.SDK_INT >= 36) {
                Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                }
            } else null,
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
            },
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:$pkg")
            }
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return
            } catch (_: Throwable) {
            }
        }
    }

    fun openAppIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            410,
            Intent(context, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun cancelScheduledDismiss(notifId: Int) {
        pendingAutoDismiss.remove(notifId)?.let { mainHandler.removeCallbacks(it) }
    }

    private fun scheduleDismiss(context: Context, notifId: Int, delayMs: Long) {
        cancelScheduledDismiss(notifId)
        val appCtx = context.applicationContext
        val task = Runnable {
            pendingAutoDismiss.remove(notifId)
            runCatching {
                appCtx.getSystemService(NotificationManager::class.java)?.cancel(notifId)
            }
        }
        pendingAutoDismiss[notifId] = task
        mainHandler.postDelayed(task, delayMs)
    }

    fun buildProgressNotification(
        context: Context,
        channelId: String,
        title: String,
        text: String,
        shortText: String,
        progress: Int,
        indeterminate: Boolean,
        contentIntent: PendingIntent,
        onlyAlertOnce: Boolean = true,
        stageCount: Int = 5,
        actions: List<ActionSpec> = emptyList()
    ): Notification {
        val clamped = progress.coerceIn(0, 100)
        val hasRemoteInput = actions.any { !it.remoteInputKey.isNullOrEmpty() }
        val promote = !hasRemoteInput && Build.VERSION.SDK_INT >= 36 && isLiveActivityOn(context)
        if (promote) {
            return buildApi36ProgressNotification(
                context = context,
                channelId = channelId,
                title = title,
                text = text,
                shortText = shortText,
                progress = clamped,
                indeterminate = indeterminate,
                contentIntent = contentIntent,
                onlyAlertOnce = onlyAlertOnce,
                stageCount = stageCount,
                actions = actions
            )
        }
        val b = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_koz)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setProgress(100, clamped, indeterminate)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setContentIntent(contentIntent)
        for (a in actions) {
            val ab = NotificationCompat.Action.Builder(0, a.title, a.pendingIntent)
            if (!a.remoteInputKey.isNullOrEmpty()) {
                val ri = androidx.core.app.RemoteInput.Builder(a.remoteInputKey)
                    .setLabel(a.remoteInputLabel ?: a.title)
                    .build()
                ab.addRemoteInput(ri)
            }
            b.addAction(ab.build())
        }
        return b.build()
    }

    @RequiresApi(36)
    private fun buildApi36ProgressNotification(
        context: Context,
        channelId: String,
        title: String,
        text: String,
        shortText: String,
        progress: Int,
        indeterminate: Boolean,
        contentIntent: PendingIntent,
        onlyAlertOnce: Boolean,
        stageCount: Int,
        actions: List<ActionSpec>
    ): Notification {
        val style = Notification.ProgressStyle()
        if (indeterminate) {
            style.setProgressIndeterminate(true)
        } else {
            val count = stageCount.coerceIn(2, 6)
            val baseLen = 100 / count
            val rem = 100 - baseLen * count
            var pos = 0
            for (i in 0 until count) {
                val segLen = baseLen + if (i == count - 1) rem else 0
                val segEnd = pos + segLen
                val segColor = if (progress >= segEnd) COLOR_SEGMENT_DONE else COLOR_SEGMENT_REMAIN
                style.addProgressSegment(
                    Notification.ProgressStyle.Segment(segLen)
                        .setId(i + 1)
                        .setColor(segColor)
                )
                if (i < count - 1) {
                    style.addProgressPoint(
                        Notification.ProgressStyle.Point(segEnd)
                            .setId(i + 10)
                            .setColor(
                                if (progress >= segEnd) COLOR_POINT_MILESTONE else COLOR_SEGMENT_REMAIN
                            )
                    )
                }
                pos = segEnd
            }
            style.setStyledByProgress(true)
            style.setProgress(progress)
        }

        val b = Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_koz)
            .setLargeIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(style)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentIntent)
            .setRequestPromotedOngoingSafe()
            .setShortCriticalText(shortText.take(7))

        for (a in actions) {
            val ab = Notification.Action.Builder(null, a.title, a.pendingIntent)
            if (!a.remoteInputKey.isNullOrEmpty()) {
                val ri = RemoteInput.Builder(a.remoteInputKey)
                    .setLabel(a.remoteInputLabel ?: a.title)
                    .build()
                ab.addRemoteInput(ri)
            }
            b.addAction(ab.build())
        }
        return b.build()
    }

    fun buildLiveActionOrCountdownNotification(
        context: Context,
        channelId: String,
        title: String,
        text: String,
        shortText: String,
        contentIntent: PendingIntent,
        onlyAlertOnce: Boolean,
        chronometerExpiresAt: Long? = null,
        actions: List<ActionSpec> = emptyList()
    ): Notification {
        val hasRemoteInput = actions.any { !it.remoteInputKey.isNullOrEmpty() }
        val promote = !hasRemoteInput && Build.VERSION.SDK_INT >= 36 && isLiveActivityOn(context)
        if (promote) {
            return buildApi36LiveActionOrCountdownNotification(
                context = context,
                channelId = channelId,
                title = title,
                text = text,
                shortText = shortText,
                contentIntent = contentIntent,
                onlyAlertOnce = onlyAlertOnce,
                chronometerExpiresAt = chronometerExpiresAt,
                actions = actions
            )
        }
        val b = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_koz)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setOngoing(true)
            .setContentIntent(contentIntent)
        if (chronometerExpiresAt != null) {
            b.setWhen(chronometerExpiresAt)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }
        for (a in actions) {
            val ab = NotificationCompat.Action.Builder(0, a.title, a.pendingIntent)
            if (!a.remoteInputKey.isNullOrEmpty()) {
                val ri = androidx.core.app.RemoteInput.Builder(a.remoteInputKey)
                    .setLabel(a.remoteInputLabel ?: a.title)
                    .build()
                ab.addRemoteInput(ri)
            }
            b.addAction(ab.build())
        }
        return b.build()
    }

    @RequiresApi(36)
    private fun buildApi36LiveActionOrCountdownNotification(
        context: Context,
        channelId: String,
        title: String,
        text: String,
        shortText: String,
        contentIntent: PendingIntent,
        onlyAlertOnce: Boolean,
        chronometerExpiresAt: Long?,
        actions: List<ActionSpec>
    ): Notification {
        val b = Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_koz)
            .setLargeIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentIntent)
            .setRequestPromotedOngoingSafe()
            .setShortCriticalText(shortText.take(7))
        if (chronometerExpiresAt != null) {
            b.setWhen(chronometerExpiresAt)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }
        for (a in actions) {
            val ab = Notification.Action.Builder(null, a.title, a.pendingIntent)
            if (!a.remoteInputKey.isNullOrEmpty()) {
                val ri = RemoteInput.Builder(a.remoteInputKey)
                    .setLabel(a.remoteInputLabel ?: a.title)
                    .build()
                ab.addRemoteInput(ri)
            }
            b.addAction(ab.build())
        }
        return b.build()
    }

    /**
     * Posts a Promoted Ongoing "success" capsule (100% emerald ProgressStyle on API 36+)
     * and automatically cancels it after [autoCancelMs] (default 5 seconds).
     */
    fun postSuccessCapsuleAndAutoCancel(
        context: Context,
        notifId: Int,
        channelId: String,
        title: String,
        text: String,
        shortText: String,
        contentIntent: PendingIntent,
        autoCancelMs: Long = SUCCESS_AUTO_DISMISS_MS
    ) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        cancelScheduledDismiss(notifId)

        val promote = Build.VERSION.SDK_INT >= 36 && isLiveActivityOn(context)
        val n = if (promote) {
            buildApi36SuccessNotification(
                context = context,
                channelId = channelId,
                title = title,
                text = text,
                shortText = shortText,
                contentIntent = contentIntent,
                autoCancelMs = autoCancelMs
            )
        } else {
            NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_koz)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOnlyAlertOnce(false)
                .setOngoing(false)
                .setAutoCancel(true)
                .setTimeoutAfter(autoCancelMs)
                .setContentIntent(contentIntent)
                .build()
        }
        runCatching { nm.notify(notifId, n) }
        scheduleDismiss(context, notifId, autoCancelMs)
    }

    @RequiresApi(36)
    private fun buildApi36SuccessNotification(
        context: Context,
        channelId: String,
        title: String,
        text: String,
        shortText: String,
        contentIntent: PendingIntent,
        autoCancelMs: Long
    ): Notification {
        val style = Notification.ProgressStyle()
            .addProgressSegment(
                Notification.ProgressStyle.Segment(100)
                    .setId(1)
                    .setColor(COLOR_SUCCESS_EMERALD)
            )
            .setStyledByProgress(true)
            .setProgress(100)
        return Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_koz)
            .setLargeIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(style)
            .setCategory(Notification.CATEGORY_STATUS)
            .setOngoing(true)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setTimeoutAfter(autoCancelMs)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentIntent)
            .setRequestPromotedOngoingSafe()
            .setShortCriticalText(shortText.take(7))
            .build()
    }

    // ---- Manual Rooting Live Activity (ID 4101) ----

    fun startManualRootLive(context: Context) {
        cancelScheduledDismiss(NOTIF_MANUAL_ROOT_ID)
        if (!Prefs(context).liveActivityEnabled) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        runCatching {
            ensureManualRootChannel(context)
            val n = buildProgressNotification(
                context = context,
                channelId = CHANNEL_LIVE_ROOT,
                title = loc(context, R.string.livecloud_manual_title),
                text = loc(context, R.string.livecloud_manual_preparing),
                shortText = loc(context, R.string.livecloud_short_root_init),
                progress = 8,
                indeterminate = true,
                contentIntent = openAppIntent(context),
                onlyAlertOnce = true
            )
            context.getSystemService(NotificationManager::class.java)?.notify(NOTIF_MANUAL_ROOT_ID, n)
        }
    }

    fun updateManualRootStage(
        context: Context,
        idx: Int,
        total: Int,
        stageTitle: String,
        extra: String?
    ) {
        cancelScheduledDismiss(NOTIF_MANUAL_ROOT_ID)
        if (!Prefs(context).liveActivityEnabled) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        runCatching {
            ensureManualRootChannel(context)
            val safeTotal = total.coerceAtLeast(1)
            val pct = (((idx + 1) * 100) / safeTotal).coerceIn(10, 96)
            val body = if (!extra.isNullOrBlank()) {
                loc(context, R.string.livecloud_manual_extra_fmt, idx + 1, safeTotal, stageTitle, extra)
            } else {
                loc(context, R.string.livecloud_manual_body_fmt, idx + 1, safeTotal, stageTitle)
            }
            val n = buildProgressNotification(
                context = context,
                channelId = CHANNEL_LIVE_ROOT,
                title = loc(context, R.string.livecloud_manual_title),
                text = body,
                shortText = loc(context, R.string.livecloud_short_root_pct_fmt, pct),
                progress = pct,
                indeterminate = false,
                contentIntent = openAppIntent(context),
                onlyAlertOnce = true,
                stageCount = safeTotal
            )
            context.getSystemService(NotificationManager::class.java)?.notify(NOTIF_MANUAL_ROOT_ID, n)
        }
    }

    fun finishManualRootLive(
        context: Context,
        ok: Boolean,
        mgrLabel: String,
        seconds: Long
    ) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (!Prefs(context).liveActivityEnabled || !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            cancelScheduledDismiss(NOTIF_MANUAL_ROOT_ID)
            runCatching { nm.cancel(NOTIF_MANUAL_ROOT_ID) }
            return
        }
        runCatching {
            ensureManualRootChannel(context)
            if (ok) {
                postSuccessCapsuleAndAutoCancel(
                    context = context,
                    notifId = NOTIF_MANUAL_ROOT_ID,
                    channelId = CHANNEL_LIVE_ROOT,
                    title = loc(context, R.string.livecloud_manual_ok_title_fmt, seconds),
                    text = loc(context, R.string.livecloud_manual_ok_body_fmt, mgrLabel),
                    shortText = loc(context, R.string.livecloud_short_success),
                    contentIntent = openAppIntent(context),
                    autoCancelMs = SUCCESS_AUTO_DISMISS_MS
                )
            } else {
                cancelScheduledDismiss(NOTIF_MANUAL_ROOT_ID)
                val title = loc(context, R.string.livecloud_manual_fail_title)
                val body = loc(context, R.string.livecloud_manual_fail_body_fmt, seconds)
                val n = NotificationCompat.Builder(context, CHANNEL_LIVE_ROOT)
                    .setSmallIcon(R.drawable.ic_stat_koz)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setOnlyAlertOnce(false)
                    .setOngoing(false)
                    .setAutoCancel(true)
                    .setTimeoutAfter(15_000L)
                    .setContentIntent(openAppIntent(context))
                    .build()
                nm.notify(NOTIF_MANUAL_ROOT_ID, n)
            }
        }
    }

    /** Clears a manual-run capsule that outlived its run (the process was
     *  swiped away mid-stage), so the next launch does not show a stale
     *  "处理中" capsule that never finishes. */
    fun cancelManualRootLive(context: Context) {
        cancelScheduledDismiss(NOTIF_MANUAL_ROOT_ID)
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(NOTIF_MANUAL_ROOT_ID)
        }
    }

    fun postPreviewCapsule(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureManualRootChannel(context)
        cancelScheduledDismiss(NOTIF_PREVIEW_ID)

        val n = buildProgressNotification(
            context = context,
            channelId = CHANNEL_LIVE_ROOT,
            title = loc(context, R.string.livecloud_preview_title),
            text = loc(context, R.string.livecloud_preview_body),
            shortText = loc(context, R.string.livecloud_preview_short),
            progress = 68,
            indeterminate = false,
            contentIntent = openAppIntent(context),
            onlyAlertOnce = false,
            stageCount = 5
        )
        nm.notify(NOTIF_PREVIEW_ID, n)

        val appCtx = context.applicationContext
        val switchToSuccess = Runnable {
            pendingAutoDismiss.remove(NOTIF_PREVIEW_ID)
            postSuccessCapsuleAndAutoCancel(
                context = appCtx,
                notifId = NOTIF_PREVIEW_ID,
                channelId = CHANNEL_LIVE_ROOT,
                title = loc(appCtx, R.string.livecloud_preview_done_title),
                text = loc(appCtx, R.string.livecloud_preview_done_body),
                shortText = loc(appCtx, R.string.livecloud_short_success),
                contentIntent = openAppIntent(appCtx),
                autoCancelMs = SUCCESS_AUTO_DISMISS_MS
            )
        }
        pendingAutoDismiss[NOTIF_PREVIEW_ID] = switchToSuccess
        mainHandler.postDelayed(switchToSuccess, 1_800L)
        return true
    }
}
