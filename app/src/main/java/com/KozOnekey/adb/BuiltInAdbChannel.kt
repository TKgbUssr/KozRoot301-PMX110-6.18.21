package com.KozOnekey.adb

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.KozOnekey.I18n
import com.KozOnekey.Prefs
import com.KozOnekey.R
import com.KozOnekey.Shell
import com.KozOnekey.autoboot.BootCompleteReceiver
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Built-in wireless debugging ADB bridge for KozRoot (adapted from HSSkyBoy/Shizuku v13.6.2).
 * Completely independent from external Shizuku / Stellar apps, only active when paired and enabled.
 */
object BuiltInAdbChannel {

    private const val TAG = "KozBuiltInAdb"
    private const val PREF_KEYSTORE = "kozroot_adb_keystore"
    private const val ANDROID_17_API = 37
    private const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

    enum class ConnectionState {
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
        PAIRING
    }

    enum class ConnectOutcome {
        CONNECTED,
        NOT_PAIRED,
        NO_WIFI,
        NEED_LOCAL_NET_PERMISSION,
        WIRELESS_DISABLED_OR_UNREACHABLE,
        AUTH_FAILED
    }

    data class ConnectResult(
        val outcome: ConnectOutcome,
        val detail: String = ""
    ) {
        val success: Boolean get() = outcome == ConnectOutcome.CONNECTED
    }

    interface StateListener {
        fun onBuiltInStateChanged()
    }

    private lateinit var appCtx: Context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<StateListener>()
    private val connectingFlag = AtomicBoolean(false)
    private val connectLock = Any()

    @Volatile
    var connectionState: ConnectionState = ConnectionState.DISCONNECTED
        private set

    @Volatile
    var connectedHost: String? = null
        private set

    @Volatile
    var connectedPort: Int = -1
        private set

    @Volatile
    var pairingStatusMessage: String = ""
        private set

    @Volatile
    var pairingHost: String? = null
        private set

    @Volatile
    var pairingPort: Int = -1
        private set

    @Volatile
    private var cachedKey: AdbKey? = null

    @Volatile
    private var postConnectGrantDone = false

    fun init(context: Context) {
        appCtx = context.applicationContext
        val prefs = Prefs(appCtx)
        Shell.setPreferBuiltInBridge(prefs.preferBuiltInBridge)
        Shell.setBuiltInBridgeProvider(providerImpl)
        syncBootReceiverState(appCtx)
    }

    fun addListener(l: StateListener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: StateListener) {
        listeners.remove(l)
    }

    private fun notifyListeners() {
        mainHandler.post {
            for (l in listeners) {
                runCatching { l.onBuiltInStateChanged() }
            }
        }
    }

    fun updatePairingStatus(msg: String, isPairing: Boolean? = null) {
        pairingStatusMessage = msg
        if (isPairing == true) {
            connectionState = ConnectionState.PAIRING
        } else if (isPairing == false && connectionState == ConnectionState.PAIRING) {
            pairingHost = null
            pairingPort = -1
            connectionState = if (connectedPort > 0) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED
        }
        notifyListeners()
    }

    fun updatePairingTarget(host: String, port: Int) {
        pairingHost = host
        pairingPort = port
        notifyListeners()
    }

    fun submitPairingCode(context: Context, rawCode: String): Boolean {
        val code = rawCode.filter { it.isDigit() }.take(6)
        if (code.length != 6) return false
        val app = context.applicationContext
        val intent = BuiltInPairingService.submitCodeIntent(app, code, pairingHost, pairingPort)
        return try {
            ContextCompat.startForegroundService(app, intent)
            true
        } catch (_: Throwable) {
            runCatching {
                app.startService(intent)
                true
            }.getOrDefault(false)
        }
    }

    fun getKeyStore(context: Context): PreferenceAdbKeyStore =
        PreferenceAdbKeyStore(context.applicationContext.getSharedPreferences(PREF_KEYSTORE, Context.MODE_PRIVATE))

    fun getOrCreateKey(context: Context): AdbKey {
        cachedKey?.let { return it }
        synchronized(this) {
            cachedKey?.let { return it }
            return AdbKey(getKeyStore(context), "KozRoot").also { cachedKey = it }
        }
    }

