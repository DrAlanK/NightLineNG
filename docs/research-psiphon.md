> این سند پیش از نسخهٔ ۱٫۱٫۰ نوشته شده است. برای وضعیت فعلی و تغییرات سایفون، [راهنمای ۱٫۱٫۰](BUILD-1.1.0-fa.md) را ببینید.

# پژوهش Psiphon برای NightLineNG

تاریخ بررسی: 2026-12-13

## پاسخ تصمیم

**نه. مسیر عمومی، self-service، مجاز و واقعی برای اتصال به شبکهٔ عمومی Psiphon بدون کانفیگ کاربر و بدون استفاده از کانفیگ، شناسه، کلید یا فهرست تعبیه‌شدهٔ دیگران پیدا نشد.**

- کد Psiphon متن‌باز است؛ دسترسی به شبکهٔ Psiphon عمومی و بدون مجوز نیست.
- مسیر مجاز شبکه، گرفتن کانفیگ اختصاصی از تیم Psiphon است و ممکن است قرارداد بخواهد؛ تماس عمومی معرفی‌شده `sponsor@psiphon.ca` است. این مسیر عمومی یا بدون کانفیگ نیست.
- اجرای `psiphond` و شبکهٔ خصوصی خود پروژه از نظر فنی ممکن است، اما شبکهٔ عمومی Psiphon نیست و سرور و کانفیگ متعلق به خود پروژه می‌خواهد.
- اپ‌هایی که بدون کانفیگ کاربر وصل می‌شوند، در سورس بررسی‌شده یکی از این‌ها را داشتند: اعتبار و فهرست تعبیه‌شده، فهرست گرفته‌شده هنگام build یا شروع از drop یک کلاینت دیگر، شناسه‌های placeholder یا صادرنشده برای آن اپ، کلیدهای امضایی صادرشده برای یکپارچه‌سازها، یا مقادیر build-time خصوصی که در سورس عمومی نیستند.

این سند هیچ مقدار کانفیگ، شناسهٔ کانال یا اسپانسر، کلید، نشانی سرور، فهرست سرور، URL فهرست یا راز دیگری را بازنشر نمی‌کند؛ فقط وجود، مالک و منشأ در سطح قابلیت گفته می‌شود.

## دامنه و محدودیت

بررسی شد: Psiphon رسمی (هسته، اندروید، iOS، شرایط)، PattNG و هستهٔ CluvexStudio/Aether زیر آن، شیر و خورشید، Oblivion، WhiteAestherMobile، QW-AI-Code/Aether، ArasClient، Cipher، Outline SDK و wrapper آن، و OONI. Aethon/AetherGUI فقط در حد سرنخ ثانویه با روایت‌های نسخه‌ای ناسازگار دیده شد و مبنای تصمیم نیست. ادعا نمی‌شود همهٔ forkهای GitHub پیمایش شده‌اند؛ forkهای بررسی‌شده یا وارث الگوی PattNG/Aether بودند یا همان تمایز کد/داده را تکرار می‌کردند.

دسترسی متنی مرورگر به بعضی فایل‌های GitHub کامل نبود. هرجا متن مستقیم فایل ثابت نشد، پایین صریح گفته شده و منبع ثانویه جای سورس قطعی ننشسته است. تصمیم بر شرایط رسمی Psiphon، README و سورس هستهٔ رسمی، مستندات Outline و اقرار خود پروژه‌های بدون‌کانفیگ استوار است، نه بر نمایه‌های ثانویه.

## چه خوانده شد / چه می‌شود گرفت / چه عمداً نمی‌آید و چرا

| چه خوانده شد | چه می‌شود گرفت | چه عمداً نمی‌آید و چرا |
|---|---|---|
| هستهٔ رسمی، کتابخانهٔ اندروید، کلاینت‌های رسمی و شرایط Psiphon | کد tunnel-core و AAR رسمی با رعایت GPL، فقط برای کانفیگ مجاز اختصاصی یا شبکهٔ خصوصی خود پروژه؛ جدا نگه داشتن کد از دادهٔ شبکه و stub برای مقادیر build-time | دادهٔ دسترسی شبکهٔ عمومی؛ در سورس رسمی نیست و شرایط، اتصال را به کلاینت‌های منتشرشدهٔ خود Psiphon محدود می‌کند |
| PattNG، CluvexStudio/Aether، Oblivion، ArasClient، QW-AI-Code/Aether | الگوی UI کشور خروجی و حالت‌های زنجیره، بررسی امضای فهرست اگر کلید و داده از مالک مجاز باشند، خطای روشن | اعتبار، فهرست همراه یا گرفته‌شده و زنجیرهٔ داخلی Psiphon آن‌ها؛ خود Aether می‌گوید اعتبار و فهرست داخلی‌اند و مجوز شبکهٔ NightLineNG نیستند |
| شیر و خورشید | درس معماری: مقادیر الزامی هنگام build از بیرون می‌آیند و سورس عمومی به‌تنهایی کافی نیست | fork هسته، CDN fronting و دادهٔ داخلی آن به عنوان راه دور زدن نبود مجوز شبکه |
| WhiteAestherMobile | نمونهٔ مستند اینکه AAR رسمی به‌تنهایی حق شبکه نمی‌دهد | placeholder مستندات به عنوان هویت واقعی، کلیدهای صادرشده برای دیگران و فهرست bootstrap شخص ثالث |
| Cipher، Outline SDK، wrapper آن، OONI | مسیر تمیز: تماس با Psiphon برای کانفیگ اختصاصی، یا `psiphond` خودت با برچسب روشن «شبکهٔ خصوصی» | کانفیگ رمزگذاری‌شده یا backend یک یکپارچه‌ساز دیگر؛ مال اوست |
| همهٔ ارجاع‌های محلی NightLineNG | فهرست حذف دقیق پایین | ادعای اینکه GPL، AGPL، متن‌باز بودن AAR یا عمومی بودن فایلی در GitHub مجوز استفاده از شبکه می‌دهد |

