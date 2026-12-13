package com.KozOnekey

import android.content.Context
import java.io.File
import java.util.Properties

/**
 * 持久化设置。
 *
 * 内部存储（SharedPreferences）是主存储；它可能因为 keep-data 卸载/重装后的
 * UID 变化、或系统异常而写不进去，所以额外做三层处理，任何情况下都不要求
 * 用户手动清数据：
 *  1. 写入探测：启动时检测 SharedPreferences 是否真的能落盘；
 *  2. 自动修复：探测失败先尝试删掉损坏的 prefs 文件重建；
 *  3. 双存储：每次写入同时备份到应用外部存储目录，内部存储不可用时直接以
 *     外部备份为主存储；下次内部存储恢复后自动回填。
 *
 * 注意：所有写入内部存储时都按字符串保存，读取时一律从 [readSp] 解析，
 * 避免历史数据 / 外部备份与 SharedPreferences 类型不一致导致
 * ClassCastException（String cannot be cast to Integer）。
 */
class Prefs(context: Context) {
    private val app = context.applicationContext
    private val sp = app.getSharedPreferences("kozroot_prefs", Context.MODE_PRIVATE)

    private val extDir: File? = try {
        app.getExternalFilesDir(null)
    } catch (_: Throwable) {
        null
    }
    private val extFile: File? = extDir?.let { File(it, "settings.properties") }
    private val ext = Properties()
    private var spUsable = false

    init {
        loadExternal()
        spUsable = probeSp()
        if (!spUsable) {
            // 损坏/权限错乱的 prefs 文件：删掉重建一次再探测
            if (recreateSpFile()) spUsable = probeSp()
        }
        if (spUsable) {
            // 内部存储可用：把外部备份里缺失的值回填（按字符串写入，读取时再解析）
            for (key in ext.stringPropertyNames()) {
                if (!sp.contains(key)) {
                    sp.edit().putString(key, ext.getProperty(key)).apply()
                }
            }
        }
        syncBootDirectMirror()
    }

    private fun syncBootDirectMirror() {
        BootDirectPrefs.syncFromCe(
            context = app,
            autoRootOnBoot = autoRootOnBoot,
            adbPaired = adbPaired,
            lastSuccessAt = lastSuccessAt,
            lastSuccessBootWall = lastSuccessBootWall,
            lastSuccessBootCount = lastSuccessBootCount,
            lastSuccessBootId = lastSuccessBootId
        )
    }

    private fun loadExternal() {
        val f = extFile ?: return
        if (!f.isFile) return
        try {
            f.inputStream().use { ext.load(it) }
        } catch (_: Throwable) {
        }
    }

    private fun probeSp(): Boolean = try {
        sp.edit().putLong("__write_probe", System.currentTimeMillis()).commit()
    } catch (_: Throwable) {
        false
    }

    private fun spFile(): File = File(app.applicationInfo.dataDir, "shared_prefs/kozroot_prefs.xml")

    private fun recreateSpFile(): Boolean = try {
        val f = spFile()
        if (f.exists()) f.delete() && !f.exists() else true
    } catch (_: Throwable) {
        false
    }

    /** 当前内部存储是否可用（false = 用外部备份兜底）。 */
    fun internalAvailable(): Boolean = spUsable

    private fun persistExternal() {
        val f = extFile ?: return
        try {
            f.parentFile?.mkdirs()
            f.outputStream().use { ext.store(it, "KozRoot settings backup") }
        } catch (_: Throwable) {
        }
    }

    private fun put(key: String, value: String) {
        ext.setProperty(key, value)
        persistExternal()
        if (spUsable) {
            val ok = try {
                sp.edit().putString(key, value).commit()
            } catch (_: Throwable) {
                false
            }
            if (!ok) spUsable = false
        }
        if (key == "auto_root_on_boot" || key == "adb_paired" ||
            key == "last_success_at" || key == "last_success_boot_wall" ||
            key == "last_success_boot_count" || key == "last_success_boot_id"
        ) {
            syncBootDirectMirror()
        }
    }

    /** 从 SharedPreferences 读取任意历史类型的值并转成字符串，避免类型崩溃。 */
    private fun readSp(key: String): String? = try {
        when (val v = sp.all[key]) {
            null -> null
            is String -> v
            is Int, is Long, is Float, is Boolean -> v.toString()
            else -> null
        }
    } catch (_: Throwable) {
        null
    }

