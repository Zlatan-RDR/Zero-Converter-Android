# Third-Party Notices

This project (`Zlatan-RDR/Zero-Converter-Android`) is an Android native port and extension of [zerofoundry/ZeroConverter](https://github.com/zerofoundry/ZeroConverter). Full copies of the referenced licenses are bundled inside the application under `android/app/src/main/assets/licenses/`.

## 1. Upstream Engine — ZeroConverter (MIT)
- **Project:** [zerofoundry/ZeroConverter](https://github.com/zerofoundry/ZeroConverter)
- **License:** MIT License (`Copyright (c) 2026 ZeroFoundry`)
- Core format probing, image/texture/HDR/PDF pipelines, rename-to-convert rule grammar, and audio conversion pipelines derive from ZeroConverter's Rust core (`zeroconverter-core`).

## 2. MP3 Encoding — LAME 3.100 (LGPL)
- ZeroConverter's Rust audio core writes MP3 files via **LAME 3.100** through `mp3lame-encoder` and `mp3lame-sys` (LGPL-3.0 / LGPL-2.0-or-later).
- Full LGPL-2.0, LGPL-3.0, and GPL-3.0 texts are shipped in `android/app/src/main/assets/licenses/`.
- Source rebuild/relinking against modified LAME is supported by rebuilding `rust-core/` with a Cargo `[patch]` override.

## 3. Video & Audio Container Engine — FFmpegKit Full 8.1.9 (LGPL-3.0)
- **Artifact:** `dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.9` (16 KB page aligned for Android 15+)
- **License:** LGPL-3.0 (built strictly without GPL encoders such as `libx264` or `libx265`).
- Container swaps prefer `-c copy` stream copying; transcoding uses LGPL-compatible codecs (`h264_mediacodec`, `libopenh264`, `libvpx-vp9`, `libopus`, `libmp3lame`, `aac`, `flac`, `pcm_s16le`, `pcm_s16be`).

## 4. Hardware Video Transcoding — Android Jetpack Media3 & AndroidX (Apache-2.0)
- Uses `androidx.media3:media3-transformer`, `media3-effect`, and `media3-common` plus Jetpack Compose, WorkManager, DocumentFile, and Material 3 under the Apache License 2.0.

## 5. Fonts (SIL Open Font License 1.1)
- Includes **Inter** (Copyright 2016 The Inter Project Authors), **JetBrains Mono** (Copyright 2020 The JetBrains Mono Project Authors), and **Space Grotesk** reference notices (`Inter-OFL.txt`, `JetBrainsMono-OFL.txt`).

## 6. Selected Rust Crates
- `symphonia` (MPL-2.0), `resvg` / `usvg` (MPL-2.0), `image` (MIT OR Apache-2.0), `pdf-writer` (MIT OR Apache-2.0), `flac-codec` (MIT OR Apache-2.0), `serde` / `tokio` / `jni` (MIT OR Apache-2.0).