## فایل‌به‌فایل

### Psiphon رسمی: هسته

- مخزن `Psiphon-Labs/psiphon-tunnel-core`، شاخهٔ `master`، commit مشاهده‌شده `3130abc71c690a93bbce1529940fd4824694c170`، GPL-3.0؛ سرآیندهای سورس در NightLineNG به صورت GPL-3.0-or-later ثبت شده‌اند.
- خوانده شد: `README.md`، `MobileLibrary/Android` و README آن، `ConsoleClient`، `Server` و بخش‌های مرتبط `psiphon/config.go` از متن سورس نمایه‌شده.
- هسته/AAR: کتابخانهٔ اندروید از سورس با Docker یا gomobile به صورت `ca.psiphon.aar` ساخته می‌شود یا از توزیع Maven رسمی Psiphon می‌آید. وجود AAR رسمی یعنی کانفیگ یا حق شبکه نیست. نمونهٔ رسمی هم می‌گوید سازنده باید فایل کانفیگ Psiphon خودش را در اپ بگذارد.
- کانفیگ/سرور/کلید: README می‌گوید server entry اطلاعات اتصال سرور از جمله کلیدهای عمومی SSH، نشانی‌ها و پارامترهای obfuscation را دارد؛ باینری می‌تواند فهرست تعبیه‌شده داشته باشد؛ فهرست‌های out-of-band از dropهای پیکربندی‌شده در کلاینت می‌آیند؛ همهٔ سازوکارها برای جلوگیری از enumeration ساده partitioning دارند و با کلیدهای عمومی پیکربندی‌شده در کلاینت بررسی می‌شوند. در `psiphon/config.go` شناسهٔ کانال انتشار و شناسهٔ اسپانسر الزامی‌اند، توسط شبکهٔ Psiphon تأمین می‌شوند و معمولاً در باینری تعبیه می‌شوند.
- مثال مستقل رسمی، ساخت `psiphond`، تولید `server-entry.dat` و ساخت کانفیگ کلاینت برای همان سرور است؛ نه دریافت دسترسی عمومی.
- UI/جریان: هسته UI ندارد؛ کانفیگ و entries را از میزبان می‌گیرد، پروکسی محلی می‌دهد و callback وضعیت دارد.

### Psiphon رسمی: اندروید و iOS

- `Psiphon-Inc/psiphon-android`، شاخهٔ `master`، commit مشاهده‌شده `c2c043da1208b34d28c3fdeef72b43dcd470dacb`، GPL-3.0. README و ساختار ریشه (`app`، `tray`، `3rd party`، `i18n`، Gradle) خوانده شد. متن مستقیم `app/build.gradle`، محل مقادیر تعبیه‌شده و `TunnelManager.java` در این بررسی با مرورگر متنی ثابت نشد؛ پس دربارهٔ منشأ دقیق AAR این مخزن ادعای قطعی نمی‌شود.
- `Psiphon-Inc/psiphon-ios-vpn`: README خوانده شد، commit دقیق در مرورگر ثابت نشد. دستور build می‌گوید `Shared/psiphon_config.stub` و `Shared/embedded_server_entries.stub` باید با فایل کانفیگ و server entries خود سازنده جایگزین شوند. کد از دادهٔ شبکه جداست.
- UI/جریان رسمی: کلاینت منتشرشدهٔ خود Psiphon با دادهٔ شبکهٔ خود Psiphon وصل می‌شود؛ سورس عمومی آن داده را به یکپارچه‌ساز دیگر نمی‌دهد.

### شرایط رسمی Psiphon

