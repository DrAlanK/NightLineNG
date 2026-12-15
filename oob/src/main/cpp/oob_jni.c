/*
 * NightLineNG Native OOB Key Route Library (JNI)
 * Exact POSIX implementation of TTL=1 + MSG_OOB ClientHello desync for WARP/MASQUE key fetch.
 * Credit: UAC-SNI-Spoofer-Android (https://github.com/Floxu1/UAC-SNI-Spoofer-Android)
 */

#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/types.h>
#include <unistd.h>
#include <arpa/inet.h>

#define NL(fn) Java_com_nightline_ng_oob_OobNative_##fn

static __thread char tls_err[256] = {0};

static void set_err(const char *msg, int errnum) {
    if (errnum != 0) {
        snprintf(tls_err, sizeof(tls_err), "%s (errno=%d: %s)", msg, errnum, strerror(errnum));
    } else {
        snprintf(tls_err, sizeof(tls_err), "%s", msg);
    }
}

JNIEXPORT jint JNICALL NL(nativeConnectIp)(
    JNIEnv *env,
    jclass cls,
    jstring jip,
    jint port,
    jint timeoutMs
) {
    if (!jip || port < 1 || port > 65535) {
        set_err("invalid IP or port", EINVAL);
        return -1;
    }
    const char *ip = (*env)->GetStringUTFChars(env, jip, NULL);
    if (!ip) {
        set_err("GetStringUTFChars failed", ENOMEM);
        return -1;
    }

    struct sockaddr_storage ss;
    memset(&ss, 0, sizeof(ss));
    socklen_t slen = 0;
    int family = AF_UNSPEC;

    if (strchr(ip, ':') != NULL) {
        struct sockaddr_in6 *s6 = (struct sockaddr_in6 *)&ss;
        s6->sin6_family = AF_INET6;
        s6->sin6_port = htons((uint16_t)port);
        if (inet_pton(AF_INET6, ip, &s6->sin6_addr) == 1) {
            family = AF_INET6;
            slen = sizeof(*s6);
        }
    } else {
        struct sockaddr_in *s4 = (struct sockaddr_in *)&ss;
        s4->sin_family = AF_INET;
        s4->sin_port = htons((uint16_t)port);
        if (inet_pton(AF_INET, ip, &s4->sin_addr) == 1) {
            family = AF_INET;
            slen = sizeof(*s4);
        }
    }
    (*env)->ReleaseStringUTFChars(env, jip, ip);

    if (family == AF_UNSPEC) {
        set_err("not a valid IPv4/IPv6 literal", EINVAL);
        return -1;
    }

    int fd = socket(family, SOCK_STREAM | SOCK_CLOEXEC, IPPROTO_TCP);
    if (fd < 0) {
        set_err("socket() failed", errno);
        return -1;
    }

    int zero = 0;
    int one = 1;
    /* Parity with oob.rs: OOB not inlined, Nagle off */
    setsockopt(fd, SOL_SOCKET, SO_OOBINLINE, &zero, sizeof(zero));
    setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));

    int flags = fcntl(fd, F_GETFL, 0);
    if (flags < 0 || fcntl(fd, F_SETFL, flags | O_NONBLOCK) < 0) {
        set_err("fcntl(O_NONBLOCK) failed", errno);
        close(fd);
        return -1;
    }

    int rc = connect(fd, (struct sockaddr *)&ss, slen);
    if (rc < 0 && errno != EINPROGRESS) {
        set_err("connect() failed", errno);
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
            prc = poll(&pfd, 1, timeoutMs > 0 ? timeoutMs : 8000);
        } while (prc < 0 && errno == EINTR);
        if (prc == 0) {
            set_err("connect() timed out", ETIMEDOUT);
            close(fd);
            return -1;
        }
        if (prc < 0) {
            set_err("poll() error", errno);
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

    fcntl(fd, F_SETFL, flags & ~O_NONBLOCK);
    struct timeval tv;
    int to = timeoutMs > 0 ? timeoutMs : 8000;
    tv.tv_sec = to / 1000;
    tv.tv_usec = (to % 1000) * 1000;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    tls_err[0] = '\0';
    return (jint)fd;
}

JNIEXPORT jint JNICALL NL(nativeGetTtl)(JNIEnv *env, jclass cls, jint fd, jboolean isIpv6) {
    if (fd < 0) return -1;
    int val = -1;
    socklen_t len = sizeof(val);
    int rc;
    if (isIpv6) {
        rc = getsockopt(fd, IPPROTO_IPV6, IPV6_UNICAST_HOPS, &val, &len);
    } else {
        rc = getsockopt(fd, IPPROTO_IP, IP_TTL, &val, &len);
    }
    if (rc != 0 || val <= 0 || val >= 256) return 64;
    return (jint)val;
}

JNIEXPORT jboolean JNICALL NL(nativeSetTtl)(JNIEnv *env, jclass cls, jint fd, jboolean isIpv6, jint ttl) {
    if (fd < 0 || ttl < 1 || ttl > 255) return JNI_FALSE;
    int val = (int)ttl;
    if (isIpv6) {
        int rc = setsockopt(fd, IPPROTO_IPV6, IPV6_UNICAST_HOPS, &val, sizeof(val));
        /* Dual-stack harmless attempt, matching oob.rs set_ttl */
        setsockopt(fd, IPPROTO_IP, IP_TTL, &val, sizeof(val));
        if (rc != 0) {
            set_err("setsockopt(IPV6_UNICAST_HOPS) failed", errno);
            return JNI_FALSE;
        }
        return JNI_TRUE;
    } else {
        if (setsockopt(fd, IPPROTO_IP, IP_TTL, &val, sizeof(val)) != 0) {
            set_err("setsockopt(IP_TTL) failed", errno);
            return JNI_FALSE;
        }
        return JNI_TRUE;
    }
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
            set_err("oob send() failed", err);
            break;
        }
        if (n == 0) {
            err = EPIPE;
            set_err("oob send() returned 0", err);
            break;
        }
        total += (int)n;
    }
    (*env)->ReleaseByteArrayElements(env, data, buf, JNI_ABORT);
    return err != 0 ? -err : total;
}

JNIEXPORT jint JNICALL NL(nativeSendOob)(
    JNIEnv *env,
    jclass cls,
    jint fd,
    jbyteArray data,
    jint offset
) {
    if (fd < 0 || !data || offset < 0) return -EINVAL;
    jsize arr_len = (*env)->GetArrayLength(env, data);
    if (offset >= arr_len) return -EINVAL;
    jbyte b = 0;
    (*env)->GetByteArrayRegion(env, data, offset, 1, &b);
    ssize_t n;
    do {
        n = send(fd, &b, 1, MSG_OOB | MSG_NOSIGNAL);
    } while (n < 0 && errno == EINTR);
    if (n < 0) {
        int err = errno;
        set_err("oob send(MSG_OOB) failed", err);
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
        set_err("oob recv() failed", err);
        return -err;
    }
    return (jint)n;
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

JNIEXPORT void JNICALL NL(nativeClose)(JNIEnv *env, jclass cls, jint fd) {
    if (fd >= 0) {
        shutdown(fd, SHUT_RDWR);
        close(fd);
    }
}

JNIEXPORT jstring JNICALL NL(nativeLastError)(JNIEnv *env, jclass cls) {
    return (*env)->NewStringUTF(env, tls_err);
}

JNIEXPORT jstring JNICALL NL(nativeVersion)(JNIEnv *env, jclass cls) {
    return (*env)->NewStringUTF(env, "NightLineNG OOB JNI 1.0 (UAC-SNI-Spoofer-Android)");
}
