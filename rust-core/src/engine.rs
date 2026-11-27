use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::path::Path;
use std::sync::{Arc, Mutex, OnceLock};
use tokio::runtime::Runtime;
use zeroconverter_core::app_error::AppError;
use zeroconverter_core::conversion::pipeline::ConversionPipeline;
use zeroconverter_core::conversion::registry::ConverterRegistry;
use zeroconverter_core::conversion::types::{
    AssetFamily, ConversionRequest, ConversionResult, OutputFormat, LARGE_INPUT_BYTES,
};
use zeroconverter_core::image_limits::{read_image_dimensions, MAX_IMAGE_PIXELS};
use zeroconverter_core::jobs::events::{CoreJobEvent, JobBroadcaster};
use zeroconverter_core::jobs::types::{ConversionJob, JobFailure, JobProgress, QueueSummary};
use zeroconverter_core::jobs::JobManager;
use zeroconverter_core::probe;
use zeroconverter_core::probe::types::ProbeStatus;
use zeroconverter_core::sniff::canonical_ext;
use zeroconverter_core::thumbnails;

/// Maximum files accepted when converting a whole folder (matches ZeroConverter policy).
pub const MAX_FOLDER_FILES: usize = 2000;

pub type EventCallback = Arc<dyn Fn(String) + Send + Sync>;

#[derive(Serialize)]
pub struct AppCapabilitiesDto {
    pub families: Vec<FamilyCapabilitiesDto>,
}

#[derive(Serialize)]
pub struct FamilyCapabilitiesDto {
    pub family: String,
    pub descriptors: Vec<FormatDescriptorDto>,
    pub routes: Vec<ConversionRouteDto>,
}

#[derive(Serialize)]
pub struct FormatDescriptorDto {
    pub id: String,
    pub canonical_extension: String,
    pub aliases: Vec<String>,
    pub can_read: bool,
    pub can_write: bool,
}

#[derive(Serialize)]
pub struct ConversionRouteDto {
    pub input: String,
    pub outputs: Vec<String>,
}

#[derive(Serialize)]
pub struct FileProbeDto {
    pub path: String,
    pub name: String,
    pub extension: String,
    pub size_bytes: u64,
    pub kind: String,
    pub probe_status: String,
    pub is_large: bool,
    pub width: Option<u32>,
    pub height: Option<u32>,
    pub megapixels: Option<f64>,
    pub is_oversized_preview: bool,
    pub duration_seconds: Option<f64>,
    pub sample_rate: Option<u32>,
    pub channels: Option<u32>,
}

#[derive(Deserialize)]
pub struct ConversionSubmitDto {
    pub input_path: String,
    pub output_folder: Option<String>,
    pub output_format: String,
    #[serde(flatten)]
    pub options: serde_json::Map<String, serde_json::Value>,
}

#[derive(Deserialize)]
pub struct BatchSubmissionRequestDto {
    pub conversions: Vec<ConversionSubmitDto>,
}

#[derive(Serialize)]
pub struct BatchSubmissionResultDto {
    pub job_ids: Vec<String>,
}

#[derive(Serialize)]
pub struct PreflightResultDto {
    pub is_valid: bool,
    pub code: Option<String>,
    pub message: Option<String>,
    pub current_width: Option<u32>,
    pub current_height: Option<u32>,
    pub max_width: Option<u32>,
    pub max_height: Option<u32>,
    pub suggested_action: Option<String>,
}

#[derive(Serialize, Clone)]
pub struct JobProgressDto {
    pub stage: String,
    pub message: String,
    pub percent: Option<f32>,
}

#[derive(Debug, Serialize, Clone)]
pub struct JobFailureDto {
    pub stage: String,
    pub kind: String,
    pub message: String,
}

#[derive(Serialize)]
pub struct JobRequestSnapshotDto {
    pub input_path: String,
    pub output_path: String,
    pub output_format: String,
    #[serde(flatten)]
    pub options: serde_json::Map<String, serde_json::Value>,
}

#[derive(Serialize)]
pub struct JobStatusDto {
    pub id: String,
    pub status: String,
    pub request: JobRequestSnapshotDto,
    pub progress: JobProgressDto,
    pub failure: Option<JobFailureDto>,
    pub result: Option<ConversionResult>,
}

#[derive(Serialize, Clone)]
pub struct QueueSummaryDto {
    pub status: String,
    pub total: usize,
    pub queued: usize,
    pub running: usize,
    pub completed: usize,
    pub failed: usize,
    pub cancelled: usize,
}

