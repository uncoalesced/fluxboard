// Engineered by uncoalesced

//! Coarse flat JNI boundary for `com.uncoalesced.stickykeys.nativecore.DecoderNative`.
//! Every export wraps execution inside `jni_guard::guard_jni_call` (`panic = "unwind"`).

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use jni::objects::{JByteArray, JClass, JFloatArray, JIntArray, JLongArray, JString};
use jni::sys::{jboolean, jfloat, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

use crate::decoder::engine::NativeDecoder;
use crate::decoder::{
    decode_flags, DecodeOptions, GlideSample, KeyLayout, KeyPos, PrivacyMode, DECODER_ABI_VERSION,
};
use crate::jni_guard;

static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);
static HANDLES: OnceLock<Mutex<HashMap<i64, Arc<NativeDecoder>>>> = OnceLock::new();

fn handles() -> &'static Mutex<HashMap<i64, Arc<NativeDecoder>>> {
    HANDLES.get_or_init(|| Mutex::new(HashMap::new()))
}

fn insert_handle(decoder: NativeDecoder) -> Result<i64, &'static str> {
    let mut map = handles().lock().map_err(|_| "handle table lock poisoned")?;
    let id = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
    map.insert(id, Arc::new(decoder));
    Ok(id)
}

fn get_handle(handle: i64) -> Option<Arc<NativeDecoder>> {
    if handle <= 0 {
        return None;
    }
    handles().lock().ok()?.get(&handle).cloned()
}

fn remove_handle(handle: i64) {
    if handle <= 0 {
        return;
    }
    if let Ok(mut map) = handles().lock() {
        map.remove(&handle);
    }
}

fn clear_and_throw(env: &mut JNIEnv, message: &str) {
    let _ = env.exception_clear();
    jni_guard::throw_native_exception(env, message);
}

fn read_opt_string(env: &mut JNIEnv, value: &JString) -> Result<Option<String>, String> {
    if value.is_null() {
        return Ok(None);
    }
    env.get_string(value)
        .map(|s| Some(s.into()))
        .map_err(|e| format!("failed to read jstring: {e}"))
}

fn read_jbyte_array(env: &JNIEnv, arr: &JByteArray) -> Result<Vec<u8>, String> {
    env.convert_byte_array(arr)
        .map_err(|e| format!("failed to copy byte array: {e}"))
}

fn read_jfloat_array(env: &JNIEnv, arr: &JFloatArray) -> Result<Vec<f32>, String> {
    if arr.is_null() {
        return Ok(Vec::new());
    }
    let len = env
        .get_array_length(arr)
        .map_err(|e| format!("failed to read float array length: {e}"))? as usize;
    let mut out = vec![0.0_f32; len];
    if len > 0 {
        env.get_float_array_region(arr, 0, &mut out)
            .map_err(|e| format!("failed to copy float array: {e}"))?;
    }
    Ok(out)
}

fn read_jint_array(env: &JNIEnv, arr: &JIntArray) -> Result<Vec<i32>, String> {
    if arr.is_null() {
        return Ok(Vec::new());
    }
    let len = env
        .get_array_length(arr)
        .map_err(|e| format!("failed to read int array length: {e}"))? as usize;
    let mut out = vec![0_i32; len];
    if len > 0 {
        env.get_int_array_region(arr, 0, &mut out)
            .map_err(|e| format!("failed to copy int array: {e}"))?;
    }
    Ok(out)
}

