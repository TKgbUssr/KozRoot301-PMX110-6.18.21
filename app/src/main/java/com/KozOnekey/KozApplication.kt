package com.KozOnekey

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.KozOnekey.adb.BuiltInAdbChannel
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class KozApplication : Application() {

    companion object {
        init {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    HiddenApiBypass.setHiddenApiExemptions("")
                } catch (_: Throwable) {
                }
            }
        }

        private val startedActivities = AtomicInteger(0)
        private val ceInitialized = AtomicBoolean(false)

        @JvmStatic
        fun isUiForeground(): Boolean = startedActivities.get() > 0

        @JvmStatic
        fun ensureCeInitialized(context: Context) {
            if (!BootDirectPrefs.isUserUnlocked(context)) return
            if (ceInitialized.compareAndSet(false, true)) {
                val app = context.applicationContext
                Shell.init(app)
                BuiltInAdbChannel.init(app)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities.incrementAndGet()
            }

            override fun onActivityStopped(activity: Activity) {
                val cur = startedActivities.decrementAndGet()
                if (cur < 0) startedActivities.set(0)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })

        if (BootDirectPrefs.isUserUnlocked(this)) {
            ensureCeInitialized(this)
        } else {
            runCatching {
                ContextCompat.registerReceiver(
                    this,
                    object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) {
                            if (Intent.ACTION_USER_UNLOCKED == intent.action) {
                                ensureCeInitialized(this@KozApplication)
                                runCatching { unregisterReceiver(this) }
                            }
                        }
                    },
                    IntentFilter(Intent.ACTION_USER_UNLOCKED),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            }
        }
    }
}

