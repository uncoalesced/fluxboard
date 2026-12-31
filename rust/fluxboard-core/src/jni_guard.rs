// Engineered by uncoalesced

use std::any::Any;
use std::panic::{catch_unwind, AssertUnwindSafe};

use jni::sys::jstring;
use jni::JNIEnv;

pub const NATIVE_CORE_EXCEPTION_CLASS: &str =
    "com/uncoalesced/stickykeys/nativecore/NativeCoreException";

/// Extracts a readable message from a panic payload without letting drop/format unwind.
fn format_panic_payload(payload: Box<dyn Any + Send>) -> String {
    let formatted = catch_unwind(AssertUnwindSafe(|| {
        if let Some(msg) = payload.downcast_ref::<&'static str>() {
            (*msg).to_string()
        } else if let Some(msg) = payload.downcast_ref::<String>() {
            msg.clone()
        } else {
            "unknown panic in fluxboard-core".to_string()
        }
    }));
    formatted.unwrap_or_else(|_| "panic in fluxboard-core".to_string())
}

/// Runs `f` inside `std::panic::catch_unwind` so Rust panics never unwind across JNI.
pub fn catch_jni_panic<T, F>(f: F) -> Result<T, String>
where
    F: FnOnce() -> T,
{
    catch_unwind(AssertUnwindSafe(f)).map_err(format_panic_payload)
}

/// Throws `NativeCoreException` on the active JNI environment when no exception is pending.
pub fn throw_native_exception(env: &mut JNIEnv, message: &str) {
    let _ = catch_unwind(AssertUnwindSafe(|| {
        if env.exception_check().unwrap_or(true) {
            return;
        }
        let _ = env.throw_new(NATIVE_CORE_EXCEPTION_CLASS, message);
    }));
}

/// Allocates a JNI `jstring` from `value`, or throws `NativeCoreException` and returns null.
pub fn new_jstring_or_null(env: &mut JNIEnv, value: &str) -> jstring {
    match env.new_string(value) {
        Ok(s) => s.into_raw(),
        Err(err) => {
            throw_native_exception(env, &format!("failed to allocate jstring: {err}"));
            std::ptr::null_mut()
        }
    }
}

/// Wraps a JNI entry point body so any panic is converted into `NativeCoreException`
/// and `fallback` is returned safely to the JVM.
pub fn guard_jni_call<'local, T, F>(env: &mut JNIEnv<'local>, fallback: T, f: F) -> T
where
    F: FnOnce(&mut JNIEnv<'local>) -> T,
{
    let result = catch_unwind(AssertUnwindSafe(|| {
        let env_ref: &mut JNIEnv<'local> = env;
        catch_jni_panic(|| f(env_ref))
    }));
    match result {
        Ok(Ok(value)) => value,
        Ok(Err(message)) => {
            throw_native_exception(env, &message);
            fallback
        }
        Err(_) => {
            throw_native_exception(env, "panic in fluxboard-core");
            fallback
        }
    }
}

#[cfg(test)]
mod tests {
    use super::catch_jni_panic;
    use std::panic::panic_any;

    #[test]
    fn catch_jni_panic_returns_ok_value() {
        let result = catch_jni_panic(|| 21 * 2);
        assert_eq!(result, Ok(42));
    }

    #[test]
    fn catch_jni_panic_catches_static_str_panic() {
        let result: Result<(), String> = catch_jni_panic(|| {
            panic!("boom");
        });
        assert_eq!(result, Err("boom".to_string()));
    }

    #[test]
    fn catch_jni_panic_catches_formatted_panic() {
        let code = 42;
        let result: Result<(), String> = catch_jni_panic(|| {
            panic!("error code {code}");
        });
        assert_eq!(result, Err("error code 42".to_string()));
    }

    #[test]
    fn catch_jni_panic_catches_non_string_payload() {
        let result: Result<(), String> = catch_jni_panic(|| {
            panic_any(99u32);
        });
        assert_eq!(result, Err("unknown panic in fluxboard-core".to_string()));
    }
}
