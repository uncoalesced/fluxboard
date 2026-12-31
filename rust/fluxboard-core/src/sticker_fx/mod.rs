// Engineered by uncoalesced

//! Pure-Rust post-ONNX and post-manual-erase sticker cleanup pipeline.
//!
//! Zero ML inference dependencies: operates strictly on flat ARGB buffers and
//! optional raw `f32` mattes produced by ONNX Runtime on Android.

pub mod edt;
mod jni;

pub const STICKER_FX_ABI_VERSION: u32 = 1;
pub const DEFAULT_MAX_SIDE_PX: usize = 512;
pub const DEFAULT_FG_THRESHOLD: u8 = 128;

/// Letterbox geometry used when feeding the source image into the ONNX tensor.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct LetterboxSpec {
    pub pad_x: usize,
    pub pad_y: usize,
    pub content_width: usize,
    pub content_height: usize,
    pub target_width: usize,
    pub target_height: usize,
}

/// Configuration for the unified sticker cleanup pipeline.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct StickerFxOptions {
    pub apply_sigmoid: bool,
    pub min_max_normalize: bool,
    pub feather_radius_px: usize,
    pub min_speckle_area_px: usize,
    pub max_hole_area_px: usize,
    pub defringe_enabled: bool,
    pub outline_radius_px: usize,
    pub outline_argb: u32,
    pub shadow_offset_x: i32,
    pub shadow_offset_y: i32,
    pub shadow_blur_px: usize,
    pub shadow_alpha: u8,
    pub auto_crop_enabled: bool,
    pub crop_padding_px: usize,
    pub max_side_px: usize,
}

impl Default for StickerFxOptions {
    fn default() -> Self {
        Self {
            apply_sigmoid: false,
            min_max_normalize: true,
            feather_radius_px: 1,
            min_speckle_area_px: 16,
            max_hole_area_px: 32,
            defringe_enabled: true,
            outline_radius_px: 0,
            outline_argb: 0xFFFFFFFF,
            shadow_offset_x: 0,
            shadow_offset_y: 0,
            shadow_blur_px: 0,
            shadow_alpha: 0,
            auto_crop_enabled: false,
            crop_padding_px: 0,
            max_side_px: DEFAULT_MAX_SIDE_PX,
        }
    }
}

/// Processed RGBA sticker buffer in packed Android ARGB (`0xAARRGGBB`) format.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StickerFxOutput {
    pub rgba: Vec<u32>,
    pub width: usize,
    pub height: usize,
}

#[inline]
fn argb_a(px: u32) -> u8 {
    ((px >> 24) & 0xFF) as u8
}

#[inline]
fn argb_r(px: u32) -> u8 {
    ((px >> 16) & 0xFF) as u8
}

#[inline]
fn argb_g(px: u32) -> u8 {
    ((px >> 8) & 0xFF) as u8
}

#[inline]
fn argb_b(px: u32) -> u8 {
    (px & 0xFF) as u8
}

#[inline]
fn pack_argb(a: u8, r: u8, g: u8, b: u8) -> u32 {
    ((a as u32) << 24) | ((r as u32) << 16) | ((g as u32) << 8) | (b as u32)
}

#[inline]
fn composite_over(fg: u32, bg: u32) -> u32 {
    let fa = argb_a(fg) as f32 / 255.0;
    let ba = argb_a(bg) as f32 / 255.0;
    let out_a = fa + ba * (1.0 - fa);
    if out_a <= 1e-6 {
        return 0;
    }
    let inv_a = 1.0 / out_a;
    let r = (argb_r(fg) as f32 * fa + argb_r(bg) as f32 * ba * (1.0 - fa)) * inv_a;
    let g = (argb_g(fg) as f32 * fa + argb_g(bg) as f32 * ba * (1.0 - fa)) * inv_a;
    let b = (argb_b(fg) as f32 * fa + argb_b(bg) as f32 * ba * (1.0 - fa)) * inv_a;
    pack_argb(
        (out_a * 255.0 + 0.5).clamp(0.0, 255.0) as u8,
        (r + 0.5).clamp(0.0, 255.0) as u8,
        (g + 0.5).clamp(0.0, 255.0) as u8,
        (b + 0.5).clamp(0.0, 255.0) as u8,
    )
}

/// Applies optional sigmoid (clamped to `[-88, 88]`) and optional min-max normalization.
/// Non-finite inputs are sanitized deterministically: `NaN` and `-Inf` map to `0.0`,
/// and `+Inf` maps to `1.0`, without distorting `min`/`max` of finite samples.
pub fn post_process_matte(
    raw: &[f32],
    apply_sigmoid: bool,
    min_max_normalize: bool,
) -> Vec<f32> {
    let mut out = Vec::with_capacity(raw.len());
    let mut min_v = f32::INFINITY;
    let mut max_v = f32::NEG_INFINITY;

    for &sample in raw {
        if !sample.is_finite() {
            out.push(if sample.is_sign_positive() && !sample.is_nan() {
                1.0
            } else {
                0.0
            });
            continue;
        }
        let v = if apply_sigmoid {
            let clamped = sample.clamp(-88.0, 88.0) as f64;
            (1.0 / (1.0 + (-clamped).exp())) as f32
        } else {
            sample
        };
        if v < min_v {
            min_v = v;
        }
        if v > max_v {
            max_v = v;
        }
        out.push(v);
    }

    if min_max_normalize {
        let range = max_v - min_v;
        let has_valid_range = min_v.is_finite() && max_v.is_finite() && range > 1e-6;
        if has_valid_range {
            let inv_range = 1.0 / range;
            for (dst, &orig) in out.iter_mut().zip(raw.iter()) {
                if !orig.is_finite() {
                    continue;
                }
                *dst = ((*dst - min_v) * inv_range).clamp(0.0, 1.0);
            }
        } else {
            for (dst, &orig) in out.iter_mut().zip(raw.iter()) {
                if orig.is_finite() {
                    *dst = 0.0;
                }
            }
        }
    } else {
        for v in &mut out {
            *v = v.clamp(0.0, 1.0);
        }
    }

    out
}