    fun isPaired(context: Context): Boolean {
        val prefs = Prefs(context)
        if (!prefs.adbPaired) return false
        return getKeyStore(context).get() != null
    }

    fun markPairedSuccess(context: Context) {
        val prefs = Prefs(context)
        prefs.adbPaired = true
        prefs.adbPairedAt = System.currentTimeMillis()
        pairingStatusMessage = localized(context, R.string.adv_pairing_status_done)
        if (connectionState == ConnectionState.PAIRING) {
            connectionState = ConnectionState.DISCONNECTED
        }
        notifyListeners()
        Shell.notifyStateChanged()
    }

    fun clearPairing(context: Context) {
        val app = context.applicationContext
        runCatching { getKeyStore(app).clear() }
        cachedKey = null
        postConnectGrantDone = false
        clearEndpoint()

        val prefs = Prefs(app)
        prefs.adbPaired = false
        prefs.adbPairedAt = 0L
        prefs.preferBuiltInBridge = false
        prefs.autoRootOnBoot = false

        Shell.setPreferBuiltInBridge(false)
        Shell.setForceBuiltInSession(false)
        syncBootReceiverState(app)
        pairingStatusMessage = ""
        connectionState = ConnectionState.DISCONNECTED
        notifyListeners()
        Shell.notifyStateChanged()
    }

    fun syncBootReceiverState(context: Context) {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val shouldEnable = prefs.autoRootOnBoot && isPaired(app)
        val cn = ComponentName(app, BootCompleteReceiver::class.java)
        val desired = if (shouldEnable) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            if (app.packageManager.getComponentEnabledSetting(cn) != desired) {
                app.packageManager.setComponentEnabledSetting(
                    cn,
                    desired,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }

    fun isReady(): Boolean = connectedHost != null && connectedPort in 1..65535

    private fun clearEndpoint() {
        connectedHost = null
        connectedPort = -1
        if (connectionState == ConnectionState.CONNECTED) {
            connectionState = ConnectionState.DISCONNECTED
        }
    }

    // ---- Permissions & System Helpers ----

    fun isNotificationPermissionGranted(context: Context): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
        }
        val ch = nm.getNotificationChannel(BuiltInPairingService.CHANNEL_ID)
        return ch == null || ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun localNetworkPermissions(): Array<String> {
        return when {
            Build.VERSION.SDK_INT >= ANDROID_17_API -> arrayOf(ACCESS_LOCAL_NETWORK, Manifest.permission.NEARBY_WIFI_DEVICES)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
            else -> emptyArray()
        }
    }

    fun isLocalNetworkPermissionGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= ANDROID_17_API) {
            // Android 17 上 mDNS 发现和局域网 socket 由 ACCESS_LOCAL_NETWORK 把关。
            // 只用 NEARBY_WIFI_DEVICES 判断会把"实际没授权"当成已授权，
            // 结果 NsdManager 静默收不到配对服务（配对码已经在屏幕上却不弹通知）。
            return ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) ==
                PackageManager.PERMISSION_GRANTED
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    fun hasWriteSecureSettings(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun hasWifiTransport(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val active = cm.activeNetwork
            if (active != null && cm.getNetworkCapabilities(active)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            ) {
                return true
            }
            @Suppress("DEPRECATION")
            cm.allNetworks.any { net ->
                cm.getNetworkCapabilities(net)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun isWirelessAdbEnabled(context: Context): Boolean = try {
        Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1
    } catch (_: Throwable) {
        false
    }

    fun tryEnableWirelessAdb(context: Context): Boolean {
        if (!hasWriteSecureSettings(context)) return false
        return try {
            val cr = context.contentResolver
            Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1)
            Settings.Global.putLong(cr, "adb_allowed_connection_time", 0L)
            Settings.Global.putInt(cr, "adb_wifi_enabled", 1)
            true
        } catch (_: Throwable) {
            false
        }
    }

    @SuppressLint("PrivateApi")
    fun getSystemAdbTcpPort(): Int {
        return try {
            val sp = Class.forName("android.os.SystemProperties")
            val getInt = sp.getMethod("getInt", String::class.java, Int::class.javaPrimitiveType)
            var port = getInt.invoke(null, "service.adb.tcp.port", -1) as Int
            if (port !in 1..65535) {
                port = getInt.invoke(null, "persist.adb.tcp.port", -1) as Int
            }
            port
        } catch (_: Throwable) {
            -1
        }
    }

    /**
     * adbd 的无线 TLS 端口是动态的，且框架软重启后 mDNS 可能不再广播该服务，
     * 但 adbd 仍在监听。这里用 root/shell 查询监听端口，供 127.0.0.1 直连兜底。
     */
    private fun discoverAdbdTlsPort(context: Context): Int {
        val cmds = listOf("ss -ltnp 2>/dev/null", "netstat -ltnp 2>/dev/null")
        for (prefix in listOf(arrayOf("su", "-c"), arrayOf("sh", "-c"))) {
            for (c in cmds) {
                try {
                    val p = Runtime.getRuntime().exec(prefix + c)
                    if (!p.waitFor(2_500, TimeUnit.MILLISECONDS)) {
                        runCatching { p.destroyForcibly() }
                        continue
                    }
                    val out = p.inputStream.bufferedReader().readText()
                    val port = parseAdbdPort(out)
                    if (port in 1..65535) return port
                } catch (_: Throwable) {
                }
            }
        }
        return -1
    }

    private fun parseAdbdPort(out: String): Int {
        val adbdLines = out.lineSequence().filter { it.contains("adbd", ignoreCase = true) }.toList()
        if (adbdLines.isEmpty()) return -1
        // 优先取监听在 *: / 0.0.0.0: 上的无线 TLS 端口，其次取第一条。
        val ordered = adbdLines.filter { it.contains(" *:") || it.contains("0.0.0.0:") } + adbdLines
        for (line in ordered) {
            val m = Regex(""":(\d{2,5})\b""").find(line) ?: continue
            val port = m.groupValues[1].toIntOrNull() ?: continue
            if (port in 1..65535) return port
        }
        return -1
    }

    fun openWirelessDebuggingSettings(context: Context): Boolean {
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
        }
        return try {
            context.startActivity(devIntent)
            true
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                true
            } catch (_: Throwable) {
                try {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                } catch (_: Throwable) {
                }
                false
            }
        }
    }

