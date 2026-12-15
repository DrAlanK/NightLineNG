<div align="center">
  <img src="docs/images/nightline.png" alt="NightLineNG — Android VPN and proxy client" width="100%">
  <p>
    <img alt="Android 7 and newer" src="https://img.shields.io/badge/Android-7%2B-125643?style=flat-square&amp;logo=android&amp;logoColor=white">
    <img alt="Kotlin 2.0.21" src="https://img.shields.io/badge/Kotlin-2.0.21-6146a2?style=flat-square&amp;logo=kotlin&amp;logoColor=white">
    <img alt="Jetpack Compose" src="https://img.shields.io/badge/Jetpack-Compose-235587?style=flat-square&amp;logo=jetpackcompose&amp;logoColor=white">
    <img alt="ARM64 and ARMv7" src="https://img.shields.io/badge/ARM-64%20%2B%2032-19344a?style=flat-square">
    <a href="LICENSE"><img alt="GPL-3.0-or-later" src="https://img.shields.io/badge/License-GPL--3.0%2B-375669?style=flat-square"></a>
  </p>
  <strong>NightLineNG 1.1.0 · Preview</strong>
  <p>
    <a href="https://github.com/youdidking/NightLineNG/releases">انتشارها</a> ·
    <a href="docs/BUILD-1.1.0-fa.md">راهنمای فارسی</a> ·
    <a href="#screenshots">تصاویر</a> ·
    <a href="#actions">GitHub Actions</a> ·
    <a href="#build">Build</a> ·
    <a href="#credits">Credits</a>
  </p>
</div>

<div dir="rtl">

## نایت‌لاین برای اندروید

NightLineNG به شما امکان می‌دهد پروفایل‌های اتصال را در یک برنامه مدیریت کنید، تأخیر هر مسیر را بسنجید و بین VPN دستگاه و پروکسی محلی جابه‌جا شوید. رابط کاربری فارسی و انگلیسی است. از صفحهٔ خانه می‌توانید اتصال را شروع یا قطع کنید، کشور سرور را ببینید و مصرف هر نشست را دنبال کنید.

</div>

<a id="screenshots"></a>
<h2 dir="rtl">نمای برنامه</h2>

<table>
  <tr>
    <th width="33%">NightLine · شفق</th>
    <th width="33%">Neon Coast · ساحل نئونی</th>
    <th width="33%">Frontier Dusk · غروب غرب وحشی</th>
  </tr>
  <tr>
    <td><img src="docs/images/home.webp" alt="صفحهٔ خانه با تم شفق" width="100%"></td>
    <td><img src="docs/images/coast.webp" alt="تم ساحل با نخل و خط افق شهر" width="100%"></td>
    <td><img src="docs/images/frontier.webp" alt="تم غرب وحشی با خورشید و صخره‌ها" width="100%"></td>
  </tr>
</table>

<details>
<summary><b>سه تم دیگر  ·  Paper, Vintage &amp; Midnight Emerald</b></summary>
<table>
  <tr><th width="33%">Paper</th><th width="33%">Vintage</th><th width="33%">Midnight Emerald</th></tr>
  <tr>
    <td><img src="docs/images/paper.webp" alt="تم روشن کاغذی" width="100%"></td>
    <td><img src="docs/images/vintage.webp" alt="تم وینتیج شبانه" width="100%"></td>
    <td><img src="docs/images/emerald.webp" alt="تم زمرد نیمه‌شب" width="100%"></td>
  </tr>
</table>
</details>

<table>
  <tr>
    <td width="33%"><img src="docs/images/sample-connected.webp" alt="نمای اتصال با ترافیک شبیه‌سازی شده" width="100%"></td>
    <td valign="middle" dir="rtl">
      <h3>در زمان اتصال</h3>
      <p><strong>ترافیک زنده</strong><br>سرعت دریافت و ارسال، حجم کل و نمودار ۶۰ نمونهٔ اخیر را یکجا ببینید. داده‌ها از شمارنده‌های برنامه در اندروید به دست می‌آیند.</p>
      <p><strong>پرچم و کشور</strong><br>۲۵۷ تصویر پرچم همراه برنامه است. پرچم پروفایل ممکن است با کشور خروجی متفاوت باشد.</p>
      <p><strong>IP خروجی</strong><br>برای بررسی کشور و IP، «نمایش» را لمس کنید. درخواست از طریق پروکسی نشست به ipwho.is می‌رود. این سرویس IP خروجی را می‌بیند. بررسی خودکار اختیاری است و روی تونل مستقیم AmneziaWG در دسترس نیست.</p>
      <p><strong>دربارهٔ تصاویر</strong><br>تصاویر از رابط واقعی Compose در آزمون Robolectric اندروید ۱۵ گرفته شده‌اند. نام سرور و ترافیک این تصویر دادهٔ نمونه هستند.</p>
    </td>
  </tr>
</table>

<div dir="rtl">

## نصب و اولین اتصال

