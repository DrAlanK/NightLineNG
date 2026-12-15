> این سند پیش از نسخهٔ ۱٫۱٫۰ نوشته شده است. برای وضعیت فعلی و تغییرات سایفون، [راهنمای ۱٫۱٫۰](BUILD-1.1.0-fa.md) را ببینید.

# تحقیق UI و جریان NightLineNG

تاریخ بررسی: 2026-12-13. فقط ساختار اطلاعات، ناوبری و الگوی جریان گرفته شد؛ کد، متن، آیکن یا دادهٔ اپ‌های دیگر کپی نشد. چهار اسکرین‌شات نسخهٔ 1.0.0 و سورس فعلی اپ هم صفحه‌به‌صفحه نقشه‌برداری شد: خانه پر از کارت فرعی، نودها با چهار ردیف دکمهٔ هم‌سطح، اشتراک با دکمه‌های آشکار و تنظیمات با کارت‌های بلند و مقادیر خام.

## اپ‌های مرجع، مستقیم خوانده‌شده

### v2rayNG — `2dust/v2rayNG` @ `acffdd53f168905607303ba848f05f56648f1307`
خوانده شد: `ui/mobile/main/component/{MainScreen,MainTopBar,MainBottomBar,MainImportMenu,MainDrawer,MainGroupTab,MainServerPager,MainDialogs}.kt`، `SettingsActivity.kt`، `LogcatActivity.kt`، `SubSettingActivity.kt`.
گرفته شد: فهرست سرور سطح اصلی، تب گروه، جست‌وجو، یک دکمهٔ افزودن با منوی QR/کلیپ‌بورد/فایل/دستی، یک منوی ابزار برای تست و مرتب‌سازی و خروجی و تکراری، عملیات هر سرور در منوی خودش، دکمهٔ اتصال ثابت با وضعیت کوتاه، تنظیمات دسته‌بندی‌شده، لاگ با جست‌وجو و کپی و اشتراک و پاک‌کردن.
عمداً نیامد: کشو به‌جای چهار تب موجود، Promotion، اشتراک راز نود، هر کنترلی که backend ما مصرف نمی‌کند.

### NekoBox — `MatsuriDayo/NekoBoxForAndroid` @ `5768494d8ae3c74a057bb6d46c0f8dc071b0d821`
خوانده شد: `res/menu/{main_drawer,add_profile,profile_config,logcat,group_action}_menu.xml`، `res/xml/global_preferences.xml`، ساختار `io/nekohasekai/sagernet/ui`.
گرفته شد: همان سلسله‌مراتب افزودن/ابزار/منوی ردیف، مرتب‌سازی تست/نام/گروه، دسته‌های تنظیمات عمومی/مسیریابی/DNS/ورودی.
عمداً نیامد: کشو، Dashboard و Tools جدا، حذف نامعتبرها و قابلیت بدون backend.

### PattNG — `patterniha/PattNG` @ `d1af7d8f54b195a58f44ae74883759d5731b9f2d`
خوانده شد: ساختار main و منوها و `ui/mobile/server/ServerAetherActivity.kt`.
گرفته شد: موتور ویژه در صفحه و فرم خودش، نه دکمهٔ پراکنده در نودها.
عمداً نیامد: Psiphon و داده‌اش، تنظیمات Aether که backend ما مصرف نمی‌کند، کانال تلگرام.

### ZedSecure — `CluvexStudio/ZedSecure` @ `aa807789b97df992de10db51d4132ec2973dae6b`
خوانده شد: `TopDestination.kt`، `HomeScreen/ConnectControls/LogSheet`، `ServersScreen/SubscriptionsSheet/AutoSelectUi`، `SettingsScreen` و صفحات تنظیمات.
گرفته شد: چهار مقصد روشن، خانهٔ متمرکز بر اتصال، منوهای سرور، ریشهٔ گروه‌بندی‌شدهٔ تنظیمات با صفحات جدا، لاگ جست‌وجوپذیر با کپی/اشتراک/پاک‌کردن.
عمداً نیامد: نقشه، چند پوستهٔ هم‌زمان، AI، چندانتخابی و قابلیت بدون backend.

