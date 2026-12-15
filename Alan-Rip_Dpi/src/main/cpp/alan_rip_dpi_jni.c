/*
 * Alan-RIP-Dpi Native Low-Level Socket Engine for Android (JNI)
 * Based on DrAlanK/Alan-RIP-Dpi-Android & Alan-RIP-Dpi-Windows
 * Credit: DrAlanK (https://github.com/DrAlanK/Alan-RIP-Dpi-Android)
 *
 * Provides direct POSIX kernel socket control unavailable to Java sockets:
 *  - MSG_OOB TCP urgent byte injection with SO_OOBINLINE=0
 *  - TCP_MAXSEG clamping for PMTU / regional flow-stall protection
 *  - Dynamic SO_SNDBUF / SO_RCVBUF tuning (handshake offload bypass & fastpath unlock)
 *  - VpnService.protect(fd) invocation BEFORE connect() to prevent VPN loops
 */

#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/types.h>
#include <unistd.h>
#include <arpa/inet.h>
#include <android/log.h>

#define LOG_TAG "Alan-RIP-Dpi-JNI"
#define NL(fn) Java_com_nightline_ng_alanripdpi_AlanRipDpiNative_##fn

static __thread char tls_last_err[256] = {0};

static void set_err(const char *msg, int errnum) {
    if (errnum != 0) {
        snprintf(tls_last_err, sizeof(tls_last_err), "%s (errno=%d: %s)", msg, errnum, strerror(errnum));
    } else {
        snprintf(tls_last_err, sizeof(tls_last_err), "%s", msg);
    }
}

static int invoke_protect(JNIEnv *env, jobject protector, int fd) {
    if (!protector) return 1;
    jclass cls = (*env)->GetObjectClass(env, protector);
    if (!cls) return 0;
    jmethodID mid = (*env)->GetMethodID(env, cls, "protect", "(I)Z");
    if (!mid) {
        (*env)->DeleteLocalRef(env, cls);
        return 0;
    }
    jboolean ok = (*env)->CallBooleanMethod(env, protector, mid, (jint)fd);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        (*env)->DeleteLocalRef(env, cls);
        return 0;
    }
    (*env)->DeleteLocalRef(env, cls);
    return ok == JNI_TRUE ? 1 : 0;
}

static int connect_addr_timeout(
    JNIEnv *env,
    struct addrinfo *rp,
    int timeout_ms,
    int rcvbuf,
    int sndbuf,
    int mss,
    jboolean keepalive,
    jboolean nodelay,
    jobject protector
) {
    int fd = socket(rp->ai_family, SOCK_STREAM | SOCK_CLOEXEC, rp->ai_protocol);
    if (fd < 0) {
        set_err("socket() failed", errno);
        return -1;
    }

    if (protector && !invoke_protect(env, protector, fd)) {
        set_err("VpnService.protect(fd) returned false", 0);
        close(fd);
        return -1;
    }

    int zero = 0;
    int one = 1;
    setsockopt(fd, SOL_SOCKET, SO_OOBINLINE, &zero, sizeof(zero));
    if (nodelay) setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));
    if (keepalive) setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, &one, sizeof(one));
    if (rcvbuf > 0) setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &rcvbuf, sizeof(rcvbuf));
    if (sndbuf > 0) setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &sndbuf, sizeof(sndbuf));
#ifdef TCP_MAXSEG
    if (mss >= 536 && mss <= 1460) {
        setsockopt(fd, IPPROTO_TCP, TCP_MAXSEG, &mss, sizeof(mss));
    }
