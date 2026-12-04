package moe.shizuku.manager.adb

/**
 * JNI wrapper bound to libadb.so (from HSSkyBoy/Shizuku v13.6.2).
 * Class package/name and method signatures must remain unchanged to match
 * RegisterNatives in adb_pairing.cpp JNI_OnLoad.
 */
class PairingContext private constructor(private val nativePtr: Long) {

    val msg: ByteArray = nativeMsg(nativePtr)

    fun initCipher(theirMsg: ByteArray): Boolean = nativeInitCipher(nativePtr, theirMsg)

    fun encrypt(`in`: ByteArray): ByteArray? = nativeEncrypt(nativePtr, `in`)

    fun decrypt(`in`: ByteArray): ByteArray? = nativeDecrypt(nativePtr, `in`)

    fun destroy() = nativeDestroy(nativePtr)

    private external fun nativeMsg(nativePtr: Long): ByteArray
    private external fun nativeInitCipher(nativePtr: Long, theirMsg: ByteArray): Boolean
    private external fun nativeEncrypt(nativePtr: Long, inbuf: ByteArray): ByteArray?
    private external fun nativeDecrypt(nativePtr: Long, inbuf: ByteArray): ByteArray?
    private external fun nativeDestroy(nativePtr: Long)

    companion object {
        @Volatile
        private var libraryLoaded = false

        @Synchronized
        fun ensureLoaded(): Boolean {
            if (libraryLoaded) return true
            return try {
                System.loadLibrary("adb")
                libraryLoaded = true
                true
            } catch (_: Throwable) {
                false
            }
        }

        fun create(password: ByteArray): PairingContext? {
            if (!ensureLoaded()) return null
            val ptr = nativeConstructor(true, password)
            return if (ptr != 0L) PairingContext(ptr) else null
        }

        @JvmStatic
        private external fun nativeConstructor(isClient: Boolean, password: ByteArray): Long
    }
}