### Aether — `QW-AI-Code/Aether` @ `e8f06f243df0e93a8ef0b8720eaf0a696898c558`
خوانده شد: `HomeScreen.kt`، `ConnectButton/ConnectionCard/DiagnosticsPanel`، `SettingsScreen/CustomConfigsPage/ConfigMenuUi`.
گرفته شد: خانهٔ تک‌اقدام با حالت بیکار/مشغول/متصل/خطا، تایمر و پینگ و ترافیک، صفحات تنظیمات جدا و فقط صفحهٔ باز، لاگ قابل کپی.
عمداً نیامد: AI، Zero Trust، اعلان، اسکن بازه و قابلیت بدون backend یا مجوز.

### Alan-RIP-Dpi — `DrAlanK/Alan-RIP-Dpi-Android` @ `18bfc53ab80eb6d1596848912344d131f3b0de72`
خوانده شد: `AlanMainScreen`، تب‌های خانه/اسکنر، پروفایل، تنظیمات/لاگ، Clean IP، About و قرارداد UI؛ توابع تنظیمات عمومی/Xray/مسیریابی و DNS.
گرفته شد: جداسازی تنظیمات عمومی، هسته و مسیریابی/DNS؛ پروفایل و اشتراک در سطح خودشان.
عمداً نیامد: روش‌های DPI و اسکنرهای بدون backend ما؛ کد یا روش دارای شرط انتساب NOTICE کپی نشد.

### شیر و خورشید — `shirokhorshid/shirokhorshid-android` @ `2c719306c2340938cbafcb3dc59c8e03173bcf8c`
خوانده شد: `MainActivity` و فرگمنت‌های Home/Statistics/Options/Logs و آداپتر لاگ.
گرفته شد فقط درس جریان: لاگ پایدار و جای ثابت.
عمداً نیامد: Psiphon، CDN fronting، دادهٔ داخلی و هر ورودی آن؛ نتیجهٔ `docs/research-psiphon.md` حذف کامل است.

### AmneziaWG و مشابه — `amnezia-vpn/amneziawg-android` @ `ff15093bf3856fea0947923474870b86efb682f0`
خوانده شد: ساختار Main/Settings/LogViewer/TunnelCreator/AddTunnels و منوها و `preferences.xml`.
گرفته شد: WireGuard/AmneziaWG در صفحهٔ موتور خودش، ویرایش و حذف در منو، لاگ قابل اشتراک.
عمداً نیامد: نمایش یا ویرایش کلید ذخیره‌شده، روت، مدل تک‌تونلی.

### AetherST — `immaghzbad/AetherST` @ `fcf57f7bee1e17b1e342cf5712e08c3587c84f7c`
فقط سطح عمومی و بلوپرینت بررسی شد؛ مجوز اختصاصی PowerSigma است و کدش خوانده و کپی نشد. کلاینت تک‌اتصال Aether است و مرجع نود/اشتراک نیست. چیزی از آن گرفته نشد.

### پنل NightLine — `youdidking/NightLine` @ `07b5cf84b20b956af79ea032a66b253c04d2d113`
ساختار `src/ui/{index.html,app.js,style.css,network.js}` و installer UI و فونت‌های Vazirmatn/JetBrains Mono در فهرست ریپو دیده شد؛ کد آن اجرا یا کپی نشد.
گرفته شد: حفظ هویت NightLine و فونت‌ها؛ نصب پنل صفحهٔ جدا می‌ماند، توکن و رمز ماسک و لینک اشتراک پنل نشان داده نمی‌شود.

## بقیهٔ فهرست بلوپرینت و چک‌لیست

این‌ها UI اندرویدی برای الگو ندارند؛ در این بخش سورس هسته مستقیم بازخوانی نشد و نام و مقدار و دامنهٔ تنظیم فقط از مدل backend و `docs/research-engines.md` و بلوپرینت آمد:

