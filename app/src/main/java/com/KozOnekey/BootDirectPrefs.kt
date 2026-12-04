package com.KozOnekey

import android.content.Context
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings

/**
 * Mirrors boot-critical settings into Device-Encrypted (DE) storage so
 * [com.KozOnekey.autoboot.BootCompleteReceiver] and [com.KozOnekey.autoboot.BootAutoRootService]
 * can safely evaluate auto-root eligibility during Direct Boot (LOCKED_BOOT_COMPLETED)
 * before Credential-Encrypted (CE) storage becomes available.
 */
object BootDirectPrefs {
    private const val PREF_NAME = "koz_boot_direct"
    private const val KEY_AUTO_ROOT = "auto_root_on_boot"
    private const val KEY_ADB_PAIRED = "adb_paired"
    private const val KEY_LAST_SUCCESS_AT = "last_success_at"
    private const val KEY_LAST_BOOT_WALL = "last_success_boot_wall"
    private const val KEY_LAST_BOOT_COUNT = "last_success_boot_count"
    private const val KEY_LAST_BOOT_ID = "last_success_boot_id"

    fun isUserUnlocked(context: Context): Boolean {
        val um = context.getSystemService(UserManager::class.java)
        return um?.isUserUnlocked != false
    }

    private fun dePrefs(context: Context) =
        context.applicationContext
            .createDeviceProtectedStorageContext()
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun syncFromCe(
        context: Context,
        autoRootOnBoot: Boolean,
        adbPaired: Boolean,
        lastSuccessAt: Long,
        lastSuccessBootWall: Long,
        lastSuccessBootCount: Int,
        lastSuccessBootId: String?
    ) {
        runCatching {
            val edit = dePrefs(context).edit()
                .putBoolean(KEY_AUTO_ROOT, autoRootOnBoot)
                .putBoolean(KEY_ADB_PAIRED, adbPaired)
                .putLong(KEY_LAST_SUCCESS_AT, lastSuccessAt)
                .putLong(KEY_LAST_BOOT_WALL, lastSuccessBootWall)
                .putInt(KEY_LAST_BOOT_COUNT, lastSuccessBootCount)
            if (lastSuccessBootId.isNullOrEmpty()) {
                edit.remove(KEY_LAST_BOOT_ID)
            } else {
                edit.putString(KEY_LAST_BOOT_ID, lastSuccessBootId)
            }
            edit.apply()
        }
    }

    fun isAutoRootEnabled(context: Context): Boolean =
        runCatching { dePrefs(context).getBoolean(KEY_AUTO_ROOT, false) }.getOrDefault(false)

    /** 直接关闭/开启 Direct Boot 侧的自动提权（用于连续失败/中断后的安全停用）。 */
    fun setAutoRootEnabled(context: Context, enabled: Boolean) {
        runCatching { dePrefs(context).edit().putBoolean(KEY_AUTO_ROOT, enabled).apply() }
    }

    fun isAdbPaired(context: Context): Boolean =
        runCatching { dePrefs(context).getBoolean(KEY_ADB_PAIRED, false) }.getOrDefault(false)

    fun isSameBootSinceLastSuccess(context: Context): Boolean {
        val sp = runCatching { dePrefs(context) }.getOrNull() ?: return false
        val lastAt = sp.getLong(KEY_LAST_SUCCESS_AT, 0L)
        if (lastAt <= 0L) return false
        val savedId = sp.getString(KEY_LAST_BOOT_ID, null)
        val curId = currentKernelBootId()
        if (!savedId.isNullOrEmpty() && curId.isNotEmpty()) {
            return savedId == curId
        }
        val savedBc = sp.getInt(KEY_LAST_BOOT_COUNT, -1)
        val curBc = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)
        if (savedBc > 0 && curBc > 0) {
            return savedBc == curBc
        }
        val savedWall = sp.getLong(KEY_LAST_BOOT_WALL, 0L)
        val bootWall = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        return kotlin.math.abs(savedWall - bootWall) < 60_000L
    }

    private fun currentKernelBootId(): String = runCatching {
        java.io.File("/proc/sys/kernel/random/boot_id").readText().trim()
    }.getOrDefault("")
}