صفحهٔ شرایط، آخرین به‌روزرسانی 2 نوامبر 2026: خدمات برای افراد است؛ دسترسی را نمی‌توان اجاره، sublicense، فروش، بازفروش یا بازتوزیع کرد یا برای ارائهٔ خدمت به دیگران به کار برد؛ استفادهٔ سازمانی، تجاری یا sponsored تماس با Psiphon می‌خواهد؛ **اتصال به شبکهٔ Psiphon فقط با اپلیکیشن‌های کلاینتی منتشرشده توسط خود Psiphon مجاز است** و اتصال کلاینت‌های modified یا third-party ممکن است برای حفاظت از شبکه مسدود شود. خود شرایط تصریح می‌کند این محدودیت مربوط به دسترسی شبکه است و حقوق مجوزهای متن‌باز نرم‌افزار را محدود نمی‌کند. یعنی GPL اجازهٔ کد می‌دهد، نه حق شبکه یا دادهٔ دسترسی.

### PattNG

- `patterniha/PattNG`، شاخهٔ `my-releases`، commit مشاهده‌شده `d1af7d8f54b195a58f44ae74883759d5731b9f2d`، GPL-3.0.
- فایل‌ها: `.github/workflows/build.yml`، `compile-psiphon.sh`، `fetch-psiphon-servers.sh`، `compile-aether.sh`، submodule `aether`، `V2rayNG/app/src/main/java/com/v2ray/ang/core/PsiphonServerList.kt`، `AetherCoreManager.kt` و `AetherCore.kt` در همان پوشه، ویرایشگر پروفایل Aether در `ui/server` (`ServerAetherActivity.kt`، `ServerAetherViewModel.kt`، `AetherEditorRepository.kt`) و تست‌های مرتبط. commitهای مرتبط خوانده‌شده: `72b3cda279807921abe334450db2480e55dcfd79` (شروع بدون فهرست bundled و گرفتن فهرست تازه پیش از dial) و `4e52cf360e4788ca4b01d8f7469cbf35704ba343` (کشورهای خروجی از فهرست). متن کامل دو اسکریپت build و commit submodule مستقیم ثابت نشد؛ workflow و commitها نقششان را ثابت می‌کنند و مقدار منبع فهرست اینجا نمی‌آید.
- هسته: AAR نیست. هستهٔ Aether، Psiphon را برنامهٔ جداگانهٔ console client اجرا می‌کند و اپ آن را کنار هسته عرضه می‌کند؛ `compile-psiphon.sh` کلاینت را می‌سازد و `aether/psiphon-build.sh` برنامهٔ پین‌شده را تعیین می‌کند.
- داده: گام `Fetch the Psiphon server list` هنگام build فهرست را می‌گیرد تا نصب تازه پیش از رسیدن مستقل به فهرست، سرور داشته باشد؛ یا پروفایل گرفتن فهرست تازه پیش از dial را می‌خواهد. اعتبار کانفیگ از هستهٔ Aether می‌آید، نه از مجوز شبکهٔ PattNG.
- UI/جریان: Psiphon بخشی از پروفایل Aether است: داخل تونل، دور تونل یا تنها، کشور خروجی و استفاده یا عدم استفاده از فهرست bundled. `PsiphonServerList.kt` فهرست را باز و امضایش را بررسی و کشورها را استخراج می‌کند؛ `AetherCoreManager.kt` فایل entries را با پرچم هسته تحویل می‌دهد.

### CluvexStudio/Aether

- `CluvexStudio/Aether`، شاخهٔ `main`، commit مشاهده‌شده `88393a60b4976f334446ce59f125fa7426fa4ec7`، AGPL-3.0. فایل ریشهٔ مهم `psiphon-build.sh` است؛ از نمایهٔ سورس، یک fork از tunnel-core متعلق به همان پروژه را در commit پین‌شده می‌گیرد. commit دقیق fork و نام فایل Rust سازندهٔ کانفیگ داخلی در این بررسی ثابت نشد و حدس زده نمی‌شود.
- یادداشت‌های انتشار خود پروژه صریح‌اند: سه حالت داخل تونل، تونل از طریق Psiphon و Psiphon تنها؛ «چیزی برای پیکربندی نیست؛ اعتبار و فهرست سرور داخلی‌اند»؛ کانفیگ خود کاربر می‌تواند روی مقادیر داخلی قرار گیرد؛ کشور خروجی و حالت‌های اتصال هست و console client کنار باینری عرضه می‌شود.
- نتیجه: تجربهٔ بدون کانفیگ از اعتبار و فهرست تعبیه‌شده می‌آید. AGPL هسته و GPL کلاینت، حق شبکه یا مالکیت دادهٔ تعبیه‌شده را منتقل نمی‌کنند.

### شیر و خورشید