    private fun raw(key: String): String? = ext.getProperty(key) ?: readSp(key)

    private fun getStringOr(key: String, def: String): String = raw(key) ?: def

    private fun getBooleanOr(key: String, def: Boolean): Boolean =
        raw(key)?.toBooleanStrictOrNull() ?: def

    private fun getIntOr(key: String, def: Int): Int = raw(key)?.toIntOrNull() ?: def

    private fun getLongOr(key: String, def: Long): Long = raw(key)?.toLongOrNull() ?: def

    private fun getFloatOr(key: String, def: Float): Float = raw(key)?.toFloatOrNull() ?: def

    private fun getNullableStringOr(key: String, def: String?): String? {
        val v = raw(key) ?: return def
        return if (v == NULL_SENTINEL) null else v
    }

    // ---------------------------------------------------------------- 主题
    /** 0 = 跟随系统（默认） / 1 = 浅色 / 2 = 深色 */
    var themeMode: Int
        get() {
            raw("theme_mode")?.toIntOrNull()?.let { return it }
            raw("dark")?.toBooleanStrictOrNull()?.let { return if (it) 2 else 1 }
            return 0
        }
        set(v) = put("theme_mode", v.toString())

    var backgroundMode: String
        get() = getStringOr("background_mode", "LIQUID_GLASS")
        set(v) = put("background_mode", v)

    var heroAnimation: String
        get() = getStringOr("hero_animation_v2", "CLASSIC_RADAR")
        set(v) = put("hero_animation_v2", v)

    var heroAlpha: Float
        get() = getFloatOr("hero_alpha", 0.75f)
        set(v) = put("hero_alpha", v.toString())

    var heroCardHeight: Float
        get() = getFloatOr("hero_card_height", 150f)
        set(v) = put("hero_card_height", v.toString())

    // ---------------------------------------------------------------- Shell 权限桥
    /** 默认 Shell 桥梁选择: "AUTO", "SHIZUKU", "STELLAR" */
    var defaultShellBridge: String
        get() = getStringOr("default_shell_bridge", "AUTO")
        set(v) = put("default_shell_bridge", v)

    /** 是否记住 Shell 桥梁选择并不再弹窗提示 */
    var rememberShellBridgeChoice: Boolean
        get() = getBooleanOr("remember_shell_bridge_choice", false)
        set(v) = put("remember_shell_bridge_choice", v.toString())

    // ---------------------------------------------------------------- 内置无线调试通道与开机自动提权
    /** 是否已完成内置无线调试配对 */
    var adbPaired: Boolean
        get() = getBooleanOr("adb_paired", false)
        set(v) = put("adb_paired", v.toString())

    /** 配对成功时间戳（ms） */
    var adbPairedAt: Long
        get() = getLongOr("adb_paired_at", 0L)
        set(v) = put("adb_paired_at", v.toString())

    /** 附加功能：打开应用后优先通过内置无线调试通道建立联系（替代外部 Shizuku / Stellar） */
    var preferBuiltInBridge: Boolean
        get() = getBooleanOr("prefer_built_in_bridge", false)
        set(v) = put("prefer_built_in_bridge", v.toString())

    /** 开机全自动提权总开关（仅开启后才启用开机广播接收器） */
    var autoRootOnBoot: Boolean
        get() = getBooleanOr("auto_root_on_boot", false)
        set(v) = put("auto_root_on_boot", v.toString())

    /** 开机自动提权使用的管理器 ID（-1 表示跟随当前选中管理器） */
    var autoRootManagerId: Int
        get() = getIntOr("auto_root_manager_id", -1)
        set(v) = put("auto_root_manager_id", v.toString())

    /** 开机自动提权使用的管理器版本号 */
    var autoRootManagerVer: String?
        get() = getNullableStringOr("auto_root_manager_ver", null)
        set(v) = put("auto_root_manager_ver", v ?: NULL_SENTINEL)

    /** 开机自动提权是否自动跟随提权页选中的管理器与版本（默认开启） */
    var autoRootFollowSelected: Boolean
        get() = getBooleanOr("auto_root_follow_selected", true)
        set(v) = put("auto_root_follow_selected", v.toString())

