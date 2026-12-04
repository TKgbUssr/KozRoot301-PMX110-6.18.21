package com.KozOnekey.autoboot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.NotificationManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.KozOnekey.BootDirectPrefs
import com.KozOnekey.Prefs
import com.KozOnekey.adb.BuiltInAdbChannel

class BootCompleteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_USER_UNLOCKED &&
            action != Intent.ACTION_BOOT_COMPLETED &&
            action != "oplus.intent.action.BOOT_COMPLETED" &&
            action != "android.intent.action.QUICKBOOT_POWERON" &&
            action != "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            return
        }

        val unlocked = BootDirectPrefs.isUserUnlocked(context)
        val enabledAndPaired = if (unlocked) {
            Prefs(context).autoRootOnBoot && BuiltInAdbChannel.isPaired(context)
        } else {
            BootDirectPrefs.isAutoRootEnabled(context) && BootDirectPrefs.isAdbPaired(context)
        }
        if (!enabledAndPaired) {
            Log.d("KozBootReceiver", "Auto-root on boot disabled or unpaired, ignoring $action")
            return
        }

        val sameBoot = if (unlocked) {
            Prefs(context).isSameBootSinceLastSuccess()
        } else {
            BootDirectPrefs.isSameBootSinceLastSuccess(context)
        }
        if (sameBoot) {
            Log.i("KozBootReceiver", "Already rooted in this boot cycle, skipping auto-start ($action)")
            // 软重启后旧的前台/流体云通知可能还被系统保留，这里顺手清掉。
            runCatching {
                context.getSystemService(NotificationManager::class.java)
                    ?.cancel(BootAutoRootService.NOTIFICATION_ID)
            }
            return
        }

        if (BootAutoRootService.isActive()) {
            Log.d("KozBootReceiver", "BootAutoRootService already active, ignoring duplicate $action")
            return
        }

        Log.i("KozBootReceiver", "Starting BootAutoRootService on $action (unlocked=$unlocked)")
        val serviceIntent = BootAutoRootService.startIntent(context)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (t: Throwable) {
            Log.e("KozBootReceiver", "Failed to start BootAutoRootService: ${t.message}", t)
            runCatching { context.startService(serviceIntent) }
        }
    }
}

