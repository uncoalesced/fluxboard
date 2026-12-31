// Engineered by uncoalesced

//! JNI entry points for `com.uncoalesced.stickykeys.nativecore.TinyAsrNative`.
//! Every export is wrapped in `jni_guard::guard_jni_call` so panics never cross FFI.

use jni::objects::{JClass, JFloatArray, JObjectArray, JString};
use jni::sys::{jint, jlong, jobjectArray, jstring};
use jni::JNIEnv;

use crate::jni_guard;
use crate::tinyasr_bridge;

fn read_string(env: &mut JNIEnv, value: &JString, label: &str) -> Result<String, String> {
    if value.is_null() {
        return Err(format!("{label} must not be null"));
    }
    env.get_string(value)
        .map(Into::into)
        .map_err(|e| format!("failed to read {label}: {e}"))
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_TinyAsrNative_nativeTinyAsrLoad(
    mut env: JNIEnv,
    _class: JClass,
    asr_path: JString,
    vad_path: JString,
) -> jlong {
    jni_guard::guard_jni_call(&mut env, 0, |env| {
        let asr = match read_string(env, &asr_path, "asrPath") {
            Ok(s) => s,
            Err(err) => {
                jni_guard::throw_native_exception(env, &err);
                return 0;
            }
        };
        let vad = match read_string(env, &vad_path, "vadPath") {
            Ok(s) => s,
            Err(err) => {
                jni_guard::throw_native_exception(env, &err);
                return 0;
            }
        };
        match tinyasr_bridge::load_model(&asr, &vad) {
            Ok(handle) => handle,
            Err(err) => {
                jni_guard::throw_native_exception(env, &err);
                0
            }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_TinyAsrNative_nativeTinyAsrConfigureThreads(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jint {
    jni_guard::guard_jni_call(&mut env, 0, |env| {
        match tinyasr_bridge::configure_threads(handle) {
            Ok(threads) => threads,
            Err(err) => {
                jni_guard::throw_native_exception(env, &err);
                0
            }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_TinyAsrNative_nativeTinyAsrSupportedLanguages(
    mut env: JNIEnv,
    _class: JClass,
    model_handle: jlong,
) -> jobjectArray {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        let langs = match tinyasr_bridge::supported_languages(model_handle) {
            Ok(v) => v,
            Err(err) => {
                jni_guard::throw_native_exception(env, &err);
                return std::ptr::null_mut();
            }
        };
        let string_class = match env.find_class("java/lang/String") {
            Ok(c) => c,
            Err(err) => {
                jni_guard::throw_native_exception(env, &format!("String class lookup failed: {err}"));
                return std::ptr::null_mut();
            }
        };
        let empty = match env.new_string("") {
            Ok(s) => s,
            Err(err) => {
                jni_guard::throw_native_exception(env, &format!("jstring allocation failed: {err}"));
                return std::ptr::null_mut();
            }
        };
        let array: JObjectArray =
            match env.new_object_array(langs.len() as jint, string_class, empty) {
                Ok(a) => a,
                Err(err) => {
                    jni_guard::throw_native_exception(
                        env,
                        &format!("String[] allocation failed: {err}"),
                    );
                    return std::ptr::null_mut();
                }
            };
        for (idx, code) in langs.iter().enumerate() {
            match env.new_string(code) {
                Ok(jstr) => {
                    if let Err(err) = env.set_object_array_element(&array, idx as jint, jstr) {
                        jni_guard::throw_native_exception(
                            env,
                            &format!("String[] write failed: {err}"),
                        );
                        return std::ptr::null_mut();
                    }
                }
                Err(err) => {
                    jni_guard::throw_native_exception(
                        env,
                        &format!("jstring allocation failed: {err}"),
                    );
                    return std::ptr::null_mut();
                }
            }
        }
        array.into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_TinyAsrNative_nativeTinyAsrSessionStart(
    mut env: JNIEnv,
    _class: JClass,
    model_handle: jlong,
    lang_code: JString,
    beam_width: jint,
) -> jlong {
    jni_guard::guard_jni_call(&mut env, 0, |env| {
        let lang = match read_string(env, &lang_code, "langCode") {
            Ok(s) => s,
            Err(err) => {
                jni_guard::throw_native_exception(env, &err);
                return 0;
            }
        };
        match tinyasr_bridge::session_start(model_handle, &lang, beam_width) {
            Ok(handle) => handle,
            Err(err) => {
                jni_guard::throw_native_exception(env, &err);
                0
            }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_TinyAsrNative_nativeTinyAsrSessionFeed(
    mut env: JNIEnv,
    _class: JClass,
    session_handle: jlong,
    pcm_float: JFloatArray,
    length: jint,
) -> jstring {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        let pcm = if pcm_float.is_null() || length <= 0 {
            Vec::new()
        } else {
            let array_len = match env.get_array_length(&pcm_float) {
                Ok(n) => n.max(0) as usize,
                Err(err) => {
                    jni_guard::throw_native_exception(
                        env,
                        &format!("failed to read pcmFloat length: {err}"),
                    );
                    return std::ptr::null_mut();
                }
            };
            let copy_len = (length as usize).min(array_len);
            let mut buf = vec![0.0_f32; copy_len];
            if copy_len > 0 {
                if let Err(err) = env.get_float_array_region(&pcm_float, 0, &mut buf) {
                    jni_guard::throw_native_exception(
                        env,
                        &format!("failed to copy pcmFloat: {err}"),
                    );
                    return std::ptr::null_mut();
                }
            }
            buf
        };
        match tinyasr_bridge::session_feed(session_handle, &pcm) {
            Ok(json) => jni_guard::new_jstring_or_null(env, &json),
            Err(err) => {
                jni_guard::throw_native_exception(env, &err);
                std::ptr::null_mut()
            }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_TinyAsrNative_nativeTinyAsrSessionFinish(
    mut env: JNIEnv,
    _class: JClass,
    session_handle: jlong,
) -> jstring {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        match tinyasr_bridge::session_finish(session_handle) {
            Ok(json) => jni_guard::new_jstring_or_null(env, &json),
            Err(err) => {
                jni_guard::throw_native_exception(env, &err);
                std::ptr::null_mut()
            }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_TinyAsrNative_nativeTinyAsrSessionDestroy(
    mut env: JNIEnv,
    _class: JClass,
    session_handle: jlong,
) {
    jni_guard::guard_jni_call(&mut env, (), |_| {
        tinyasr_bridge::session_destroy(session_handle);
    });
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_TinyAsrNative_nativeTinyAsrUnload(
    mut env: JNIEnv,
    _class: JClass,
    model_handle: jlong,
) {
    jni_guard::guard_jni_call(&mut env, (), |_| {
        tinyasr_bridge::unload_model(model_handle);
    });
}
