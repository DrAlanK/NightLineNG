package hev.htproxy;

/**
 * JNI binding for libhev-socks5-tunnel.so, and the reason the 1.0.0 tunnel
 * could never come up.
 *
 * hev's src/hev-jni.c (pinned 74a76b9eca60f34b72f333f8664d353a0c9adf20)
 * registers its natives in JNI_OnLoad against this exact class
 * (PKGNAME/CLSNAME default to hev/htproxy + TProxyService; our CI builds the
 * library with no -DPKGNAME override) with these exact signatures:
 *
 *   TProxyStartService  (Ljava/lang/String;I)Z
 *   TProxyStopService   ()Z
 *   TProxyIsRunning     ()Z
 *   TProxyGetStats      ()[J
 *
 * 1.0.0 declared start/stop as void and had no TProxyIsRunning at all, so
 * RegisterNatives could not find the methods, JNI_OnLoad returned JNI_ERR
 * and System.loadLibrary failed on every tunnel start, while proxy-only
 * (which never touches this class) worked. The declarations below are the
 * upstream ones (android/hev/htproxy/TProxyService.java at the same SHA;
 * v2rayNG and PattNG declare the same four in their own package because
 * they rebuild with -DPKGNAME=com/v2ray/ang/service).
 *
 * Semantics, from hev-jni.c and src/hev-socks5-tunnel.c at that SHA:
 *  - Start returns false when a tunnel is already running or the worker
 *    thread could not be created. True only means the thread exists: the
 *    config is parsed on that thread, so callers must look at
 *    TProxyIsRunning() after giving it a moment, or a rejected config
 *    reads as a connected tunnel nothing is reading.
 *  - The TUN fd stays the caller's: an external fd is not closed by hev
 *    ("The fd belongs to the caller"), so the ParcelFileDescriptor is
 *    closed by the service, after Stop.
 *  - Stop quits the tunnel and joins the worker thread; it blocks, so it
 *    never runs on the main thread here.
 *
 * R8 must keep this class and its members (app/proguard-rules.pro does):
 * renaming any of it breaks RegisterNatives exactly as the void
 * declarations did.
 */
public final class TProxyService {
    private TProxyService() {
    }

    static {
        System.loadLibrary("hev-socks5-tunnel");
    }

    public static native boolean TProxyStartService(String configPath, int fd);

    public static native boolean TProxyStopService();

    public static native boolean TProxyIsRunning();

    public static native long[] TProxyGetStats();
}
