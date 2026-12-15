/* JNI shim for bridge.go. Class:
 * com.nightline.ng.network.vpn.Tun2SocksNative (keep it in proguard-rules.pro). */
#include <jni.h>
#include <stdlib.h>

extern int nightlineTun2SocksStart(int tun_fd, int mtu, int socks_port);
extern void nightlineTun2SocksStop(void);
extern int nightlineTun2SocksIsRunning(void);
extern char *nightlineTun2SocksLastError(void);
extern char *nightlineTun2SocksVersion(void);

#define NL(fn) Java_com_nightline_ng_network_vpn_Tun2SocksNative_##fn

JNIEXPORT jint JNICALL NL(start)(JNIEnv *env, jclass c, jint tun_fd, jint mtu, jint socks_port)
{
	(void)env; (void)c;
	return nightlineTun2SocksStart(tun_fd, mtu, socks_port);
}

JNIEXPORT void JNICALL NL(stop)(JNIEnv *env, jclass c)
{
	(void)env; (void)c;
	nightlineTun2SocksStop();
}

JNIEXPORT jboolean JNICALL NL(isRunning)(JNIEnv *env, jclass c)
{
	(void)env; (void)c;
	return nightlineTun2SocksIsRunning() ? JNI_TRUE : JNI_FALSE;
}

static jstring take_cstring(JNIEnv *env, char *s)
{
	if (!s)
		return NULL;
	jstring ret = (*env)->NewStringUTF(env, s);
	free(s); /* C.CString in bridge.go */
	return ret;
}

JNIEXPORT jstring JNICALL NL(lastError)(JNIEnv *env, jclass c)
{
	(void)c;
	return take_cstring(env, nightlineTun2SocksLastError());
}

JNIEXPORT jstring JNICALL NL(version)(JNIEnv *env, jclass c)
{
	(void)c;
	return take_cstring(env, nightlineTun2SocksVersion());
}