/// Unletterboxes a normalized `[0, 1]` matte and bilinearly resamples it to `(out_w, out_h)`.
pub fn unletterbox_and_resample_alpha(
    matte: &[f32],
    matte_width: usize,
    matte_height: usize,
    letterbox: LetterboxSpec,
    out_width: usize,
    out_height: usize,
) -> Vec<u8> {
    let Some(total) = out_width.checked_mul(out_height) else {
        return Vec::new();
    };
    let Some(matte_total) = matte_width.checked_mul(matte_height) else {
        return vec![0u8; total];
    };
    if total == 0 || matte_total == 0 || matte.len() < matte_total {
        return vec![0u8; total];
    }

    let mut alpha = vec![0u8; total];
    let sx = matte_width as f32 / letterbox.target_width.max(1) as f32;
    let sy = matte_height as f32 / letterbox.target_height.max(1) as f32;
    let content_x0 = letterbox.pad_x as f32 * sx;
    let content_y0 = letterbox.pad_y as f32 * sy;
    let content_w = letterbox.content_width as f32 * sx;
    let content_h = letterbox.content_height as f32 * sy;
    let max_x = matte_width - 1;
    let max_y = matte_height - 1;

    let x_ratio = if out_width > 1 {
        (content_w - 1.0).max(0.0) / (out_width - 1) as f32
    } else {
        0.0
    };
    let y_ratio = if out_height > 1 {
        (content_h - 1.0).max(0.0) / (out_height - 1) as f32
    } else {
        0.0
    };

    for y in 0..out_height {
        let src_y = (content_y0 + y as f32 * y_ratio).clamp(0.0, max_y as f32);
        let y0 = (src_y.floor() as usize).min(max_y);
        let y1 = (y0 + 1).min(max_y);
        let fy = src_y - y0 as f32;
        let row0 = y0 * matte_width;
        let row1 = y1 * matte_width;
        let out_row = y * out_width;

        for x in 0..out_width {
            let src_x = (content_x0 + x as f32 * x_ratio).clamp(0.0, max_x as f32);
            let x0 = (src_x.floor() as usize).min(max_x);
            let x1 = (x0 + 1).min(max_x);
            let fx = src_x - x0 as f32;

            let v00 = matte[row0 + x0];
            let v10 = matte[row0 + x1];
            let v01 = matte[row1 + x0];
            let v11 = matte[row1 + x1];

            let top = v00 + (v10 - v00) * fx;
            let bottom = v01 + (v11 - v01) * fx;
            let interp = (top + (bottom - top) * fy).clamp(0.0, 1.0);
            alpha[out_row + x] = (interp * 255.0 + 0.5).clamp(0.0, 255.0) as u8;
        }
    }

    alpha
}

/// Removes isolated 4-connected foreground islands smaller than `min_area_px`.
pub fn remove_speckles(
    alpha: &mut [u8],
    width: usize,
    height: usize,
    fg_threshold: u8,
    min_area_px: usize,
) {
    let Some(total) = width.checked_mul(height) else {
        return;
    };
    if min_area_px == 0 || total == 0 || total > u32::MAX as usize || alpha.len() < total {
        return;
    }

    let mut visited = vec![false; total];
    let mut queue: Vec<u32> = Vec::new();

    for start in 0..total {
        if visited[start] || alpha[start] < fg_threshold {
            continue;
        }
        queue.clear();
        queue.push(start as u32);
        visited[start] = true;
        let mut head = 0usize;

        while head < queue.len() {
            let idx = queue[head] as usize;
            head += 1;
            let x = idx % width;
            let y = idx / width;

            if x > 0 {
                let n = idx - 1;
                if !visited[n] && alpha[n] >= fg_threshold {
                    visited[n] = true;
                    queue.push(n as u32);
                }
            }
            if x + 1 < width {
                let n = idx + 1;
                if !visited[n] && alpha[n] >= fg_threshold {
                    visited[n] = true;
                    queue.push(n as u32);
                }
            }
            if y > 0 {
                let n = idx - width;
                if !visited[n] && alpha[n] >= fg_threshold {
                    visited[n] = true;
                    queue.push(n as u32);
                }
            }
            if y + 1 < height {
                let n = idx + width;
                if !visited[n] && alpha[n] >= fg_threshold {
                    visited[n] = true;
                    queue.push(n as u32);
                }
            }
        }

        if queue.len() < min_area_px {
            for &idx in &queue {
                alpha[idx as usize] = 0;
            }
        }
    }
}

/// Closes interior 4-connected background pinholes up to `max_hole_area_px` pixels.
pub fn fill_holes(
    alpha: &mut [u8],
    width: usize,
    height: usize,
    fg_threshold: u8,
    max_hole_area_px: usize,
) {
    let Some(total) = width.checked_mul(height) else {
        return;
    };
    if max_hole_area_px == 0 || total == 0 || total > u32::MAX as usize || alpha.len() < total {
        return;
    }

    let mut visited = vec![false; total];
    let mut queue: Vec<u32> = Vec::new();

    // Pre-mark all border-connected background pixels so exterior regions are never retained.
    for x in 0..width {
        let top = x;
        if !visited[top] && alpha[top] < fg_threshold {
            visited[top] = true;
            queue.push(top as u32);
        }
        let bottom = (height - 1) * width + x;
        if !visited[bottom] && alpha[bottom] < fg_threshold {
            visited[bottom] = true;
            queue.push(bottom as u32);
        }
    }
    for y in 1..height.saturating_sub(1) {
        let left = y * width;
        if !visited[left] && alpha[left] < fg_threshold {
            visited[left] = true;
            queue.push(left as u32);
        }
        let right = left + width - 1;
        if !visited[right] && alpha[right] < fg_threshold {
            visited[right] = true;
            queue.push(right as u32);
        }
    }
    let mut head = 0usize;
    while head < queue.len() {
        let idx = queue[head] as usize;
        head += 1;
        let x = idx % width;
        let y = idx / width;
        if x > 0 {
            let n = idx - 1;
            if !visited[n] && alpha[n] < fg_threshold {
                visited[n] = true;
                queue.push(n as u32);
            }
        }
        if x + 1 < width {
            let n = idx + 1;
            if !visited[n] && alpha[n] < fg_threshold {
                visited[n] = true;
                queue.push(n as u32);
            }
        }
        if y > 0 {
            let n = idx - width;
            if !visited[n] && alpha[n] < fg_threshold {
                visited[n] = true;
                queue.push(n as u32);
            }
        }
        if y + 1 < height {
            let n = idx + width;
            if !visited[n] && alpha[n] < fg_threshold {
                visited[n] = true;
                queue.push(n as u32);
            }
        }
    }

    // Any remaining unvisited background component is strictly interior.
    for start in 0..total {
        if visited[start] || alpha[start] >= fg_threshold {
            continue;
        }
        queue.clear();
        queue.push(start as u32);
        visited[start] = true;
        head = 0;

        while head < queue.len() {
            let idx = queue[head] as usize;
            head += 1;
            let x = idx % width;
            let y = idx / width;

            if x > 0 {
                let n = idx - 1;
                if !visited[n] && alpha[n] < fg_threshold {
                    visited[n] = true;
                    queue.push(n as u32);
                }
            }
            if x + 1 < width {
                let n = idx + 1;
                if !visited[n] && alpha[n] < fg_threshold {
                    visited[n] = true;
                    queue.push(n as u32);
                }
            }
            if y > 0 {
                let n = idx - width;
                if !visited[n] && alpha[n] < fg_threshold {
                    visited[n] = true;
                    queue.push(n as u32);
                }
            }
            if y + 1 < height {
                let n = idx + width;
                if !visited[n] && alpha[n] < fg_threshold {
                    visited[n] = true;
                    queue.push(n as u32);
                }
            }
        }

        if queue.len() <= max_hole_area_px {
            for &idx in &queue {
                alpha[idx as usize] = 255;
            }
        }
    }
}

