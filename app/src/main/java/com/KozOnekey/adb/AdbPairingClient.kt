package com.KozOnekey.adb

import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import moe.shizuku.manager.adb.PairingContext
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.SSLSocket

private const val TAG = "KozAdbPairClient"

private const val kCurrentKeyHeaderVersion = 1.toByte()
private const val kMinSupportedKeyHeaderVersion = 1.toByte()
private const val kMaxSupportedKeyHeaderVersion = 1.toByte()
private const val kMaxPeerInfoSize = 8192
private const val kMaxPayloadSize = kMaxPeerInfoSize * 2

private const val kExportedKeyLabel = "adb-label\u0000"
private const val kExportedKeySize = 64

private const val kPairingPacketHeaderSize = 6
private const val kPairingSocketTimeoutMillis = 15_000

private class PeerInfo(
    val type: Byte,
    data: ByteArray
) {
    val data = ByteArray(kMaxPeerInfoSize - 1)

    init {
        data.copyInto(this.data, 0, 0, data.size.coerceAtMost(kMaxPeerInfoSize - 1))
    }

    enum class Type(val value: Byte) {
        ADB_RSA_PUB_KEY(0.toByte()),
        ADB_DEVICE_GUID(0.toByte()),
    }

    fun writeTo(buffer: ByteBuffer) {
        buffer.put(type)
        buffer.put(data)
    }

    companion object {
        fun readFrom(buffer: ByteBuffer): PeerInfo {
            val type = buffer.get()
            val data = ByteArray(kMaxPeerInfoSize - 1)
            buffer.get(data)
            return PeerInfo(type, data)
        }
    }
}

private class PairingPacketHeader(
    val version: Byte,
    val type: Byte,
    val payload: Int
) {
    enum class Type(val value: Byte) {
        SPAKE2_MSG(0.toByte()),
        PEER_INFO(1.toByte())
    }

    fun writeTo(buffer: ByteBuffer) {
        buffer.put(version)
        buffer.put(type)
        buffer.putInt(payload)
    }

    companion object {
        fun readFrom(buffer: ByteBuffer): PairingPacketHeader? {
            val version = buffer.get()
            val type = buffer.get()
            val payload = buffer.int

            if (version < kMinSupportedKeyHeaderVersion || version > kMaxSupportedKeyHeaderVersion) {
                Log.e(TAG, "PairingPacketHeader version mismatch (us=$kCurrentKeyHeaderVersion them=$version)")
                return null
            }
            if (type != Type.SPAKE2_MSG.value && type != Type.PEER_INFO.value) {
                Log.e(TAG, "Unknown PairingPacket type=$type")
                return null
            }
            if (payload <= 0 || payload > kMaxPayloadSize) {
                Log.e(TAG, "Header payload out of bounds: size=$payload")
                return null
            }
            return PairingPacketHeader(version, type, payload)
        }
    }
}

