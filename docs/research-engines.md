> این سند پیش از نسخهٔ ۱٫۱٫۰ نوشته شده است. برای وضعیت فعلی و تغییرات سایفون، [راهنمای ۱٫۱٫۰](BUILD-1.1.0-fa.md) را ببینید.

# تحقیق تنظیمات، هسته‌ها و حساب‌های NightLineNG

تاریخ: 2026-12-13. فقط سورس و مستندات عمومی و کد محلی پروژه خوانده شد؛ هیچ
بیلد، تست محلی یا تست گوشی در این بخش انجام نشد. هیچ کلید، توکن، کانفیگ
خصوصی یا دادهٔ تعبیه‌شدهٔ دیگران در این سند نیست.

## نقشهٔ مراجع: چه خوانده شد، چه گرفته شد، چه عمداً نیامد

| مرجع و commit | فایل‌های کلیدی | گرفته شد (مسیر UI تا هسته و خطا) | عمداً نیامد و چرا |
|---|---|---|---|
| `2dust/v2rayNG` `acffdd53f168905607303ba848f05f56648f1307` | `AppConfig.kt`، `core/CoreConfigManager.kt`، `core/CoreOutboundBuilder.kt`، `fmt/FmtBase.kt`، `fmt/WireguardFmt.kt`، `dto/V2rayConfig.kt`، `service/RealPingWorkerService.kt` | DNS تگ‌دار و hijack پورت 53 به `dns-out`، sniffing/routeOnly، fragment فقط TLS/REALITY و نه پشت dialerProxy، REALITY `1-3`، mux نه Vision/XHTTP، فیلدهای لینک `fm/extra/authority/ech/vcn/pcs/pqv`، mKCP مدرن `mkcp-legacy`، TCP HTTP header کامل، WS host، لینک `wireguard://` کاربر. خطا: کانفیگ نامعتبر پیام روشن، نه نود جعلی | AAR و API بومی آن (`measureOutboundDelay`) چون هستهٔ ما باینری جداست؛ root mode خارج دامنه |
| `MatsuriDayo/NekoBoxForAndroid` `5768494d8ae3c74a057bb6d46c0f8dc071b0d821` | `database/DataStore.kt` و مسیر تنظیمات DNS/MTU/IPv6 | تأیید قرارداد remote/direct DNS، MTU و حالت IPv6 به‌عنوان تنظیم واقعی هسته، نه دکمهٔ تزئینی | fake DNS و MTU پیش‌فرض 9000 آن؛ با TUN و پل فعلی ما اثبات نشده و پیش‌فرض امن ما نمی‌شود |
| `patterniha/PattNG` `d1af7d8f54b195a58f44ae74883759d5731b9f2d` | `core/CoreOutboundBuilder.kt`، `core/TlsSettingsCheck.kt`، `fmt/FmtBase.kt`، `dto/entities/ProfileItem.kt`، `core/AetherCore.kt` | `cs` فقط با fingerprint نوع `unsafe`، `vcn`، اولویت finalmask معتبر پروفایل | `dialMode` و فیلدهای فورک Xray آن به Xray رسمی پین‌شده فرستاده نمی‌شوند؛ دادهٔ داخلی موتورهای دیگر نمی‌آید |
| `DrAlanK/Alan-RIP-Dpi-Android` `18bfc53ab80eb6d1596848912344d131f3b0de72` | `core/FinalMaskFragmentEngine.kt`، `core/AlanDohEngine.kt`، `core/TunnelStreamVerifier.kt`، `core/UriConfigCodec.kt` | اعتبارسنجی کامل JSON finalmask، استخراج لینک از متن با اعتبارسنجی بعدی، جدا بودن verifier از ادعای اتصال، چک DoH کاربر با پاسخ واقعی DNS | پل DPI بومی، بردارهای تبلیغاتی و اسکنر گسترده؛ مجوز/اثربخشی و ضرورت اثبات نشده |
| `CluvexStudio/ZedSecure` `aa807789b97df992de10db51d4132ec2973dae6b` | `domain/config/SingBoxConfigs.kt`، `SingBoxConvert.kt`، `SingBoxJson.kt`، `XrayJsonBuilder.kt`، `SettingsBridge.kt` | sing-box: actionهای `sniff` و `hijack-dns` و `reject`، رد صریح ترنسپورت پشتیبانی‌نشده به‌جای حذف بی‌صدا، پل یکدست تنظیمات، نتیجهٔ تدریجی پینگ دسته‌ای | تبدیل‌های محدود یا حدسی پروتکل؛ قابلیت‌هایی که اسکیمای پین‌شده ندارد |
| `QW-AI-Code/Aether` `e8f06f243df0e93a8ef0b8720eaf0a696898c558` | `model/Profile.kt`، `custom/RealDelay.kt`، `ConfigPing.kt`، `core/LiveDataProof.kt`، `native/aether/aether/src/{cli,account,config,dns,prober,lib,psiphon}.rs` در سطح ساختار | Real Delay از خود تونل با نام دامنه، startup بیرون زمان، 204 دقیق، اندپوینت کاربر فقط پس از تست واقعی تونل، گزینه‌های تایپ‌شدهٔ موجود Aether | اسکن گستردهٔ بازه‌های دیگران. **هشدار اثبات‌شده از سورس پین‌شده:** `native/aether/aether/src/lib.rs` ماژول `psiphon` را بدون feature gate اعلام و در مسیر اجرا صدا می‌زند و `psiphon.rs` و اسکریپت ساخت جداگانهٔ آن در درخت هست؛ پس حذف صفحه و AAR رسمی، حذف مؤلفهٔ داخلی `libaether.so` را اثبات نمی‌کند و این بخش هیچ پرچم آن را فعال نمی‌کند |
| AetherST `fcf57f7bee1e17b1e342cf5712e08c3587c84f7c` | فقط سطح قابلیت در بلوپرینت | هیچ کد یا باینری گرفته نشد | اختصاصی/نامناسب برای باندل؛ race و اسکنر داخلی بازسازی نشد |
| `XTLS/Xray-core` `ea4ba94dc7e678920fbd9ead8ce0b0194ff7a4e2` | `infra/conf/{vless,transport_internet,transport_finalmask,freedom,common}.go` | VLESS تخت و `encryption` صریح، `settings.multiplex`، finalmask TCP/UDP، FragmentMask و NoiseMask، DNS module | `mux` قدیمی سطح outbound و fragment/noises قدیمی Freedom |
| `SagerNet/sing-box` `c56f922c48ebbc336ccc53acbc7ed8f1a71f24b3` و مستندات رسمی مهاجرت/DNS | `option/{route,tls,tun,wireguard,rule_set}.go` | DNS تایپ‌دار 1.12+ (`local` bootstrap، `udp` مستقیم، `https` با `detour` و `domain_resolver`)، `default_domain_resolver` رشته‌ای، strategy، reject/hijack/sniff، endpoint وایرگارد | outbound حذف‌شدهٔ `block`/`dns`، DNS قدیمی `address`، fragment/noise حدسی برای sing-box |
| `Diniboy1123/usque` `6aa03fc97d12848dce34eedbd187fb1077b5d1ea` | `cmd/{root,register,socks}.go`، `config/{config,endpoints}.go`، `api/cloudflare.go` | مسیر موجود MASQUE با رضایت صریح کاربر، فایل دقیق حساب، timeout، drain جدا، redaction، خطای کلید گمشده فقط با نام کلید، H2 نیازمند endpoint خودش | `nativetun` اندروید، ثبت‌نام تازهٔ غیررسمی و اسکن بازه |
| Psiphon رسمی `3130abc71c690a93bbce1529940fd4824694c170` و شیر و خورشید `2c719306c2340938cbafcb3dc59c8e03173bcf8c` / هستهٔ فورک `520f37c980df6909830ad541b42c305e648ed60d` | `docs/research-psiphon.md` مبنای تصمیم است | فقط migration امن پروفایل قدیمی: حذف پیش از decode تایپ‌شده، پاک‌کردن chain و selection، بقیهٔ پروفایل‌ها سالم | صفحه و AAR رسمی، کانفیگ/دادهٔ تعبیه‌شده، CDN fronting؛ مسیر عمومی مجاز بدون کانفیگ نیست |
| `amnezia-vpn/amneziawg-go` `1015ffbe5c7c17b1911521bdd9c8f63b8bfc5c11` و Amnezia در سطح قرارداد | سورس محلی هسته، `AmneziaWgUapi` و `AmneziaWgParams` ما | پارامتر دقیق INI، UAPI مستقیم TUN، رد proxy-only/زنجیره/قواعد سفارشی با پیام روشن، Base64 سازگار API 24 | فیلد جعلی Amnezia در sing-box، اسکریپت PostUp و multi-peer بی‌صدا |
| WireGuard رسمی اندروید (`git.zx2c4.com/wireguard-android`، ارجاع بلوپرینت `62910caae1566e7b07b8ce8e5750088bc7089029`) | قرارداد INI و کلید 32 بایتی | INI و لینک و فرم دستی کاربر، endpoint واقعی بدون مقدار اختراعی، MTU یکدست 576 تا 9000، DNS مدرن sing-box | حساب آماده یا کلید دیگران |
| `heiher/hev-socks5-tunnel` `74a76b9eca60f34b72f333f8664d353a0c9adf20` و `xjasonlyu/tun2socks` `a28d36d0bc2f90e5c93dfb9b580354d28be9c8b1` | بلوپرینت و قرارداد SOCKS محلی | پیامد backend: DNS پورت 53 باید به ماژول DNS هسته برسد، نه وابسته به UDP نود؛ سرویس VPN مالکیت بخش دیگر است | تغییر سرویس VPN در این بخش |
| `Chocolate4U/Iran-v2ray-rules` `676695ea3b4c95d5cf48a7c4e2e718bac5b8a099` و `Iran-sing-box-rules` `33fa2596e08bd20c47ecf276d21883cec36b1dfc` | README و `config.json` نمونه | block پیش از direct، geosite/geoip ایران و هر شش `.srs` امنیتی فقط اگر فایل واقعاً هست، fallback صادقانهٔ `.ir` | مرجع فایل غایب، دانلود بی‌چک‌سام؛ به‌روزرسانی دستی SHA-256 می‌خواهد |
| ابزار WARP `ViRb3/wgcf` `de6bba7147dc965a1b8e4de113a709750697ccea` و شرایط رسمی Cloudflare | README خود ابزار و https://www.cloudflare.com/application/terms/ (به‌روز 2024-10-18) | نتیجهٔ مستند پایین | ثبت‌نام خودکار WireGuard WARP و اسکن بازه |
| اپ‌های مشابه در بلوپرینت (کلاینت‌های Xray/sing-box و اسکنرها) | `parts/A` تا `F` تحقیق محلی | اصل مشترک: تست واقعی به‌جای حدس، سقف روشن، خطای جدا، تنظیم فقط با مصرف‌کنندهٔ هسته | پریست «بهترین ایران» بی‌مدرک، اسکن گسترده، trust-all در اتصال نهایی |
| نصب‌کنندهٔ محلی موجود در پروژه | فقط `data/installer/{CloudflarePanelInstaller,NightLineInitialState}.kt` محلی بازبینی شد؛ هیچ سایت یا مخزن بیرونی در این بخش واکشی نشد | قرارداد موجود: توکن فقط در حافظه و فقط به API رسمی، خطا با redaction، تلاش دوبارهٔ idempotent در کد فعلی؛ تغییری در این بخش لازم نشد | نشانی، جزئیات بیرونی، راز یا توکن در سند و گزارش نمی‌آید |

