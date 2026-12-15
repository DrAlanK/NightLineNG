-keep class hev.htproxy.TProxyService { *; }
-keepattributes *Annotation*
-keep class com.nightline.ng.network.vpn.AmneziaWgNative { *; }
-keep class com.nightline.ng.network.vpn.Tun2SocksNative { *; }
# WorkManager instantiates workers by class name.
-keep class com.nightline.ng.SubscriptionUpdateWorker { *; }
-keep class com.nightline.ng.alanripdpi.AlanRipDpiNative { *; }
-keep interface com.nightline.ng.alanripdpi.SocketProtector { *; }
-keep class com.nightline.ng.oob.OobNative { *; }
