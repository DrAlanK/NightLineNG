# Third-party notices

NightLineNG's own code is GPL-3.0-or-later (see `LICENSE`, including why).
Everything below keeps its own licence. No core binary is in this repository:
CI builds or fetches each component and copies its licence text into
`app/src/main/assets/licenses/`; a missing licence text fails CI rather than
shipping silently. This file is an inventory, not a substitute for those
texts, and not legal advice.

## Bundled at CI time

| Component | Pin | Licence | How it ships |
|---|---|---|---|
| [Psiphon Tunnel Core](https://github.com/Psiphon-Labs/psiphon-tunnel-core/tree/v2.0.44) | Android library 2.0.44 | GPL-3.0 | Official AAR, Android ARM only. Network configuration supplied separately by the user. |
| [flag-icons](https://github.com/lipis/flag-icons/tree/v7.8.0) | 7.8.0 | MIT | Local WebP flags, credit and licence in assets/licenses/flag-icons-MIT.txt |
| Android NDK runtime | r28c ARM64 | LLVM runtime licences | libc++_shared.so with 16 KiB alignment. See bundled NDK NOTICE. |
| XTLS/Xray-core | `ea4ba94dc7e678920fbd9ead8ce0b0194ff7a4e2` | MPL-2.0 | separate executable |
| SagerNet/sing-box | `c56f922c48ebbc336ccc53acbc7ed8f1a71f24b3` | GPL-3.0-or-later + name/affiliation condition in its LICENSE | separate executable; NightLineNG is independent and not affiliated with SagerNet |
| Diniboy1123/usque | `6aa03fc97d12848dce34eedbd187fb1077b5d1ea` | MIT | separate executable |
| heiher/hev-socks5-tunnel | `74a76b9eca60f34b72f333f8664d353a0c9adf20` | MIT | JNI library |
| amnezia-vpn/amneziawg-go | `1015ffbe5c7c17b1911521bdd9c8f63b8bfc5c11` | MIT (Go deps incl. x/sys, x/crypto, x/net BSD-3-Clause; uber atomic MIT) | cgo/JNI bridge |
| youdidking/NightLine panel | `07b5cf84b20b956af79ea032a66b253c04d2d113`, 2.6.3, hash-checked | **non-commercial + attribution** | asset; its LICENSE, FONT_LICENSES.txt and THIRD_PARTY_NOTICES.txt ship beside it |
| Chocolate4U/Iran-v2ray-rules | latest release at CI time (not yet pinned) | GPL-3.0; upstream data sources keep their licences | geoip.dat, geosite.dat |
| Chocolate4U/Iran-sing-box-rules | rule-set branch at CI time (not yet pinned) | GPL-3.0; upstream data sources keep their licences | .srs rule-sets |
| guardianproject/tor-android + Tor | AAR `0.4.9.17` from Maven Central, SHA-1 checked; README at `8a79302e9b931e4545583d935dd71df1b0148941` | BSD-3-Clause; bundled libevent/OpenSSL/zlib/zstd notices still to complete before public distribution | only `libtor.so` extracted, not a Gradle dependency; direct Tor, no bridges |
| QW-AI-Code/Aether | `e8f06f243df0e93a8ef0b8720eaf0a696898c558` | **AGPL-3.0-or-later** + its THIRD_PARTY_NOTICES; not relicensed under NightLineNG's GPL | separate executable built by upstream's own script, API 26+; distributing it carries AGPL source obligations |
| xjasonlyu/tun2socks | `a28d36d0bc2f90e5c93dfb9b580354d28be9c8b1` | MIT | optional cgo/JNI bridge beside hev |
| [DrAlanK/Alan-RIP-Dpi-Android](https://github.com/DrAlanK/Alan-RIP-Dpi-Android) | `:Alan-Rip_Dpi` (`VEC-00..VEC-28`) | AGPL-3.0 + NOTICE | Native C/JNI library (`libalan_rip_dpi.so`) for V2Ray/Xray Anti-DPI only |
| [Floxu1/UAC-SNI-Spoofer-Android](https://github.com/Floxu1/UAC-SNI-Spoofer-Android) | `:oob` | Credit / Attribution | Native C/JNI library (`libnightline_oob.so`) for OOB WARP/MASQUE key retrieval |
| DB-IP IP to Country Lite | December 2026, published SHA-1 checked in CI | CC BY 4.0 — IP Geolocation by DB-IP (https://db-ip.com) | converted in CI to `assets/geoip/country.bin`, attribution in assets and Settings |
| Vazirmatn, JetBrains Mono, Rye, Cinzel Decorative | upstream at CI time | SIL OFL-1.1 | fonts, OFL text in assets |

The non-commercial panel is the one real conflict: the GPL code does not make
an APK containing the panel sellable. Free distribution with attribution is
what both licences allow; selling requires removing the panel or separate
permission.

## Library dependencies (Gradle)

Apache-2.0 unless noted: AndroidX core-ktx 1.15.0, lifecycle-runtime-ktx
2.8.7, activity-compose 1.9.3, Compose BOM 2024.11.00 (ui, ui-graphics,
foundation, animation, material3, material-icons-extended),
navigation-compose 2.8.4, work-runtime-ktx 2.10.0; Kotlin and
kotlinx-coroutines-android 1.9.0, kotlinx-serialization-json 1.7.3;
OkHttp 4.12.0 (Square); JourneyApps zxing-android-embedded 4.3.0 and ZXing
core. Their transitive dependencies are resolved by Gradle at CI time.

**Open gate, stated plainly:** there is no generated, complete transitive
inventory yet (Gradle and the Go cores' module trees), and a core's root
LICENSE does not by itself cover every transitive Go module. Before public
distribution, generate that inventory in CI (e.g. a Gradle licence report
plus `go list -m all` licence collection per core) and ship it; until then
this file must not be read as complete.

## Researched, not shipped

Read for design only; no code copied into the product: 2dust/v2rayNG
(GPL-3.0, `acffdd53f168905607303ba848f05f56648f1307`), patterniha/PattNG
(GPL-3.0, `d1af7d8f54b195a58f44ae74883759d5731b9f2d`),
DrAlanK/Alan-RIP-Dpi-Android (AGPL-3.0 + NOTICE conditions,
`18bfc53ab80eb6d1596848912344d131f3b0de72`), CluvexStudio/ZedSecure
(AGPL-3.0, `aa807789b97df992de10db51d4132ec2973dae6b`),
immaghzbad/AetherST (proprietary, `fcf57f7bee1e17b1e342cf5712e08c3587c84f7c`),
shirokhorshid and MatsuriDayo/NekoBoxForAndroid (GPL-3.0).
The Android library above is independent of the internal Aether module, which is not enabled.
The 1.1.0 preview reuses native components and rule data from the project's hash-checked
v1.0.0 ARM packages. See tools/prepare_android.py for the exact inputs.
