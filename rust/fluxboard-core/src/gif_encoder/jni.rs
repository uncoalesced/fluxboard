// Engineered by uncoalesced

//! JNI entry points for `com.uncoalesced.stickykeys.nativecore.GifEncoderNative`.
//! Every entry point is guarded by `jni_guard::guard_jni_call` so panics never
//! unwind across the FFI boundary.

use jni::objects::{JClass, JIntArray};
use jni::sys::{jbyteArray, jint};
use jni::JNIEnv;

use crate::gif_encoder::{
    encode_frame_chunk_i32, encode_frames_batch, GIF_ENCODER_ABI_VERSION,
};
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

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_GifEncoderNative_nativeEncodeFramesBatch<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    packed_argb: JIntArray<'local>,
    frame_count: jint,
    width: jint,
    height: jint,
    delays_cs: JIntArray<'local>,
) -> jbyteArray {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        match run_encode_frames_batch(env, &packed_argb, frame_count, width, height, &delays_cs) {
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

    let clamped_delay = delay_cs.clamp(0, u16::MAX as i32) as u16;
    let encoded = encode_frame_chunk_i32(&raw_i32, w, h, clamped_delay)?;

    let out = env
        .byte_array_from_slice(&encoded)
        .map_err(|e| format!("failed to allocate GIF output byte array: {e}"))?;
    Ok(out.into_raw())
}

fn run_encode_frames_batch<'local>(
    env: &JNIEnv<'local>,
    packed_argb: &JIntArray<'local>,
    frame_count: jint,
    width: jint,
    height: jint,
    delays_cs: &JIntArray<'local>,
) -> Result<jbyteArray, String> {
    if frame_count <= 0 {
        return Err("frame_count must be positive".to_string());
    }
    if width <= 0 || height <= 0 {
        return Err("width and height must be positive".to_string());
    }
    let count = frame_count as usize;
    let w = width as usize;
    let h = height as usize;
    let frame_pixels = w
        .checked_mul(h)
        .ok_or_else(|| "GIF frame dimensions overflow".to_string())?;
    let total_pixels = frame_pixels
        .checked_mul(count)
        .ok_or_else(|| "GIF batch pixel count overflows".to_string())?;
    if total_pixels > i32::MAX as usize {
        return Err("GIF batch pixel count exceeds JNI array limit".to_string());
    }

    let packed_len = env
        .get_array_length(packed_argb)
        .map_err(|e| format!("failed to read packedArgb length: {e}"))?;
    if packed_len < 0 || packed_len as usize != total_pixels {
        return Err(format!(
            "packedArgb length {packed_len} != {count}x{w}x{h} ({total_pixels})"
        ));
    }

    let delays_len = env
        .get_array_length(delays_cs)
        .map_err(|e| format!("failed to read delaysCs length: {e}"))?;
    if delays_len < 0 || delays_len as usize != count {
        return Err(format!("delaysCs length {delays_len} != {count}"));
    }

    let mut raw_i32 = vec![0i32; total_pixels];
    env.get_int_array_region(packed_argb, 0, &mut raw_i32)
        .map_err(|e| format!("failed to copy packedArgb: {e}"))?;

    let mut raw_delays = vec![0i32; count];
    env.get_int_array_region(delays_cs, 0, &mut raw_delays)
        .map_err(|e| format!("failed to copy delaysCs: {e}"))?;

    let frame_slices: Vec<(&[i32], u16)> = raw_i32
        .chunks_exact(frame_pixels)
        .zip(raw_delays.iter())
        .map(|(slice, &d)| (slice, d.clamp(0, u16::MAX as i32) as u16))
        .collect();

    let encoded_chunks = encode_frames_batch(&frame_slices, w, h)?;

    let mut total_bytes = 0usize;
    for chunk in &encoded_chunks {
        u32::try_from(chunk.len())
            .map_err(|_| "encoded GIF chunk exceeds u32 length".to_string())?;
        total_bytes = total_bytes
            .checked_add(4)
            .and_then(|n| n.checked_add(chunk.len()))
            .ok_or_else(|| "serialized GIF batch size overflows".to_string())?;
    }
    if total_bytes > i32::MAX as usize {
        return Err("serialized GIF batch exceeds JNI byte array limit".to_string());
    }

    let mut serialized = Vec::with_capacity(total_bytes);
    for chunk in &encoded_chunks {
        serialized.extend_from_slice(&(chunk.len() as u32).to_le_bytes());
        serialized.extend_from_slice(chunk);
    }

    let out = env
        .byte_array_from_slice(&serialized)
        .map_err(|e| format!("failed to allocate GIF batch output byte array: {e}"))?;
    Ok(out.into_raw())
}