/// Edge-aware separable alpha feathering that keeps flat interiors opaque and exteriors clear.
pub fn edge_aware_feather(alpha: &[u8], width: usize, height: usize, radius: usize) -> Vec<u8> {
    let total = width.saturating_mul(height);
    if radius == 0 || total == 0 || alpha.len() < total {
        return alpha.to_vec();
    }
    let r = radius.min(4) as isize;
    let mut horiz = vec![0u8; total];
    let mut out = vec![0u8; total];

    // Horizontal tent-weighted pass.
    for y in 0..height {
        let row = y * width;
        for x in 0..width {
            let center = alpha[row + x];
            let mut sum = 0u32;
            let mut weight_sum = 0u32;
            let x0 = (x as isize - r).max(0) as usize;
            let x1 = (x as isize + r).min(width as isize - 1) as usize;
            for ix in x0..=x1 {
                let dist = (ix as isize - x as isize).unsigned_abs();
                let w = (r as usize + 1 - dist) as u32;
                sum += alpha[row + ix] as u32 * w;
                weight_sum += w;
            }
            // Keep completely uniform neighborhoods exact to avoid drifting solid edges.
            if sum == 0 {
                horiz[row + x] = 0;
            } else if sum == 255 * weight_sum {
                horiz[row + x] = 255;
            } else {
                let blurred = (sum + weight_sum / 2) / weight_sum;
                let edge_dist = (center as i32 - blurred as i32).abs();
                let keep_center = if edge_dist <= 8 { 0 } else { 1 };
                let blended = if keep_center == 0 {
                    blurred
                } else {
                    (blurred * 3 + center as u32) / 4
                };
                horiz[row + x] = blended.min(255) as u8;
            }
        }
    }

    // Vertical tent-weighted pass.
    for y in 0..height {
        let y0 = (y as isize - r).max(0) as usize;
        let y1 = (y as isize + r).min(height as isize - 1) as usize;
        let out_row = y * width;
        for x in 0..width {
            let center = horiz[out_row + x];
            let mut sum = 0u32;
            let mut weight_sum = 0u32;
            for iy in y0..=y1 {
                let dist = (iy as isize - y as isize).unsigned_abs();
                let w = (r as usize + 1 - dist) as u32;
                sum += horiz[iy * width + x] as u32 * w;
                weight_sum += w;
            }
            if sum == 0 {
                out[out_row + x] = 0;
            } else if sum == 255 * weight_sum {
                out[out_row + x] = 255;
            } else {
                let blurred = (sum + weight_sum / 2) / weight_sum;
                let edge_dist = (center as i32 - blurred as i32).abs();
                let blended = if edge_dist <= 8 {
                    blurred
                } else {
                    (blurred * 3 + center as u32) / 4
                };
                out[out_row + x] = blended.min(255) as u8;
            }
        }
    }

    out
}

/// Suppresses background halo bleed along semi-transparent boundary pixels by pulling RGB
/// toward nearby opaque foreground pixels. Clears RGB where alpha is zero.
pub fn defringe_boundary(rgba: &mut [u32], alpha: &[u8], width: usize, height: usize) {
    let total = width.saturating_mul(height);
    if total == 0 || rgba.len() < total || alpha.len() < total {
        return;
    }

    let snapshot = rgba[..total].to_vec();
    for y in 0..height {
        let row = y * width;
        for x in 0..width {
            let idx = row + x;
            let a = alpha[idx];
            if a == 0 {
                rgba[idx] = 0;
                continue;
            }
            if a >= 245 {
                let px = snapshot[idx];
                rgba[idx] = pack_argb(a, argb_r(px), argb_g(px), argb_b(px));
                continue;
            }

            let mut sum_r = 0u32;
            let mut sum_g = 0u32;
            let mut sum_b = 0u32;
            let mut sum_w = 0u32;

            let y0 = y.saturating_sub(3);
            let y1 = (y + 3).min(height - 1);
            let x0 = x.saturating_sub(3);
            let x1 = (x + 3).min(width - 1);
            for ny in y0..=y1 {
                let nrow = ny * width;
                for nx in x0..=x1 {
                    let nidx = nrow + nx;
                    let na = alpha[nidx];
                    if na >= 220 {
                        let dx = nx.abs_diff(x);
                        let dy = ny.abs_diff(y);
                        let dist_sq = (dx * dx + dy * dy).max(1);
                        let w = (na as u32) / dist_sq as u32;
                        if w > 0 {
                            let npx = snapshot[nidx];
                            sum_r += argb_r(npx) as u32 * w;
                            sum_g += argb_g(npx) as u32 * w;
                            sum_b += argb_b(npx) as u32 * w;
                            sum_w += w;
                        }
                    }
                }
            }

            let px = snapshot[idx];
            if sum_w > 0 {
                let fg_r = sum_r as f32 / sum_w as f32;
                let fg_g = sum_g as f32 / sum_w as f32;
                let fg_b = sum_b as f32 / sum_w as f32;
                let strength = (255.0 - a as f32) / 255.0;
                let r = argb_r(px) as f32 * (1.0 - strength) + fg_r * strength;
                let g = argb_g(px) as f32 * (1.0 - strength) + fg_g * strength;
                let b = argb_b(px) as f32 * (1.0 - strength) + fg_b * strength;
                rgba[idx] = pack_argb(
                    a,
                    (r + 0.5).clamp(0.0, 255.0) as u8,
                    (g + 0.5).clamp(0.0, 255.0) as u8,
                    (b + 0.5).clamp(0.0, 255.0) as u8,
                );
            } else {
                rgba[idx] = pack_argb(a, argb_r(px), argb_g(px), argb_b(px));
            }
        }
    }
}