    /** 连续未正常完成的提权次数（成功一次清零；连续两次会停用开机自动提权） */
    var autoRootInterruptCount: Int
        get() = getIntOr("auto_root_interrupt_count", 0)
        set(v) = put("auto_root_interrupt_count", v.toString())

    /** 已经计入中断次数的那次开机 boot_id，保证同一个 boot 只计一次 */
    var autoRootInterruptBoot: String?
        get() = getNullableStringOr("auto_root_interrupt_boot", null)
        set(v) = put("auto_root_interrupt_boot", v ?: NULL_SENTINEL)

    /** 连续两次中断后已自动停用开机自动提权（等待用户确认后重新开启） */
    var autoRootGuardTripped: Boolean
        get() = getBooleanOr("auto_root_guard_tripped", false)
        set(v) = put("auto_root_guard_tripped", v.toString())

    /** 自动停用后的提示弹窗是否已经展示过 */
    var autoRootGuardNoticeShown: Boolean
        get() = getBooleanOr("auto_root_guard_notice_shown", true)
        set(v) = put("auto_root_guard_notice_shown", v.toString())

    /** OPPO 流体云 / Android 16+ 实时活动（Live Updates）通知开关 */
    var liveActivityEnabled: Boolean
        get() = getBooleanOr("live_activity_enabled", true)
        set(v) = put("live_activity_enabled", v.toString())

    // ---------------------------------------------------------------- 更新检查
    /** 启动时自动检查 GitHub / 镜像上的新版本（只读 Release 信息） */
    var updateCheckEnabled: Boolean
        get() = getBooleanOr("update_check_enabled", true)
        set(v) = put("update_check_enabled", v.toString())

    /** 上次检查更新时间（ms），用于给启动检查限频 */
    var lastUpdateCheckAt: Long
        get() = getLongOr("last_update_check_at", 0L)
        set(v) = put("last_update_check_at", v.toString())

    /** 上次检查更新时的 versionCode；装上新版本后强制再查一次 */
    var updateCheckVersionCode: Int
        get() = getIntOr("update_check_version_code", -1)
        set(v) = put("update_check_version_code", v.toString())

    /** 用户点过「不再提醒」的版本 tag；只跳过这一个版本的启动提醒 */
    var skippedUpdateTag: String?
        get() = getNullableStringOr("skipped_update_tag", null)
        set(v) = put("skipped_update_tag", v ?: NULL_SENTINEL)

    /** 赞赏支持是否已经主动提示过一次（只提示一次，之后不再自动弹出） */
    var donatePromptShown: Boolean
        get() = getBooleanOr("donate_prompt_shown", false)
        set(v) = put("donate_prompt_shown", v.toString())

    // ---------------------------------------------------------------- 提权
    /** 选中的 Root 管理器（RootManager.id；默认官方 KernelSU，随包唯一内置安装包） */
    var rootManager: Int
        get() = getIntOr("root_manager", 1)
        set(v) = put("root_manager", v.toString())

    /**
     * 按管理器记忆所选版本号（如 SukiSU: v3.0.0 vs v4.3.0；FinaSU: v1.6.4 vs v1.3.2；BakaSU: v4.2.0-rc3 vs v4.1.0）
     */
    fun getManagerVersion(mgr: RootManager): String {
        val key = "manager_ver_${mgr.id}"
        val stored = getNullableStringOr(key, null)
        if (!stored.isNullOrEmpty()) {
            val stillOffered = try {
                mgr.getVersions().any { it.versionCodeStr == stored }
            } catch (_: Throwable) {
                true
            }
            if (stillOffered) return stored
        }
        // 老版本升级迁移：该管理器没有历史版本记录时，优先跟随"已安装的那条版本线"，
        // 避免 SukiSU 老 Ultra 用户被默认成另一个 App（Nova）。
        try {
            for (v in mgr.getVersions()) {
                if (RootManager.installedPackage(app, mgr, v.versionCodeStr) != null) {
                    put(key, v.versionCodeStr)
                    return v.versionCodeStr
                }
            }
        } catch (_: Throwable) {
        }
        return mgr.defaultVersion
    }

    fun setManagerVersion(mgr: RootManager, version: String) {
        put("manager_ver_${mgr.id}", version)
    }


    /** 上次提权成功使用的管理器（-1 = 无记录） */
    var lastManager: Int
        get() = getIntOr("last_manager", -1)
        set(v) = put("last_manager", v.toString())