#endif

    int flags = fcntl(fd, F_GETFL, 0);
    if (flags < 0 || fcntl(fd, F_SETFL, flags | O_NONBLOCK) < 0) {
        set_err("fcntl(O_NONBLOCK) failed", errno);
        close(fd);
        return -1;
    }

    int rc = connect(fd, rp->ai_addr, rp->ai_addrlen);
    if (rc < 0 && errno != EINPROGRESS) {
        set_err("connect() immediate failure", errno);
        close(fd);
        return -1;
    }

    if (rc < 0) {
        struct pollfd pfd;
        pfd.fd = fd;
        pfd.events = POLLOUT;
        pfd.revents = 0;
        int prc;
        do {
            prc = poll(&pfd, 1, timeout_ms > 0 ? timeout_ms : 7000);
        } while (prc < 0 && errno == EINTR);

        if (prc == 0) {
            set_err("connect() timed out", ETIMEDOUT);
            close(fd);
            return -1;
        }
        if (prc < 0) {
            set_err("poll() failed during connect", errno);
            close(fd);
            return -1;
        }
        int so_err = 0;
        socklen_t len = sizeof(so_err);
        if (getsockopt(fd, SOL_SOCKET, SO_ERROR, &so_err, &len) < 0 || so_err != 0) {
            set_err("connect() async error", so_err ? so_err : errno);
            close(fd);
            return -1;
        }
    }

    /* Restore blocking mode for deterministic relay I/O */
    fcntl(fd, F_SETFL, flags & ~O_NONBLOCK);
#ifdef TCP_MAXSEG
    if (mss >= 536 && mss <= 1460) {
        setsockopt(fd, IPPROTO_TCP, TCP_MAXSEG, &mss, sizeof(mss));
    }
#endif
    tls_last_err[0] = '\0';
    return fd;
}

JNIEXPORT jint JNICALL NL(nativeConnect)(
    JNIEnv *env,
    jclass cls,
    jstring jhost,
    jint port,
    jint timeoutMs,
    jint rcvBuf,
    jint sndBuf,
    jint mss,
    jboolean keepAlive,
    jboolean noDelay,
    jobject protector
) {
    if (!jhost || port < 1 || port > 65535) {
        set_err("invalid host or port", EINVAL);
        return -1;
    }
    const char *host = (*env)->GetStringUTFChars(env, jhost, NULL);
    if (!host) {
        set_err("GetStringUTFChars failed", ENOMEM);
        return -1;
    }

    char port_str[16];
    snprintf(port_str, sizeof(port_str), "%d", (int)port);

    struct addrinfo hints;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;

    struct addrinfo *res = NULL;
    int gai = getaddrinfo(host, port_str, &hints, &res);
    (*env)->ReleaseStringUTFChars(env, jhost, host);
    if (gai != 0 || !res) {
        snprintf(tls_last_err, sizeof(tls_last_err), "getaddrinfo failed: %s", gai_strerror(gai));
        return -1;
    }

    int fd = -1;
    /* Try IPv4 first, then IPv6 */
    for (int pass = 0; pass < 2 && fd < 0; pass++) {
        int want_family = (pass == 0) ? AF_INET : AF_INET6;
        for (struct addrinfo *rp = res; rp != NULL; rp = rp->ai_next) {
            if (rp->ai_family != want_family) continue;
            fd = connect_addr_timeout(env, rp, timeoutMs, rcvBuf, sndBuf, mss, keepAlive, noDelay, protector);
            if (fd >= 0) break;
        }
    }

    freeaddrinfo(res);
    return (jint)fd;
}

JNIEXPORT jint JNICALL NL(nativeSendAll)(
    JNIEnv *env,
    jclass cls,
    jint fd,
    jbyteArray data,
    jint offset,
    jint length
) {
    if (fd < 0 || !data || offset < 0 || length < 0) return -EINVAL;
    if (length == 0) return 0;
    jsize arr_len = (*env)->GetArrayLength(env, data);
    if (offset + length > arr_len) return -EINVAL;

    jbyte *buf = (*env)->GetByteArrayElements(env, data, NULL);
    if (!buf) return -ENOMEM;

    int total = 0;
    int err = 0;
    while (total < length) {
        ssize_t n = send(fd, buf + offset + total, (size_t)(length - total), MSG_NOSIGNAL);
        if (n < 0) {
            if (errno == EINTR) continue;
            err = errno;
            set_err("send() failed", err);
            break;
        }
        if (n == 0) {
            err = EPIPE;
            set_err("send() returned 0", err);
            break;
        }
        total += (int)n;
    }

    (*env)->ReleaseByteArrayElements(env, data, buf, JNI_ABORT);
    return err != 0 ? -err : total;
}