/// Returns tight `(x, y, width, height)` bounds for pixels with `alpha > min_alpha`.
pub fn tight_crop_bounds(
    alpha: &[u8],
    width: usize,
    height: usize,
    min_alpha: u8,
) -> Option<(usize, usize, usize, usize)> {
    let total = width.saturating_mul(height);
    if total == 0 || alpha.len() < total {
        return None;
    }

    let mut min_x = width;
    let mut min_y = height;
    let mut max_x = 0usize;
    let mut max_y = 0usize;
    let mut found = false;

    for y in 0..height {
        let row = y * width;
        for x in 0..width {
            if alpha[row + x] > min_alpha {
                if !found {
                    min_x = x;
                    max_x = x;
                    min_y = y;
                    max_y = y;
                    found = true;
                } else {
                    if x < min_x {
                        min_x = x;
                    }
                    if x > max_x {
                        max_x = x;
                    }
                    if y < min_y {
                        min_y = y;
                    }
                    if y > max_y {
                        max_y = y;
                    }
                }
            }
        }
    }

    if !found {
        None
    } else {
        Some((min_x, min_y, max_x - min_x + 1, max_y - min_y + 1))
    }
}

fn crop_rgba(
    src: &[u32],
    src_w: usize,
    x: usize,
    y: usize,
    crop_w: usize,
    crop_h: usize,
) -> Vec<u32> {
    let mut out = vec![0u32; crop_w * crop_h];
    for row in 0..crop_h {
        let src_start = (y + row) * src_w + x;
        let dst_start = row * crop_w;
        out[dst_start..dst_start + crop_w].copy_from_slice(&src[src_start..src_start + crop_w]);
    }
    out
}

/// Computes aspect-preserving dimensions fitting inside `(max_w, max_h)` without upscaling.
pub fn fit_within_box(src_w: usize, src_h: usize, max_w: usize, max_h: usize) -> (usize, usize) {
    if src_w == 0 || src_h == 0 || max_w == 0 || max_h == 0 {
        return (src_w.max(1), src_h.max(1));
    }
    if src_w <= max_w && src_h <= max_h {
        return (src_w, src_h);
    }
    let scale = (max_w as f32 / src_w as f32).min(max_h as f32 / src_h as f32);
    let out_w = (src_w as f32 * scale).round().max(1.0) as usize;
    let out_h = (src_h as f32 * scale).round().max(1.0) as usize;
    (out_w.min(max_w), out_h.min(max_h))
}

#[inline]
fn sinc(x: f32) -> f32 {
    if x.abs() < 1e-6 {
        1.0
    } else {
        let pix = std::f32::consts::PI * x;
        pix.sin() / pix
    }
}

#[inline]
fn lanczos3_weight(x: f32) -> f32 {
    let ax = x.abs();
    if ax >= 3.0 {
        0.0
    } else {
        sinc(ax) * sinc(ax / 3.0)
    }
}