#[derive(Serialize, Clone)]
#[serde(tag = "type", content = "payload")]
pub enum JobEventDto {
    JobStarted { id: String },
    JobStatusChanged { id: String, status: String },
    JobProgressUpdated { id: String, progress: JobProgressDto },
    JobCompleted { id: String, result: ConversionResult },
    JobFailed { id: String, failure: JobFailureDto },
    QueueSummaryChanged { summary: QueueSummaryDto },
}

#[derive(Serialize)]
pub struct ThumbnailResultDto {
    pub ok: bool,
    pub cached_path: Option<String>,
    pub width: Option<u32>,
    pub height: Option<u32>,
    pub cache_hit: bool,
    pub error: Option<String>,
}

#[derive(Serialize)]
pub struct ParsedModifiersDto {
    pub clean_name: String,
    pub target_format: Option<String>,
    pub ask_options: bool,
    pub keep_original: bool,
    pub max_size: Option<u32>,
}

#[derive(Serialize)]
pub struct FolderCollectResultDto {
    pub files: Vec<String>,
    pub truncated: bool,
    pub limit: usize,
}

impl From<JobProgress> for JobProgressDto {
    fn from(p: JobProgress) -> Self {
        Self {
            stage: p.stage,
            message: p.message,
            percent: p.percent,
        }
    }
}

impl From<JobFailure> for JobFailureDto {
    fn from(f: JobFailure) -> Self {
        Self {
            stage: format!("{:?}", f.stage),
            kind: format!("{:?}", f.kind),
            message: f.message,
        }
    }
}

impl From<QueueSummary> for QueueSummaryDto {
    fn from(s: QueueSummary) -> Self {
        Self {
            status: format!("{:?}", s.status),
            total: s.total,
            queued: s.queued,
            running: s.running,
            completed: s.completed,
            failed: s.failed,
            cancelled: s.cancelled,
        }
    }
}

impl From<ConversionJob> for JobStatusDto {
    fn from(job: ConversionJob) -> Self {
        let req = job.request;
        Self {
            id: job.id,
            status: format!("{:?}", job.status),
            request: JobRequestSnapshotDto {
                input_path: req.input_path,
                output_path: req.output_path,
                output_format: req.output_format.0,
                options: req.options.as_object().cloned().unwrap_or_default(),
            },
            progress: job.progress.into(),
            failure: job.failure.map(Into::into),
            result: job.result,
        }
    }
}

fn map_core_event(event: &CoreJobEvent) -> serde_json::Value {
    let dto = match event {
        CoreJobEvent::JobStarted { id } => JobEventDto::JobStarted { id: id.clone() },
        CoreJobEvent::StatusChanged { id, status } => JobEventDto::JobStatusChanged {
            id: id.clone(),
            status: status.clone(),
        },
        CoreJobEvent::ProgressUpdated { id, progress } => JobEventDto::JobProgressUpdated {
            id: id.clone(),
            progress: progress.clone().into(),
        },
        CoreJobEvent::Completed { id, result } => JobEventDto::JobCompleted {
            id: id.clone(),
            result: result.clone(),
        },
        CoreJobEvent::Failed { id, failure } => JobEventDto::JobFailed {
            id: id.clone(),
            failure: failure.clone().into(),
        },
        CoreJobEvent::QueueSummaryChanged { summary } => JobEventDto::QueueSummaryChanged {
            summary: summary.clone().into(),
        },
    };
    serde_json::to_value(dto).unwrap_or(serde_json::Value::Null)
}

pub struct AndroidEngine {
    runtime: Runtime,
    pipeline: Arc<ConversionPipeline>,
    jobs: Arc<JobManager>,
    event_callback: Arc<Mutex<Option<EventCallback>>>,
}

