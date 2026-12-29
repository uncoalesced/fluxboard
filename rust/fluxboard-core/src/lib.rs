// Engineered by uncoalesced

pub mod decoder;
pub mod gif_encoder;
pub mod jni_guard;
pub mod sticker_fx;

use jni::objects::JClass;
use jni::sys::jstring;
use jni::JNIEnv;

pub const CORE_VERSION: &str = env!("CARGO_PKG_VERSION");

/// Returns the compiled native core crate version.
pub fn core_version() -> &'static str {
    CORE_VERSION
}

/// Triggers a controlled panic inside `catch_jni_panic` and returns a status message
/// confirming unwinding was intercepted before crossing the FFI boundary.
pub fn probe_panic_guard() -> Result<String, String> {
    let probe: Result<(), String> = jni_guard::catch_jni_panic(|| {
        panic!("fluxboard panic guard probe");
    });
    match probe {
        Ok(()) => Err("panic guard failed to intercept panic".to_string()),
        Err(message) => Ok(format!("caught:{message}")),
    }
}

fn new_jstring_or_null(env: &mut JNIEnv, value: &str) -> jstring {
    match env.new_string(value) {
        Ok(s) => s.into_raw(),
        Err(err) => {
            jni_guard::throw_native_exception(env, &format!("failed to allocate jstring: {err}"));
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_FluxBoardNative_nativeCoreVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        new_jstring_or_null(env, core_version())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_FluxBoardNative_nativeProbePanicGuard(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        match probe_panic_guard() {
            Ok(status) => new_jstring_or_null(env, &status),
            Err(err) => {
                jni_guard::throw_native_exception(env, &err);
                std::ptr::null_mut()
            }
        }
    })
}

#[cfg(test)]
mod tests {
    use super::{core_version, probe_panic_guard};

    #[test]
    fn core_version_matches_cargo_pkg() {
        assert!(!core_version().is_empty());
        assert_eq!(core_version(), env!("CARGO_PKG_VERSION"));
    }

    #[test]
    fn probe_panic_guard_intercepts_panic() {
        assert_eq!(
            probe_panic_guard(),
            Ok("caught:fluxboard panic guard probe".to_string())
        );
    }
}
