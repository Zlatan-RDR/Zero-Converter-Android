pub mod engine;
pub mod jni_bridge;

#[cfg(test)]
mod tests {
    use crate::engine::{
        AndroidEngine, BatchSubmissionRequestDto, ConversionSubmitDto, MAX_FOLDER_FILES,
    };
    use serde_json::json;
    use std::sync::{Arc, Mutex};
    use std::time::{Duration, Instant};

    #[test]
    fn capabilities_expose_all_26_offline_formats() {
        let engine = AndroidEngine::new();
        let caps = engine.get_capabilities();

        let image = caps.families.iter().find(|f| f.family == "image").unwrap();
        for fmt in [
            "png", "jpg", "webp", "bmp", "tiff", "ico", "qoi", "tga", "svg", "gif", "psd", "jxl",
            "pdf", "avif", "dds", "ktx2", "exr", "hdr",
        ] {
            assert!(
                image.descriptors.iter().any(|d| d.id == fmt),
                "Missing image format {fmt}"
            );
        }

        let audio = caps.families.iter().find(|f| f.family == "audio").unwrap();
        for fmt in ["wav", "mp3", "flac", "aiff", "opus", "ogg", "aac", "m4a"] {
            assert!(
                audio.descriptors.iter().any(|d| d.id == fmt),
                "Missing audio format {fmt}"
            );
        }
    }

    #[test]
    fn batch_conversion_and_progress_events_work_end_to_end() {
        let engine = AndroidEngine::new();
        let events: Arc<Mutex<Vec<String>>> = Arc::new(Mutex::new(Vec::new()));
        let events_clone = Arc::clone(&events);
        engine.set_event_callback(Some(Arc::new(move |msg| {
            events_clone.lock().unwrap().push(msg);
        })));

        let dir = tempfile::tempdir().unwrap();
        let src = dir.path().join("sample.png");
        let out_dir = dir.path().join("out");
        std::fs::create_dir_all(&out_dir).unwrap();

        let img = image::RgbaImage::from_fn(64, 32, |x, y| {
            image::Rgba([(x * 4) as u8, (y * 8) as u8, 200, 255])
        });
        img.save(&src).unwrap();

        let mut opts = serde_json::Map::new();
        opts.insert("quality".into(), json!(85));
        opts.insert("longest_edge".into(), json!(32));

        let res = engine
            .submit_batch(BatchSubmissionRequestDto {
                conversions: vec![ConversionSubmitDto {
                    input_path: src.to_string_lossy().into_owned(),
                    output_folder: Some(out_dir.to_string_lossy().into_owned()),
                    output_format: "webp".into(),
                    options: opts,
                }],
            })
            .unwrap();
        assert_eq!(res.job_ids.len(), 1);
        let job_id = &res.job_ids[0];

        let deadline = Instant::now() + Duration::from_secs(10);
        loop {
            let job = engine.get_job(job_id).unwrap();
            if job.status == "Completed" {
                let out_path = job.result.unwrap().output_path.unwrap();
                let out_dims = image::image_dimensions(&out_path).unwrap();
                assert_eq!(out_dims, (32, 16));
                break;
            }
            assert_ne!(job.status, "Failed", "Job failed: {:?}", job.failure);
            assert!(Instant::now() < deadline, "Timed out waiting for job");
            std::thread::sleep(Duration::from_millis(25));
        }

        let captured = events.lock().unwrap();
        assert!(captured.iter().any(|e| e.contains("JobCompleted")));
    }

    #[test]
    fn parse_rename_modifiers_handles_any_order() {
        let engine = AndroidEngine::new();
        let parsed = engine.parse_rename_modifiers("photo.webp&@1080+");
        assert_eq!(parsed.clean_name, "photo.webp");
        assert_eq!(parsed.target_format.as_deref(), Some("webp"));
        assert!(parsed.keep_original);
        assert!(parsed.ask_options);
        assert_eq!(parsed.max_size, Some(1080));
    }

    #[test]
    fn collect_folder_files_caps_at_2000() {
        let engine = AndroidEngine::new();
        let dir = tempfile::tempdir().unwrap();
        for i in 0..(MAX_FOLDER_FILES + 25) {
            std::fs::write(dir.path().join(format!("f_{i:04}.png")), b"x").unwrap();
        }
        let collected = engine.collect_folder_files(dir.path(), false);
        assert_eq!(collected.files.len(), MAX_FOLDER_FILES);
        assert!(collected.truncated);
    }
}
