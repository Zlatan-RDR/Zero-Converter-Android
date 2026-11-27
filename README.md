<div align="center">

# ZeroConverter Android

**محوّل ملفات محلي فائق السرعة لنظام أندرويد — صور، خامات ألعاب، HDR، PDF، صوت، وفيديو بدون إنترنت وبدون إعلانات**

[![Android CI & Release](https://github.com/Zlatan-RDR/Zero-Converter-Android/actions/workflows/android-build.yml/badge.svg)](https://github.com/Zlatan-RDR/Zero-Converter-Android/actions/workflows/android-build.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84.svg)](#)
[![16 KB Page Size](https://img.shields.io/badge/16%20KB%20Page%20Size-Aligned-success.svg)](#)

*An offline, zero-telemetry native Android port & extension of [zerofoundry/ZeroConverter](https://github.com/zerofoundry/ZeroConverter), powered by Rust JNI (`arm64-v8a`), Jetpack Compose, Jetpack Media3 Transformer, and FFmpegKit Full (LGPL · 16 KB aligned).*

</div>

---

## العربية

### المميزات الرئيسية
- **يعمل 100% بدون إنترنت:** جميع التحويلات تتم محلياً على جهازك دون رفع أي ملف لأي خادم.
- **نواة Rust أصلية عالية السرعة:** نقل مباشر لمحرك `zeroconverter-core` عبر جسر JNI بمحاذاة **16 KB** متوافقة بالكامل مع أندرويد 15 و16.
- **دعم واسع لأكثر من 26 صيغة:**
  - **الصور وخامات الألعاب وHDR وPDF:** قراءة وكتابة `PNG`, `JPG`, `WebP`, `BMP`, `TIFF`, `ICO`, `QOI`, `TGA`, `DDS`, `KTX2`, `EXR`, `HDR`، وقراءة `SVG` و`GIF` و`PSD`، وإنشاء ملفات `PDF` مباشرة من الصور، بالإضافة لكتابة `AVIF` ومستويات **Mipmaps** لخامات DDS/KTX2.
  - **الصوت:** قراءة وكتابة `WAV`, `MP3 (LAME 3.100)`, `FLAC`, `AIFF`, `Opus`, `M4A`, `AAC` وقراءة `OGG` مع الحفاظ على دقة 16/24-bit في الصيغ غير المضغوطة.
  - **الفيديو والصور المتحركة GIF:**
    - تسريع عتادي عبر **Jetpack Media3 Transformer** ونسخ مباشر فوري (`Fast Stream Copy`) للحاويات المتوافقة (`MP4`, `MOV`, `MKV`, `WebM`).
    - محرك **FFmpegKit Full 8.1.9 (LGPL)** مدمج لقراءة `MP4`, `M4V`, `MKV`, `MOV`, `WebM`, `AVI` وتحويل `GIF` ثنائي التمرير بجودة ألوان عالية (`palettegen` + `paletteuse`) واستخراج الصوت بجميع الصيغ.
- **ميزة «إعادة التسمية للتحويل» (Rename to Convert):**
  - أعد تسمية أي ملف في مدير الملفات من `photo.jpg` إلى `photo.webp` ليتم تحويله تلقائياً في مكانه.
  - أعد تسمية **مجلد كامل** مثل `Album` إلى `Album.webp` ليتم تحويل جميع الملفات المؤهلة داخله (بحد أقصى 2000 ملف وتجاهل الملفات أكبر من 100 MB) ثم إرجاع اسم المجلد الأصلي تلقائياً.
  - يدعم علامات الاختصار في أي ترتيب:
    - `&` لعكس خيار الاحتفاظ بالأصل.
    - `@N` (مثلاً `@1024`) لتغيير أكبر ضلع للصورة.
    - `+` لفتح نافذة تأكيد سريعة قبل التحويل.
  - يعتمد على **رصد مزدوج** (`FileObserver` + `Snapshot Polling Diff`) وفحص **Magic Bytes** لتجاوز قيود نظام FUSE في أندرويد 11–16 وHyperOS.
- **سلة محذوفات آمنة ومجلد إخراج مخصص:** استعادة الملفات الأصلية المحذوفة أو إفراغ السلة مع حفظ تلقائي أو مخصص عبر SAF.
- **نافذة التحويل السريعة عند المشاركة (`QuickShareActivity`):** شارك ملفاتك من المعرض أو واتساب أو تليجرام لتظهر نافذة عائمة للتحويل السريع وزر «تحويل ومشاركة فوراً» دون مغادرة التطبيق.
- **قوالب التحويل الجاهزة + القوالب المخصّصة:** ضغط لواتساب (`WebP · 1280px`)، ملصق تليجرام (`WebP · 512px`)، استخراج `MP3`، و`GIF خفيف` مع إمكانية حفظ قوالبك الخاصة.
- **أيقونة الإعدادات السريعة وزر مشاركة بالإشعار:** أيقونة نظام لتشغيل/إيقاف مراقبة إعادة التسمية بضغطة واحدة، وزر «مشاركة» مباشر على إشعار اكتمال التحويل، وشاشة إرشاد تفاعلية بـ 3 خطوات عند أول تشغيل.
- **فاحص تحديثات مدمج:** يتحقق تلقائياً (أو يدوياً) من آخر إصدار في `Zlatan-RDR/Zero-Converter-Android` مع تحقق **SHA-256** قبل التثبيت.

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
  - **Video & Animated GIF:** Hardware-accelerated **Jetpack Media3 Transformer** + instant container stream copy + **FFmpegKit Full 8.1.9 (LGPL)** supporting `MP4`, `M4V`, `MKV`, `MOV`, `WebM`, `AVI`, two-pass palette `GIF`, and audio extraction.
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

1. **Unit tests & Debug APK:**
   ```bash
   cd android
   ./gradlew testDebugUnitTest assembleDebug
   ```
2. **Signed Release APK (env vars or GitHub Actions Secrets):**
   Set `ZC_KEYSTORE_PATH`, `ZC_KEYSTORE_PASSWORD`, `ZC_KEY_ALIAS`, `ZC_KEY_PASSWORD` (and in GitHub Actions: `ZC_KEYSTORE_BASE64`, `ZC_KEYSTORE_PASSWORD`, `ZC_KEY_ALIAS`, `ZC_KEY_PASSWORD`):
   ```bash
   cd android
   ./gradlew testDebugUnitTest assembleRelease
   ```

## Attribution & License
- Upstream desktop project: **[zerofoundry/ZeroConverter](https://github.com/zerofoundry/ZeroConverter)** (MIT License).
- Android native port & repository: **[Zlatan-RDR/Zero-Converter-Android](https://github.com/Zlatan-RDR/Zero-Converter-Android)** (MIT License).
- See [`LICENSE`](LICENSE) and [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) for full MIT, LGPL-3.0 (FFmpegKit / LAME), Apache-2.0, MPL-2.0, and SIL OFL 1.1 notices.
