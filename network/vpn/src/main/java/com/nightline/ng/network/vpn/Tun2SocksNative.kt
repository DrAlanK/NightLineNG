package com.nightline.ng.network.vpn

/**
 * JNI surface of libnightline-tun2socks.so (native/tun2socks, xjasonlyu/
 * tun2socks pinned in CI). Optional TUN bridge beside hev, never the
 * default: upstream has no Android CI at the pinned SHA. The bridge calls
 * engine.Start()/Stop() and reports errors; 1.0.0 called StartOrFatal,
 * which exited the whole process on a start error. The bridge duplicates
 * the TUN fd and the engine closes its duplicate; the
 * ParcelFileDescriptor remains ours to close, after [stop].
 */
object Tun2SocksNative {

    @Volatile
    private var loaded = false

    fun load() {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    System.loadLibrary("nightline-tun2socks")
                    loaded = true
                }
            }
        }
    }

    fun isAvailable(): Boolean = runCatching { load() }.isSuccess

    /** 0 on success, -1 with [lastError] set. Blocks; never the main thread. */
    @JvmStatic
    external fun start(tunFd: Int, mtu: Int, socksPort: Int): Int

    @JvmStatic
    external fun stop()

    /** The bridge's own flag; an engine that died below Go cannot clear it. */
    @JvmStatic
    external fun isRunning(): Boolean

    @JvmStatic
    external fun lastError(): String?

    @JvmStatic
    external fun version(): String?
}
