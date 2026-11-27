<div align="center">

# ZeroConverter Android (v0.3.0)

**محوّل ملفات محلي فائق السرعة لنظام أندرويد — صور، خامات ألعاب، HDR، PDF، صوت، وقصّ وضغط الفيديو بدون إنترنت**

[![Android CI & Release](https://github.com/Zlatan-RDR/Zero-Converter-Android/actions/workflows/android-build.yml/badge.svg)](https://github.com/Zlatan-RDR/Zero-Converter-Android/actions/workflows/android-build.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84.svg)](#)
[![16 KB Page Size](https://img.shields.io/badge/16%20KB%20Page%20Size-Aligned-success.svg)](#)

*An offline, zero-telemetry native Android port & extension of [zerofoundry/ZeroConverter](https://github.com/zerofoundry/ZeroConverter), powered by Rust JNI (`arm64-v8a` & `armeabi-v7a`), Jetpack Compose, Jetpack Media3 Transformer, and FFmpegKit Full (LGPL · 16 KB aligned).*

</div>

---

## التحميل والنسخ المتوفرة | Downloads (`arm64` & `arm32`)

| النسخة / Flavor | المعمارية / ABI | الأجهزة المناسبة | الحزمة / Asset |
|---|---|---|---|
| **64-bit (`arm64`)** *(الموصى بها)* | `arm64-v8a` | معظم هواتف أندرويد الحديثة (محاذاة **16 KB**) | `ZeroConverter-v0.3.0-arm64-release.apk` |
| **32-bit (`arm32`)** | `armeabi-v7a` | الهواتف القديمة 32-bit (بكامل مزايا Rust Core + FFmpegKit Full) | `ZeroConverter-v0.3.0-arm32-release.apk` |

*(يتعرف فاحص التحديثات داخل التطبيق تلقائياً على معمارية جهازك ويختار الحزمة المطابقة مع التحقق من `SHA256SUMS.txt`.)*

---

## العربية

### المميزات الرئيسية
- **يعمل 100% بدون إنترنت:** جميع التحويلات تتم محلياً على جهازك دون رفع أي ملف لأي خادم.
- **نواة Rust أصلية عالية السرعة (`arm64-v8a` و`armeabi-v7a`):** محرك `zeroconverter-core` عبر JNI بمحاذاة **16 KB** لأندرويد 15 و16.
- **قصّ الفيديو وضغط الحجم المستهدف (`v0.3.0`):**
  - تحديد وقت البداية والنهاية (`00:00`) عبر `RangeSlider` وتطبيقه على تحويل الفيديو و`GIF` واستخراج الصوت.
  - ضغط تلقائي لحجم مستهدف (`8 MB`, `10 MB`, `25 MB`, أو حجم مخصص) مع حساب معدل البت وتخفيض الدقة ذكياً (`720p`/`480p`) بترميزات LGPL فقط (`h264_mediacodec`, `libopenh264`, `libvpx-vp9`, `mpeg4`).
- **دعم واسع لأكثر من 26 صيغة:**
  - **الصور وخامات الألعاب وHDR وPDF:** قراءة وكتابة `PNG`, `JPG`, `WebP`, `BMP`, `TIFF`, `ICO`, `QOI`, `TGA`, `DDS`, `KTX2`, `EXR`, `HDR`، وقراءة `SVG`, `GIF`, `PSD`، وإنشاء `PDF` وكتابة `AVIF` ومستويات **Mipmaps** لخامات DDS/KTX2.
  - **الصوت:** `WAV`, `MP3 (LAME 3.100)`, `FLAC`, `AIFF`, `Opus`, `M4A`, `AAC`, وقراءة `OGG`.
  - **الفيديو وGIF:** Jetpack Media3 + نسخ فوري للحاويات المتوافقة + FFmpegKit Full 8.1.9 LGPL لقراءة `MP4`, `M4V`, `MKV`, `MOV`, `WebM`, `AVI` وتحويل `GIF` ثنائي التمرير.
- **ميزة «إعادة التسمية للتحويل» (Rename to Convert):**
  - أعد تسمية أي ملف في مدير الملفات (`photo.jpg` ← `photo.webp`) أو **مجلد كامل** (`Album` ← `Album.webp` بحد أقصى 2000 ملف وتجاهل >100 MB) ليُحوَّل في مكانه وتُنقل الأصول تلقائياً إلى السلة الآمنة `.Trash` عند إيقاف الاحتفاظ بالأصل.
  - علامات الاختصار: `&` (عكس الاحتفاظ بالأصل)، `@N` (أكبر ضلع)، `+` (خيارات سريعة)، برصد مزدوج (`FileObserver` + `Snapshot Diff`) وفحص **Magic Bytes**.
- **نافذة التحويل السريعة (`QuickShareActivity`) والقوالب الجاهزة:** شارك من المعرض أو واتساب أو تليجرام لتحويل ومشاركة فوراً فوق التطبيق الحالي، مع قوالب «ضغط لواتساب»، «ملصق تليجرام»، «استخراج MP3»، «GIF خفيف» وإمكانية حفظ قوالب مخصّصة.
- **أيقونة الإعدادات السريعة وزر «مشاركة» بالإشعار والإرشاد الترحيبي:** شارة حالة خضراء `✓` للأذونات، وتحديث فوري من شريط النظام، ومشاركة مباشرة من إشعار الاكتمال، وجولة إرشادية من 3 صفحات.

### دليل التفعيل على أندرويد 15 وHyperOS (شاومي / بوكو)
لضمان عمل ميزة **«إعادة التسمية للتحويل»** باستمرار في الخلفية على واجهات مثل HyperOS / MIUI:
1. فعّل مفتاح **«إعادة التسمية للتحويل»** من الواجهة الرئيسية أو من أيقونة شريط النظام السريعة (**مراقبة التسمية**).
2. اضغط **«منح صلاحية الوصول لكل الملفات»** وامنح التطبيق إذن `All files access` حتى تظهر الشارة الخضراء `✓ صلاحية الملفات ممنوحة`.
3. اضغط **«استثناء البطارية (شاومي/الخلفية)»** واختر **بلا قيود (No restrictions)** حتى تظهر الشارة الخضراء `✓ مستثنى من تقييد البطارية`.
4. *(مستحسن على شاومي/بوكو)* من معلومات التطبيق، فعّل **التشغيل التلقائي (Autostart)** واختر عرض الإشعارات المستمرة لتبقى الخدمة الأمامية نشطة.

---

## English

### Key Features
- **100% Offline & Private:** Zero cloud uploads, zero ads, zero telemetry.
- **Native Rust Core via JNI:** Built directly from `zeroconverter-core` (`arm64-v8a`), **16 KB page-size aligned** for Android 15/16.
- **Wide Format Matrix (Images, Textures, HDR, PDF, Audio, Video & GIF):**
  - **Images / Textures / HDR / PDF:** Read & write `PNG`, `JPG`, `WebP`, `BMP`, `TIFF`, `ICO`, `QOI`, `TGA`, `DDS`, `KTX2`, `EXR`, `HDR`; read `SVG`, `GIF`, `PSD`; export raster images directly to `PDF`; encode `AVIF`; configure DDS compression & mipmaps.
  - **Audio:** `WAV`, `MP3 (LAME 3.100)`, `FLAC`, `AIFF`, `Opus`, `M4A`, `AAC` (plus `OGG` decoding).
- **Video & Animated GIF (Trim + Target Size Compression in `v0.3.0`):**
  - Range slider trim (`MM:SS` start/end) across video conversions (`MP4`, `MKV`, `MOV`, `WebM`, `GIF`) and audio extraction.
  - Target size compression (`8 MB`, `10 MB`, `25 MB`, or custom MB) with dynamic bitrate calculation (`targetVideoBitrateKbps`), smart resolution downscaling (`720p`/`480p`), and strict **LGPL-only** encoders (`h264_mediacodec`, `libopenh264`, `libvpx-vp9`, `mpeg4`), alongside Jetpack Media3 & FFmpegKit Full (`arm64` & `arm32`).
- **Rename-to-Convert Background Watcher (`FolderWatchService`):**
  - Rename files (`photo.jpg` → `photo.webp`) or entire folders (`Album` → `Album.webp`, up to 2,000 files, skipping >100 MB files and restoring the folder name afterward).
  - Supports inline modifiers in any order: `&` (toggle keep original), `@N` (max dimension), `+` (prompt before converting).
  - Dual **FUSE-resilient watcher** combining `FileObserver` + lightweight 1.5s snapshot diff + header **Magic-Byte sniffing**.
- **Safe `.Trash` Recovery & In-App GitHub Updater:** Restore or empty moved originals, pick custom SAF output folders, and check updates with SHA-256 verification.
- **Quick Share Floating Sheet (`QuickShareActivity`) & Direct Notification Share:** Share directly from Gallery, WhatsApp, or Telegram to convert or "Convert & Share Now" over your current app, plus a one-tap **Share** action button directly on the completion notification.
- **One-Tap Conversion Presets & Custom Presets:** Built-in presets for **WhatsApp Compress** (`WebP · 1280px · 80%`), **Telegram Sticker** (`WebP · 512px · 85%`), **Extract MP3 Audio**, and **Compact GIF**, plus save/delete support for custom presets.
- **Quick Settings System Tile (`RenameWatchTileService`) & 3-Page Onboarding:** Toggle `FolderWatchService` right from Android Quick Settings and complete initial permissions with live green checkmark indicators.

---

## Build & Release Signing

1. **Unit tests & Debug APK (`arm64`):**
   ```bash
   cd android
   ./gradlew testArm64DebugUnitTest assembleArm64Debug
   ```
2. **Signed Release APKs (env vars or GitHub Actions Secrets):**
   Set `ZC_KEYSTORE_PATH`, `ZC_KEYSTORE_PASSWORD`, `ZC_KEY_ALIAS`, `ZC_KEY_PASSWORD` (and in GitHub Actions: `ZC_KEYSTORE_BASE64`, `ZC_KEYSTORE_PASSWORD`, `ZC_KEY_ALIAS`, `ZC_KEY_PASSWORD`):
   ```bash
   cd android
   ./gradlew testArm64DebugUnitTest assembleArm64Release
   ```

## Attribution & License
- Upstream desktop project: **[zerofoundry/ZeroConverter](https://github.com/zerofoundry/ZeroConverter)** (MIT License).
- Android native port & repository: **[Zlatan-RDR/Zero-Converter-Android](https://github.com/Zlatan-RDR/Zero-Converter-Android)** (MIT License).
- See [`LICENSE`](LICENSE) and [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) for full MIT, LGPL-3.0 (FFmpegKit / LAME), Apache-2.0, MPL-2.0, and SIL OFL 1.1 notices.