    fun openAppNotificationSettings(context: Context) {
        try {
            val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(i)
        } catch (_: Throwable) {
        }
    }

    fun openAppDetailsSettings(context: Context) {
        try {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(i)
        } catch (_: Throwable) {
            openApplicationsSettings(context)
        }
    }

    fun openApplicationsSettings(context: Context): Boolean {
        val directAutostart = listOf(
            Intent("com.oplus.battery.permission.startup.StartupAppListActivity").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent("safe.intent.action.OPT_AUTO_APP_ACTIVITY").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent("com.coloros.safecenter.permission.startup.StartupAppListActivity").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        for (intent in directAutostart) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
            }
        }
        val fallbacks = listOf(
            Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Settings.ACTION_APPLICATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        for (intent in fallbacks) {
            try {
                context.startActivity(intent)
                return false
            } catch (_: Throwable) {
            }
        }
        return false
    }

    fun startPairingServiceAndOpenSettings(context: Context): Boolean {
        val intent = BuiltInPairingService.startIntent(context)
        var started = false
        try {
            ContextCompat.startForegroundService(context, intent)
            started = true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed startForegroundService for pairing", t)
            runCatching {
                context.startService(intent)
                started = true
            }
        }
        if (started) {
            updatePairingStatus(localized(context, R.string.adv_pairing_status_searching), isPairing = true)
            openWirelessDebuggingSettings(context)
        }
        return started
    }

    fun stopPairingService(context: Context) {
        runCatching { context.startService(BuiltInPairingService.stopIntent(context)) }
        updatePairingStatus("", isPairing = false)
    }

    // ---- Connection & Discovery ----

