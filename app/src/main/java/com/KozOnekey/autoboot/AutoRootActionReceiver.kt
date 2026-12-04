package com.KozOnekey.autoboot

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.KozOnekey.Prefs
import com.KozOnekey.R
import com.KozOnekey.RootState

class AutoRootActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_SOFT_REBOOT = "com.KozOnekey.autoboot.ACTION_SOFT_REBOOT"
        const val ACTION_STOP_BG = "com.KozOnekey.autoboot.ACTION_STOP_BG"
        const val ACTION_RETRY = "com.KozOnekey.autoboot.ACTION_RETRY"
        const val EXTRA_EXPIRES_AT = "expires_at"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_SOFT_REBOOT -> {
                val expiresAt = intent.getLongExtra(EXTRA_EXPIRES_AT, 0L)
                if (expiresAt > 0L && System.currentTimeMillis() > expiresAt) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.autoboot_soft_reboot_expired),
                        Toast.LENGTH_SHORT
                    ).show()
                    context.stopService(Intent(context, BootAutoRootService::class.java))
                    context.getSystemService(NotificationManager::class.java)
                        ?.cancel(BootAutoRootService.NOTIFICATION_ID)
                    return
                }
                Toast.makeText(
                    context,
                    context.getString(R.string.autoboot_soft_reboot_triggering),
                    Toast.LENGTH_SHORT
                ).show()
                val pending = goAsync()
                val appCtx = context.applicationContext
                Thread({
                    try {
                        com.KozOnekey.Shell.setForceBuiltInSession(true)
                        val err = RootState.get(appCtx).softRebootBlocking()
                        if (err != null) {
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                Toast.makeText(appCtx, err, Toast.LENGTH_LONG).show()
                            }
                        } else {
                            Thread.sleep(1500L)
                        }
                    } catch (_: Throwable) {
                    } finally {
                        appCtx.stopService(Intent(appCtx, BootAutoRootService::class.java))
                        runCatching {
                            appCtx.getSystemService(NotificationManager::class.java)
                                ?.cancel(BootAutoRootService.NOTIFICATION_ID)
                        }
                        pending.finish()
                    }
                }, "koz-notif-softreboot").start()
            }
            ACTION_STOP_BG -> {
                val i = Intent(context, BootAutoRootService::class.java)
                    .setAction(BootAutoRootService.ACTION_USER_STOP_BG)
                runCatching { context.startService(i) }
            }
            ACTION_RETRY -> {
                if (Prefs(context).autoRootOnBoot) {
                    val i = BootAutoRootService.startIntent(context)
                    runCatching { ContextCompat.startForegroundService(context, i) }
                }
            }
        }
    }
}