- `shirokhorshid/shirokhorshid-android`، شاخهٔ `master`، commit مشاهده‌شده `2c719306c2340938cbafcb3dc59c8e03173bcf8c`، GPL-3.0. README می‌گوید build غیررسمی و مستقل از کلاینت متن‌باز اندروید Psiphon است و توسعه‌یافته، تأییدشده، sponsored یا وابسته به Psiphon Inc. نیست. بررسی محلی قبلی NightLineNG در `docs/NETWORK_FEATURES_REVIEW.md` fork هستهٔ همان پروژه را در commit `520f37c980df6909830ad541b42c305e648ed60d` ثبت کرده است؛ در این بررسی دوباره مستقیم تأیید نشد.
- فایل‌ها: `app/build.gradle`، stub و فایل تولیدشدهٔ مقادیر تعبیه‌شده در `app/src/main/java/com/psiphon3/psiphonlibrary/`، `TunnelManager.java` و `TunnelVpnService.java` در همان پوشه، `MainActivity.java`، `HomeTabFragment.java` و `VpnManager.java` در `com/psiphon3`. نام و متن دقیق workflow و منشأ فعلی AAR مستقیم ثابت نشد؛ ادعای ثانویهٔ هستهٔ سفارشی قطعی نوشته نمی‌شود.
- داده: وظیفهٔ `generateEmbeddedValues` در `app/build.gradle` مقادیر را از environment، بعد Gradle property، بعد default می‌خواند. شناسهٔ کانال و شناسهٔ اسپانسر الزامی و بدون default‌اند و نبودشان build را متوقف می‌کند. فهرست تعبیه‌شده از فایل یا مقدار build-time می‌آید و بدون آن خالی است. متغیرهای فهرست راه دور و کلیدهای عمومی هم هستند؛ مقادیرشان اینجا نمی‌آید.
- UI/جریان: UI تب‌محور کلاینت Psiphon با تنظیمات اضافهٔ اتصال؛ `MainActivity` مقادیر تعبیه‌شده را initialize می‌کند، `TunnelVpnService` به `TunnelManager` واگذار می‌کند، `TunnelManager` کانفیگ را از مقادیر تعبیه‌شده می‌سازد و کتابخانه را اجرا می‌کند و tun2socks ترافیک TUN را به پروکسی محلی می‌رساند.
- نتیجه: سورس عمومی به‌تنهایی دادهٔ لازم شبکه را نمی‌دهد.

### Oblivion

- `bepass-org/oblivion`، شاخهٔ `main`، commit مشاهده‌شده `bd8d2ac0659ac7524504354f8756447e6a54ef92`. فرادادهٔ GitHub و README دربارهٔ مجوز یکدست نبودند (MIT در برابر CC BY-NC-SA 4.0 در README خوانده‌شده)؛ این ناسازگاری حل حدسی نمی‌شود.
- فایل‌ها: `tools/fetch-psiphon-servers.sh`، submodule هستهٔ Aether، `android`، `lib`، `native` و `.github`. متن دقیق اسکریپت و فایل‌های UI اندروید مستقیم ثبت نشد.
- README خود پروژه: Psiphon و Tor هرکدام خاموش، بعد از WARP، قبل از WARP یا تنها؛ Psiphon از فهرست همراه اپ شروع می‌شود و کشورهای خروجی را عرضه می‌کند؛ اسکریپت جدیدترین فهرست را دانلود و امضایش را پیش از bundle بررسی می‌کند؛ build بدون آن فهرستی ندارد و Psiphon در نخستین شروع منتظر دانلود می‌ماند.
- نتیجه: همان الگوی Aether و فهرست همراه/گرفته‌شده، نه مجوز عمومی مستقل.

### WhiteAestherMobile

- `WhiteDNS/WhiteAestherMobile`، commit بررسی‌شده `58fe4ca3a8b0fdc303880828efc771629d13db83`؛ head فعلی ادعا نمی‌شود. اپ AGPL-3.0 و هسته GPL-3.0 گزارش شده است.
- فایل‌ها: `PsiphonConfig.kt` و `PsiphonClient.kt` در `app/src/main/java/com/whitedns/whiteaesther/core/`، `PsiphonService.kt` در `service/`، `native/psiphon/setup.ps1`، `native/psiphon/README.md`، فایل کلید امضای entries در همان پوشه (فقط وجود و نقش)، `THIRD_PARTY_NOTICES.md` و asset تولیدشدهٔ entries.
- هسته: وابستگی Maven پین‌شدهٔ رسمی Psiphon، در فرایند جدا.
- داده، طبق notice و سورس خود پروژه: شناسه‌های کانال و اسپانسر placeholder مستندات نمونه‌اند، نه کانالی صادرشده برای این اپ؛ کلیدهای امضا را Psiphon برای یکپارچه‌سازها صادر می‌کند نه اینکه عمومی منتشر کند و مقادیر موجود از کانفیگ یکپارچه‌ساز دیگر و چند کلاینت مستقل آمده‌اند؛ فهرست bootstrap در مخزن commit نشده و اسکریپت setup آن را از مخزن شخص ثالث در revision پین‌شده می‌گیرد و امضا را با کد tunnel-core بررسی می‌کند؛ قابلیت گرفتن فهرست راه دور پیش از تونل هم هست. هیچ مقداری اینجا نمی‌آید.
- UI/جریان: انتخاب Automatic یا Aether/Psiphon/Tor در Methods؛ Psiphon می‌تواند carrier کل دستگاه باشد.
- نتیجه: صریح‌ترین نمونهٔ اینکه «بدون کانفیگ کاربر» با placeholder، کلید دیگران و فهرست شخص ثالث ساخته شده است.

