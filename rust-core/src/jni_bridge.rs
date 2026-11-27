use crate::engine::{
    AndroidEngine, BatchSubmissionRequestDto, ConversionSubmitDto, EventCallback,
};
use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jstring, JNI_FALSE, JNI_TRUE};
use jni::{JNIEnv, JavaVM};
use std::path::Path;
use std::sync::Arc;

fn read_jstring(env: &mut JNIEnv, s: JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(&s).ok().map(Into::into)
}

fn to_jstring(env: &mut JNIEnv, text: &str) -> jstring {
    env.new_string(text)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn json_error(message: &str) -> String {
    serde_json::json!({ "error": message }).to_string()
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeInit(
    _env: JNIEnv,
    _class: JClass,
) {
    let _ = AndroidEngine::global();
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeSetEventListener(
    env: JNIEnv,
    _class: JClass,
    listener: JObject,
) {
    let engine = AndroidEngine::global();
    if listener.is_null() {
        engine.set_event_callback(None);
        return;
    }

    let Ok(vm) = env.get_java_vm() else {
        return;
    };
    let Ok(global_ref) = env.new_global_ref(listener) else {
        return;
    };
    let vm = Arc::new(vm);
    let global_ref = Arc::new(global_ref);

    let cb: EventCallback = Arc::new(move |event_json: String| {
        deliver_event(&vm, &global_ref, &event_json);
    });
    engine.set_event_callback(Some(cb));
}

fn deliver_event(vm: &JavaVM, listener: &GlobalRef, event_json: &str) {
    let Ok(mut env) = vm.attach_current_thread() else {
        return;
    };
    let Ok(jpayload) = env.new_string(event_json) else {
        return;
    };
    let obj = listener.as_obj();
    let _ = env.call_method(
        obj,
        "onJobEvent",
        "(Ljava/lang/String;)V",
        &[JValue::Object(&jpayload)],
    );
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_clear();
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeGetCapabilitiesJson(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let caps = AndroidEngine::global().get_capabilities();
    let json = serde_json::to_string(&caps).unwrap_or_else(|e| json_error(&e.to_string()));
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeProbeFilesJson(
    mut env: JNIEnv,
    _class: JClass,
    paths_json: JString,
) -> jstring {
    let Some(raw) = read_jstring(&mut env, paths_json) else {
        return to_jstring(&mut env, "[]");
    };
    let paths: Vec<String> = match serde_json::from_str(&raw) {
        Ok(p) => p,
        Err(e) => return to_jstring(&mut env, &json_error(&e.to_string())),
    };
    let probed = AndroidEngine::global().probe_files(&paths);
    let out = serde_json::to_string(&probed).unwrap_or_else(|e| json_error(&e.to_string()));
    to_jstring(&mut env, &out)
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativePreflightJson(
    mut env: JNIEnv,
    _class: JClass,
    submit_json: JString,
) -> jstring {
    let Some(raw) = read_jstring(&mut env, submit_json) else {
        return to_jstring(&mut env, &json_error("Missing request"));
    };
    let dto: ConversionSubmitDto = match serde_json::from_str(&raw) {
        Ok(d) => d,
        Err(e) => return to_jstring(&mut env, &json_error(&e.to_string())),
    };
    let result = AndroidEngine::global().preflight(&dto);
    let out = serde_json::to_string(&result).unwrap_or_else(|e| json_error(&e.to_string()));
    to_jstring(&mut env, &out)
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeSubmitBatchJson(
    mut env: JNIEnv,
    _class: JClass,
    batch_json: JString,
) -> jstring {
    let Some(raw) = read_jstring(&mut env, batch_json) else {
        return to_jstring(&mut env, &json_error("Missing batch request"));
    };
    let batch: BatchSubmissionRequestDto = match serde_json::from_str(&raw) {
        Ok(b) => b,
        Err(e) => return to_jstring(&mut env, &json_error(&e.to_string())),
    };
    let out = match AndroidEngine::global().submit_batch(batch) {
        Ok(res) => serde_json::to_string(&res).unwrap_or_else(|e| json_error(&e.to_string())),
        Err(e) => json_error(&e.to_string()),
    };
    to_jstring(&mut env, &out)
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeListJobsJson(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let jobs = AndroidEngine::global().list_jobs();
    let out = serde_json::to_string(&jobs).unwrap_or_else(|_| "[]".to_string());
    to_jstring(&mut env, &out)
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeGetQueueSummaryJson(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let summary = AndroidEngine::global().get_queue_summary();
    let out = serde_json::to_string(&summary).unwrap_or_else(|e| json_error(&e.to_string()));
    to_jstring(&mut env, &out)
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeCancelJob(
    mut env: JNIEnv,
    _class: JClass,
    job_id: JString,
) -> jboolean {
    let Some(id) = read_jstring(&mut env, job_id) else {
        return JNI_FALSE;
    };
    if AndroidEngine::global().cancel_job(&id).is_ok() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeCancelAllJobs(
    _env: JNIEnv,
    _class: JClass,
) {
    AndroidEngine::global().cancel_all_jobs();
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativePurgeTerminalJobs(
    _env: JNIEnv,
    _class: JClass,
) {
    let _ = AndroidEngine::global().purge_terminal_jobs();
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeGenerateThumbnailJson(
    mut env: JNIEnv,
    _class: JClass,
    cache_root: JString,
    source_path: JString,
    size: jint,
) -> jstring {
    let (Some(cache), Some(src)) = (
        read_jstring(&mut env, cache_root),
        read_jstring(&mut env, source_path),
    ) else {
        return to_jstring(&mut env, &json_error("Invalid thumbnail arguments"));
    };
    let clamped_size = size.max(32) as u32;
    let res = AndroidEngine::global().generate_thumbnail(
        Path::new(&cache),
        Path::new(&src),
        clamped_size,
        None,
    );
    let out = serde_json::to_string(&res).unwrap_or_else(|e| json_error(&e.to_string()));
    to_jstring(&mut env, &out)
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeParseRenameModifiersJson(
    mut env: JNIEnv,
    _class: JClass,
    file_name: JString,
) -> jstring {
    let Some(name) = read_jstring(&mut env, file_name) else {
        return to_jstring(&mut env, &json_error("Missing file name"));
    };
    let parsed = AndroidEngine::global().parse_rename_modifiers(&name);
    let out = serde_json::to_string(&parsed).unwrap_or_else(|e| json_error(&e.to_string()));
    to_jstring(&mut env, &out)
}

#[no_mangle]
pub extern "system" fn Java_com_zerofoundry_zeroconverter_bridge_NativeEngine_nativeCollectFolderFilesJson(
    mut env: JNIEnv,
    _class: JClass,
    folder_path: JString,
    recursive: jboolean,
) -> jstring {
    let Some(folder) = read_jstring(&mut env, folder_path) else {
        return to_jstring(&mut env, &json_error("Missing folder path"));
    };
    let collected = AndroidEngine::global()
        .collect_folder_files(Path::new(&folder), recursive == JNI_TRUE);
    let out = serde_json::to_string(&collected).unwrap_or_else(|e| json_error(&e.to_string()));
    to_jstring(&mut env, &out)
}
