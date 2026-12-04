package com.KozOnekey.adb

import android.os.Build
import android.util.Log
import com.KozOnekey.Shell
import com.KozOnekey.adb.AdbProtocol.ADB_AUTH_RSAPUBLICKEY
import com.KozOnekey.adb.AdbProtocol.ADB_AUTH_SIGNATURE
import com.KozOnekey.adb.AdbProtocol.ADB_AUTH_TOKEN
import com.KozOnekey.adb.AdbProtocol.A_AUTH
import com.KozOnekey.adb.AdbProtocol.A_CLSE
import com.KozOnekey.adb.AdbProtocol.A_CNXN
import com.KozOnekey.adb.AdbProtocol.A_MAXDATA
import com.KozOnekey.adb.AdbProtocol.A_OKAY
import com.KozOnekey.adb.AdbProtocol.A_OPEN
import com.KozOnekey.adb.AdbProtocol.A_STLS
import com.KozOnekey.adb.AdbProtocol.A_STLS_VERSION
import com.KozOnekey.adb.AdbProtocol.A_VERSION
import com.KozOnekey.adb.AdbProtocol.A_WRTE
import com.KozOnekey.adb.AdbProtocol.ID_CLOSE_STDIN
import com.KozOnekey.adb.AdbProtocol.ID_EXIT
import com.KozOnekey.adb.AdbProtocol.ID_STDERR
import com.KozOnekey.adb.AdbProtocol.ID_STDIN
import com.KozOnekey.adb.AdbProtocol.ID_STDOUT
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

private const val TAG = "KozAdbClient"