### QW-AI-Code/Aether

- `QW-AI-Code/Aether`، شاخهٔ `main`، commit مشاهده‌شده و همان پین فعلی NightLineNG: `e8f06f243df0e93a8ef0b8720eaf0a696898c558`. مجوز GitHub به صورت Other/NOASSERTION دیده شد؛ workflow ما آن را AGPL-3.0-or-later ثبت کرده و مجوز و notice بالادستی را bundle می‌کند. بیان دقیق مجوز باید از فایل‌های همان commit بیاید، نه حدس.
- فایل‌ها: `scripts/build-natives.sh`، `scripts/fetch-natives.sh`، `scripts/patch-engine-dependencies.py`، درخت vendored `native/aether` و README. محل دقیق منطق و دادهٔ داخلی Psiphon در crate در این بررسی ثابت نشد.
- README و یادداشت انتشار: حالت‌های Aether، Aether به Psiphon، Tor، Aether به Tor، Tor به Psiphon و Tor به Aether؛ کشور خروجی؛ مؤلفهٔ Psiphon یک fork پین‌شده است و upstream مشخصی عمداً استفاده نشده؛ و در نسخه‌ای خوانده‌شده «Psiphon حالا داخل موتور اجرا می‌شود» و نسخهٔ جدای اپ حذف شده است. این با الگوی PattNG، که console client را کنار هستهٔ CluvexStudio عرضه می‌کند، یکی نیست و به نسخه بستگی دارد.
- پیامد مستقیم برای ما در بخش حذف آمده است: نبود child binary ثابت نمی‌کند منطق یا دادهٔ داخلی Psiphon از `libaether.so` حذف شده است.

### ArasClient

- `ArasTey/ArasClient`، شاخهٔ `main`، commit مشاهده‌شده `8237c44436b4e41432f4547c01169e1f4ff6bd3d`، GPL-3.0، fork PattNG. فایل‌های دقیق کد ثبت نشدند؛ README خوانده شد.
- هستهٔ Aether با کلاینت Psiphon و pluggable transport تور کنار آن برای سه ABI عرضه می‌شود؛ Psiphon و Tor داخل تونل، دور آن یا تنها؛ فهرست bundled از کانفیگ داخلی هسته تحویل داده می‌شود و در صفحهٔ Asset files مانند geo file قابل refresh است.
- نتیجه: وارث همان الگو، نه منبع مستقل مجوز شبکه.

### Cipher

- `qu-cipher/cipher`، شاخهٔ `master`، commit مشاهده‌شده `bba64e4351c5a81abb0563fdc91499ba93f8882f`، GPL-3.0. فایل‌های دقیق `src` ثبت نشدند؛ README خوانده شد.
- صریح می‌گوید Psiphon فقط برای سرورهای خود کاربر است؛ خروجی `psiphond generate` یا کانفیگ JSON شبکهٔ خصوصی وارد می‌شود؛ **شبکهٔ عمومی Psiphon شامل نشده، چون کانفیگ آن فقط از تیم Psiphon در دسترس است**؛ ConsoleClient پین‌شده دانلود و هش آن بررسی می‌شود و در اندروید فعلی Psiphon نیست.
- نمونهٔ تمیز تمایز شبکهٔ خصوصی از شبکهٔ عمومی است.

### Outline SDK و wrapper

- `OutlineFoundation/outline-sdk`، فایل خوانده‌شده `x/smart/README.md` در commit `96e5b6a276e6b4c360d819c00fcc8dfd503a1ee9`؛ فایل‌های مرتبط `x/psiphon/doc.go`، `x/psiphon/psiphon.go`، registration مربوط به build tag و مستندات `x/mobileproxy`.
- مستندات رسمی: برای Psiphon باید با تیم Psiphon تماس گرفت تا کانفیگی که دسترسی به شبکه می‌دهد دریافت شود؛ ممکن است قرارداد بخواهد؛ کانفیگ دریافتی در fallback قرار می‌گیرد؛ build tag مخصوص لازم است چون کد Psiphon تحت GPL است.
- `psiphon_mobileproxy` در pub.dev wrapper متن‌باز حول همان SDK است و صریح می‌گوید کانفیگ bundle نمی‌کند، Psiphon کانفیگ قابل کپی منتشر نمی‌کند و هر یکپارچه‌ساز کانفیگ خودش را از تیم Psiphon می‌گیرد و باید با آن مانند credential رفتار کند.
- نتیجه: مسیر رسمی یکپارچه‌سازی هست، اما خصوصی و قراردادی است.

### OONI و سرنخ Aethon