## WARP وایرگاردی: مدرک

README ابزار عمومی بررسی‌شده خودش را کلاینت **غیررسمی** و بدون وابستگی یا
مجوز رسمی Cloudflare می‌نامد. شرایط اپلیکیشن Cloudflare مجوز را به استفاده
از همان اپ محدود می‌کند و تغییر، decompile، reverse engineering و بار
نامتعارف بر شبکه را منع می‌کند. مسیر رسمی و مستند برای ثبت‌نام خودکار
WireGuard WARP در اپ ثالث پیدا نشد؛ پس دکمهٔ جعلی ساخته نشد. مسیرهای واقعی:
MASQUE موجود با رضایت صریح، Aether موجود، و WireGuard خود کاربر از INI،
لینک یا فرم دستی. صفحهٔ رسمی IPهای Cloudflare برای allowlist است، نه دعوت
به پروب بازه؛ اسکن گسترده پیاده نشد و تست اندپوینت فقط فهرست خود کاربر،
حداکثر 32، بدون CIDR/range است.

## قرارداد تنظیمات: هر فیلد کجا مصرف می‌شود

فیلدهای تازهٔ `AppSettings` و `RuntimeOptions`، همه با پیش‌فرض رفتار قبلی یا
امن و سازگار با ذخیرهٔ قدیمی:

- `enableSniffing`، `enableDnsHijack`، `bypassLan`، `blockAds`،
  `allowInsecure`، `fingerprintOverride`، `alpnOverride`: Xray و sing-box.
- `sniffingRouteOnly`، `domainStrategy`، `cipherSuites` (فقط `unsafe`)،
  `fragmentPackets`، `fragmentMaxSplit`، `noiseLength`، `noiseDelay`،
  `muxXudpMaxInnerConns`، `muxXudpProxyUdp443`، `enableUdp`،
  `tcpFastOpen`: Xray.
- `preferIpv6`: strategy دی‌ان‌اس sing-box، فقط وقتی IPv6 روشن است؛ Xray با
  IPv6 روشن `UseIP` می‌گیرد و فیلد تزئینی جدا برایش جعل نشد.
- موجود از قبل و اکنون واقعاً وصل: `customDns`/`dnsServer` در هر دو هسته،
  `mtu` در TUN و وایرگارد پروفایل، `enableIpv6`، قواعد سفارشی و پریست،
  fragment/noise/mux در Xray.

JSON خام کاربر byte-for-byte می‌ماند و تنظیمات اپ به آن تحمیل نمی‌شود.

## باگ‌های ریشه‌ای اصلاح‌شده

- Xray DNS بدون تگ و hijack بود؛ علت محتمل «proxy-only کار می‌کند، TUN
  اینترنت ندارد» وقتی نود UDP ندارد. اکنون ruleهای DNS اول‌اند، DoH خارجی
  از پروکسی، نام ایرانی در پریست ایران‌مستقیم با resolver کاربر و بدون
  fallback شفاف برای نام خارجی.