    fun connectAsync(
        context: Context,
        timeoutMs: Long = 7_500L,
        onDone: (ConnectResult) -> Unit
    ) {
        if (!connectingFlag.compareAndSet(false, true)) {
            mainHandler.post {
                if (isReady()) onDone(ConnectResult(ConnectOutcome.CONNECTED))
            }
            return
        }
        connectionState = ConnectionState.CONNECTING
        notifyListeners()
        Thread({
            try {
                val result = connectBlocking(context, timeoutMs)
                mainHandler.post { onDone(result) }
            } finally {
                connectingFlag.set(false)
            }
        }, "koz-adb-connect").apply { isDaemon = true; start() }
    }

    fun connectBlocking(context: Context, timeoutMs: Long = 10_000L): ConnectResult {
        synchronized(connectLock) {
            val app = context.applicationContext
            if (!isPaired(app)) {
                clearEndpoint()
                notifyListeners()
                return ConnectResult(ConnectOutcome.NOT_PAIRED)
            }

            // If we already have a cached endpoint, verify it quickly first.
            val curHost = connectedHost
            val curPort = connectedPort
            if (curHost != null && curPort in 1..65535) {
                if (probeEndpoint(app, curHost, curPort) == ProbeStatus.OK) {
                    connectionState = ConnectionState.CONNECTED
                    notifyListeners()
                    Shell.notifyStateChanged()
                    grantSelfPermissionsIfNeeded(app, curHost, curPort)
                    return ConnectResult(ConnectOutcome.CONNECTED)
                }
                clearEndpoint()
            }

            // Static tcpip port works even without Wi-Fi.
            val tcpPort = getSystemAdbTcpPort()
            if (tcpPort in 1..65535 && probeEndpoint(app, "127.0.0.1", tcpPort) == ProbeStatus.OK) {
                connectedHost = "127.0.0.1"
                connectedPort = tcpPort
                connectionState = ConnectionState.CONNECTED
                notifyListeners()
                Shell.notifyStateChanged()
                grantSelfPermissionsIfNeeded(app, "127.0.0.1", tcpPort)
                return ConnectResult(ConnectOutcome.CONNECTED)
            }

            // adbd's wireless TLS port is dynamic. After a framework soft reboot the
            // framework may not re-announce it over mDNS, but adbd keeps listening.
            // Query the listening port via root/shell and connect through loopback.
            val adbdPort = discoverAdbdTlsPort(app)
            if (adbdPort in 1..65535 && adbdPort != tcpPort &&
                probeEndpoint(app, "127.0.0.1", adbdPort) == ProbeStatus.OK
            ) {
                connectedHost = "127.0.0.1"
                connectedPort = adbdPort
                connectionState = ConnectionState.CONNECTED
                notifyListeners()
                Shell.notifyStateChanged()
                grantSelfPermissionsIfNeeded(app, "127.0.0.1", adbdPort)
                return ConnectResult(ConnectOutcome.CONNECTED)
            }

            if (!hasWifiTransport(app)) {
                clearEndpoint()
                connectionState = ConnectionState.DISCONNECTED
                notifyListeners()
                Shell.notifyStateChanged()
                return ConnectResult(ConnectOutcome.NO_WIFI)
            }

            if (!isLocalNetworkPermissionGranted(app)) {
                clearEndpoint()
                connectionState = ConnectionState.DISCONNECTED
                notifyListeners()
                return ConnectResult(ConnectOutcome.NEED_LOCAL_NET_PERMISSION)
            }

            // Attempt auto-enabling wireless debugging if WRITE_SECURE_SETTINGS was granted.
            // Start mDNS discovery immediately without fixed pre-sleep so we catch adbd's first announcement.
            if (!isWirelessAdbEnabled(app)) {
                tryEnableWirelessAdb(app)
            }

            val discovered = discoverConnectEndpoint(app, timeoutMs)
            if (discovered == null || !discovered.isValid) {
                clearEndpoint()
                connectionState = ConnectionState.DISCONNECTED
                notifyListeners()
                Shell.notifyStateChanged()
                return ConnectResult(ConnectOutcome.WIRELESS_DISABLED_OR_UNREACHABLE)
            }

            when (probeEndpoint(app, discovered.host, discovered.port)) {
                ProbeStatus.OK -> Unit
                ProbeStatus.AUTH_ERROR -> {
                    clearEndpoint()
                    connectionState = ConnectionState.DISCONNECTED
                    notifyListeners()
                    Shell.notifyStateChanged()
                    return ConnectResult(ConnectOutcome.AUTH_FAILED)
                }
                ProbeStatus.IO_ERROR -> {
                    clearEndpoint()
                    connectionState = ConnectionState.DISCONNECTED
                    notifyListeners()
                    Shell.notifyStateChanged()
                    return ConnectResult(ConnectOutcome.WIRELESS_DISABLED_OR_UNREACHABLE)
                }
            }

            connectedHost = discovered.host
            connectedPort = discovered.port
            connectionState = ConnectionState.CONNECTED
            notifyListeners()
            Shell.notifyStateChanged()
            grantSelfPermissionsIfNeeded(app, discovered.host, discovered.port)
            return ConnectResult(ConnectOutcome.CONNECTED)
        }
    }