@RequiresApi(Build.VERSION_CODES.R)
class AdbPairingClient(
    private val host: String,
    private val port: Int,
    private val pairCode: String,
    private val key: AdbKey
) : Closeable {

    private enum class State {
        Ready,
        ExchangingMsgs,
        ExchangingPeerInfo,
        Stopped
    }

    private var socket: Socket? = null
    private var inputStream: DataInputStream? = null
    private var outputStream: DataOutputStream? = null

    private val peerInfo: PeerInfo = PeerInfo(PeerInfo.Type.ADB_RSA_PUB_KEY.value, key.adbPublicKey)
    private var pairingContext: PairingContext? = null
    private var state: State = State.Ready

    fun start(): Boolean {
        setupTlsConnection()

        state = State.ExchangingMsgs
        if (!doExchangeMsgs()) {
            state = State.Stopped
            return false
        }

        state = State.ExchangingPeerInfo
        if (!doExchangePeerInfo()) {
            state = State.Stopped
            return false
        }

        state = State.Stopped
        return true
    }

    private fun exportKeyingMaterialCompat(sslSocket: SSLSocket): ByteArray {
        val conscryptCls = Class.forName("com.android.org.conscrypt.Conscrypt")
        val method = conscryptCls.getMethod(
            "exportKeyingMaterial",
            SSLSocket::class.java,
            String::class.java,
            ByteArray::class.java,
            Int::class.javaPrimitiveType
        )
        return method.invoke(null, sslSocket, kExportedKeyLabel, null, kExportedKeySize) as ByteArray
    }

    private fun setupTlsConnection() {
        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), kPairingSocketTimeoutMillis)
        sock.tcpNoDelay = true
        sock.soTimeout = kPairingSocketTimeoutMillis
        socket = sock

        val sslContext = key.sslContext
        val sslSocket = sslContext.socketFactory.createSocket(sock, host, port, true) as SSLSocket
        sslSocket.soTimeout = kPairingSocketTimeoutMillis
        sslSocket.startHandshake()

        inputStream = DataInputStream(sslSocket.inputStream)
        outputStream = DataOutputStream(sslSocket.outputStream)

        val pairCodeBytes = pairCode.trim().toByteArray(Charsets.UTF_8)
        val keyMaterial = exportKeyingMaterialCompat(sslSocket)
        val passwordBytes = ByteArray(pairCodeBytes.size + keyMaterial.size)
        pairCodeBytes.copyInto(passwordBytes)
        keyMaterial.copyInto(passwordBytes, pairCodeBytes.size)

        val ctx = PairingContext.create(passwordBytes)
            ?: throw AdbException("Unable to initialize native ADB pairing context.")
        pairingContext = ctx
    }

    private fun readHeader(): PairingPacketHeader? {
        val bytes = ByteArray(kPairingPacketHeaderSize)
        inputStream!!.readFully(bytes)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return PairingPacketHeader.readFrom(buffer)
    }

    private fun writeHeader(header: PairingPacketHeader, payload: ByteArray) {
        val buffer = ByteBuffer.allocate(kPairingPacketHeaderSize).order(ByteOrder.BIG_ENDIAN)
        header.writeTo(buffer)
        outputStream!!.write(buffer.array())
        outputStream!!.write(payload)
        outputStream!!.flush()
    }

    private fun doExchangeMsgs(): Boolean {
        val ctx = pairingContext!!
        val msg = ctx.msg
        writeHeader(
            PairingPacketHeader(kCurrentKeyHeaderVersion, PairingPacketHeader.Type.SPAKE2_MSG.value, msg.size),
            msg
        )

        val theirHeader = readHeader() ?: return false
        if (theirHeader.type != PairingPacketHeader.Type.SPAKE2_MSG.value) return false

        val theirMessage = ByteArray(theirHeader.payload)
        inputStream!!.readFully(theirMessage)
        return ctx.initCipher(theirMessage)
    }

    private fun doExchangePeerInfo(): Boolean {
        val ctx = pairingContext!!
        val buf = ByteBuffer.allocate(kMaxPeerInfoSize).order(ByteOrder.BIG_ENDIAN)
        peerInfo.writeTo(buf)

        val outbuf = ctx.encrypt(buf.array()) ?: return false
        writeHeader(
            PairingPacketHeader(kCurrentKeyHeaderVersion, PairingPacketHeader.Type.PEER_INFO.value, outbuf.size),
            outbuf
        )

        val theirHeader = readHeader() ?: return false
        if (theirHeader.type != PairingPacketHeader.Type.PEER_INFO.value) return false

        val theirMessage = ByteArray(theirHeader.payload)
        inputStream!!.readFully(theirMessage)

        val decrypted = ctx.decrypt(theirMessage) ?: throw AdbInvalidPairingCodeException()
        if (decrypted.size != kMaxPeerInfoSize) {
            Log.e(TAG, "Got PeerInfo size=${decrypted.size}, expected=$kMaxPeerInfoSize")
            return false
        }
        PeerInfo.readFrom(ByteBuffer.wrap(decrypted))
        return true
    }

    override fun close() {
        runCatching { inputStream?.close() }
        runCatching { outputStream?.close() }
        runCatching { socket?.close() }
        if (state != State.Ready) {
            runCatching { pairingContext?.destroy() }
        }
    }
}

