package com.KozOnekey.adb

object AdbProtocol {
    const val A_SYNC = 0x434e5953
    const val A_CNXN = 0x4e584e43
    const val A_AUTH = 0x48545541
    const val A_OPEN = 0x4e45504f
    const val A_OKAY = 0x59414b4f
    const val A_CLSE = 0x45534c43
    const val A_WRTE = 0x45545257
    const val A_STLS = 0x534C5453

    const val A_VERSION = 0x01000000
    const val A_VERSION_SKIP_CHECKSUM = 0x01000001
    const val A_MAXDATA = 256 * 1024

    const val A_STLS_VERSION = 0x01000000

    const val ADB_AUTH_TOKEN = 1
    const val ADB_AUTH_SIGNATURE = 2
    const val ADB_AUTH_RSAPUBLICKEY = 3

    // shell,v2 packet IDs
    const val ID_STDIN: Byte = 0
    const val ID_STDOUT: Byte = 1
    const val ID_STDERR: Byte = 2
    const val ID_EXIT: Byte = 3
    const val ID_CLOSE_STDIN: Byte = 4
}

