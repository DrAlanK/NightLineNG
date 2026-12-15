> این سند پیش از نسخهٔ ۱٫۱٫۰ نوشته شده است. برای وضعیت فعلی و تغییرات سایفون، [راهنمای ۱٫۱٫۰](BUILD-1.1.0-fa.md) را ببینید.

# Tunnel and log research — NightLineNG section 1 (2026-12-13)

Scope: the 1.0.0 device report (proxy-only Xray on 127.0.0.1:10808 showed
connected; tunnel mode crashed on connect; the log must be exact and must
not be lost), the whole tunnel path, and persistent logging. No device log
was available, so every cause below is proven or bounded from source, and
nothing here claims a phone test. Local compile/test was forbidden by the
user; GitHub Actions builds.

## The root cause that is certain

hev's `src/hev-jni.c` at the pinned SHA registers its natives in
`JNI_OnLoad` against `hev/htproxy/TProxyService` (PKGNAME/CLSNAME defaults;
our CI passes no `-DPKGNAME`) with signatures
`TProxyStartService (Ljava/lang/String;I)Z`, `TProxyStopService ()Z`,
`TProxyIsRunning ()Z`, `TProxyGetStats ()[J`. 1.0.0's
`network/vpn/src/main/java/hev/htproxy/TProxyService.java` declared start
and stop `void` and had no `TProxyIsRunning`. `RegisterNatives` therefore
cannot find the methods, `JNI_OnLoad` returns `JNI_ERR`, and
`System.loadLibrary("hev-socks5-tunnel")` fails on **every** hev tunnel
start. Proxy-only never touches the class, which is exactly the reported
split. Whether a given ART build turns that load failure into a process
abort or a throwable our old `runCatching` caught (after which the service
stopped itself over a TUN that had just been established) cannot be proven
without logcat; that the tunnel could never come up can. Fixed by declaring
the upstream four signatures, checking Start's boolean, and checking
`TProxyIsRunning()` after a moment (the config is parsed on hev's thread).

## Complete reference inventory

From `NightLineNG-Blueprint.md` (integrated source table),
`docs/IMPLEMENTATION_CHECKLIST.md` and `THIRD_PARTY_NOTICES.md`, plus
NekoBox, which this section was asked to read. "Read here" means direct
file reading at the stated commit in this section; the rest belong to other
sections and are listed so nothing is silently dropped.

| Reference | Commit | This section |
|---|---|---|
| 2dust/v2rayNG | `acffdd53f168905607303ba848f05f56648f1307` | read here |
| patterniha/PattNG | `d1af7d8f54b195a58f44ae74883759d5731b9f2d` | read here |
| MatsuriDayo/NekoBoxForAndroid | `5768494d8ae3c74a057bb6d46c0f8dc071b0d821` (HEAD when read; not in the Blueprint) | read here |
| heiher/hev-socks5-tunnel | `74a76b9eca60f34b72f333f8664d353a0c9adf20` | read here |
| xjasonlyu/tun2socks | `a28d36d0bc2f90e5c93dfb9b580354d28be9c8b1` | read here |
| XTLS/Xray-core | `ea4ba94dc7e678920fbd9ead8ce0b0194ff7a4e2` | read here (service/core path) |
| SagerNet/sing-box | `c56f922c48ebbc336ccc53acbc7ed8f1a71f24b3` | read here (service/core path) |
| amnezia-vpn/amneziawg-go | `1015ffbe5c7c17b1911521bdd9c8f63b8bfc5c11` | read here (TUN path) |
| amnezia-vpn/amneziawg-android | `ff15093bf3856fea0947923474870b86efb682f0` | read here (TUN path) |
| DrAlanK/Alan-RIP-Dpi-Android | `18bfc53ab80eb6d1596848912344d131f3b0de72` | other section; Blueprint: socket TCP bridge, no real TUN/IPv6, so no tunnel pattern taken |
| CluvexStudio/ZedSecure | `aa807789b97df992de10db51d4132ec2973dae6b` | other section (generators/tests) |
| QW-AI-Code/Aether | `e8f06f243df0e93a8ef0b8720eaf0a696898c558` | other section; here it is only a child-process core behind the same SOCKS contract. Its possible internal Psiphon component is `docs/research-psiphon.md`'s open gate, not solved here |
| immaghzbad/AetherST | `fcf57f7bee1e17b1e342cf5712e08c3587c84f7c` | deliberately not used: proprietary, binary-only engine |
| Diniboy1123/usque | `6aa03fc97d12848dce34eedbd187fb1077b5d1ea` | other section; Blueprint: `nativetun` unsupported on Android, so SOCKS behind our TUN only |
| Chocolate4U/Iran-v2ray-rules, Iran-sing-box-rules | `676695ea…`, `33fa2596…` | other section (routing data) |
| Psiphon-Labs/psiphon-tunnel-core + Android library | `3130abc71c690a93bbce1529940fd4824694c170` | removed: `docs/research-psiphon.md` — no public authorised path without a user config or others' embedded data. This section deleted its tunnel/log dependency and did no adapter work |
| shirokhorshid android + core fork | `2c719306…`, `520f37c9…` | deliberately not read or used here: no fork data, config, keys or CDN/fronting |
| guardianproject/tor-android | AAR 0.4.9.17, README `8a79302e…` | other section; here only the existing Tor/mapdns contract was preserved |
| youdidking/NightLine, JourneyApps/zxing, DB-IP, fonts | see notices | panel/QR/data/fonts, no tunnel surface |

## File by file: read / taken / deliberately not taken

### heiher/hev-socks5-tunnel `74a76b9e…`
Read: `src/hev-jni.c`, `android/hev/htproxy/TProxyService.java`,
`src/hev-main.c`, `src/hev-socks5-tunnel.c` (fd ownership),
`src/hev-config.c` (keys and `hev_config_reset` defaults),
`src/hev-config-const.h`, `conf/main.yml`, `src/misc/hev-logger.c`,
`Android.mk`, `Application.mk`.
Taken: the exact four JNI signatures; Start=true only means the worker
thread exists, so IsRunning is checked after 350 ms and in the watchdog;
an external fd is the caller's ("The fd belongs to the caller"), so the
service closes the ParcelFileDescriptor after Stop, never twice; Stop
quits and joins, so it runs off the main thread; upstream defaults for
stack/buffers/timeouts instead of our numbers (1.0.0's legacy
`read-write-timeout: 60000` also cut TCP to 60 s); `misc.log-file` so hev's
own warnings are imported into the one app log; mapdns keys verbatim for
Tor. Not taken: standalone executable/root mode, post-up scripts, offload
tuning, socket mark — no root, and the defaults are the tested path.

### 2dust/v2rayNG `acffdd53…` (hev submodule `75dbc1e9…`)
Read: `service/CoreVpnService.kt`, `service/TProxyService.kt`,
`service/CoreProxyOnlyService.kt`, `handler/NotificationManager.kt`
(foreground calls), `util/LogUtil.kt`, `enums/VpnInterfaceAddressConfig.kt`,
`AndroidManifest.xml` (services), `compile-hevtun.sh`.
Taken: the four boolean/long[] natives (theirs in `com.v2ray.ang.service`
because they build with `-DPKGNAME=com/v2ray/ang/service`; ours must stay
`hev.htproxy`); minimal hev YAML; TUN addresses 10.10.14.1/30 and
fc00::10:10:14:1/126 (their option 1, already ours); consent checked in
the service (`VpnService.prepare`); foreground notification first in
`onStartCommand`; sticky on success, not-sticky plus stopSelf on failed
setup; per-app self-exclusion; stop order bridge → core → interface;
proxy-only as a mode with no TUN and no consent.
Not taken: TUN-first order (their Xray is in-process via gomobile and can
be handed the fd; our core is a child process, so the listener is verified
before a TUN can blackhole the device); `specialUse` FGS (see NekoBox);
`:daemon` process split (our state, log and UI are one process by design;
a split would need IPC for state and logs); `establish()!!` with the
Builder outside the try (PattNG fixed exactly that); logcat-only logging;
root/iptables mode; HTTP proxy append and LAN sharing (not this section).

### patterniha/PattNG `d1af7d8f…` (hev submodule = our pin `74a76b9e…`)
Read: `service/CoreVpnService.kt` and `service/TProxyService.kt` in full
diff against v2rayNG, `contracts/Tun2SocksControl.kt` references,
manifest FGS lines.
Taken: hev start returns a boolean and a dead bridge ends the start
(`failTun2Socks`) instead of "connected over a tunnel nothing reads";
IsRunning looked at once at the end of start; the whole Builder inside the
guard, not only `establish()`; IPv6 establish failure falls back once to
IPv4 (`establishFallingBackToIpv4`); DNS servers Android refuses are
skipped, and an IPv6 DNS server is left out of an IPv4 tunnel because
`addDnsServer` allows the family and IPv6 would go around the VPN;
onDestroy tears down what would outlive the service.
Not taken: minSdk 29 assumptions (we are 24; `setMetered` stays guarded),
their Aether/Psiphon profile machinery (see the Psiphon decision), code
itself (GPL; patterns reimplemented).

### MatsuriDayo/NekoBoxForAndroid `5768494d…`
Read: `bg/VpnService.kt`, `bg/BaseService.kt` (start/stop/network),
`bg/ServiceNotification.kt`, `utils/DefaultNetworkListener.kt`,
`utils/CrashHandler.kt`, `ktx/Logs.kt`, `moe/matsuri/nb4a/NativeInterface.kt`
(protect), manifest services/permissions.
Taken: `systemExempted` FGS with `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` and
the typed `startForeground` on API 34+, guarded so a refusal is reported
(theirs toasts; ours is the session error plus persistent log);
`establish()` null is a named failure, not a crash; a crash handler that
records thread and stack before the process dies; stop cancels the
connecting job first, then cleans up; revoke stops the runner.
Not taken: in-process sing-box (libbox) with the TUN fd and
`autoDetectInterfaceControl → protect(fd)`, and the
DefaultNetworkListener/`setUnderlyingNetworks` machinery — both exist
because their core is in-process and inside the tunnel's routing. Our
cores are child processes with our UID, and our package is outside the TUN
in every per-app mode, so they dial the default network directly before
and after a network change; a callback would be cosmetic state that can
itself go wrong. Also not taken: ProcessPhoenix rebirth after a crash
(we record and let the system kill us; the next start shows why), wake
lock, `:bg` process, settings dump in crash reports (secrets).

### xjasonlyu/tun2socks `a28d36d0…`
Read: `engine/engine.go`, `engine/key.go`, `engine/parse.go`,
`core/device/fdbased/{fd.go,fd_unix.go,open_linux.go}`.
Taken: `engine.Start() error` / `Stop() error`. 1.0.0 called
`StartOrFatal`, which is `log.Fatalf` — os.Exit — on any start error, and
the UI even warned the app could close. At the same SHA StartOrFatal is
three lines around Start, so the bridge now reports the error, recovers
panics, exposes isRunning/lastError, and stops a half-opened device on
failure. The fd device closes the fd it was given, so the bridge keeps
duplicating and Kotlin owns the original.
Not taken: restAPI, interface binding, TUN pre/post-up commands, multicast
— a VpnService fd needs none of them, and commands from a config are an
attack surface. Still optional, never default: no Android CI upstream.

### XTLS/Xray-core `ea4ba94d…` and SagerNet/sing-box `c56f922c…`
Read: Xray `main/main.go`, `main/run.go`; sing-box `cmd/sing-box/cmd_run.go`,
libbox inventory.
Taken/verified: `run -c <file>` is the real CLI for both; a config error
exits (Xray 23) instead of listening, so listener verification plus the
core's own logged lines and exit code are the honest start contract;
SIGTERM (Android `Process.destroy()`) is a clean shutdown for both
(`signal.Notify(..., SIGTERM)`), which is what stop and onDestroy rely on.
Not taken: Xray's own TUN inbound and sing-box libbox/TUN in-process —
one TUN and one bridge for every core is the architecture; per-core TUNs
would multiply exactly the surface that just broke. SIGHUP reload: our
sessions restart the core, they do not mutate a running config.

### amnezia-vpn/amneziawg-go `1015ffbe…` and amneziawg-android `ff15093b…`
Read: go `tun/tun_linux.go` (CreateUnmonitoredTUNFromFD),
`device/device.go` (Up/Close) locations against our bridge's cited
symbols; android `tunnel/.../backend/GoBackend.java` in full for the
Builder, turnOn, protect, stop and onDestroy.
Taken: consent check before the TUN; endpoint resolved before establish;
blocking TUN; `detachFd()` ownership transfer; protect(v4/v6) after
turnOn; split-tunnel `allowFamily` when there is no default route
(without it Android blocks unrouted families instead of letting them
bypass — 1.0.0 missed this); turnOff in onDestroy. Our bridge also
recovers panics now, with cleanup by ownership stage.
Not taken: UAPI unix socket (already refused in the bridge: it can read
keys back and its default directory is unwritable unrooted), their
service-as-future shape, excluded/included app lists from the .conf (our
per-app settings are the one contract), DNS search domains (not in our
profile model).

## Other 1.0.0 defects found in this surface, all fixed

1. Uncaught paths in a SupervisorJob launch (Android: process death):
   Builder calls outside any guard, hev config `writeText`, engine
   start/stop exceptions, `systemStartIntent()` and `startForeground` on
   the main thread, traffic sampler, watchdog restart. Now one guarded
   session job; expected refusals and unexpected throwables (with stack)
   both become the session error.
2. Races: async engine stop racing a new start; stop during connect;
   watchdog restarting a core while a stop cleaned up; a stale failure
   calling stopSelf over a newer start. Now a session mutex plus a
   generation per request; stops/new starts cancel connect, watchdog and
   sampler first.
3. Dead bridge read as connected (hev thread death, tun2socks flag);
   watchdog now ends the session. Core death restart stays bounded (5).
4. `StartOrFatal`/`StopOrFatal` could exit the app (above).
5. IPv6 DNS on an IPv4 tunnel leaked the family; IPv6 fallback only
   triggered on null, not on a Builder/establish throw; per-app problems
   were indistinguishable from establish failure.
6. Unknown operating mode / bridge / per-app mode silently became
   VPN/hev/OFF; out-of-range SOCKS port reached the cores; MTU was clamped
   silently. All refused or logged now.
7. Proxy-only was START_STICKY, so a sticky restart rebuilt it as a system
   start and refused it; VPN and proxy-only shared one CONNECTED with no
   mode anywhere. `sessionMode` plus mode in every stage line,
   notification and tile.
8. onDestroy cancelled the scope with core processes still running and an
   async stop that would never run. Synchronous best-effort teardown now.
9. Core config files (possibly an account secret) could survive a
   cancelled stop; stop is NonCancellable. Core exit codes were not logged.
10. AmneziaWG: no blocking TUN, no split-tunnel allowFamily, establish
    error swallowed to null, a linkage Error would leak the detached fd,
    Go panics killed the app.
11. Tile stop could throw on a background-start refusal; boot receiver and
    subscription worker could throw; SessionLauncher encoding could throw
    into a click handler.
12. `java.util.Base64` (API 26+) was in AmneziaWgUapi/ConfigCompiler, not
    this section's files; the engines section has since replaced it with a
    shared codec. No Base64 remains in this section's path.

## Persistent log contract

`LogBus` keeps `entries`/`log`/`clear`/`redact` and adds `init(context)`,
called early by the UI and by the VPN service, tile, boot receiver and
subscription worker themselves. App-private `filesDir/logs/nightline.log`
plus one rotated file, 1 MiB each, one escaped line per entry (full
timestamp, level, tag, message), read back on start, pre-init lines kept
and written out, redaction before memory and disk (URIs, URL tokens, JSON
and plain secrets, Authorization/Bearer, bare UUIDs) and again on read.
Each line is written and the file closed, so the stage line before a
native call survives a native crash. The uncaught-exception handler writes
thread and stack, then chains to the previous handler. Only explicit
`clear()` erases. Logging is guarded end to end and can degrade to memory,
never throw. Limits, stated plainly: a native SIGSEGV/SIGABRT or Go panic
below a recover cannot be caught from Kotlin — the staged session log is
the evidence; rotation discards the oldest file at the cap, which is a
size limit, not a silent clear.

## Migration warning (integration)

Deleting the Psiphon enums without a data migration breaks old installs:
`ignoreUnknownKeys` does not forgive an unknown enum value, so one stored
Psiphon profile can fail the whole `profiles.json` decode and quarantine
every profile. Before typed decode, drop profiles whose kind or
preferredEngine is Psiphon, clear a selected id and `chainProfileId`
references to them, and reject or count them in old backups. Details in
`docs/research-psiphon.md`. This section's files no longer reference the
enums, so they compile only together with that removal.

## CI checks this section could not add (build.yml is not its file)

- Assert the four signatures in `TProxyService.java` against
  `src/hev-jni.c` at the pinned SHA; the 1.0.0 defect was invisible to a
  build that only checked the .so exists.
- The tun2socks step greps `func StartOrFatal`/`StopOrFatal`; upstream
  still has them, so it passes, but the bridge contract is now
  `func Start() error` / `func Stop() error` and the grep should say so.
- Negative assert for the removed in-process core in the APK, per
  `docs/research-psiphon.md`, without printing embedded strings.