- OONI: در `ooni/probe-engine` commit `91900df780720aa808fbe258f66b2547fb5640f1` و مستندات پکیج `ooni/probe-cli` دیده شد که آزمایش Psiphon به راز و کانفیگ خودش نیاز دارد، کانفیگ رمزگذاری‌شده در buildهای خود OONI تعبیه یا از backend خود OONI گرفته می‌شود و build بدون آن آن کاربرد را ندارد. فایل‌های فعلی probe-cli فقط از نمایهٔ ثانویه شناخته شدند و مبنای ادعای دقیق نیستند. الگو همان است: کانفیگ مال یکپارچه‌ساز.
- Aethon/AetherGUI: روایت قدیمی‌تر ثانویه Psiphon را تا راهنمایی رسمی و شناسه‌های معتبر معلق می‌دانست و روایت تازه‌تر از پیش‌فرض‌های بالادستی Aether می‌گوید. commit و سورس مستقیم ثابت نشد؛ نه شاهد مسیر مجاز است نه در تصمیم به کار رفت.

## حذف کامل صفحه و هستهٔ Psiphon از NightLineNG

موجودی زیر از جست‌وجوی متنی کل مخزن در 2026-12-13 است: ۲۹ فایل ارجاع دارند و تنها فایل با نام مستقیم Psiphon آداپتر است. شمارهٔ خط‌ها وضعیت همان روزند.

### حذف کامل فایل

- `engines/manager/src/main/java/com/nightline/ng/engines/manager/PsiphonEngineAdapter.kt` — کل فایل، ۳۸۰ خط.

### مدل و داده

- `engines/api/src/main/java/com/nightline/ng/engines/api/Models.kt` — `EngineType.PSIPHON` و توضیح AAR در خط‌های ۱۵ تا ۱۸ (توضیح AmneziaWG بماند)، `ProfileKind.PSIPHON` خط ۵۴، `PsiphonConnectionMethod` و توضیحش حدود ۱۹۸ تا ۲۱۱، `PsiphonOptions` و توضیحش حدود ۲۱۳ تا ۲۳۴، در `ProfileOptionRules` ثابت مهلت و دو فهرست پروتکل و `isValidEgressRegion` و `isValidUpstreamProxyUrl` و `normalizedPsiphon` (خط‌های ۲۸۹، ۲۹۵، ۳۰۰، ۳۰۶، ۳۱۲، ۳۲۷؛ دو validator فقط مصرف Psiphon دارند و import بلااستفادهٔ احتمالی چک شود)، و فیلد `psiphon` در `ProfileConfig` خط‌های ۴۲۲ تا ۴۲۴.
- `app/src/main/java/com/nightline/ng/data/parser/UniversalConfigParser.kt` — شاخهٔ کانفیگ Psiphon خط‌های ۱۰۴ تا حدود ۱۳۱؛ ورودی JSON نامربوط باید همچنان خطای روشن بدهد، نه پروفایل جعلی.
- `app/src/main/java/com/nightline/ng/data/store/NightLineStore.kt` — `savePsiphonProfile` خط‌های ۹۳ تا حدود ۱۰۱ و ادامهٔ تابع، ممنوعیت chain خط‌های ۱۵۹ تا ۱۶۲، شرط‌های خط ۱۹۷ و ۲۴۰ و توضیح خط ۶۸۳؛ پیام‌های مشترک با AmneziaWG بازنویسی شوند.
- `app/src/main/java/com/nightline/ng/data/store/BackupDocument.kt` — import خط ۱۱، توضیح خط ۱۸، بازیابی خط‌های ۹۵ تا ۱۰۰، `restoredPsiphonOptions` خط‌های ۱۸۳ تا ۱۹۰ و `psiphon = null` در خط‌های ۲۳۵ و ۲۶۱.
- `app/src/main/java/com/nightline/ng/data/network/NodeAnalyzer.kt` — شرط خط ۵۸.
- `core/smartconnect/src/main/java/com/nightline/ng/core/smartconnect/SmartConnectCoordinator.kt` — توضیح و فیلتر و پیام خط‌های ۸۹ تا ۹۷ و شرط خط ۳۱۵.

### دادهٔ ذخیره‌شده و migration، پیش از حذف enum

`NightLineStore.kt` با `ignoreUnknownKeys = true` فهرست `ProfileConfig` را از `profiles.json` decode می‌کند؛ فیلد ناشناخته نادیده گرفته می‌شود، اما مقدار enum ناشناختهٔ `PSIPHON` کل decode فهرست را می‌شکند و مسیر قرنطینه می‌تواند همهٔ پروفایل‌ها را خالی نشان دهد. پس در همان تغییر، پیش از decode تایپ‌شده یک migration متنی/JSON لازم است: پروفایل‌هایی که `kind` یا `preferredEngine` آن‌ها Psiphon است حذف شوند، انتخاب جاری و ارجاع‌های `chainProfileId` به آن‌ها پاک شوند، و بکاپ قدیمی دارای Psiphon یا با پیام روشن رد شود یا همان پروفایل‌ها را با گزارش تعداد رد کند. بدون این گام حذف کامل امن نیست.

### موتور و سرویس