impl AndroidEngine {
    pub fn global() -> &'static Self {
        static INSTANCE: OnceLock<AndroidEngine> = OnceLock::new();
        INSTANCE.get_or_init(Self::new)
    }

    pub fn new() -> Self {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .enable_all()
            .thread_name("zc-core")
            .build()
            .expect("Failed to create Tokio runtime for ZeroConverter");

        let registry = Arc::new(ConverterRegistry::standard());
        let pipeline = Arc::new(ConversionPipeline::new(registry));
        let broadcaster = Arc::new(JobBroadcaster::new(Box::new(map_core_event)));
        let jobs = Arc::new(JobManager::new(broadcaster));
        let event_callback: Arc<Mutex<Option<EventCallback>>> = Arc::new(Mutex::new(None));

        let cb_slot = Arc::clone(&event_callback);
        jobs.add_listener(Box::new(move |payload| {
            let guard = cb_slot.lock().unwrap();
            if let Some(cb) = guard.as_ref() {
                if let Ok(text) = serde_json::to_string(payload) {
                    cb(text);
                }
            }
            true
        }));

        Self {
            runtime,
            pipeline,
            jobs,
            event_callback,
        }
    }

    pub fn set_event_callback(&self, callback: Option<EventCallback>) {
        *self.event_callback.lock().unwrap() = callback;
    }

    pub fn get_capabilities(&self) -> AppCapabilitiesDto {
        let registry = self.pipeline.registry();
        let mut families = Vec::new();

        let map_family =
            |family_name: &str, handler: &dyn zeroconverter_core::conversion::traits::ConverterHandler| {
                let descriptors = handler
                    .format_descriptors()
                    .iter()
                    .map(|d| FormatDescriptorDto {
                        id: d.id.to_string(),
                        canonical_extension: d.canonical_extension.to_string(),
                        aliases: d.aliases.iter().map(|s| s.to_string()).collect(),
                        can_read: d.can_read,
                        can_write: d.can_write,
                    })
                    .collect();

                let routes = handler
                    .capabilities()
                    .into_iter()
                    .map(|c| ConversionRouteDto {
                        input: c.input.0,
                        outputs: c.outputs.into_iter().map(|o| o.0).collect(),
                    })
                    .collect();

                FamilyCapabilitiesDto {
                    family: family_name.to_string(),
                    descriptors,
                    routes,
                }
            };

        if let Some(h) = registry.get_handler(&AssetFamily::Image) {
            families.push(map_family("image", h.as_ref()));
        }
        if let Some(h) = registry.get_handler(&AssetFamily::Audio) {
            families.push(map_family("audio", h.as_ref()));
        }
        if let Some(h) = registry.get_handler(&AssetFamily::Video) {
            families.push(map_family("video", h.as_ref()));
        }

        AppCapabilitiesDto { families }
    }

    pub fn probe_files(&self, paths: &[String]) -> Vec<FileProbeDto> {
        let registry = self.pipeline.registry();
        let mut results = Vec::with_capacity(paths.len());

        for path_str in paths {
            let path = Path::new(path_str);
            if !path.exists() {
                continue;
            }
            match probe::probe_file(path, registry) {
                Ok(pr) => {
                    let kind = match pr.family {
                        AssetFamily::Image => "image",
                        AssetFamily::Audio => "audio",
                        AssetFamily::Video => "video",
                        _ => "unknown",
                    }
                    .to_string();

                    let probe_status = match pr.probe_status {
                        ProbeStatus::Provisional => "Provisional",
                        ProbeStatus::Recognized => "Recognized",
                        ProbeStatus::Failed => "Failed",
                    }
                    .to_string();

                    let (width, height, megapixels, is_oversized_preview) =
                        if pr.family == AssetFamily::Image {
                            match read_image_dimensions(path) {
                                Ok(dims) => (
                                    Some(dims.width),
                                    Some(dims.height),
                                    Some(dims.pixels as f64 / 1_000_000.0),
                                    dims.pixels > MAX_IMAGE_PIXELS,
                                ),
                                Err(_) => (None, None, None, false),
                            }
                        } else {
                            (None, None, None, false)
                        };

                    results.push(FileProbeDto {
                        path: path_str.clone(),
                        name: pr.name,
                        extension: pr.extension,
                        size_bytes: pr.size_bytes,
                        kind,
                        probe_status,
                        is_large: pr.size_bytes > LARGE_INPUT_BYTES,
                        width,
                        height,
                        megapixels,
                        is_oversized_preview,
                        duration_seconds: pr.audio_meta.as_ref().map(|a| a.duration_seconds),
                        sample_rate: pr.audio_meta.as_ref().map(|a| a.sample_rate),
                        channels: pr.audio_meta.as_ref().map(|a| a.channels),
                    });
                }
                Err(_) => {
                    let name = path
                        .file_name()
                        .and_then(|s| s.to_str())
                        .unwrap_or("unknown")
                        .to_string();
                    let extension = path
                        .extension()
                        .and_then(|s| s.to_str())
                        .unwrap_or("")
                        .to_lowercase();
                    let size_bytes = std::fs::metadata(path).map(|m| m.len()).unwrap_or(0);
                    results.push(FileProbeDto {
                        path: path_str.clone(),
                        name,
                        extension,
                        size_bytes,
                        kind: "unknown".to_string(),
                        probe_status: "Failed".to_string(),
                        is_large: size_bytes > LARGE_INPUT_BYTES,
                        width: None,
                        height: None,
                        megapixels: None,
                        is_oversized_preview: false,
                        duration_seconds: None,
                        sample_rate: None,
                        channels: None,
                    });
                }
            }
        }
        results
    }

    fn map_submit_to_request(&self, r: &ConversionSubmitDto) -> Result<ConversionRequest, AppError> {
        let ext = Path::new(&r.input_path)
            .extension()
            .and_then(|e| e.to_str())
            .unwrap_or("")
            .to_lowercase();
        let family = self.pipeline.resolve_family(&ext);

        let output_root = r.output_folder.clone().unwrap_or_else(|| {
            Path::new(&r.input_path)
                .parent()
                .map(|p| p.to_string_lossy().to_string())
                .unwrap_or_default()
        });

        if output_root.is_empty() {
            return Err(AppError::Validate(
                "Cannot determine default output folder from input path".to_string(),
            ));
        }

        let mut options = r.options.clone();
        // Normalize convenience `longest_edge` / `max_edge` to FitBox(N, N) for image resizing.
        if family == AssetFamily::Image {
            let max_edge = options
                .remove("longest_edge")
                .or_else(|| options.remove("max_edge"))
                .and_then(|v| v.as_u64())
                .and_then(|n| u32::try_from(n).ok())
                .filter(|&n| n > 0);
            if let Some(edge) = max_edge {
                options.insert("resize_mode".into(), serde_json::Value::String("fit_box".into()));
                options.insert("resize_width".into(), serde_json::json!(edge));
                options.insert("resize_height".into(), serde_json::json!(edge));
            }
        }

        Ok(ConversionRequest {
            family,
            input_path: r.input_path.clone(),
            output_path: String::new(),
            output_root,
            output_format: OutputFormat(r.output_format.clone()),
            options: serde_json::Value::Object(options),
        })
    }

    pub fn preflight(&self, submit: &ConversionSubmitDto) -> PreflightResultDto {
        let req = match self.map_submit_to_request(submit) {
            Ok(r) => r,
            Err(e) => {
                return PreflightResultDto {
                    is_valid: false,
                    code: Some("VALIDATION_FAILED".into()),
                    message: Some(e.to_string()),
                    current_width: None,
                    current_height: None,
                    max_width: None,
                    max_height: None,
                    suggested_action: None,
                };
            }
        };

        match self.pipeline.registry().validate(req.family.clone(), &req) {
            Ok(_) => PreflightResultDto {
                is_valid: true,
                code: None,
                message: None,
                current_width: None,
                current_height: None,
                max_width: None,
                max_height: None,
                suggested_action: None,
            },
            Err(AppError::IcoTooLarge { width, height, max }) => PreflightResultDto {
                is_valid: false,
                code: Some("ICO_DIMENSIONS_EXCEED_LIMIT".into()),
                message: Some(
                    AppError::IcoTooLarge { width, height, max }.to_string(),
                ),
                current_width: Some(width),
                current_height: Some(height),
                max_width: Some(max),
                max_height: Some(max),
                suggested_action: Some("FIT_BOX_256".into()),
            },
            Err(e) => PreflightResultDto {
                is_valid: false,
                code: Some(e.code().into()),
                message: Some(e.to_string()),
                current_width: None,
                current_height: None,
                max_width: None,
                max_height: None,
                suggested_action: None,
            },
        }
    }

    pub fn submit_batch(&self, batch: BatchSubmissionRequestDto) -> Result<BatchSubmissionResultDto, AppError> {
        let mut core_requests = Vec::with_capacity(batch.conversions.len());
        for item in &batch.conversions {
            core_requests.push(self.map_submit_to_request(item)?);
        }
        let _guard = self.runtime.enter();
        let job_ids = self
            .jobs
            .submit_batch(core_requests, Arc::clone(&self.pipeline));
        Ok(BatchSubmissionResultDto { job_ids })
    }

    pub fn list_jobs(&self) -> Vec<JobStatusDto> {
        self.jobs
            .list_all_jobs()
            .into_iter()
            .map(JobStatusDto::from)
            .collect()
    }

    pub fn get_job(&self, job_id: &str) -> Option<JobStatusDto> {
        self.jobs.get_job(job_id).map(JobStatusDto::from)
    }

    pub fn get_queue_summary(&self) -> QueueSummaryDto {
        self.jobs.get_queue_summary().into()
    }

    pub fn cancel_job(&self, job_id: &str) -> Result<(), AppError> {
        self.jobs.cancel_job(job_id)
    }

    pub fn cancel_all_jobs(&self) {
        let jobs = self.jobs.list_all_jobs();
        for job in jobs {
            if !job.status.is_terminal() {
                let _ = self.jobs.cancel_job(&job.id);
            }
        }
    }

    pub fn purge_terminal_jobs(&self) -> Result<(), AppError> {
        self.jobs.purge_terminal_jobs()
    }

    pub fn generate_thumbnail(
        &self,
        cache_root: &Path,
        source_path: &Path,
        size: u32,
        cache_key_hint: Option<&str>,
    ) -> ThumbnailResultDto {
        match self.runtime.block_on(thumbnails::get_or_create_thumbnail(
            cache_root,
            source_path,
            size,
            cache_key_hint,
        )) {
            Ok(res) => ThumbnailResultDto {
                ok: true,
                cached_path: Some(res.cached_path),
                width: Some(res.width),
                height: Some(res.height),
                cache_hit: res.cache_hit,
                error: None,
            },
            Err(e) => ThumbnailResultDto {
                ok: false,
                cached_path: None,
                width: None,
                height: None,
                cache_hit: false,
                error: Some(e.to_string()),
            },
        }
    }

    /// Parses ZeroConverter rename-to-convert modifiers (`&`, `@N`, `+`) in any order,
    /// e.g. `photo.webp&@1080+` -> clean_name=`photo.webp`, target=`webp`, keep=true, max_size=1080, ask_options=true.
    pub fn parse_rename_modifiers(&self, file_name: &str) -> ParsedModifiersDto {
        const SIZE_MIN: u32 = 16;
        const SIZE_MAX: u32 = 16_384;
        let mut ask_options = false;
        let mut keep_original = false;
        let mut max_size: Option<u32> = None;
        let mut rest = file_name;

        loop {
            if !ask_options && rest.ends_with('+') {
                ask_options = true;
                rest = &rest[..rest.len() - 1];
            } else if !keep_original && rest.ends_with('&') {
                keep_original = true;
                rest = &rest[..rest.len() - 1];
            } else if let Some((head, size)) = max_size
                .is_none()
                .then(|| rest.rsplit_once('@'))
                .flatten()
                .filter(|(_, n)| {
                    !n.is_empty() && n.len() <= 5 && n.bytes().all(|b| b.is_ascii_digit())
                })
                .and_then(|(head, n)| n.parse::<u32>().ok().map(|n| (head, n)))
                .filter(|(_, n)| (SIZE_MIN..=SIZE_MAX).contains(n))
            {
                max_size = Some(size);
                rest = head;
            } else {
                break;
            }
        }

        let writable: HashSet<String> = self
            .get_capabilities()
            .families
            .into_iter()
            .flat_map(|f| f.descriptors)
            .filter(|d| d.can_write)
            .map(|d| d.id)
            .collect();

        let ext = Path::new(rest)
            .extension()
            .and_then(|e| e.to_str())
            .map(|e| canonical_ext(&e.to_ascii_lowercase()))
            .filter(|e| writable.contains(e));

        ParsedModifiersDto {
            clean_name: rest.to_string(),
            target_format: ext,
            ask_options,
            keep_original,
            max_size,
        }
    }

    /// Collects regular files in a folder up to [`MAX_FOLDER_FILES`] (2,000), ignoring hidden temp folders.
    pub fn collect_folder_files(&self, folder: &Path, recursive: bool) -> FolderCollectResultDto {
        let mut files = Vec::new();
        let mut truncated = false;
        collect_walk(folder, recursive, &mut files, &mut truncated);
        FolderCollectResultDto {
            files,
            truncated,
            limit: MAX_FOLDER_FILES,
        }
    }
}

fn collect_walk(dir: &Path, recursive: bool, out: &mut Vec<String>, truncated: &mut bool) {
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    let mut sorted: Vec<_> = entries.filter_map(Result::ok).collect();
    sorted.sort_by_key(|e| e.file_name());

    for entry in sorted {
        if out.len() >= MAX_FOLDER_FILES {
            *truncated = true;
            return;
        }
        let path = entry.path();
        let name = entry.file_name();
        let name_str = name.to_string_lossy();
        if name_str.starts_with('.') || name_str.starts_with("zero_tmp_") {
            continue;
        }
        if path.is_dir() {
            if recursive {
                collect_walk(&path, true, out, truncated);
                if *truncated {
                    return;
                }
            }
        } else if path.is_file() {
            out.push(path.to_string_lossy().into_owned());
        }
    }
}

impl Default for AndroidEngine {
    fn default() -> Self {
        Self::new()
    }
}