class AdbClient(
    private val host: String,
    private val port: Int,
    private val key: AdbKey
) : Closeable {

    private var socket: Socket? = null
    private var plainInputStream: DataInputStream? = null
    private var plainOutputStream: DataOutputStream? = null

    private var useTls = false
    private var skipChecksum = false
    private var tlsSocket: SSLSocket? = null
    private var tlsInputStream: DataInputStream? = null
    private var tlsOutputStream: DataOutputStream? = null

    var peerMaxData: Int = 4096
        private set

    private val inputStream: DataInputStream
        get() = if (useTls) tlsInputStream!! else plainInputStream!!

    private val outputStream: DataOutputStream
        get() = if (useTls) tlsOutputStream!! else plainOutputStream!!

    private val ioWriteLock = Any()

    fun connect(connectTimeoutMs: Int = 5_000, handshakeTimeoutMs: Int = 10_000) {
        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), connectTimeoutMs)
        sock.tcpNoDelay = true
        sock.soTimeout = handshakeTimeoutMs
        socket = sock

        plainInputStream = DataInputStream(sock.getInputStream())
        plainOutputStream = DataOutputStream(sock.getOutputStream())

        write(A_CNXN, A_VERSION, A_MAXDATA, "host::")

        var message = read()
        if (message.command == A_STLS) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                throw AdbException("TLS ADB requires Android 10+")
            }
            write(A_STLS, A_STLS_VERSION, 0)

            val sslSock = key.sslContext.socketFactory.createSocket(sock, host, port, true) as SSLSocket
            sslSock.soTimeout = handshakeTimeoutMs
            sslSock.startHandshake()

            tlsSocket = sslSock
            tlsInputStream = DataInputStream(sslSock.inputStream)
            tlsOutputStream = DataOutputStream(sslSock.outputStream)
            useTls = true

            message = read()
        } else if (message.command == A_AUTH) {
            if (message.arg0 != ADB_AUTH_TOKEN) {
                throw AdbException("Unexpected A_AUTH arg0=${message.arg0}")
            }
            write(A_AUTH, ADB_AUTH_SIGNATURE, 0, key.sign(message.data))
            message = read()
            if (message.command != A_CNXN) {
                write(A_AUTH, ADB_AUTH_RSAPUBLICKEY, 0, key.adbPublicKey)
                message = read()
            }
        }

        if (message.command != A_CNXN) {
            throw AdbException("ADB handshake failed: expected A_CNXN, got ${message.toStringShort()}")
        }
        if (message.arg0 >= AdbProtocol.A_VERSION_SKIP_CHECKSUM) {
            skipChecksum = true
        }
        peerMaxData = message.arg1.coerceIn(4096, A_MAXDATA)
        // Clear read timeout once authenticated so long-running shell commands don't spuriously time out.
        setSoTimeout(0)
    }

    internal fun setSoTimeout(timeoutMs: Int) {
        runCatching {
            if (useTls) tlsSocket?.soTimeout = timeoutMs else socket?.soTimeout = timeoutMs
        }
    }

    fun execOneShot(command: String): String {
        val proc = openShellV2Process(command)
        val out = StringBuilder()
        val tOut = Thread {
            runCatching {
                proc.inputStream.bufferedReader(Charsets.UTF_8).use { br ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = br.read(buf)
                        if (n <= 0) break
                        synchronized(out) { out.append(buf, 0, n) }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val tErr = Thread {
            runCatching {
                proc.errorStream.bufferedReader(Charsets.UTF_8).use { br ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = br.read(buf)
                        if (n <= 0) break
                        synchronized(out) { out.append(buf, 0, n) }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        proc.outputStream.close()
        proc.waitForTimeout(30, TimeUnit.SECONDS)
        runCatching { tOut.join(1000) }
        runCatching { tErr.join(1000) }
        return synchronized(out) { out.toString() }
    }

    /**
     * Opens an interactive ADB shell,v2,raw stream wrapped as a [Shell.RemoteProcess],
     * taking ownership of this [AdbClient] socket lifecycle until closed/destroyed.
     */
    fun openShellV2Process(command: String): Shell.RemoteProcess {
        val localId = 1
        write(A_OPEN, localId, 0, "shell,v2,raw:$command")

        var reply = read()
        while (reply.command != A_OKAY && reply.command != A_CLSE) {
            reply = read()
        }
        if (reply.command == A_CLSE) {
            val remoteId = reply.arg0
            runCatching { write(A_CLSE, localId, remoteId) }
            close()
            throw IOException("adbd rejected shell,v2 stream")
        }
        val remoteId = reply.arg0
        return AdbShellV2Process(this, localId, remoteId, peerMaxData)
    }

    private fun write(command: Int, arg0: Int, arg1: Int, data: ByteArray? = null) {
        write(AdbMessage(command, arg0, arg1, data))
    }

    private fun write(command: Int, arg0: Int, arg1: Int, data: String) {
        write(AdbMessage(command, arg0, arg1, data))
    }

    internal fun write(message: AdbMessage) {
        synchronized(ioWriteLock) {
            outputStream.write(message.toByteArray())
            outputStream.flush()
        }
    }

    internal fun read(): AdbMessage {
        val buffer = ByteBuffer.allocate(AdbMessage.HEADER_LENGTH).order(ByteOrder.LITTLE_ENDIAN)
        inputStream.readFully(buffer.array(), 0, AdbMessage.HEADER_LENGTH)

        val command = buffer.int
        val arg0 = buffer.int
        val arg1 = buffer.int
        val dataLength = buffer.int
        val checksum = buffer.int
        val magic = buffer.int
        val data = if (dataLength > 0) {
            ByteArray(dataLength).also { inputStream.readFully(it, 0, dataLength) }
        } else if (dataLength == 0) {
            null
        } else {
            throw IOException("Invalid ADB dataLength=$dataLength")
        }
        val msg = AdbMessage(command, arg0, arg1, dataLength, checksum, magic, data)
        val allowNoChecksum = skipChecksum ||
            (useTls && checksum == 0) ||
            (command == A_CNXN && arg0 >= AdbProtocol.A_VERSION_SKIP_CHECKSUM && checksum == 0)
        msg.validateOrThrow(allowNoChecksum)
        return msg
    }

    override fun close() {
        runCatching { plainInputStream?.close() }
        runCatching { plainOutputStream?.close() }
        runCatching { socket?.close() }
        if (useTls) {
            runCatching { tlsInputStream?.close() }
            runCatching { tlsOutputStream?.close() }
            runCatching { tlsSocket?.close() }
        }
    }

    private class AdbShellV2Process(
        private val client: AdbClient,
        private val localId: Int,
        private val remoteId: Int,
        private val maxData: Int
    ) : Shell.RemoteProcess {

        private val stdoutOut = PipedOutputStream()
        private val stdoutIn = PipedInputStream(stdoutOut, 65536)
        private val stderrOut = PipedOutputStream()
        private val stderrIn = PipedInputStream(stderrOut, 16384)

        private val stateLock = Object()
        @Volatile
        private var finished = false
        @Volatile
        private var destroyed = false
        @Volatile
        private var exitCode = -1
        @Volatile
        private var exitReceivedAtNs = 0L
        private var inFlightWrite = false
        private var stdinClosed = false

        private val parser = ShellV2FrameParser(
            onStdout = { data, off, len ->
                runCatching {
                    stdoutOut.write(data, off, len)
                    stdoutOut.flush()
                }
            },
            onStderr = { data, off, len ->
                runCatching {
                    stderrOut.write(data, off, len)
                    stderrOut.flush()
                }
            },
            onExit = { code ->
                exitCode = code
                if (exitReceivedAtNs == 0L) {
                    exitReceivedAtNs = System.nanoTime()
                    // Background subshells/daemons launched via `&` can keep adbd's stdout/stderr
                    // pipe open after the main shell already exited and sent ID_EXIT. Switch to a
                    // short drain timeout so waitForTimeout() returns promptly just like local exec().
                    client.setSoTimeout(180)
                }
            }
        )

        private val readerThread = Thread({
            try {
                while (!destroyed) {
                    val exitedAt = exitReceivedAtNs
                    if (exitedAt != 0L && (System.nanoTime() - exitedAt) >= 200_000_000L) {
                        runCatching { client.write(AdbMessage(A_CLSE, localId, remoteId, null)) }
                        break
                    }
                    val msg = try {
                        client.read()
                    } catch (ste: java.net.SocketTimeoutException) {
                        if (exitReceivedAtNs != 0L) {
                            runCatching { client.write(AdbMessage(A_CLSE, localId, remoteId, null)) }
                            break
                        }
                        throw ste
                    }
                    when (msg.command) {
                        A_WRTE -> {
                            msg.data?.let { parser.feed(it) }
                            runCatching { client.write(AdbMessage(A_OKAY, localId, remoteId, null)) }
                        }
                        A_OKAY -> {
                            synchronized(stateLock) {
                                inFlightWrite = false
                                stateLock.notifyAll()
                            }
                        }
                        A_CLSE -> {
                            runCatching { client.write(AdbMessage(A_CLSE, localId, remoteId, null)) }
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                if (!destroyed) {
                    Log.d(TAG, "ADB shell,v2 reader ended: ${t.message}")
                }
            } finally {
                runCatching { stdoutOut.close() }
                runCatching { stderrOut.close() }
                runCatching { client.close() }
                synchronized(stateLock) {
                    if (exitCode == -1 && !destroyed) exitCode = 0
                    finished = true
                    inFlightWrite = false
                    stateLock.notifyAll()
                }
            }
        }, "koz-adb-shell").apply {
            isDaemon = true
            start()
        }

        private fun sendShellPacket(id: Byte, data: ByteArray?, offset: Int, len: Int) {
            val payload = ByteArray(5 + len)
            payload[0] = id
            payload[1] = (len and 0xFF).toByte()
            payload[2] = ((len ushr 8) and 0xFF).toByte()
            payload[3] = ((len ushr 16) and 0xFF).toByte()
            payload[4] = ((len ushr 24) and 0xFF).toByte()
            if (data != null && len > 0) {
                System.arraycopy(data, offset, payload, 5, len)
            }
            synchronized(stateLock) {
                while (inFlightWrite && !finished && !destroyed) {
                    stateLock.wait(5000)
                }
                if (finished || destroyed) throw IOException("Shell stream already closed")
                inFlightWrite = true
            }
            client.write(AdbMessage(A_WRTE, localId, remoteId, payload))
        }

        private val stdinStream = object : OutputStream() {
            override fun write(b: Int) {
                write(byteArrayOf(b.toByte()), 0, 1)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                if (len <= 0) return
                val maxChunk = (maxData - 5).coerceAtLeast(1024)
                var pos = off
                var remaining = len
                while (remaining > 0) {
                    val chunk = remaining.coerceAtMost(maxChunk)
                    sendShellPacket(ID_STDIN, b, pos, chunk)
                    pos += chunk
                    remaining -= chunk
                }
            }

            override fun close() {
                synchronized(stateLock) {
                    if (stdinClosed || finished || destroyed) return
                    stdinClosed = true
                }
                runCatching {
                    sendShellPacket(ID_CLOSE_STDIN, null, 0, 0)
                }
            }
        }

        override fun getInputStream(): InputStream = stdoutIn
        override fun getErrorStream(): InputStream = stderrIn
        override fun getOutputStream(): OutputStream = stdinStream

        override fun waitForTimeout(timeout: Long, unit: TimeUnit): Boolean {
            val timeoutMs = unit.toMillis(timeout)
            val deadline = System.currentTimeMillis() + timeoutMs
            synchronized(stateLock) {
                while (!finished) {
                    val rem = deadline - System.currentTimeMillis()
                    if (rem <= 0L) return false
                    stateLock.wait(rem)
                }
                return true
            }
        }

        override fun exitValue(): Int {
            if (!finished) throw IllegalThreadStateException("Process has not exited")
            return if (exitCode >= 0) exitCode else 1
        }

        override fun destroy() {
            synchronized(stateLock) {
                if (destroyed) return
                destroyed = true
                finished = true
                stateLock.notifyAll()
            }
            runCatching { client.write(AdbMessage(A_CLSE, localId, remoteId, null)) }
            runCatching { stdoutOut.close() }
            runCatching { stderrOut.close() }
            runCatching { client.close() }
            readerThread.interrupt()
        }
    }

    /** Stateful incremental parser for ADB shell,v2 packets across A_WRTE chunks. */
    private class ShellV2FrameParser(
        private val onStdout: (ByteArray, Int, Int) -> Unit,
        private val onStderr: (ByteArray, Int, Int) -> Unit,
        private val onExit: (Int) -> Unit
    ) {
        private val headerBuf = ByteArray(5)
        private var headerPos = 0
        private var curId: Byte = 0
        private var curRemaining = -1

        fun feed(bytes: ByteArray) {
            var idx = 0
            while (idx < bytes.size) {
                if (curRemaining < 0) {
                    val need = 5 - headerPos
                    val take = (bytes.size - idx).coerceAtMost(need)
                    System.arraycopy(bytes, idx, headerBuf, headerPos, take)
                    headerPos += take
                    idx += take
                    if (headerPos == 5) {
                        curId = headerBuf[0]
                        curRemaining = (headerBuf[1].toInt() and 0xFF) or
                            ((headerBuf[2].toInt() and 0xFF) shl 8) or
                            ((headerBuf[3].toInt() and 0xFF) shl 16) or
                            ((headerBuf[4].toInt() and 0xFF) shl 24)
                        headerPos = 0
                        if (curRemaining <= 0) {
                            curRemaining = -1
                        }
                    }
                } else {
                    val take = (bytes.size - idx).coerceAtMost(curRemaining)
                    when (curId) {
                        ID_STDOUT -> onStdout(bytes, idx, take)
                        ID_STDERR -> onStderr(bytes, idx, take)
                        ID_EXIT -> if (take >= 1) onExit(bytes[idx].toInt() and 0xFF)
                    }
                    idx += take
                    curRemaining -= take
                    if (curRemaining == 0) {
                        curRemaining = -1
                    }
                }
            }
        }
    }
}

