package com.KozOnekey.autoboot

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import com.KozOnekey.BootDirectPrefs
import com.KozOnekey.KozApplication
import com.KozOnekey.MainActivity
import com.KozOnekey.Prefs
import com.KozOnekey.R
import com.KozOnekey.adb.BuiltInAdbChannel
import java.io.File

/**
 * Quick Settings Tile bound early by SystemUI after unlock.
 * Allows immediate post-boot auto-root dispatch when ColorOS defers BOOT_COMPLETED,
 * and shows live root status / quick launch or soft reboot access from Quick Settings.
 */
class KozAutoRootTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        if (BootDirectPrefs.isUserUnlocked(this)) {
            KozApplication.ensureCeInitialized(this)
        }
        runCatching { maybeTriggerBootAutoRoot() }
        updateTileState()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val prefs = if (BootDirectPrefs.isUserUnlocked(this)) Prefs(this) else null
        val rooted = isRootedThisBoot(prefs)
        if (!rooted && prefs != null && BuiltInAdbChannel.isPaired(this) && !BootAutoRootService.isActive()) {
            startAutoRootService()
            updateTileState()
            return
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = android.app.PendingIntent.getActivity(
                this,
                4301,
                intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun maybeTriggerBootAutoRoot() {
        if (!BootDirectPrefs.isUserUnlocked(this)) return
        val prefs = Prefs(this)
        if (!prefs.autoRootOnBoot || !BuiltInAdbChannel.isPaired(this)) return
        if (isRootedThisBoot(prefs) || BootAutoRootService.isActive()) return
        Log.i(TAG, "Tile bound before BOOT_COMPLETED settled; starting BootAutoRootService")
        startAutoRootService()
    }

    private fun startAutoRootService() {
        val serviceIntent = BootAutoRootService.startIntent(this)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, serviceIntent)
            } else {
                startService(serviceIntent)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Tile startForegroundService failed: ${t.message}")
            runCatching { startService(serviceIntent) }
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val unlocked = BootDirectPrefs.isUserUnlocked(this)
        val rooted = isRootedThisBoot(if (unlocked) Prefs(this) else null)
        val running = BootAutoRootService.isActive()
        tile.label = getString(R.string.qs_tile_label)
        tile.state = when {
            rooted || running -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                running -> getString(R.string.qs_tile_sub_running)
                rooted -> getString(R.string.qs_tile_sub_rooted)
                else -> getString(R.string.qs_tile_sub_ready)
            }
        }
        tile.updateTile()
    }

    private fun isRootedThisBoot(prefs: Prefs?): Boolean {
        if (prefs?.isSameBootSinceLastSuccess() == true) return true
        return runCatching {
            val marker = File("/data/local/tmp/cve99491/manager_active")
            val bootFile = File("/proc/sys/kernel/random/boot_id")
            if (!marker.isFile || !bootFile.isFile) return@runCatching false
            val line1 = marker.bufferedReader().use { it.readLine()?.trim() } ?: ""
            val bootId = bootFile.readText().trim()
            bootId.isNotEmpty() && line1 == bootId
        }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "KozTileSvc"
    }
}
