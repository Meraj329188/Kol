# MERAJX VPN — NEXT GENERATION

## ساخت APK در گیت‌هاب

۱. فایل ZIP را استخراج کنید. محتویات آن را در ریشهٔ یک مخزن جدید گیت‌هاب قرار دهید. فایل settings.gradle.kts و پوشه‌های app و gradle و **.github** باید در ریشه باشند. پوشهٔ آخر ممکن است مخفی باشد. خود فایل ZIP را به‌تنهایی آپلود نکنید.

۲. پس از push، در بخش Actions گردش کار **MERAJX APK** را باز کنید. در صورت نیاز اجرای دستی را با Run workflow شروع کنید.

۳. اگر مرحلهٔ ساخت و بررسی موفق باشد، از بخش Artifacts فایل **MERAJX-installable-debug** را دانلود و استخراج کنید. فایل app-debug.apk برای آزمایش است. امضای تست ممکن است بین اجراها عوض شود. حذف برنامه برای نصب نسخهٔ جدید، پروفایل‌های ذخیره‌شده را نیز پاک می‌کند.

۴. خروجی **MERAJX-unsigned-release** امضا ندارد. برای توزیع، نسخهٔ انتشار را با کلید شخصی خود در Android Studio امضا کنید. کلید امضا، فایل پیکربندی و تصویر QR را در مخزن قرار ندهید.

این پروژه فقط از پروفایل تک‌سرور WireGuard پشتیبانی می‌کند. سرور یا حساب آماده ندارد. فایل تنظیمات معتبر یا تصویر QR را از ارائه‌دهندهٔ خود وارد کنید. اتصال واقعی و ساخت APK در محیط فعلی آزمایش نشده‌اند.

## Android Studio

Open this directory with a version supporting Android Gradle Plugin 8.13.2. Select JDK 17 for Gradle, install Android SDK 36 and Build Tools 35.0.0 and sync. The Gradle wrapper is included. Android 10 or newer is required. Use a fresh application install for the first test. The package identifier follows the supplied Kotlin namespace, and compatibility with any previously signed app is unknown.

Run `bash gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease` with the Android toolchain. The GitHub Actions workflow checks APK integrity, debug signing and four WireGuard native ABIs. It uploads APKs before Android lint so inspect the full job result before distribution.

Import a trusted single-peer WireGuard profile, a supported X-VPN share link saved as UTF-8 text, or a QR image. Check the routing summary, tap the shield, and grant Android VPN consent. The notification permission controls visibility of the disconnect notification. A successful handshake authenticates a peer but cannot establish that all traffic is protected. Recovery can expose traffic between sessions. See [the engineering report](INTEGRATION.md) before use.
