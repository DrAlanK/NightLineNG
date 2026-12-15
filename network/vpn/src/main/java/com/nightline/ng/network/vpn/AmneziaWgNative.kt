package com.nightline.ng.network.vpn

/**
 * JNI surface of libnightline-awg.so (native/amneziawg/bridge.go + jni.c,
 * amneziawg-go pinned in CI). Method and class names are baked into the C
 * symbols; proguard-rules.pro must keep this class.
 *
 * Ownership contract: [turnOn] consumes the TUN fd in every outcome
 * (success, IpcSet failure, bad settings). Pass
 * `parcelFileDescriptor.detachFd()` and never close it afterwards;
 * [turnOff] closes it. A handle is > 0; -1 means read [lastError].
 *
 * There is intentionally no getConfig: upstream IpcGet returns
 * private_key/preshared_key/header_protection_key in hex. [stats] is
 * filtered in Go to listen_port, endpoint, last_handshake_time_sec/nsec,
 * tx_bytes and rx_bytes.
 */
object AmneziaWgNative {

    @Volatile
    private var loaded = false

    /** Throws UnsatisfiedLinkError when the .so is absent; callers must
     *  surface that as "AmneziaWG core not in this build", not crash. */
    fun load() {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    System.loadLibrary("nightline-awg")
                    loaded = true
                }
            }
        }
    }

    fun isAvailable(): Boolean = runCatching { load() }.isSuccess

    @JvmStatic
    external fun turnOn(interfaceName: String, tunFd: Int, settings: String): Int

    @JvmStatic
    external fun turnOff(handle: Int)

    /** UDP socket fd for VpnService.protect(), or -1 if that family is absent. */
    @JvmStatic
    external fun socketV4(handle: Int): Int

    @JvmStatic
    external fun socketV6(handle: Int): Int

    @JvmStatic
    external fun stats(handle: Int): String?

    @JvmStatic
    external fun lastError(): String?

    @JvmStatic
    external fun version(): String?

    /** Parsed [stats]; handshakeSec == 0 means no handshake yet, which for
     *  WireGuard-family protocols is normal until traffic or keepalive. */
    data class Stats(
        val rxBytes: Long = 0L,
        val txBytes: Long = 0L,
        val handshakeSec: Long = 0L,
        val endpoint: String = ""
    )

    fun parsedStats(handle: Int): Stats? {
        val text = runCatching { stats(handle) }.getOrNull() ?: return null
        var result = Stats()
        for (line in text.lines()) {
            val parts = line.split("=", limit = 2)
            if (parts.size != 2) continue
            val (key, value) = parts[0] to parts[1]
            result = when (key) {
                "rx_bytes" -> result.copy(rxBytes = value.toLongOrNull() ?: 0L)
                "tx_bytes" -> result.copy(txBytes = value.toLongOrNull() ?: 0L)
                "last_handshake_time_sec" ->
                    result.copy(handshakeSec = value.toLongOrNull() ?: 0L)
                "endpoint" -> result.copy(endpoint = value)
                else -> result
            }
        }
        return result
    }
}
