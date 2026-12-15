/*
 * Copyright (c) 2026 DrAlanK (https://github.com/DrAlanK/Alan-RIP-Dpi-Android)
 * Integrated into NightLineNG as independent library module :Alan-Rip_Dpi.
 */
package com.nightline.ng.alanripdpi

/**
 * Callback interface matching Android VpnService.protect(fd).
 * Must be kept by ProGuard/R8.
 */
fun interface SocketProtector {
    fun protect(fd: Int): Boolean
}

/**
 * JNI bridge to libalan_rip_dpi.so for low-level POSIX TCP control
 * (MSG_OOB, TCP_MAXSEG, dynamic SO_SNDBUF/SO_RCVBUF, SO_OOBINLINE=0).
 */
object AlanRipDpiNative {

    @Volatile
    private var loaded = false

    fun load() {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    System.loadLibrary("alan_rip_dpi")
                    loaded = true
                }
            }
        }
    }

    fun isAvailable(): Boolean = runCatching { load() }.isSuccess

    fun version(): String = runCatching {
        load()
        nativeVersion()
    }.getOrDefault("Alan-RIP-Dpi Native (not loaded)")

    @JvmStatic
    external fun nativeConnect(
        host: String,
        port: Int,
        timeoutMs: Int,
        rcvBuf: Int,
        sndBuf: Int,
        mss: Int,
        keepAlive: Boolean,
        noDelay: Boolean,
        protector: SocketProtector?
    ): Int

    @JvmStatic
    external fun nativeSendAll(fd: Int, data: ByteArray, offset: Int, length: Int): Int

    @JvmStatic
    external fun nativeSendOobByte(fd: Int, oobByte: Int): Int

    @JvmStatic
    external fun nativeRecv(fd: Int, buf: ByteArray, offset: Int, length: Int): Int

    @JvmStatic
    external fun nativeSetSndBuf(fd: Int, bytes: Int): Boolean

    @JvmStatic
    external fun nativeSetMss(fd: Int, mss: Int): Boolean

    @JvmStatic
    external fun nativeSetTimeouts(fd: Int, rcvMs: Int, sndMs: Int): Boolean

    @JvmStatic
    external fun nativeShutdown(fd: Int, how: Int)

    @JvmStatic
    external fun nativeClose(fd: Int)

    @JvmStatic
    external fun nativeLastError(): String

    @JvmStatic
    external fun nativeVersion(): String
}
