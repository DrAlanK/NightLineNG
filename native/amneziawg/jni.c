/* NightLineNG JNI shim for bridge.go (same cgo package; `go build
 * -buildmode=c-shared` compiles this file too). jni.h comes from the NDK
 * sysroot of the CC chosen in CI. Class:
 * com.nightline.ng.network.vpn.AmneziaWgNative, @JvmStatic externals,
 * hence jclass. Keep the class name in proguard-rules.pro :
 * R8 renaming it breaks every symbol below. */

#include <jni.h>
#include <stdlib.h>
#include <unistd.h>

/* cgo's exported Go string: {const char *p; ptrdiff_t n}. `long` is
 * 64-bit on arm64-v8a and 32-bit on armeabi-v7a, matching ptrdiff_t on
 * both ABIs this app ships. This is the same declaration the pinned
 * amneziawg-android jni.c uses. */
struct go_string { const char *str; long n; };
extern int nightlineAwgTurnOn(struct go_string ifname, int tun_fd, struct go_string settings);
extern void nightlineAwgTurnOff(int handle);
extern int nightlineAwgGetSocketV4(int handle);
extern int nightlineAwgGetSocketV6(int handle);
extern char *nightlineAwgGetStats(int handle);
extern char *nightlineAwgLastError(void);
extern char *nightlineAwgVersion(void);

#define NL(fn) Java_com_nightline_ng_network_vpn_AmneziaWgNative_##fn

JNIEXPORT jint JNICALL NL(turnOn)(JNIEnv *env, jclass c, jstring ifname, jint tun_fd, jstring settings)
{
	(void)c;
	if (!ifname || !settings) {
		close(tun_fd); /* ownership: turnOn consumes the fd in all outcomes */
		return -1;
	}
	const char *ifname_str = (*env)->GetStringUTFChars(env, ifname, 0);
	const char *settings_str = (*env)->GetStringUTFChars(env, settings, 0);
	if (!ifname_str || !settings_str) {
		if (ifname_str) (*env)->ReleaseStringUTFChars(env, ifname, ifname_str);
		if (settings_str) (*env)->ReleaseStringUTFChars(env, settings, settings_str);
		close(tun_fd);
		return -1;
	}
	int ret = nightlineAwgTurnOn(
		(struct go_string){ .str = ifname_str, .n = (*env)->GetStringUTFLength(env, ifname) },
		tun_fd,
		(struct go_string){ .str = settings_str, .n = (*env)->GetStringUTFLength(env, settings) });
	(*env)->ReleaseStringUTFChars(env, ifname, ifname_str);
	(*env)->ReleaseStringUTFChars(env, settings, settings_str);
	return ret;
}

JNIEXPORT void JNICALL NL(turnOff)(JNIEnv *env, jclass c, jint handle)
{
	(void)env; (void)c;
	nightlineAwgTurnOff(handle);
}

JNIEXPORT jint JNICALL NL(socketV4)(JNIEnv *env, jclass c, jint handle)
{
	(void)env; (void)c;
	return nightlineAwgGetSocketV4(handle);
}

JNIEXPORT jint JNICALL NL(socketV6)(JNIEnv *env, jclass c, jint handle)
{
	(void)env; (void)c;
	return nightlineAwgGetSocketV6(handle);
}

static jstring take_cstring(JNIEnv *env, char *s)
{
	if (!s)
		return NULL;
	jstring ret = (*env)->NewStringUTF(env, s);
	free(s); /* C.CString in bridge.go */
	return ret;
}

JNIEXPORT jstring JNICALL NL(stats)(JNIEnv *env, jclass c, jint handle)
{
	(void)c;
	return take_cstring(env, nightlineAwgGetStats(handle));
}

JNIEXPORT jstring JNICALL NL(lastError)(JNIEnv *env, jclass c)
{
	(void)c;
	return take_cstring(env, nightlineAwgLastError());
}

JNIEXPORT jstring JNICALL NL(version)(JNIEnv *env, jclass c)
{
	(void)c;
	return take_cstring(env, nightlineAwgVersion());
}