۱. در [صفحهٔ انتشارها](https://github.com/youdidking/NightLineNG/releases) نسخهٔ موردنظر و فایل مناسب معماری سیستم‌عامل را پیدا کنید. برای هر گوشی فقط یک APK لازم است.

| معماری اندروید | پسوند فایل | کاربرد |
|---|---|---|
| ARM64 | `arm64-v8a.apk` | بیشتر گوشی‌های امروزی با اندروید ۶۴ بیتی |
| ARMv7 | `armeabi-v7a.apk` | دستگاه‌های ARM با اندروید ۳۲ بیتی |

۲. مقدار SHA-256 را با فایل `SHA256SUMS.txt` همان انتشار مقایسه کنید. حداقل نسخهٔ اندروید ۷ است. هستهٔ Aether به اندروید ۸ یا بالاتر نیاز دارد.

۳. از خانه «افزودن اولین سرور» را بزنید. لینک، QR، فایل یا اطلاعات پروفایل خود را وارد کنید. برای حالت VPN مجوز سیستم را تأیید کنید. در حالت پروکسی، برنامهٔ مقصد را روی پروکسی محلی تنظیم کنید.

فایل‌های آزمایشی با شناسهٔ `com.nightline.ng.preview` جدا از برنامهٔ اصلی نصب می‌شوند. نسخهٔ اصلی و آزمایشی داده‌های جدا دارند. فایل پشتیبان کامل می‌تواند حاوی اطلاعات اتصال باشد. از اشتراک‌گذاری آن در گزارش خطا خودداری کنید.

## قابلیت‌ها

| بخش | امکانات |
|---|---|
| پروفایل و اشتراک | ورود دسته‌ای، QR، ورود دستی، پیوند AnyTLS و HTTPS proxy، قالب SIP008 برای Shadowsocks بدون افزونه |
| هسته‌ها | Xray-core، sing-box، usque برای MASQUE، WireGuard، AmneziaWG، Tor مستقیم، Aether و Psiphon |
| مسیریابی | قواعد ایران برای هسته‌های سازگار، DNS، IPv6، انتخاب برنامه‌ها، مسیر زنجیره‌ای و تست تأخیر |
| رابط کاربری | شش تم، صحنهٔ متحرک اتصال، حالت کاهش حرکت، پرچم‌های آفلاین و پشتیبانی از راست‌به‌چپ |
| نگهداری | پشتیبان و بازیابی، گزارش‌ها، وضعیت هسته‌ها و پنل NightLine |

## سایفون

در صفحهٔ سایفون یک فایل JSON مجاز از اپراتور شبکهٔ خود وارد کنید. کتابخانهٔ رسمی **Psiphon Tunnel Core 2.0.44** داخل APK است و اطلاعات دسترسی به شبکه باید جداگانه فراهم شود.

- برای VPN، پل hev را انتخاب کنید. مسیر سایفون در این نسخه TCP است.
- برای استفاده از مسیر اولیه، ابتدا یک پروفایل Tor یا Aether بسازید و آن را در کارت سایفون انتخاب کنید.
- پس از گزارش کشورهای قابل‌استفاده از سوی هسته، بخش سایفون را دوباره باز کنید. کشور انتخابی در اتصال بعدی اعمال می‌شود.

[جزئیات فایل ورودی، رفتار هر هسته و وضعیت آزمون‌ها](docs/BUILD-1.1.0-fa.md)

</div>

<a id="actions"></a>
<div dir="rtl">

## ساخت با GitHub Actions

پس از [انتقال سورس به مخزن](docs/UPLOAD-fa.md)، فایل [build.yml](.github/workflows/build.yml) باید در مسیر `.github/workflows/build.yml` روی شاخهٔ پیش‌فرض باشد. در بخش **Actions**، گردش‌کار **Build & Release NightLineNG (Split APKs)** و سپس **Run workflow** را انتخاب کنید.

| حالت | نتیجه |
|---|---|
| `preview` | دو APK فشردهٔ ARM64 و ARMv7 با شناسهٔ آزمایشی، به‌علاوهٔ فایل SHA-256. به کلید شخصی نیاز ندارد و ورودی‌های بومی نسخهٔ پایه را با هش بررسی می‌کند. |
| `native-rebuild` | ساخت با مسیر کامل هسته‌ها. با چهار مقدار امضا نسخهٔ Release و در نبود همهٔ آن‌ها نسخهٔ Debug تولید می‌شود. |

در پایان اجرای دستی، فایل‌ها در بخش **Artifacts** همان اجرا قابل دریافت‌اند. بستهٔ پیش‌نمایش تا ۱۴ روز نگهداری می‌شود. کلید پیش‌نمایش در هر اجرا نو است. برای نصب آن روی یک پیش‌نمایش با امضای قبلی باید ابتدا پشتیبان بگیرید و نسخهٔ آزمایشی قبلی را حذف کنید.

اجرای دستی Release عمومی ایجاد نمی‌کند. گردش‌کار فعلی در صورت ارسال تغییر به `main` امکان انتشار خودکار دارد. پیش از ادغام، تنظیمات امضا و انتشار را بررسی کنید.

</div>

<a id="build"></a>

## Build from source

Use Linux with JDK 17, Android SDK 35, Build Tools 34.0.0, Python 3 and curl. Set `ANDROID_HOME` or configure `sdk.dir` in your local `local.properties`. The Gradle wrapper pins Gradle 8.10.2.

```sh
python3 tools/prepare_android.py
./gradlew :app:testDebugUnitTest :engines:manager:testDebugUnitTest
./gradlew -PnightlinePreview :app:assembleDebug
python3 tools/verify_apk.py app/build/outputs/apk/debug/*.apk
```

Find the two debug APKs under `app/build/outputs/apk/debug/`. The preparation script checks both upstream NightLineNG v1.0.0 APK hashes before importing native components, fonts and data. It fetches the official Psiphon Android library and the ARM64 NDK r28c C++ runtime separately. Gradle compiles this checkout's app code and resources. The [GitHub Actions workflow](.github/workflows/build.yml) includes the native build steps.

<details>
<summary><strong>UI tests, ARM checks and screenshots</strong></summary>

The optional host tests render all six themes on API 35. The final two commands require `qemu-arm` and `qemu-aarch64` on your PATH. Run the unit tests first to generate fixtures.

```sh
./gradlew -PuiSmoke :app:testDebugUnitTest :engines:manager:testDebugUnitTest
python3 tools/check_arm_configs.py
python3 tools/check_listeners.py
```

Screenshots are written to `app/build/screenshots/`. The ARM checks load Xray and sing-box configurations and negotiate SOCKS5 on loopback. They send no destination request. Physical device VPN permissions, DNS and IPv6 behavior, Psiphon connectivity and performance on individual carriers require separate field testing.

</details>

<details>
<summary><strong>Signing and GitHub Actions</strong></summary>

Use `./gradlew -PnightlinePreview :app:assembleRelease` to sign a separate preview. For the original package, omit the preview property and use the original signing key to maintain update compatibility.

| Local environment | Actions secret |
|---|---|
| `NIGHTLINE_KEYSTORE_PATH` (absolute path) | `NIGHTLINE_KEYSTORE_BASE64` (encoded keystore) |
| `NIGHTLINE_KEYSTORE_PASSWORD` | `NIGHTLINE_KEYSTORE_PASSWORD` |
| `NIGHTLINE_KEY_ALIAS` | `NIGHTLINE_KEY_ALIAS` |
| `NIGHTLINE_KEY_PASSWORD` | `NIGHTLINE_KEY_PASSWORD` |

Keep all signing material outside the project. Review the workflow before pushing to `main`. A successful run can publish a release automatically, including a debug build when no signing secrets are set.

</details>

<a id="credits"></a>

## Credits and licenses

| Area | Projects |
|---|---|
| Engines | [Xray-core](https://github.com/XTLS/Xray-core) · [sing-box](https://github.com/SagerNet/sing-box) · [Psiphon](https://github.com/Psiphon-Labs/psiphon-tunnel-core) · [Aether](https://github.com/QW-AI-Code/Aether) · [Tor Android](https://github.com/guardianproject/tor-android) · [usque](https://github.com/Diniboy1123/usque) · [AmneziaWG](https://github.com/amnezia-vpn/amneziawg-go) |
| Bridges and routing | [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) · [tun2socks](https://github.com/xjasonlyu/tun2socks) · [Iran-v2ray-rules](https://github.com/Chocolate4U/Iran-v2ray-rules) · [Iran-sing-box-rules](https://github.com/Chocolate4U/Iran-sing-box-rules) |
| Anti-DPI & OOB Libraries | [Alan-RIP-Dpi-Android (DrAlanK)](https://github.com/DrAlanK/Alan-RIP-Dpi-Android) (Native `VEC-00..VEC-28` V2Ray Anti-DPI Library) · [UAC-SNI-Spoofer-Android (Floxu1)](https://github.com/Floxu1/UAC-SNI-Spoofer-Android) (Native `OOB` WARP/MASQUE Key Route) |
| References | [v2rayNG](https://github.com/2dust/v2rayNG) · [NekoBox](https://github.com/MatsuriDayo/NekoBoxForAndroid) · [PattNG](https://github.com/patterniha/PattNG) · [ZedSecure](https://github.com/CluvexStudio/ZedSecure) |
| Data and tools | [IP Geolocation by DB-IP](https://db-ip.com/) · [NightLine](https://github.com/youdidking/NightLine) · [ZXing](https://github.com/zxing/zxing) · [ZXing Android Embedded](https://github.com/journeyapps/zxing-android-embedded) |
| Fonts and flags | [Vazirmatn](https://github.com/rastikerdar/vazirmatn) · [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono) · [Rye](https://fonts.google.com/specimen/Rye) · [Cinzel Decorative](https://fonts.google.com/specimen/Cinzel+Decorative) · [flag-icons](https://github.com/lipis/flag-icons) |

NightLineNG source is licensed under [GPL-3.0-or-later](LICENSE). Components retain their respective licenses. The bundled NightLine panel has non-commercial and attribution requirements. Read the [third-party notices](THIRD_PARTY_NOTICES.md) and review outstanding dependency notices before public distribution.