- `engines/manager/src/main/java/com/nightline/ng/engines/manager/MultiCoreEngineManager.kt` — توضیح خط ۳۴، آداپتر و ثبت موتور خط‌های ۴۱ و ۴۴، رد chain خط‌های ۶۱ تا ۶۵ و ۳۰۷ تا ۳۱۱، انتخاب موتور خط ۱۱۱، هشدار مسیریابی خط‌های ۱۲۳ تا ۱۲۸، رد تست تأخیر خط‌های ۱۸۶ تا ۱۹۵ و بررسی وضعیت خط ۲۷۶.
- `engines/manager/src/main/java/com/nightline/ng/engines/manager/ProcessEngineAdapter.kt` — شاخه‌های خط‌های ۹۸، ۱۶۲ و ۲۴۶؛ رفتار AmneziaWG بماند.
- `engines/manager/src/main/java/com/nightline/ng/engines/manager/ConfigCompiler.kt` — شاخهٔ خط‌های ۹۲ و ۹۳.
- `network/vpn/src/main/java/com/nightline/ng/network/vpn/NightLineVpnService.kt` — فقط توضیح خط ۲۴۲؛ ارجاع اجرایی دیگری پیدا نشد.
- `engines/manager/build.gradle.kts` — توضیح و `implementation(files("libs/ca.psiphon.aar"))` خط‌های ۲۰ تا ۲۴.
- `app/proguard-rules.pro` — توضیح و keepهای `psi.**` و `ca.psiphon.**` خط‌های ۵ تا ۸.
- `app/src/main/AndroidManifest.xml` — فقط بخش Psiphon توضیح خط ۱۲؛ مجوزهای AAR در مانیفست محلی اعلام نشده‌اند و بخش QR و دوربین بماند. بعد از حذف، مانیفست ادغام‌شده دوباره چک شود.
- `.gitignore` — توضیح خط ۱ و `engines/manager/libs/*.aar` اگر AAR دیگری در آن مسیر نیست.

### UI

- `app/src/main/java/com/nightline/ng/ui/screens/SettingsScreen.kt` — `SettingsPage.PSIPHON` خط ۴۸، ورودی منو خط‌های ۱۲۷ و ۱۲۸، مسیر خط ۱۹۲ و متن‌های مسیریابی خط‌های ۵۰۷ و ۵۰۸.
- `app/src/main/java/com/nightline/ng/ui/screens/SettingsDetails.kt` — importهای خط ۵۸ و ۵۹، کل `PsiphonSettings` و توضیحش از حدود ۵۹۶ تا ۷۶۲، ارجاع زنجیرهٔ داخلی Aether در متن‌های ۸۳۲ و ۸۳۳، و متن‌های About و فهرست منابع خط‌های ۱۲۱۹، ۱۲۲۰، ۱۲۳۰، ۱۲۳۱، ۱۲۳۵، ۱۲۴۰، ۱۲۴۱، ۱۲۸۰ و ۱۲۸۱. متن «نیست» فقط اگر تصمیم محصول نگه داشتن توضیح تاریخی باشد بماند؛ برای حذف کامل صفحه و هسته، ادعای حضور هسته باید برود.
- `app/src/main/java/com/nightline/ng/ui/screens/NodesScreen.kt` — متن‌های خط‌های ۳۴۳، ۳۴۴، ۴۶۲، ۴۶۳، ۵۸۴، ۶۶۱ و ۶۶۲، شرط خط ۷۸۵ و متن‌های ۸۱۰ و ۸۱۱.
- `app/src/main/java/com/nightline/ng/ui/screens/UiCommon.kt` — شرط‌های `isUntestableRawJson` خط‌های ۶۸ و ۷۰.
- `app/src/main/java/com/nightline/ng/ui/screens/AutoSelect.kt` — فقط توضیح خط ۲۹؛ فیلتر واقعی از `UiCommon.kt` می‌آید.
- `app/src/main/java/com/nightline/ng/ui/screens/BackupSettings.kt` — متن‌های خط ۱۴۹ و ۱۵۰.

### تست

- `app/src/test/java/com/nightline/ng/ProfileOptionsUnitTests.kt` — importهای خط ۱۰ و ۱۱، توضیح خط ۲۱، دو تست Psiphon از خط ۲۷ و ۴۶، و بخش بکاپ خط‌های ۱۱۹، ۱۳۲ تا ۱۴۴، ۱۶۳ تا ۱۷۱؛ تست‌های Aether و بکاپ مشترک حفظ و بازنویسی شوند و تست migration پروفایل قدیمی Psiphon اضافه شود.

### مستندات و مجوز