/// Two-pass separable Lanczos3 resize in premultiplied alpha space.
pub fn resize_rgba_lanczos3(
    src: &[u32],
    src_w: usize,
    src_h: usize,
    dst_w: usize,
    dst_h: usize,
) -> Vec<u32> {
    let Some(src_total) = src_w.checked_mul(src_h) else {
        return Vec::new();
    };
    let Some(dst_total) = dst_w.checked_mul(dst_h) else {
        return Vec::new();
    };
    if src_total == 0 || dst_total == 0 || src.len() < src_total {
        return Vec::new();
    }
    if src_w == dst_w && src_h == dst_h {
        return src[..src_total].to_vec();
    }

    // Horizontal pass into premultiplied [f32; 4].
    let mut temp = vec![[0.0_f32; 4]; dst_w * src_h];
    let x_scale = src_w as f32 / dst_w as f32;
    let x_support_scale = x_scale.max(1.0);
    let x_radius = 3.0 * x_support_scale;

    for dx in 0..dst_w {
        let center = (dx as f32 + 0.5) * x_scale - 0.5;
        let start = (center - x_radius).floor().max(0.0) as usize;
        let end = (center + x_radius).ceil().min((src_w - 1) as f32) as usize;
        let mut weights = Vec::with_capacity(end - start + 1);
        let mut weight_sum = 0.0_f32;
        for sx in start..=end {
            let w = lanczos3_weight((sx as f32 - center) / x_support_scale);
            weights.push(w);
            weight_sum += w;
        }
        let inv_w = if weight_sum.abs() > 1e-6 {
            1.0 / weight_sum
        } else {
            1.0
        };

        for sy in 0..src_h {
            let srow = sy * src_w;
            let mut acc = [0.0_f32; 4];
            for (offset, &w) in weights.iter().enumerate() {
                let px = src[srow + start + offset];
                let a = argb_a(px) as f32 / 255.0;
                acc[0] += argb_r(px) as f32 * a * w;
                acc[1] += argb_g(px) as f32 * a * w;
                acc[2] += argb_b(px) as f32 * a * w;
                acc[3] += a * w;
            }
            let d = &mut temp[sy * dst_w + dx];
            d[0] = acc[0] * inv_w;
            d[1] = acc[1] * inv_w;
            d[2] = acc[2] * inv_w;
            d[3] = acc[3] * inv_w;
        }
    }

    // Vertical pass and un-premultiply.
    let mut out = vec![0u32; dst_w * dst_h];
    let y_scale = src_h as f32 / dst_h as f32;
    let y_support_scale = y_scale.max(1.0);
    let y_radius = 3.0 * y_support_scale;

    for dy in 0..dst_h {
        let center = (dy as f32 + 0.5) * y_scale - 0.5;
        let start = (center - y_radius).floor().max(0.0) as usize;
        let end = (center + y_radius).ceil().min((src_h - 1) as f32) as usize;
        let mut weights = Vec::with_capacity(end - start + 1);
        let mut weight_sum = 0.0_f32;
        for sy in start..=end {
            let w = lanczos3_weight((sy as f32 - center) / y_support_scale);
            weights.push(w);
            weight_sum += w;
        }
        let inv_w = if weight_sum.abs() > 1e-6 {
            1.0 / weight_sum
        } else {
            1.0
        };

        let drow = dy * dst_w;
        for dx in 0..dst_w {
            let mut acc = [0.0_f32; 4];
            for (offset, &w) in weights.iter().enumerate() {
                let p = temp[(start + offset) * dst_w + dx];
                acc[0] += p[0] * w;
                acc[1] += p[1] * w;
                acc[2] += p[2] * w;
                acc[3] += p[3] * w;
            }
            let a = (acc[3] * inv_w).clamp(0.0, 1.0);
            if a <= 1.0 / 510.0 {
                out[drow + dx] = 0;
            } else {
                let inv_a = inv_w / a;
                let r = (acc[0] * inv_a + 0.5).clamp(0.0, 255.0) as u8;
                let g = (acc[1] * inv_a + 0.5).clamp(0.0, 255.0) as u8;
                let b = (acc[2] * inv_a + 0.5).clamp(0.0, 255.0) as u8;
                out[drow + dx] = pack_argb((a * 255.0 + 0.5).clamp(0.0, 255.0) as u8, r, g, b);
            }
        }
    }

    out
}

fn box_blur_u8_once(src: &[u8], dst: &mut [u8], tmp: &mut [u8], w: usize, h: usize, radius: usize) {
    if radius == 0 || w == 0 || h == 0 {
        dst[..w * h].copy_from_slice(&src[..w * h]);
        return;
    }
    let r = radius as isize;
    for y in 0..h {
        let row = y * w;
        for x in 0..w {
            let x0 = (x as isize - r).max(0) as usize;
            let x1 = (x as isize + r).min(w as isize - 1) as usize;
            let mut sum = 0u32;
            for ix in x0..=x1 {
                sum += src[row + ix] as u32;
            }
            let count = (x1 - x0 + 1) as u32;
            tmp[row + x] = ((sum + count / 2) / count) as u8;
        }
    }
    for y in 0..h {
        let y0 = (y as isize - r).max(0) as usize;
        let y1 = (y as isize + r).min(h as isize - 1) as usize;
        let row = y * w;
        for x in 0..w {
            let mut sum = 0u32;
            for iy in y0..=y1 {
                sum += tmp[iy * w + x] as u32;
            }
            let count = (y1 - y0 + 1) as u32;
            dst[row + x] = ((sum + count / 2) / count) as u8;
        }
    }
}

/// Applies an anti-aliased EDT solid sticker outline and optional soft drop shadow.
pub fn apply_outline_and_shadow(
    src: &[u32],
    width: usize,
    height: usize,
    opts: &StickerFxOptions,
) -> StickerFxOutput {
    let outline_enabled = opts.outline_radius_px > 0 && argb_a(opts.outline_argb) > 0;
    let shadow_enabled = opts.shadow_alpha > 0
        && (opts.shadow_offset_x != 0 || opts.shadow_offset_y != 0 || opts.shadow_blur_px > 0);

    if !outline_enabled && !shadow_enabled {
        return StickerFxOutput {
            rgba: src[..width * height].to_vec(),
            width,
            height,
        };
    }

    let outline_pad = if outline_enabled {
        opts.outline_radius_px + 1
    } else {
        0
    };
    let shadow_blur_pad = if shadow_enabled {
        opts.shadow_blur_px * 2
    } else {
        0
    };
    let pad_left = (outline_pad as isize)
        .max(outline_pad.saturating_add(shadow_blur_pad) as isize - opts.shadow_offset_x as isize)
        .max(0) as usize;
    let pad_right = (outline_pad as isize)
        .max(outline_pad.saturating_add(shadow_blur_pad) as isize + opts.shadow_offset_x as isize)
        .max(0) as usize;
    let pad_top = (outline_pad as isize)
        .max(outline_pad.saturating_add(shadow_blur_pad) as isize - opts.shadow_offset_y as isize)
        .max(0) as usize;
    let pad_bottom = (outline_pad as isize)
        .max(outline_pad.saturating_add(shadow_blur_pad) as isize + opts.shadow_offset_y as isize)
        .max(0) as usize;

    let out_w = width + pad_left + pad_right;
    let out_h = height + pad_top + pad_bottom;
    let total = out_w * out_h;

    let mut fg_canvas = vec![0u32; total];
    let mut fg_alpha = vec![0u8; total];
    for y in 0..height {
        let srow = y * width;
        let drow = (y + pad_top) * out_w + pad_left;
        for x in 0..width {
            let px = src[srow + x];
            fg_canvas[drow + x] = px;
            fg_alpha[drow + x] = argb_a(px);
        }
    }

    // Layer 1: foreground + optional EDT outline.
    let mut sticker_layer = vec![0u32; total];
    if outline_enabled {
        let dist = edt::distance_to_foreground(&fg_alpha, out_w, out_h, DEFAULT_FG_THRESHOLD);
        let r_edge = opts.outline_radius_px as f32 + 0.5;
        let out_a_base = argb_a(opts.outline_argb) as f32;
        let out_r = argb_r(opts.outline_argb);
        let out_g = argb_g(opts.outline_argb);
        let out_b = argb_b(opts.outline_argb);

        for i in 0..total {
            let fg = fg_canvas[i];
            let cov = (r_edge - dist[i]).clamp(0.0, 1.0);
            if cov > 0.0 {
                let oa = (cov * out_a_base + 0.5).clamp(0.0, 255.0) as u8;
                let outline_px = pack_argb(oa, out_r, out_g, out_b);
                sticker_layer[i] = composite_over(fg, outline_px);
            } else {
                sticker_layer[i] = fg;
            }
        }
    } else {
        sticker_layer.copy_from_slice(&fg_canvas);
    }

    if !shadow_enabled {
        return StickerFxOutput {
            rgba: sticker_layer,
            width: out_w,
            height: out_h,
        };
    }

    // Layer 2: shifted + double-blurred drop shadow behind sticker layer.
    let mut silhouette = vec![0u8; total];
    for y in 0..out_h {
        let sy = y as i32 - opts.shadow_offset_y;
        if sy < 0 || sy >= out_h as i32 {
            continue;
        }
        let srow = sy as usize * out_w;
        let drow = y * out_w;
        for x in 0..out_w {
            let sx = x as i32 - opts.shadow_offset_x;
            if sx < 0 || sx >= out_w as i32 {
                continue;
            }
            silhouette[drow + x] = argb_a(sticker_layer[srow + sx as usize]);
        }
    }

    let mut blur_a = vec![0u8; total];
    let mut blur_tmp = vec![0u8; total];
    let mut blur_b = vec![0u8; total];
    if opts.shadow_blur_px > 0 {
        box_blur_u8_once(
            &silhouette,
            &mut blur_a,
            &mut blur_tmp,
            out_w,
            out_h,
            opts.shadow_blur_px,
        );
        box_blur_u8_once(
            &blur_a,
            &mut blur_b,
            &mut blur_tmp,
            out_w,
            out_h,
            opts.shadow_blur_px,
        );
    } else {
        blur_b.copy_from_slice(&silhouette);
    }

    let mut out = vec![0u32; total];
    let sa_scale = opts.shadow_alpha as u32;
    for i in 0..total {
        let sa = ((blur_b[i] as u32 * sa_scale + 127) / 255) as u8;
        let shadow_px = pack_argb(sa, 0, 0, 0);
        out[i] = composite_over(sticker_layer[i], shadow_px);
    }

    StickerFxOutput {
        rgba: out,
        width: out_w,
        height: out_h,
    }
}