    /** 上次提权成功实际注册/使用的管理器包名（SukiSU 有伪装版/正常版之分） */
    var lastManagerPkg: String?
        get() = getNullableStringOr("last_manager_pkg", null)
        set(v) = put("last_manager_pkg", v ?: NULL_SENTINEL)

    /** 上次提权成功时该管理器使用的版本（如 SukiSU v3.0.0 / FinaSU v1.6.4） */
    var lastManagerVersion: String?
        get() = getNullableStringOr("last_manager_version", null)
        set(v) = put("last_manager_version", v ?: NULL_SENTINEL)

    var predictiveBack: Boolean
        get() = getBooleanOr("predictive_back", true)
        set(v) = put("predictive_back", v.toString())

    var lastSuccessAt: Long
        get() = getLongOr("last_success_at", 0L)
        set(v) = put("last_success_at", v.toString())

    var lastSuccessBootWall: Long
        get() = getLongOr("last_success_boot_wall", 0L)
        set(v) = put("last_success_boot_wall", v.toString())

    var lastSuccessBootCount: Int
        get() = getIntOr("last_success_boot_count", -1)
        set(v) = put("last_success_boot_count", v.toString())

    /**
     * 内核 boot_id：普通重启会变化，框架软重启（ksud soft-reboot）不会变化。
     * 用它判断“是否仍是同一个内核启动周期”，比会随 system_server 重启递增的
     * Settings.Global.BOOT_COUNT 可靠。
     */
    var lastSuccessBootId: String?
        get() = getNullableStringOr("last_success_boot_id", null)
        set(v) = put("last_success_boot_id", v ?: NULL_SENTINEL)

    fun currentKernelBootId(): String = try {
        File("/proc/sys/kernel/random/boot_id").readText().trim()
    } catch (_: Throwable) {
        ""
    }

    fun currentBootCount(): Int = try {
        android.provider.Settings.Global.getInt(
            app.contentResolver,
            android.provider.Settings.Global.BOOT_COUNT,
            -1
        )
    } catch (_: Throwable) {
        -1
    }

    /**
     * 判断当前是否仍处于上次提权成功的同一个开机周期内。
     * 优先比较内核 boot_id：软重启只重启 userspace，boot_id 不变，必须视为同一周期，
     * 否则每次软重启都会误触发自动提权（并弹流体云）。boot_id 缺失时再回退
     * BOOT_COUNT / 开机墙钟时间，兼容旧记录。
     */
    fun isSameBootSinceLastSuccess(): Boolean {
        if (lastSuccessAt <= 0L) return false
        val savedId = lastSuccessBootId
        val curId = currentKernelBootId()
        if (!savedId.isNullOrEmpty() && curId.isNotEmpty()) {
            return savedId == curId
        }
        val savedBc = lastSuccessBootCount
        val curBc = currentBootCount()
        if (savedBc > 0 && curBc > 0) {
            return savedBc == curBc
        }
        val bootWall = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
        return kotlin.math.abs(lastSuccessBootWall - bootWall) < 60_000L
    }

    // ---------------------------------------------------------------- 语言
    /** "system" = 跟随系统 / "zh" = 简体中文 / "ko" = 한국어 */
    var appLanguage: String
        get() = getStringOr("app_language", "system")
        set(v) = put("app_language", v)

    // ---------------------------------------------------------------- 外观
    var wallpaperUri: String?
        get() = getNullableStringOr("wallpaper_uri", null)
        set(v) = put("wallpaper_uri", v ?: NULL_SENTINEL)

    var wallpaperPreset: String?
        get() = getNullableStringOr("wallpaper_preset", "default")
        set(v) = put("wallpaper_preset", v ?: NULL_SENTINEL)

    var wallpaperBlur: Float
        get() = getFloatOr("wallpaper_blur", 80f)
        set(v) = put("wallpaper_blur", v.toString())

    var wallpaperDim: Float
        get() = getFloatOr("wallpaper_dim", 0.20f)
        set(v) = put("wallpaper_dim", v.toString())

    var wallpaperScale: String
        get() = getStringOr("wallpaper_scale", "crop")
        set(v) = put("wallpaper_scale", v)

    /** 内部存储或外部备份任一可用即认为设置可保存。 */
    fun isWritable(): Boolean = spUsable || extDir != null
}

private const val NULL_SENTINEL = "\u0000"