    private enum class ProbeStatus { OK, AUTH_ERROR, IO_ERROR }

    private fun probeEndpoint(context: Context, host: String, port: Int): ProbeStatus {
        return try {
            val key = getOrCreateKey(context)
            AdbClient(host, port, key).use { client ->
                client.connect(connectTimeoutMs = 3_000, handshakeTimeoutMs = 6_000)
                val out = client.execOneShot("id")
                if (out.contains("uid=")) ProbeStatus.OK else ProbeStatus.IO_ERROR
            }
        } catch (t: Throwable) {
            Log.w(TAG, "probeEndpoint $host:$port failed: ${t.javaClass.simpleName}: ${t.message}", t)
            if (t is javax.net.ssl.SSLException || t is AdbException) {
                ProbeStatus.AUTH_ERROR
            } else {
                ProbeStatus.IO_ERROR
            }
        }
    }

    private fun discoverConnectEndpoint(context: Context, timeoutMs: Long): AdbMdnsResult? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<AdbMdnsResult?>(null)
        val mdns = AdbMdns(context, AdbMdns.TLS_CONNECT) { res ->
            if (res.isValid && resultRef.compareAndSet(null, res)) {
                latch.countDown()
            }
        }
        return try {
            mdns.start()
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            resultRef.get()
        } catch (_: Throwable) {
            null
        } finally {
            mdns.stop()
        }
    }

    private fun grantSelfPermissionsIfNeeded(context: Context, host: String, port: Int) {
        if (postConnectGrantDone && hasWriteSecureSettings(context)) return
        Thread({
            try {
                val pkg = context.packageName
                val key = getOrCreateKey(context)
                val inner = "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; " +
                    "cmd appops set $pkg RUN_IN_BACKGROUND allow 2>/dev/null; " +
                    "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow 2>/dev/null; " +
                    "cmd appops set $pkg START_FOREGROUND allow 2>/dev/null; " +
                    "am set-standby-bucket $pkg active 2>/dev/null; " +
                    "dumpsys deviceidle whitelist +$pkg 2>/dev/null; " +
                    "settings put global adb_allowed_connection_time 0 2>/dev/null"
                AdbClient(host, port, key).use { client ->
                    client.connect(connectTimeoutMs = 3_000, handshakeTimeoutMs = 5_000)
                    val cmd = "if su -c 'id' >/dev/null 2>&1; then su -c '$inner'; fi; $inner; true"
                    client.execOneShot(cmd)
                }
                postConnectGrantDone = true
                notifyListeners()
            } catch (t: Throwable) {
                Log.d(TAG, "postConnect grant skipped: ${t.message}")
            }
        }, "koz-adb-grant").apply { isDaemon = true; start() }
    }

    /**
     * When temporary Root is active, permanently grants WRITE_SECURE_SETTINGS and background
     * exemptions to KozRoot so ColorOS 17 reboots can re-enable wireless ADB automatically.
     */
    fun grantPermanentPermissionsViaRoot(context: Context) {
        val pkg = context.packageName
        val script = "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; " +
            "cmd appops set $pkg RUN_IN_BACKGROUND allow 2>/dev/null; " +
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow 2>/dev/null; " +
            "cmd appops set $pkg START_FOREGROUND allow 2>/dev/null; " +
            "am set-standby-bucket $pkg active 2>/dev/null; " +
            "dumpsys deviceidle whitelist +$pkg 2>/dev/null; " +
            "settings put global adb_allowed_connection_time 0 2>/dev/null; true"
        var granted = false
        try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", script))
            p.waitFor(4, TimeUnit.SECONDS)
            granted = hasWriteSecureSettings(context)
        } catch (_: Throwable) {
        }
        if (!granted && Shell.ready()) {
            try {
                Shell.exec("su -c " + quoteSh(script) + " 2>/dev/null")
            } catch (_: Throwable) {
            }
        }
        notifyListeners()
    }

    private fun localized(context: Context, resId: Int, vararg args: Any): String {
        return try {
            val prefs = Prefs(context)
            val c = I18n.applyLocaleContext(context, prefs.appLanguage)
            if (args.isEmpty()) c.getString(resId) else c.getString(resId, *args)
        } catch (_: Throwable) {
            if (args.isEmpty()) context.getString(resId) else context.getString(resId, *args)
        }
    }

    private fun quoteSh(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private fun buildShellCommand(argv: Array<String>?, envp: Array<String>?, dir: String?): String {
        val rawCmd = when {
            argv == null || argv.isEmpty() -> "true"
            argv.size >= 3 && argv[0] == "sh" && argv[1] == "-c" -> argv[2]
            else -> argv.joinToString(" ") { quoteSh(it) }
        }
        val sb = StringBuilder()
        if (!dir.isNullOrBlank()) {
            sb.append("cd ").append(quoteSh(dir)).append(" 2>/dev/null; ")
        }
        if (envp != null) {
            for (e in envp) {
                val eq = e.indexOf('=')
                if (eq > 0) {
                    val k = e.substring(0, eq)
                    val v = e.substring(eq + 1)
                    if (k.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                        sb.append("export ").append(k).append("=").append(quoteSh(v)).append("; ")
                    }
                }
            }
        }
        sb.append('\n').append(rawCmd)
        return sb.toString()
    }

    private val providerImpl = object : Shell.BuiltInBridgeProvider {
        override fun isPaired(): Boolean = ::appCtx.isInitialized && isPaired(appCtx)

        override fun isReady(): Boolean = this@BuiltInAdbChannel.isReady()

        override fun spawnProcess(
            argv: Array<String>?,
            envp: Array<String>?,
            dir: String?
        ): Shell.RemoteProcess? {
            if (!::appCtx.isInitialized) return null
            val cmd = buildShellCommand(argv, envp, dir)
            for (attempt in 0..1) {
                val host = connectedHost
                val port = connectedPort
                if (host == null || port !in 1..65535) {
                    // 只在极短时间内尝试补连：这个函数可能被主线程上的 Shell 调用进来，
                    // 之前的 6s（还带重试）会把点击回调卡成 ANR。
                    if (attempt == 0 && connectBlocking(appCtx, 1_500L).success) {
                        continue
                    }
                    return null
                }
                val client = AdbClient(host, port, getOrCreateKey(appCtx))
                try {
                    client.connect(connectTimeoutMs = 4_000, handshakeTimeoutMs = 8_000)
                    return client.openShellV2Process(cmd)
                } catch (t: Throwable) {
                    runCatching { client.close() }
                    Log.w(TAG, "spawnProcess via built-in ADB failed (attempt=$attempt): ${t.message}")
                    if (attempt == 0) {
                        clearEndpoint()
                        if (connectBlocking(appCtx, 1_500L).success) continue
                    }
                }
            }
            return null
        }

        override fun onChannelError() {
            clearEndpoint()
            notifyListeners()
        }

        override fun tryReconnect(timeoutMs: Long): Boolean {
            if (!::appCtx.isInitialized) return false
            return connectBlocking(appCtx, timeoutMs).success
        }
    }
}