/// Runs the full sticker cleanup pipeline on `source_rgba`.
///
/// When `raw_matte` is `Some`, the matte is sigmoid/normalized, unletterboxed, and
/// multiplied with the source alpha channel. When `None`, the alpha channel already
/// present in `source_rgba` is cleaned directly (for manual-erase post-processing).
pub fn process_sticker_fx(
    source_rgba: &[u32],
    src_width: usize,
    src_height: usize,
    raw_matte: Option<(&[f32], usize, usize, LetterboxSpec)>,
    opts: &StickerFxOptions,
) -> Result<StickerFxOutput, String> {
    if src_width == 0 || src_height == 0 {
        return Err("source dimensions must be positive".to_string());
    }
    let total = src_width
        .checked_mul(src_height)
        .ok_or_else(|| "source dimensions overflow".to_string())?;
    if source_rgba.len() != total {
        return Err(format!(
            "source_rgba length {} does not match {}x{}",
            source_rgba.len(),
            src_width,
            src_height
        ));
    }

    let mut alpha = match raw_matte {
        Some((matte, mw, mh, letterbox)) => {
            let expected = mw
                .checked_mul(mh)
                .ok_or_else(|| "matte dimensions overflow".to_string())?;
            if matte.len() != expected {
                return Err(format!(
                    "raw_matte length {} does not match {}x{}",
                    matte.len(),
                    mw,
                    mh
                ));
            }
            let normalized = post_process_matte(matte, opts.apply_sigmoid, opts.min_max_normalize);
            unletterbox_and_resample_alpha(
                &normalized,
                mw,
                mh,
                letterbox,
                src_width,
                src_height,
            )
        }
        None => source_rgba.iter().map(|&px| argb_a(px)).collect(),
    };

    if opts.min_speckle_area_px > 0 {
        remove_speckles(
            &mut alpha,
            src_width,
            src_height,
            DEFAULT_FG_THRESHOLD,
            opts.min_speckle_area_px,
        );
    }

    if opts.max_hole_area_px > 0 {
        fill_holes(
            &mut alpha,
            src_width,
            src_height,
            DEFAULT_FG_THRESHOLD,
            opts.max_hole_area_px,
        );
    }

    if opts.feather_radius_px > 0 {
        alpha = edge_aware_feather(&alpha, src_width, src_height, opts.feather_radius_px);
    }

    let mut working = vec![0u32; total];
    let has_raw_matte = raw_matte.is_some();
    for i in 0..total {
        let px = source_rgba[i];
        let out_a = if has_raw_matte {
            let src_a = argb_a(px) as u32;
            ((src_a * alpha[i] as u32 + 127) / 255) as u8
        } else {
            alpha[i]
        };
        working[i] = pack_argb(out_a, argb_r(px), argb_g(px), argb_b(px));
        alpha[i] = out_a;
    }

    if opts.defringe_enabled {
        defringe_boundary(&mut working, &alpha, src_width, src_height);
    }

    let (mut cur_rgba, mut cur_w, mut cur_h) = if opts.auto_crop_enabled {
        match tight_crop_bounds(&alpha, src_width, src_height, 0) {
            Some((cx, cy, cw, ch)) => (crop_rgba(&working, src_width, cx, cy, cw, ch), cw, ch),
            None => (working, src_width, src_height),
        }
    } else {
        (working, src_width, src_height)
    };

    let max_side = opts.max_side_px.max(1);
    let outline_pad = if opts.outline_radius_px > 0 && argb_a(opts.outline_argb) > 0 {
        opts.outline_radius_px + 1
    } else {
        0
    };
    let shadow_enabled = opts.shadow_alpha > 0
        && (opts.shadow_offset_x != 0 || opts.shadow_offset_y != 0 || opts.shadow_blur_px > 0);
    let shadow_pad = if shadow_enabled {
        opts.shadow_blur_px * 2
    } else {
        0
    };
    let extra_x = outline_pad * 2 + shadow_pad * 2 + opts.shadow_offset_x.unsigned_abs() as usize;
    let extra_y = outline_pad * 2 + shadow_pad * 2 + opts.shadow_offset_y.unsigned_abs() as usize;
    let pad_total = if opts.auto_crop_enabled {
        opts.crop_padding_px * 2
    } else {
        0
    };

    let inner_max_w = max_side.saturating_sub(extra_x + pad_total).max(1);
    let inner_max_h = max_side.saturating_sub(extra_y + pad_total).max(1);
    let (fit_w, fit_h) = fit_within_box(cur_w, cur_h, inner_max_w, inner_max_h);
    if fit_w != cur_w || fit_h != cur_h {
        cur_rgba = resize_rgba_lanczos3(&cur_rgba, cur_w, cur_h, fit_w, fit_h);
        cur_w = fit_w;
        cur_h = fit_h;
    }

    let mut fx_out = apply_outline_and_shadow(&cur_rgba, cur_w, cur_h, opts);

    if opts.auto_crop_enabled && opts.crop_padding_px > 0 {
        let p = opts.crop_padding_px;
        let pw = (fx_out.width + p * 2).min(max_side);
        let ph = (fx_out.height + p * 2).min(max_side);
        if pw > fx_out.width || ph > fx_out.height {
            let ox = (pw - fx_out.width) / 2;
            let oy = (ph - fx_out.height) / 2;
            let mut padded = vec![0u32; pw * ph];
            for y in 0..fx_out.height {
                let srow = y * fx_out.width;
                let drow = (y + oy) * pw + ox;
                padded[drow..drow + fx_out.width]
                    .copy_from_slice(&fx_out.rgba[srow..srow + fx_out.width]);
            }
            fx_out.rgba = padded;
            fx_out.width = pw;
            fx_out.height = ph;
        }
    }

    if fx_out.width > max_side || fx_out.height > max_side {
        let (final_w, final_h) = fit_within_box(fx_out.width, fx_out.height, max_side, max_side);
        fx_out.rgba =
            resize_rgba_lanczos3(&fx_out.rgba, fx_out.width, fx_out.height, final_w, final_h);
        fx_out.width = final_w;
        fx_out.height = final_h;
    }

    Ok(fx_out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sticker_fx_abi_version_is_positive() {
        assert_eq!(STICKER_FX_ABI_VERSION, 1);
    }

    #[test]
    fn post_process_matte_applies_clamped_sigmoid_and_minmax() {
        let sig = post_process_matte(&[-200.0, 0.0, 200.0], true, false);
        assert!(sig[0] >= 0.0 && sig[0] < 1e-6);
        assert!((sig[1] - 0.5).abs() < 1e-5);
        assert!(sig[2] <= 1.0 && sig[2] > 0.99999);

        let norm = post_process_matte(&[2.0, 6.0, 10.0], false, true);
        assert!((norm[0] - 0.0).abs() < 1e-5);
        assert!((norm[1] - 0.5).abs() < 1e-5);
        assert!((norm[2] - 1.0).abs() < 1e-5);

        let flat = post_process_matte(&[4.0, 4.0, 4.0], false, true);
        assert!(flat.iter().all(|&v| v == 0.0));
    }

    #[test]
    fn remove_speckles_drops_small_islands_and_keeps_subject() {
        let w = 16;
        let h = 16;
        let mut alpha = vec![0u8; w * h];
        // Main 6x6 block (36 px).
        for y in 4..10 {
            for x in 4..10 {
                alpha[y * w + x] = 255;
            }
        }
        // Tiny 2-pixel speck in top-left corner.
        alpha[1 * w + 1] = 255;
        alpha[1 * w + 2] = 255;

        remove_speckles(&mut alpha, w, h, 128, 10);
        assert_eq!(alpha[1 * w + 1], 0);
        assert_eq!(alpha[1 * w + 2], 0);
        assert_eq!(alpha[6 * w + 6], 255);
    }

    #[test]
    fn fill_holes_closes_interior_pinhole_only() {
        let w = 12;
        let h = 12;
        let mut alpha = vec![0u8; w * h];
        for y in 2..10 {
            for x in 2..10 {
                alpha[y * w + x] = 255;
            }
        }
        // Interior 2x2 pinhole.
        alpha[5 * w + 5] = 0;
        alpha[5 * w + 6] = 0;
        alpha[6 * w + 5] = 0;
        alpha[6 * w + 6] = 0;

        fill_holes(&mut alpha, w, h, 128, 8);
        assert_eq!(alpha[5 * w + 5], 255);
        assert_eq!(alpha[6 * w + 6], 255);
        // Exterior background remains transparent.
        assert_eq!(alpha[0], 0);
    }

    #[test]
    fn defringe_boundary_pulls_halo_toward_opaque_foreground() {
        let w = 5;
        let h = 5;
        let fg = pack_argb(255, 220, 40, 60);
        let dark_halo = pack_argb(128, 0, 0, 0);
        let mut rgba = vec![0u32; w * h];
        let mut alpha = vec![0u8; w * h];

        rgba[2 * w + 2] = fg;
        alpha[2 * w + 2] = 255;
        rgba[2 * w + 3] = dark_halo;
        alpha[2 * w + 3] = 128;

        defringe_boundary(&mut rgba, &alpha, w, h);
        let defringed = rgba[2 * w + 3];
        assert!(argb_r(defringed) > 90);
        assert_eq!(argb_a(defringed), 128);
        assert_eq!(rgba[0], 0);
    }

    #[test]
    fn edt_outline_adds_crisp_border_around_subject() {
        let w = 10;
        let h = 10;
        let mut src = vec![0u32; w * h];
        for y in 4..6 {
            for x in 4..6 {
                src[y * w + x] = pack_argb(255, 20, 200, 80);
            }
        }
        let opts = StickerFxOptions {
            outline_radius_px: 2,
            outline_argb: pack_argb(255, 255, 255, 255),
            ..Default::default()
        };
        let out = apply_outline_and_shadow(&src, w, h, &opts);
        assert!(out.width > w && out.height > h);
        // Center remains green foreground.
        let cx = out.width / 2;
        let cy = out.height / 2;
        assert_eq!(argb_g(out.rgba[cy * out.width + cx]), 200);
        // 2 pixels to the left of foreground edge should be white outline.
        let outline_px = out.rgba[cy * out.width + (cx - 2)];
        assert!(argb_a(outline_px) > 128);
        assert_eq!(argb_r(outline_px), 255);
        assert_eq!(argb_g(outline_px), 255);
        assert_eq!(argb_b(outline_px), 255);
    }

    #[test]
    fn auto_crop_and_512_resize_preserve_aspect_ratio() {
        let w = 1024;
        let h = 512;
        let mut src = vec![0u32; w * h];
        // Foreground occupies a centered 800x400 region (2:1 aspect ratio).
        for y in 56..456 {
            for x in 112..912 {
                src[y * w + x] = pack_argb(255, 239, 45, 86);
            }
        }
        let opts = StickerFxOptions {
            feather_radius_px: 0,
            min_speckle_area_px: 0,
            max_hole_area_px: 0,
            defringe_enabled: false,
            auto_crop_enabled: true,
            crop_padding_px: 0,
            max_side_px: 512,
            ..Default::default()
        };
        let out = process_sticker_fx(&src, w, h, None, &opts).expect("pipeline succeeds");
        assert_eq!(out.width, 512);
        assert_eq!(out.height, 256);
        let center = out.rgba[128 * 512 + 256];
        assert_eq!(argb_a(center), 255);
        assert_eq!(argb_r(center), 239);
    }

    #[test]
    fn post_process_matte_sanitizes_nan_and_infinities() {
        let mixed = [f32::NAN, f32::NEG_INFINITY, 2.0, 6.0, 10.0, f32::INFINITY];
        let norm = post_process_matte(&mixed, false, true);
        assert_eq!(norm[0], 0.0);
        assert_eq!(norm[1], 0.0);
        assert!((norm[2] - 0.0).abs() < 1e-5);
        assert!((norm[3] - 0.5).abs() < 1e-5);
        assert!((norm[4] - 1.0).abs() < 1e-5);
        assert_eq!(norm[5], 1.0);

        let all_non_finite = [f32::NAN, f32::NEG_INFINITY, f32::INFINITY];
        let sanitized = post_process_matte(&all_non_finite, false, true);
        assert_eq!(sanitized, vec![0.0, 0.0, 1.0]);
    }

    #[test]
    fn public_helpers_guard_short_slices_and_overflow() {
        let lb = LetterboxSpec {
            pad_x: 0,
            pad_y: 0,
            content_width: 2,
            content_height: 2,
            target_width: 2,
            target_height: 2,
        };
        let short_alpha = unletterbox_and_resample_alpha(&[1.0], 2, 2, lb, 2, 2);
        assert_eq!(short_alpha, vec![0, 0, 0, 0]);
        assert!(unletterbox_and_resample_alpha(&[], 1, 1, lb, usize::MAX, 2).is_empty());

        assert!(resize_rgba_lanczos3(&[0u32; 2], 2, 2, 1, 1).is_empty());
        assert!(resize_rgba_lanczos3(&[], usize::MAX, 2, 1, 1).is_empty());
    }

    #[test]
    fn unletterbox_and_pipeline_work_on_non_square_matte() {
        let src_w = 2;
        let src_h = 4;
        let src = vec![pack_argb(255, 100, 150, 200); src_w * src_h];
        let matte = vec![
            0.0, 1.0, 1.0, 0.0,
            0.0, 1.0, 1.0, 0.0,
            0.0, 1.0, 1.0, 0.0,
            0.0, 1.0, 1.0, 0.0,
        ];
        let lb = LetterboxSpec {
            pad_x: 1,
            pad_y: 0,
            content_width: 2,
            content_height: 4,
            target_width: 4,
            target_height: 4,
        };
        let opts = StickerFxOptions {
            apply_sigmoid: false,
            min_max_normalize: false,
            feather_radius_px: 0,
            min_speckle_area_px: 0,
            max_hole_area_px: 0,
            defringe_enabled: false,
            max_side_px: 512,
            ..Default::default()
        };
        let out = process_sticker_fx(&src, src_w, src_h, Some((&matte, 4, 4, lb)), &opts)
            .expect("matte pipeline succeeds");
        assert_eq!(out.width, 2);
        assert_eq!(out.height, 4);
        assert!(out.rgba.iter().all(|&px| argb_a(px) == 255));
    }

    #[test]
    fn process_sticker_fx_without_matte_preserves_semi_transparent_edge_and_fills_pinhole() {
        let w = 7;
        let h = 7;
        let mut src = vec![0u32; w * h];
        // Solid 3x3 foreground block centered at (3, 3).
        for y in 2..=4 {
            for x in 2..=4 {
                src[y * w + x] = pack_argb(255, 180, 90, 60);
            }
        }
        // Interior 1-pixel pinhole with alpha = 0.
        src[3 * w + 3] = pack_argb(0, 180, 90, 60);
        // Semi-transparent edge pixel outside the solid block.
        src[3 * w + 5] = pack_argb(128, 180, 90, 60);

        let opts = StickerFxOptions {
            feather_radius_px: 0,
            min_speckle_area_px: 0,
            max_hole_area_px: 4,
            defringe_enabled: false,
            auto_crop_enabled: false,
            max_side_px: 512,
            ..Default::default()
        };

        let out = process_sticker_fx(&src, w, h, None, &opts).expect("pipeline succeeds");
        assert_eq!(out.width, w);
        assert_eq!(out.height, h);
        // Pinhole should be filled to opaque without being zeroed by original src_a == 0.
        assert_eq!(argb_a(out.rgba[3 * w + 3]), 255);
        // Semi-transparent edge should retain alpha = 128 rather than being squared to 64.
        assert_eq!(argb_a(out.rgba[3 * w + 5]), 128);
        // Exterior background stays transparent.
        assert_eq!(argb_a(out.rgba[0]), 0);
    }
}