fn read_jlong_array(env: &JNIEnv, arr: &JLongArray) -> Result<Vec<i64>, String> {
    if arr.is_null() {
        return Ok(Vec::new());
    }
    let len = env
        .get_array_length(arr)
        .map_err(|e| format!("failed to read long array length: {e}"))? as usize;
    let mut out = vec![0_i64; len];
    if len > 0 {
        env.get_long_array_region(arr, 0, &mut out)
            .map_err(|e| format!("failed to copy long array: {e}"))?;
    }
    Ok(out)
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeAbiVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jint {
    jni_guard::guard_jni_call(&mut env, 0, |_env| DECODER_ABI_VERSION as jint)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeCreateFromFds(
    mut env: JNIEnv,
    _class: JClass,
    core_fd: jint,
    core_offset: jlong,
    core_len: jlong,
    delta_fd: jint,
    delta_offset: jlong,
    delta_len: jlong,
    bigram_fd: jint,
    bigram_offset: jlong,
    bigram_len: jlong,
) -> jlong {
    jni_guard::guard_jni_call(&mut env, 0, |env| {
        #[cfg(unix)]
        {
            if core_offset < 0 || core_len <= 0 {
                jni_guard::throw_native_exception(env, "invalid core fd offset/length");
                return 0;
            }
            if delta_fd >= 0 && (delta_offset < 0 || delta_len <= 0) {
                jni_guard::throw_native_exception(env, "invalid delta fd offset/length");
                return 0;
            }
            if bigram_fd >= 0 && (bigram_offset < 0 || bigram_len <= 0) {
                jni_guard::throw_native_exception(env, "invalid bigram fd offset/length");
                return 0;
            }
            let core_len_usize = match usize::try_from(core_len) {
                Ok(v) => v,
                Err(_) => {
                    jni_guard::throw_native_exception(env, "core length overflows usize");
                    return 0;
                }
            };
            let delta_len_usize = if delta_fd >= 0 {
                match usize::try_from(delta_len) {
                    Ok(v) => v,
                    Err(_) => {
                        jni_guard::throw_native_exception(env, "delta length overflows usize");
                        return 0;
                    }
                }
            } else {
                0
            };
            let bigram_len_usize = if bigram_fd >= 0 {
                match usize::try_from(bigram_len) {
                    Ok(v) => v,
                    Err(_) => {
                        jni_guard::throw_native_exception(env, "bigram length overflows usize");
                        return 0;
                    }
                }
            } else {
                0
            };
            let decoder = match NativeDecoder::from_fds(
                core_fd,
                core_offset as u64,
                core_len_usize,
                delta_fd,
                delta_offset.max(0) as u64,
                delta_len_usize,
                bigram_fd,
                bigram_offset.max(0) as u64,
                bigram_len_usize,
            ) {
                Ok(d) => d,
                Err(err) => {
                    jni_guard::throw_native_exception(env, &err);
                    return 0;
                }
            };
            match insert_handle(decoder) {
                Ok(id) => id,
                Err(err) => {
                    jni_guard::throw_native_exception(env, err);
                    0
                }
            }
        }
        #[cfg(not(unix))]
        {
            let _ = (
                core_fd,
                core_offset,
                core_len,
                delta_fd,
                delta_offset,
                delta_len,
                bigram_fd,
                bigram_offset,
                bigram_len,
            );
            jni_guard::throw_native_exception(
                env,
                "nativeCreateFromFds is only supported on Unix/Android",
            );
            0
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeCreateFromBuffers<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    core_bytes: JByteArray<'local>,
    delta_bytes: JByteArray<'local>,
    bigram_bytes: JByteArray<'local>,
) -> jlong {
    jni_guard::guard_jni_call(&mut env, 0, |env| {
        if core_bytes.is_null() {
            jni_guard::throw_native_exception(env, "coreBytes must not be null");
            return 0;
        }
        let core = match read_jbyte_array(env, &core_bytes) {
            Ok(v) => v,
            Err(e) => {
                jni_guard::throw_native_exception(env, &e);
                return 0;
            }
        };
        let delta = if delta_bytes.is_null() {
            None
        } else {
            match read_jbyte_array(env, &delta_bytes) {
                Ok(v) => Some(v),
                Err(e) => {
                    jni_guard::throw_native_exception(env, &e);
                    return 0;
                }
            }
        };
        let bigram = if bigram_bytes.is_null() {
            None
        } else {
            match read_jbyte_array(env, &bigram_bytes) {
                Ok(v) => Some(v),
                Err(e) => {
                    jni_guard::throw_native_exception(env, &e);
                    return 0;
                }
            }
        };
        match NativeDecoder::from_bytes(core, delta, bigram) {
            Ok(d) => match insert_handle(d) {
                Ok(id) => id,
                Err(err) => {
                    jni_guard::throw_native_exception(env, err);
                    0
                }
            },
            Err(e) => {
                jni_guard::throw_native_exception(env, &e);
                0
            }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeDestroy(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    jni_guard::guard_jni_call(&mut env, (), |_env| {
        remove_handle(handle);
    });
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeSetKeyLayout<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    layout_id_hash: jlong,
    chars: JIntArray<'local>,
    xs: JFloatArray<'local>,
    ys: JFloatArray<'local>,
) -> jboolean {
    jni_guard::guard_jni_call(&mut env, JNI_FALSE, |env| {
        let Some(decoder) = get_handle(handle) else {
            return JNI_FALSE;
        };
        let c_vec = match read_jint_array(env, &chars) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return JNI_FALSE;
            }
        };
        let x_vec = match read_jfloat_array(env, &xs) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return JNI_FALSE;
            }
        };
        let y_vec = match read_jfloat_array(env, &ys) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return JNI_FALSE;
            }
        };
        if c_vec.len() != x_vec.len() || c_vec.len() != y_vec.len() || c_vec.is_empty() {
            return JNI_FALSE;
        }
        let mut keys = Vec::with_capacity(c_vec.len());
        for i in 0..c_vec.len() {
            let code = c_vec[i];
            let x = x_vec[i];
            let y = y_vec[i];
            if (0..=0xFFFF).contains(&code) && x.is_finite() && y.is_finite() {
                keys.push(KeyPos {
                    ch: code as u16,
                    x,
                    y,
                });
            }
        }
        if keys.is_empty() {
            return JNI_FALSE;
        }
        decoder.set_key_layout(KeyLayout::from_keys(layout_id_hash as u64, keys));
        JNI_TRUE
    })
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeSetPrivacyMode(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    mode: jint,
) {
    jni_guard::guard_jni_call(&mut env, (), |_env| {
        if let Some(decoder) = get_handle(handle) {
            decoder.set_privacy_mode(PrivacyMode::from_i32(mode));
        }
    });
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeDecodeTap<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    typed_text: JString<'local>,
    prev_word: JString<'local>,
    two_words_back: JString<'local>,
    tap_chars: JIntArray<'local>,
    tap_off_xs: JFloatArray<'local>,
    tap_off_ys: JFloatArray<'local>,
    tap_timestamps: JLongArray<'local>,
    max_candidates: jint,
    flags: jint,
    privacy_mode: jint,
    now_ms: jlong,
) -> jstring {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        let Some(decoder) = get_handle(handle) else {
            return std::ptr::null_mut();
        };
        let typed = match read_opt_string(env, &typed_text) {
            Ok(v) => v.unwrap_or_default(),
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };
        let prev = match read_opt_string(env, &prev_word) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };
        let two = match read_opt_string(env, &two_words_back) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };

        // Keep JNI signature stable while skipping unused TapSample copies/allocs until
        // tap-level spatial scoring consumes them.
        let _ = (tap_chars, tap_off_xs, tap_off_ys, tap_timestamps);

        let opts = DecodeOptions {
            max_candidates: max_candidates.clamp(1, 16) as usize,
            auto_correct_enabled: (flags & decode_flags::AUTO_CORRECT_ENABLED) != 0,
            starts_clause: (flags & decode_flags::STARTS_CLAUSE) != 0,
            cap_sentence: (flags & decode_flags::CAP_SENTENCE) != 0,
            privacy_mode: PrivacyMode::from_i32(privacy_mode),
            now_ms,
        };
        let resp = decoder.decode_tap(&typed, prev.as_deref(), two.as_deref(), &[], opts);
        jni_guard::new_jstring_or_null(env, &resp.to_wire_string())
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeDecodeGlide<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    xs: JFloatArray<'local>,
    ys: JFloatArray<'local>,
    timestamps: JLongArray<'local>,
    prev_word: JString<'local>,
    two_words_back: JString<'local>,
    max_candidates: jint,
    flags: jint,
    privacy_mode: jint,
    now_ms: jlong,
) -> jstring {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        let Some(decoder) = get_handle(handle) else {
            return std::ptr::null_mut();
        };
        let x_vec = match read_jfloat_array(env, &xs) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };
        let y_vec = match read_jfloat_array(env, &ys) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };
        let t_vec = match read_jlong_array(env, &timestamps) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };
        let n = x_vec.len().min(y_vec.len());
        let mut samples = Vec::with_capacity(n);
        for i in 0..n {
            if x_vec[i].is_finite() && y_vec[i].is_finite() {
                samples.push(GlideSample {
                    x: x_vec[i],
                    y: y_vec[i],
                    timestamp_ms: t_vec.get(i).copied().unwrap_or(0),
                });
            }
        }
        let prev = match read_opt_string(env, &prev_word) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };
        let two = match read_opt_string(env, &two_words_back) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };
        let opts = DecodeOptions {
            max_candidates: max_candidates.clamp(1, 16) as usize,
            auto_correct_enabled: (flags & decode_flags::AUTO_CORRECT_ENABLED) != 0,
            starts_clause: (flags & decode_flags::STARTS_CLAUSE) != 0,
            cap_sentence: (flags & decode_flags::CAP_SENTENCE) != 0,
            privacy_mode: PrivacyMode::from_i32(privacy_mode),
            now_ms,
        };
        let resp = decoder.decode_glide(&samples, prev.as_deref(), two.as_deref(), opts);
        jni_guard::new_jstring_or_null(env, &resp.to_wire_string())
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeDecodeCompletions<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    prefix: JString<'local>,
    prev_word: JString<'local>,
    two_words_back: JString<'local>,
    max_candidates: jint,
    privacy_mode: jint,
    now_ms: jlong,
) -> jstring {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        let Some(decoder) = get_handle(handle) else {
            return std::ptr::null_mut();
        };
        let pref = match read_opt_string(env, &prefix) {
            Ok(v) => v.unwrap_or_default(),
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };
        let prev = match read_opt_string(env, &prev_word) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };
        let two = match read_opt_string(env, &two_words_back) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return std::ptr::null_mut();
            }
        };
        let opts = DecodeOptions {
            max_candidates: max_candidates.clamp(1, 16) as usize,
            privacy_mode: PrivacyMode::from_i32(privacy_mode),
            now_ms,
            ..DecodeOptions::default()
        };
        let resp = decoder.decode_completions(&pref, prev.as_deref(), two.as_deref(), opts);
        jni_guard::new_jstring_or_null(env, &resp.to_wire_string())
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeRecordCommit<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    word: JString<'local>,
    prev_word: JString<'local>,
    two_words_back: JString<'local>,
    increment: jint,
    now_ms: jlong,
    privacy_mode: jint,
) {
    jni_guard::guard_jni_call(&mut env, (), |env| {
        let Some(decoder) = get_handle(handle) else {
            return;
        };
        let w = match read_opt_string(env, &word) {
            Ok(Some(v)) => v,
            Ok(None) => return,
            Err(e) => {
                clear_and_throw(env, &e);
                return;
            }
        };
        let prev = match read_opt_string(env, &prev_word) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return;
            }
        };
        let two = match read_opt_string(env, &two_words_back) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return;
            }
        };
        decoder.record_commit(
            &w,
            prev.as_deref(),
            two.as_deref(),
            increment.max(0) as u32,
            now_ms,
            PrivacyMode::from_i32(privacy_mode),
        );
    });
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeRecordOverrideOrRevert<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    typed_word: JString<'local>,
    rejected_correction: JString<'local>,
    prev_word: JString<'local>,
    two_words_back: JString<'local>,
    now_ms: jlong,
    privacy_mode: jint,
) {
    jni_guard::guard_jni_call(&mut env, (), |env| {
        let Some(decoder) = get_handle(handle) else {
            return;
        };
        let typed = match read_opt_string(env, &typed_word) {
            Ok(Some(v)) => v,
            Ok(None) => return,
            Err(e) => {
                clear_and_throw(env, &e);
                return;
            }
        };
        let rejected = match read_opt_string(env, &rejected_correction) {
            Ok(Some(v)) => v,
            Ok(None) => return,
            Err(e) => {
                clear_and_throw(env, &e);
                return;
            }
        };
        let prev = match read_opt_string(env, &prev_word) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return;
            }
        };
        let two = match read_opt_string(env, &two_words_back) {
            Ok(v) => v,
            Err(e) => {
                clear_and_throw(env, &e);
                return;
            }
        };
        decoder.record_override_or_revert(
            &typed,
            &rejected,
            prev.as_deref(),
            two.as_deref(),
            now_ms,
            PrivacyMode::from_i32(privacy_mode),
        );
    });
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeRecordSpatialSample(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    layout_id_hash: jlong,
    ch: jint,
    dx: jfloat,
    dy: jfloat,
    is_glide: jboolean,
    privacy_mode: jint,
) {
    jni_guard::guard_jni_call(&mut env, (), |_env| {
        if let Some(decoder) = get_handle(handle) {
            if (0..=0xFFFF).contains(&ch) {
                decoder.record_spatial_sample(
                    layout_id_hash as u64,
                    ch as u16,
                    dx,
                    dy,
                    is_glide == JNI_TRUE,
                    PrivacyMode::from_i32(privacy_mode),
                );
            }
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeClearBloom(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    jni_guard::guard_jni_call(&mut env, (), |_env| {
        if let Some(decoder) = get_handle(handle) {
            decoder.clear_bloom();
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeHydrateBloom<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    wire_payload: JString<'local>,
) {
    jni_guard::guard_jni_call(&mut env, (), |env| {
        let Some(decoder) = get_handle(handle) else {
            return;
        };
        let payload = match read_opt_string(env, &wire_payload) {
            Ok(Some(v)) => v,
            Ok(None) => return,
            Err(e) => {
                clear_and_throw(env, &e);
                return;
            }
        };
        decoder.hydrate_bloom(&payload);
    });
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_DecoderNative_nativeUpdateThreshold(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    offset: jfloat,
) {
    jni_guard::guard_jni_call(&mut env, (), |_env| {
        if let Some(decoder) = get_handle(handle) {
            decoder.update_threshold(offset);
        }
    });
}
