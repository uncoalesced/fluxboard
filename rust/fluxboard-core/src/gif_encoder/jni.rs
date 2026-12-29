// Engineered by uncoalesced

//! JNI entry points for `com.uncoalesced.stickykeys.nativecore.GifEncoderNative`.
//! Every entry point is guarded by `jni_guard::guard_jni_call` so panics never
//! unwind across the FFI boundary.

use jni::objects::{JClass, JIntArray};
use jni::sys::{jbyteArray, jint};
use jni::JNIEnv;

use crate::gif_encoder::{encode_frame_chunk, GIF_ENCODER_ABI_VERSION};
use crate::jni_guard;

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_GifEncoderNative_nativeAbiVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jint {
    jni_guard::guard_jni_call(&mut env, 0, |_env| GIF_ENCODER_ABI_VERSION as jint)
}

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_GifEncoderNative_nativeEncodeFrame<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    argb_pixels: JIntArray<'local>,
    width: jint,
    height: jint,
    delay_cs: jint,
) -> jbyteArray {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        match run_encode_frame(env, &argb_pixels, width, height, delay_cs) {
            Ok(arr) => arr,
            Err(message) => {
                jni_guard::throw_native_exception(env, &message);
                std::ptr::null_mut()
            }
        }
    })
}

fn run_encode_frame<'local>(
    env: &JNIEnv<'local>,
    argb_pixels: &JIntArray<'local>,
    width: jint,
    height: jint,
    delay_cs: jint,
) -> Result<jbyteArray, String> {
    if width <= 0 || height <= 0 {
        return Err("width and height must be positive".to_string());
    }
    let w = width as usize;
    let h = height as usize;
    let total = w
        .checked_mul(h)
        .ok_or_else(|| "GIF frame dimensions overflow".to_string())?;

    let arr_len = env
        .get_array_length(argb_pixels)
        .map_err(|e| format!("failed to read argbPixels length: {e}"))? as usize;
    if arr_len != total {
        return Err(format!("argbPixels length {arr_len} != {w}x{h}"));
    }

    let mut raw_i32 = vec![0i32; total];
    env.get_int_array_region(argb_pixels, 0, &mut raw_i32)
        .map_err(|e| format!("failed to copy argbPixels: {e}"))?;
    let pixels_u32: Vec<u32> = raw_i32.into_iter().map(|px| px as u32).collect();

    let clamped_delay = delay_cs.clamp(0, u16::MAX as i32) as u16;
    let encoded = encode_frame_chunk(&pixels_u32, w, h, clamped_delay)?;

    let out = env
        .byte_array_from_slice(&encoded)
        .map_err(|e| format!("failed to allocate GIF output byte array: {e}"))?;
    Ok(out.into_raw())
}