JNIEXPORT jint JNICALL NL(nativeSendOobByte)(
    JNIEnv *env,
    jclass cls,
    jint fd,
    jint oobByte
) {
    if (fd < 0) return -EINVAL;
    unsigned char b = (unsigned char)(oobByte & 0xFF);
    ssize_t n;
    do {
        n = send(fd, &b, 1, MSG_OOB | MSG_NOSIGNAL);
    } while (n < 0 && errno == EINTR);
    if (n < 0) {
        int err = errno;
        set_err("send(MSG_OOB) failed", err);
        return -err;
    }
    return (jint)n;
}

JNIEXPORT jint JNICALL NL(nativeRecv)(
    JNIEnv *env,
    jclass cls,
    jint fd,
    jbyteArray buf,
    jint offset,
    jint length
) {
    if (fd < 0 || !buf || offset < 0 || length <= 0) return -EINVAL;
    jsize arr_len = (*env)->GetArrayLength(env, buf);
    if (offset + length > arr_len) return -EINVAL;

    jbyte *raw = (*env)->GetByteArrayElements(env, buf, NULL);
    if (!raw) return -ENOMEM;

    ssize_t n;
    do {
        n = recv(fd, raw + offset, (size_t)length, 0);
    } while (n < 0 && errno == EINTR);

    int err = (n < 0) ? errno : 0;
    (*env)->ReleaseByteArrayElements(env, buf, raw, n > 0 ? 0 : JNI_ABORT);
    if (n < 0) {
        set_err("recv() failed", err);
        return -err;
    }
    return (jint)n;
}

JNIEXPORT jboolean JNICALL NL(nativeSetSndBuf)(JNIEnv *env, jclass cls, jint fd, jint bytes) {
    if (fd < 0 || bytes <= 0) return JNI_FALSE;
    int val = (int)bytes;
    return setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &val, sizeof(val)) == 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL NL(nativeSetMss)(JNIEnv *env, jclass cls, jint fd, jint mss) {
#ifdef TCP_MAXSEG
    if (fd < 0 || mss < 536 || mss > 1460) return JNI_FALSE;
    int val = (int)mss;
    return setsockopt(fd, IPPROTO_TCP, TCP_MAXSEG, &val, sizeof(val)) == 0 ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jboolean JNICALL NL(nativeSetTimeouts)(JNIEnv *env, jclass cls, jint fd, jint rcvMs, jint sndMs) {
    if (fd < 0) return JNI_FALSE;
    struct timeval tv;
    int ok = 1;
    if (rcvMs >= 0) {
        tv.tv_sec = rcvMs / 1000;
        tv.tv_usec = (rcvMs % 1000) * 1000;
        if (setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv)) != 0) ok = 0;
    }
    if (sndMs >= 0) {
        tv.tv_sec = sndMs / 1000;
        tv.tv_usec = (sndMs % 1000) * 1000;
        if (setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv)) != 0) ok = 0;
    }
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL NL(nativeShutdown)(JNIEnv *env, jclass cls, jint fd, jint how) {
    if (fd >= 0) shutdown(fd, how);
}

JNIEXPORT void JNICALL NL(nativeClose)(JNIEnv *env, jclass cls, jint fd) {
    if (fd >= 0) close(fd);
}

JNIEXPORT jstring JNICALL NL(nativeLastError)(JNIEnv *env, jclass cls) {
    return (*env)->NewStringUTF(env, tls_last_err);
}

JNIEXPORT jstring JNICALL NL(nativeVersion)(JNIEnv *env, jclass cls) {
    return (*env)->NewStringUTF(env, "Alan-RIP-Dpi Native JNI 1.8.0 (DrAlanK/Alan-RIP-Dpi-Android)");
}
