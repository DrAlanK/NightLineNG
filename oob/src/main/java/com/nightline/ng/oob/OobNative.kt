/*
 * OOB key route native bridge (IP_TTL / IPV6_UNICAST_HOPS + MSG_OOB).
 * Credit: https://github.com/Floxu1/UAC-SNI-Spoofer-Android
 */
package com.nightline.ng.oob

object OobNative {

    const val CREDIT_URL = "https://github.com/Floxu1/UAC-SNI-Spoofer-Android"

    @Volatile
    private var loaded = false

    fun load() {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    System.loadLibrary("nightline_oob")
                    loaded = true
                }
            }
        }
    }

    fun isAvailable(): Boolean = runCatching { load() }.isSuccess

    fun version(): String = runCatching {
        load()
        nativeVersion()
    }.getOrDefault("OOB Native (not loaded)")

    @JvmStatic external fun nativeConnectIp(ipLiteral: String, port: Int, timeoutMs: Int): Int
    @JvmStatic external fun nativeGetTtl(fd: Int, isIpv6: Boolean): Int
    @JvmStatic external fun nativeSetTtl(fd: Int, isIpv6: Boolean, ttl: Int): Boolean
    @JvmStatic external fun nativeSendAll(fd: Int, data: ByteArray, offset: Int, length: Int): Int
    @JvmStatic external fun nativeSendOob(fd: Int, data: ByteArray, offset: Int): Int
    @JvmStatic external fun nativeRecv(fd: Int, buf: ByteArray, offset: Int, length: Int): Int
    @JvmStatic external fun nativeSetTimeouts(fd: Int, rcvMs: Int, sndMs: Int): Boolean
    @JvmStatic external fun nativeClose(fd: Int)
    @JvmStatic external fun nativeLastError(): String
    @JvmStatic external fun nativeVersion(): String
}
