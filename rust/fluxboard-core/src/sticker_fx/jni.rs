// Engineered by uncoalesced

//! JNI entry points for `com.uncoalesced.stickykeys.nativecore.StickerFxNative`.
//! Every entry point is guarded by `jni_guard::guard_jni_call` so panics never
//! unwind across the FFI boundary.

use jni::objects::{JClass, JFloatArray, JIntArray};
use jni::sys::{jint, jintArray};
use jni::JNIEnv;

use crate::jni_guard;
use crate::sticker_fx::{
    process_sticker_fx, LetterboxSpec, StickerFxOptions, STICKER_FX_ABI_VERSION,
};

const PARAMS_LEN: usize = 18;
const FLAG_APPLY_SIGMOID: i32 = 1 << 0;
const FLAG_MIN_MAX_NORMALIZE: i32 = 1 << 1;
const FLAG_DEFRINGE_ENABLED: i32 = 1 << 2;
const FLAG_AUTO_CROP_ENABLED: i32 = 1 << 3;

#[no_mangle]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_StickerFxNative_nativeAbiVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jint {
    jni_guard::guard_jni_call(&mut env, 0, |_env| STICKER_FX_ABI_VERSION as jint)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_uncoalesced_stickykeys_nativecore_StickerFxNative_nativeProcessCutout<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    source_rgba: JIntArray<'local>,
    src_width: jint,
    src_height: jint,
    raw_matte: JFloatArray<'local>,
    matte_width: jint,
    matte_height: jint,
    params: JIntArray<'local>,
    out_dims: JIntArray<'local>,
) -> jintArray {
    jni_guard::guard_jni_call(&mut env, std::ptr::null_mut(), |env| {
        match run_process_cutout(
            env,
            &source_rgba,
            src_width,
            src_height,
            &raw_matte,
            matte_width,
            matte_height,
            &params,
            &out_dims,
        ) {
            Ok(arr) => arr,
            Err(message) => {
                jni_guard::throw_native_exception(env, &message);
                std::ptr::null_mut()
            }
        }
    })
}

#[allow(clippy::too_many_arguments)]
fn run_process_cutout<'local>(
    env: &JNIEnv<'local>,
    source_rgba: &JIntArray<'local>,
    src_width: jint,
    src_height: jint,
    raw_matte: &JFloatArray<'local>,
    matte_width: jint,
    matte_height: jint,
    params: &JIntArray<'local>,
    out_dims: &JIntArray<'local>,
) -> Result<jintArray, String> {
    if src_width <= 0 || src_height <= 0 {
        return Err("srcWidth and srcHeight must be positive".to_string());
    }
    let src_w = src_width as usize;
    let src_h = src_height as usize;
    let total = src_w
        .checked_mul(src_h)
        .ok_or_else(|| "source dimensions overflow".to_string())?;

    let src_len = env
        .get_array_length(source_rgba)
        .map_err(|e| format!("failed to read sourceRgba length: {e}"))? as usize;
    if src_len != total {
        return Err(format!("sourceRgba length {src_len} != {src_w}x{src_h}"));
    }

    let params_len = env
        .get_array_length(params)
        .map_err(|e| format!("failed to read params length: {e}"))? as usize;
    if params_len < PARAMS_LEN {
        return Err(format!("params length {params_len} < {PARAMS_LEN}"));
    }

    let dims_len = env
        .get_array_length(out_dims)
        .map_err(|e| format!("failed to read outDims length: {e}"))? as usize;
    if dims_len < 2 {
        return Err(format!("outDims length {dims_len} < 2"));
    }

    let mut p = [0i32; PARAMS_LEN];
    env.get_int_array_region(params, 0, &mut p)
        .map_err(|e| format!("failed to copy params: {e}"))?;

    let mut src_i32 = vec![0i32; total];
    env.get_int_array_region(source_rgba, 0, &mut src_i32)
        .map_err(|e| format!("failed to copy sourceRgba: {e}"))?;
    let src_u32: Vec<u32> = src_i32.into_iter().map(|px| px as u32).collect();

    let matte_buf: Option<(Vec<f32>, usize, usize, LetterboxSpec)> = if raw_matte.is_null() {
        None
    } else {
        if matte_width <= 0 || matte_height <= 0 {
            return Err("matteWidth and matteHeight must be positive".to_string());
        }
        let mw = matte_width as usize;
        let mh = matte_height as usize;
        let mtotal = mw
            .checked_mul(mh)
            .ok_or_else(|| "matte dimensions overflow".to_string())?;
        let mlen = env
            .get_array_length(raw_matte)
            .map_err(|e| format!("failed to read rawMatte length: {e}"))? as usize;
        if mlen != mtotal {
            return Err(format!("rawMatte length {mlen} != {mw}x{mh}"));
        }
        let mut buf = vec![0.0_f32; mtotal];
        env.get_float_array_region(raw_matte, 0, &mut buf)
            .map_err(|e| format!("failed to copy rawMatte: {e}"))?;
        let letterbox = LetterboxSpec {
            pad_x: p[0].max(0) as usize,
            pad_y: p[1].max(0) as usize,
            content_width: p[2].max(1) as usize,
            content_height: p[3].max(1) as usize,
            target_width: p[4].max(1) as usize,
            target_height: p[5].max(1) as usize,
        };
        Some((buf, mw, mh, letterbox))
    };

    let flags = p[6];
    let opts = StickerFxOptions {
        apply_sigmoid: (flags & FLAG_APPLY_SIGMOID) != 0,
        min_max_normalize: (flags & FLAG_MIN_MAX_NORMALIZE) != 0,
        defringe_enabled: (flags & FLAG_DEFRINGE_ENABLED) != 0,
        auto_crop_enabled: (flags & FLAG_AUTO_CROP_ENABLED) != 0,
        feather_radius_px: p[7].clamp(0, 4) as usize,
        min_speckle_area_px: p[8].max(0) as usize,
        max_hole_area_px: p[9].max(0) as usize,
        outline_radius_px: p[10].clamp(0, 32) as usize,
        outline_argb: p[11] as u32,
        shadow_offset_x: p[12].clamp(-64, 64),
        shadow_offset_y: p[13].clamp(-64, 64),
        shadow_blur_px: p[14].clamp(0, 32) as usize,
        shadow_alpha: p[15].clamp(0, 255) as u8,
        crop_padding_px: p[16].clamp(0, 64) as usize,
        max_side_px: if p[17] <= 0 {
            512
        } else {
            p[17].min(2048) as usize
        },
    };

    let output = process_sticker_fx(
        &src_u32,
        src_w,
        src_h,
        matte_buf
            .as_ref()
            .map(|(buf, mw, mh, lb)| (buf.as_slice(), *mw, *mh, *lb)),
        &opts,
    )?;

    let out_len = output
        .rgba
        .len()
        .try_into()
        .map_err(|_| "output array too large".to_string())?;
    let out_arr = env
        .new_int_array(out_len)
        .map_err(|e| format!("failed to allocate output array: {e}"))?;
    let out_i32: Vec<jint> = output.rgba.into_iter().map(|px| px as jint).collect();
    env.set_int_array_region(&out_arr, 0, &out_i32)
        .map_err(|e| format!("failed to write output array: {e}"))?;
    let dims = [output.width as jint, output.height as jint];
    env.set_int_array_region(out_dims, 0, &dims)
        .map_err(|e| format!("failed to write outDims: {e}"))?;

    Ok(out_arr.into_raw())
}