- `README.md` — خط‌های ۱۲، ۲۹، ۳۲، ۵۷، ۸۹ و ۱۰۳.
- `THIRD_PARTY_NOTICES.md` — ردیف هستهٔ رسمی خط ۱۹ و توضیح شیر و خورشید خط ۶۰، اگر دیگر مؤلفهٔ shipped یا researched لازم نیست.
- `docs/GUIDE-fa.md` — خط‌های ۹، ۵۳ و ۵۵.
- `docs/IMPLEMENTATION_CHECKLIST.md` — خط‌های ۸، ۱۰، ۴۰، ۵۲، ۵۴، ۵۸، ۵۹، ۱۱۴، ۱۱۵، ۱۲۱، ۱۲۲، ۱۲۸ و ۱۴۲؛ سابقهٔ اجرای واقعی یا حذف شود یا صریح تاریخی و حذف‌شده علامت بخورد، نه وضعیت فعلی.
- `docs/NETWORK_FEATURES_REVIEW.md` — بخش خط ۱۷ و منبع خط ۱۹، اگر سند تاریخی نگه داشته نمی‌شود.
- `LICENSE` — متن GPL حذف نشود. فقط دلیل خط ۳۰ بازنویسی شود: هستهٔ Psiphon دیگر لینک نیست، اما sing-box و دادهٔ مسیریابی ایران و مؤلفه‌های GPL/AGPL دیگر همچنان دلیل مجوز را تعیین می‌کنند.

### `.github/workflows/build.yml`

- توضیح رسمی/فورک از خط ۱۴ و کل job `build-psiphon-aar` از خط ۲۰ تا پیش از job اصلی: `PSIPHON_CORE_SHA`، `Checkout pinned tunnel core`، `Verify pin`، `Set up Go 1.26.11`، `Install Android NDK 23.1.7779620 and platform 30`، `Set up JDK 8`، `Set up GOPATH workspace`، `Install vendored gomobile`، `gomobile bind (arm, arm64)`، `Add PsiphonTunnel.java, manifest and backup rules`، `Assert AAR contents` و `Upload AAR artifact` با artifact `ca-psiphon-aar`.
- در job اصلی: `needs: build-psiphon-aar` خط ۱۵۷ و توضیح read-only خط ۱۵۹؛ گام `Download official ca.psiphon.aar` خط ۱۶۶.
- گام `Bundle Psiphon GPL-3.0 license` خط ۱۷۲ کامل حذف نشود: کپی `LICENSE` و `THIRD_PARTY_NOTICES.md` به assets مجوزها بماند و نام گام عوض شود؛ فقط assert AAR، انتقال `psiphon-tunnel-core-LICENSE.txt` و فهرست محتوای AAR بروند.
- در `Verify every core is really in the tree before Gradle`: `test -s engines/manager/libs/ca.psiphon.aar` خط ۷۳۱.
- در `Verify cores and panel inside each split APK`: `libgojni.so` از فهرست الزامی خط ۸۰۶ و بخش Psiphon توضیح مانیفست ادغام‌شده خط ۸۳۰؛ شواهد QR اگر لازم است بماند. بهتر است assert منفی اضافه شود که `libgojni.so` و کلاس‌های Psiphon در APK نیستند.
- body انتشار خط ۹۰۵: ادعای هستهٔ رسمی و جملهٔ شیر و خورشید بازنویسی شود.

### `libaether.so`: بررسی الزامی پیش از ادعای حذف کامل

گام `Build Aether engine (QW-AI-Code, pinned, upstream script)` خط ۶۲۵ درخت vendored `native/aether` همان commit را با اسکریپت بالادستی می‌سازد و فقط `libaether.so` و در صورت نیاز `libc++_shared.so` را منتقل می‌کند؛ child binary جداگانهٔ Psiphon در فهرست هسته‌های ما نیست. اما بالادستی در نسخه‌ای خوانده‌شده می‌گوید Psiphon داخل موتور است، پس این نبودن اثبات حذف نیست.

برای حذف کامل یکی از این سه لازم است:

1. اثبات از سورس پین‌شدهٔ `native/aether` که منطق، پرچم و دادهٔ داخلی Psiphon در build ما کامپایل نمی‌شوند؛ یا
2. patch یا feature دقیق و تست‌شده که آن‌ها را حذف می‌کند و CI با چک متن بالادستی، مثل patch معماری فعلی، اگر متن عوض شد بلند شکست بخورد؛ یا
3. جایگزینی موتور با buildی که این مؤلفه را ندارد.

چک باینری نهایی فقط حضور نماد، پرچم و نام مؤلفه را گزارش کند و هرگز رشته‌ها یا مقادیر تعبیه‌شده را در لاگ چاپ نکند. تا وقتی یکی از این سه انجام نشده، عبارت درست «صفحه و AAR رسمی Psiphon حذف شد؛ وضعیت Psiphon داخلی Aether اثبات نشده است» است، نه «Psiphon کامل حذف شد».

## نتیجهٔ عملی

اگر NightLineNG کانفیگ اختصاصی و مجوز کتبی Psiphon ندارد و شبکهٔ خصوصی `psiphond` هم محصول مورد نظر نیست، صفحه و AAR فعلی فقط با کانفیگ کاربر کار می‌کنند و مسیر بدون کانفیگ مجاز ندارند. حذف باید همراه migration داده و تعیین تکلیف `libaether.so` باشد؛ وگرنه یا پروفایل‌های قدیمی می‌شکنند یا ادعای حذف کامل اثبات نشده می‌ماند.
