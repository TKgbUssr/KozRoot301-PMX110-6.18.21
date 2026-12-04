package com.KozOnekey.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executor

data class AdbMdnsResult(val host: String, val port: Int) {
    val isValid: Boolean get() = port in 1..65535 && host.isNotBlank()
}

/**
 * mDNS 发现 `_adb-tls-pairing._tcp` / `_adb-tls-connect._tcp`。
 *
 * ColorOS 上配对窗口只开很短一段时间，旧实现有三个会把"已经出现的配对码"丢掉的地方：
 *  1. `onResolveFailed` 是空实现 —— 解析失败一次就再也不会重试；
 *  2. 解析结果里的地址为空时直接 `return`（API 34+ 的 `hostAddresses` 偶发为空）；
 *  3. 解析成功后还要过一次 TCP 端口探测，探测失败就丢弃结果。
 *
 * 现在：解析失败重试、地址为空回退到本机 Wi-Fi IPv4、端口探测只记日志不拦截，
 * 并且长时间没结果就重启一次 discovery（NsdManager 偶发"已启动但收不到服务"）。
 */
@RequiresApi(Build.VERSION_CODES.R)
class AdbMdns(
    context: Context,
    private val serviceType: String,
    private val onResult: (AdbMdnsResult) -> Unit
) {

    @Volatile
    private var registered = false

    @Volatile
    private var running = false

    @Volatile
    private var delivered = false

    private var restarts = 0
    private var serviceName: String? = null
    private val listener = DiscoveryListener(this)
    private val nsdManager: NsdManager = context.getSystemService(NsdManager::class.java)
    private val ioExecutor: Executor = Dispatchers.IO.asExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val restartRunnable = object : Runnable {
        override fun run() {
            if (!running || delivered) return
            if (restarts >= MAX_RESTARTS) {
                Log.w(TAG, "giving up restarting $serviceType after $MAX_RESTARTS tries")
                return
            }
            restarts++
            Log.i(TAG, "no $serviceType yet; restarting discovery ($restarts/$MAX_RESTARTS)")
            stopDiscovery()
            mainHandler.postDelayed({
                if (running && !delivered) startDiscovery()
            }, 350L)
            mainHandler.postDelayed(this, RESTART_AFTER_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        delivered = false
        restarts = 0
        startDiscovery()
        mainHandler.postDelayed(restartRunnable, RESTART_AFTER_MS)
    }

    fun stop() {
        if (!running) return
        running = false
        mainHandler.removeCallbacks(restartRunnable)
        stopDiscovery()
    }

    private fun startDiscovery() {
        if (registered) return
        try {
            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            Log.i(TAG, "discovery started: $serviceType")
        } catch (e: Exception) {
            Log.e(TAG, "discoverServices failed: $serviceType", e)
            // 交给 restartRunnable 再试，不要直接把 running 关掉
        }
    }

    private fun stopDiscovery() {
        if (!registered) return
        try {
            nsdManager.stopServiceDiscovery(listener)
        } catch (e: Exception) {
            Log.w(TAG, "stopServiceDiscovery failed", e)
        }
        registered = false
    }

    private fun onDiscoveryStart() {
        registered = true
    }

    private fun onDiscoveryStop() {
        registered = false
    }

    private fun onDiscoveryFailed(errorCode: Int) {
        registered = false
        Log.w(TAG, "discovery failed for $serviceType, code=$errorCode")
    }

    private fun onServiceFound(info: NsdServiceInfo) {
        Log.i(TAG, "service found: ${info.serviceName} (${info.serviceType})")
        resolve(info, 0)
    }

    private fun resolve(info: NsdServiceInfo, attempt: Int) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                nsdManager.resolveService(info, ioExecutor, ResolveListener(this, info, attempt))
            } else {
                nsdManager.resolveService(info, ResolveListener(this, info, attempt))
            }
        } catch (e: Exception) {
            Log.w(TAG, "resolveService threw (attempt $attempt)", e)
            scheduleResolveRetry(info, attempt)
        }
    }

    private fun scheduleResolveRetry(info: NsdServiceInfo, attempt: Int) {
        if (delivered || !running || attempt >= MAX_RESOLVE_TRIES) return
        mainHandler.postDelayed({
            if (running && !delivered) resolve(info, attempt + 1)
        }, RESOLVE_RETRY_MS * (attempt + 1))
    }

    private fun onServiceLost(info: NsdServiceInfo) {
        if (info.serviceName == serviceName) {
            serviceName = null
            mainHandler.post {
                if (running) onResult(AdbMdnsResult("", -1))
            }
        }
    }

    private fun onServiceResolved(resolvedService: NsdServiceInfo, attempt: Int) {
        ioExecutor.execute {
            if (!running) return@execute

            val hosts = resolvedService.resolvedHosts()
            val port = resolvedService.port
            Log.i(
                TAG,
                "resolved ${resolvedService.serviceName}: port=$port hosts=" +
                    hosts.joinToString(",") { it.hostAddress ?: "?" }
            )

            if (port !in 1..65535) {
                Log.w(TAG, "resolved port out of range ($port), ignore")
                return@execute
            }

            val host = findLocalMatchingHost(hosts)
                ?: hosts.firstOrNull()?.hostAddress
                ?: localWifiAddress()
            if (host.isNullOrBlank()) {
                Log.w(TAG, "no usable host for ${resolvedService.serviceName}")
                scheduleResolveRetry(resolvedService, attempt)
                return@execute
            }

            if (!isPortReachable(host, port)) {
                // 只提示：ColorOS 的配对端口偶发拒绝普通 TCP 探测，探测失败并不代表
                // 服务不存在，丢掉结果就会"配对码已经出现了却收不到通知"。
                Log.i(TAG, "port probe failed for $host:$port; delivering anyway")
            }

            serviceName = resolvedService.serviceName
            val result = AdbMdnsResult(host, port)
            mainHandler.post {
                if (running && !delivered) {
                    delivered = true
                    mainHandler.removeCallbacks(restartRunnable)
                    onResult(result)
                }
            }
        }
    }

    private fun findLocalMatchingHost(resolvedHosts: List<InetAddress>): String? {
        if (resolvedHosts.isEmpty()) return null
        val localAddresses = runCatching {
            NetworkInterface.getNetworkInterfaces()
                ?.asSequence()
                ?.flatMap { it.inetAddresses.asSequence() }
                ?.mapNotNull { it.hostAddress }
                ?.toSet()
        }.getOrNull() ?: emptySet()

        return resolvedHosts.firstOrNull { host ->
            val addr = host.hostAddress
            addr != null && addr in localAddresses
        }?.hostAddress
    }

    /**
     * 配对服务就跑在本机，所以解析不到地址时可以直接用本机 Wi-Fi 的 IPv4。
     * （ADB TLS pairing 在 0.0.0.0 上监听，用本机地址连自己没问题。）
     */
    private fun localWifiAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()
            ?.asSequence()
            ?.filter { it.isUp && !it.isLoopback }
            ?.sortedByDescending { it.name.startsWith("wlan") }
            ?.flatMap { it.inetAddresses.asSequence() }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    private fun NsdServiceInfo.resolvedHosts(): List<InetAddress> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            hostAddresses
        } else {
            @Suppress("DEPRECATION")
            listOfNotNull(host)
        }
    }

    private fun isPortReachable(host: String, port: Int): Boolean {
        return try {
            Socket().use {
                it.connect(InetSocketAddress(host, port), 250)
                true
            }
        } catch (_: Exception) {
            try {
                ServerSocket().use {
                    it.bind(InetSocketAddress(host, port), 1)
                    false
                }
            } catch (_: Exception) {
                true
            }
        }
    }

    internal class DiscoveryListener(private val adbMdns: AdbMdns) : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {
            adbMdns.onDiscoveryStart()
        }

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            adbMdns.onDiscoveryFailed(errorCode)
        }

        override fun onDiscoveryStopped(serviceType: String) {
            adbMdns.onDiscoveryStop()
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            adbMdns.onDiscoveryFailed(errorCode)
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            adbMdns.onServiceFound(serviceInfo)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            adbMdns.onServiceLost(serviceInfo)
        }
    }

    internal class ResolveListener(
        private val adbMdns: AdbMdns,
        private val info: NsdServiceInfo,
        private val attempt: Int
    ) : NsdManager.ResolveListener {
        override fun onResolveFailed(nsdServiceInfo: NsdServiceInfo, errorCode: Int) {
            Log.w(TAG, "onResolveFailed: ${nsdServiceInfo.serviceName} code=$errorCode attempt=$attempt")
            adbMdns.scheduleResolveRetry(info, attempt)
        }

        override fun onServiceResolved(nsdServiceInfo: NsdServiceInfo) {
            adbMdns.onServiceResolved(nsdServiceInfo, attempt)
        }
    }

    companion object {
        const val TLS_CONNECT = "_adb-tls-connect._tcp"
        const val TLS_PAIRING = "_adb-tls-pairing._tcp"
        private const val TAG = "KozAdbMdns"
        private const val MAX_RESOLVE_TRIES = 3
        private const val RESOLVE_RETRY_MS = 700L
        private const val MAX_RESTARTS = 4
        private const val RESTART_AFTER_MS = 5_000L
    }
}