- sing-box اصلاً DNS نداشت و outbound حذف‌شدهٔ `block` می‌ساخت؛ اکنون DNS
  تایپ‌دار، sniff/hijack/reject و رد ترنسپورت ناشناخته دارد.
- VMess با regex کاما و brace را می‌برید؛ پارسر JSON واقعی scalar دارد.
- finalmask خراب کل کانفیگ را خراب می‌کرد؛ فقط یک object کامل پذیرفته است.
- پینگ حدود سه ثانیه: OkHttp روی SOCKS نام را محلی حل می‌کرد و timeoutها
  جدا بودند. Real Delay اکنون SOCKS5 دستی با ATYP دامنه، بدون DNS محلی، یک
  deadline کلی، SNI و بررسی نام میزبان TLS و 204 دقیق است. TCP همهٔ
  آدرس‌های حل‌شده را با IPv4 اول امتحان می‌کند و DNS بیرون عدد است.
- کشور سرور خودکار در پس‌زمینه پس از هر ذخیرهٔ پروفایل و هنگام انتخاب، با
  جدول آفلاین، chunk و اعمال فقط روی همان متن کانفیگ؛ hostname ناگزیر
  resolver سیستم را لمس می‌کند و کشور، کشور سرور است نه خروجی.
- `java.util.Base64` (API 26+) از همهٔ فایل‌های این بخش حذف و codec مشترک
  `NightLineBase64` جایگزین شد.
- قرارداد زنجیرهٔ store با manager یکی شد: Xray و sing-box URI، نه JSON خام
  و نه وایرگارد اصلی. اشتراک سقف بدنه و پاک‌سازی خطا دارد و در شکست نود سالم
  را نگه می‌دارد. آرایهٔ JSON کامل، `ssh://` و `wireguard://` اضافه شد؛
  Clash YAML عمداً نیامد، چون پارسر ناقص از نبودنش بدتر است.
- اتصال هوشمند پیش‌پروب عمومی بی‌اثر ندارد، fragment فقط TCP/TLS یا
  REALITY، TCP چندآدرسی و پیام حذف دقیق دارد.
- پروفایل قدیمی Psiphon پیش از decode تایپ‌شده حذف می‌شود تا enum ناشناخته
  کل فهرست را قرنطینه نکند.

## حساب‌ها

MASQUE موجود بازبینی شد: نبود باینری، timeout، exit، JSON خراب و کلید گمشده
خطای دقیق بدون راز می‌دهند و پروفایل از فایل دقیق حساب است. Aether و Tor
تایپ‌شدهٔ موجود دست نخوردند (آداپتر مالکیت دیگر) و هیچ پرچم مؤلفهٔ داخلی
Psiphon فعال نمی‌شود. WireGuard و AmneziaWG کاربر کامل شدند. Tor پل باندل
ندارد و فقط TCP است؛ این محدودیت صادقانه می‌ماند.

## ریسک‌های باز

- هیچ patch این بخش کامپایل یا روی گوشی تست نشده است.
- وضعیت مؤلفهٔ داخلی Psiphon در `libaether.so` اثباتاً حاضر در سورس است؛
  حذف کامل نیازمند patch یا feature تست‌شده یا build دیگر در بخش مالک CI است.
- دانلود و کشور خروجی آنلاین اختیاری هنوز OkHttp SOCKS است و ممکن است DNS
  محلی را لمس کند؛ Real Delay اصلاح شده است.
- enum و UI و آداپتر Psiphon بیرون از فایل‌های این بخش‌اند؛ migration این
  بخش حذف آن‌ها را برای دادهٔ قدیمی امن می‌کند.