| ریپو / منبع | SHA بلوپرینت | سهم UI |
|---|---|---|
| `XTLS/Xray-core` | `ea4ba94dc7e678920fbd9ead8ce0b0194ff7a4e2` | برچسب Xray برای sniffing route-only، domain strategy، fragment/noise/mux XUDP، UDP، TCP Fast Open، cipher suites |
| `SagerNet/sing-box` | `c56f922c48ebbc336ccc53acbc7ed8f1a71f24b3` | تنظیمات مشترک sniffing/DNS hijack/LAN/ads/TLS و ترجیح IPv6 |
| `Diniboy1123/usque` | `6aa03fc97d12848dce34eedbd187fb1077b5d1ea` | صفحهٔ MASQUE موجود |
| `Chocolate4U/Iran-v2ray-rules` | `676695ea3b4c95d5cf48a7c4e2e718bac5b8a099` | فایل قواعد در مسیریابی |
| `Chocolate4U/Iran-sing-box-rules` | `33fa2596e08bd20c47ecf276d21883cec36b1dfc` | همان |
| `Psiphon-Labs/psiphon-tunnel-core` | `3130abc71c690a93bbce1529940fd4824694c170` | حذف کامل از UI |
| `Psiphon-Labs/psiphon-tunnel-core-Android-library` | SHA سورس در بلوپرینت بررسی نشده | حذف کامل |
| `shirokhorshid/psiphon-tunnel-core` | `520f37c980df6909830ad541b42c305e648ed60d` | حذف کامل |
| `amnezia-vpn/amneziawg-go` | `1015ffbe5c7c17b1911521bdd9c8f63b8bfc5c11` | صفحهٔ WireGuard |
| `xjasonlyu/tun2socks` | `a28d36d0bc2f90e5c93dfb9b580354d28be9c8b1` | انتخاب پل TUN |
| `heiher/hev-socks5-tunnel` | `74a76b9eca60f34b72f333f8664d353a0c9adf20` | همان |
| `2dust/AndroidLibXrayLite` | در بلوپرینت کلون نشده | هیچ |
| `guardianproject/tor-android` | README در `8a79302e9b931e4545583d935dd71df1b0148941`، نسخهٔ 0.4.9.17 | صفحهٔ Tor موجود |
| `journeyapps/zxing-android-embedded` 4.3.0 | چک‌لیست | ورودی QR در منوی افزودن |
| `maxmind/GeoIP2-java`، DB-IP Lite، `ipwho.is` | بلوپرینت/چک‌لیست | کشور ذخیره‌شده خودکار؛ کشور خروجی آنلاین فقط با کلید کاربر |
| `rastikerdar/vazirmatn`، `JetBrains/JetBrainsMono`، `google/fonts`، `librefonts/cinzeldecorative` | بلوپرینت بخش فونت | فونت‌های موجود حفظ شد |

اپ‌های نام‌برده در `docs/research-psiphon.md` (Oblivion، WhiteAestherMobile، ArasClient، Cipher، Outline، OONI و کلاینت رسمی) برای UI الگو نشدند؛ نتیجهٔ آن سند فقط حذف Psiphon است و هیچ داده‌ای بازنشر نمی‌شود.

## سازماندهی تازه

چهار تب: خانه، نودها، اشتراک، تنظیمات. سربرگ فقط نام و وضعیت.

- خانه، اقدام اصلی اتصال/قطع: وضعیت و حالت واقعی نشست از `sessionMode`، دکمهٔ بزرگ، زمان و سرعت و ترافیک، کارت نود با کشور ذخیره‌شده و پینگ، بهترین نود هنگام قطع، انتخاب VPN/Proxy هنگام بیکاری.
- نودها، اقدام اصلی انتخاب با لمس ردیف: یک افزودن، یک ابزار، جست‌وجو، گروه در صورت نیاز، منوی هر ردیف.
- اشتراک، اقدام اصلی به‌روزرسانی: افزودن، ابزار، ردیف فشرده و منوی ردیف؛ نشانی هرگز نشان داده نمی‌شود.
- تنظیمات: ریشهٔ کوتاه در سه گروه اتصال/موتورها/برنامه؛ هر ردیف نام و مقدار فعلی. صفحات اتصال، هسته، مسیریابی، برنامه‌ها، تست و خودکار، MASQUE، WireGuard، Tor/Aether، اندپوینت‌ها، پنل، ظاهر، لاگ، نسخه‌ها، بکاپ، درباره. بازگشت سیستمی به ریشه.
- لاگ: جست‌وجو، فیلتر سطح و کرش، زمان و بخش و سطح، کپی و اشتراک خطوط دیده‌شده با redact دوباره، پاک‌کردن با تأیید.

متن داخل اپ فقط برچسب کوتاه، مقدار، وضعیت و خطای لازم است. کنترل وابسته فقط وقتی کلیدش روشن است دیده می‌شود و دامنهٔ موتور با برچسب کوتاه Xray مشخص است.
