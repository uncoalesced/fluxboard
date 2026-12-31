// Engineered by uncoalesced

//! Pure-Rust GIF89a animated encoder (zero external crates).
//!
//! Adapted from AbsentMotion's `GifWriter.kt` (Apache-2.0):
//! - 5-bit RGB (32768-bin) histogram with compact `u32` channel sums
//! - Median-Cut palette quantization (up to 256 local color table entries)
//! - Luminance-sorted palette with pre-seeded 5-bit RGB LUT and exact
//!   Cauchy-Schwarz early-exit search for dithered bin misses
//! - Consecutive-frame palette/LUT reuse in batch mode when visually lossless
//! - Bounded-parallel multi-threaded `encode_frames_batch` via `std::thread::scope`
//! - 12-bit LZW compression with clear code 256, EOI 257, and 255-byte sub-blocks

pub mod jni;

pub const GIF_ENCODER_ABI_VERSION: u32 = 1;

const KEYS: usize = 32_768;
const BITSET_WORDS: usize = KEYS / 64;
const MAX_PALETTE: usize = 256;
const MAX_GIF_DIM: usize = 65_535;
// Safe upper bound so `sum_r/sum_g/sum_b` as `u32` cannot overflow (u32::MAX / 255 = 16,843,009).
const MAX_HISTOGRAM_PIXELS: usize = 16_777_216;
const HASH_SIZE: usize = 16_384;
const CLEAR_CODE: u32 = 256;
const EOI_CODE: u32 = 257;
const FIRST_FREE_CODE: u32 = 258;
const MAX_LZW_CODE: u32 = 4096;
const MAX_BATCH_WORKERS: usize = 4;
const REUSE_SAMPLE_TARGET: usize = 2_048;
const REUSE_MAX_MEAN_CHANNEL_DELTA: u64 = 2;
const REUSE_MIN_BIN_OVERLAP_PCT: u64 = 96;

/// Zero-cost conversion for packed ARGB words (`0xAARRGGBB`) from `&[u32]` or `&[i32]`.
trait ArgbWord: Copy {
    fn into_u32(self) -> u32;
}

impl ArgbWord for u32 {
    #[inline(always)]
    fn into_u32(self) -> u32 {
        self
    }
}

impl ArgbWord for i32 {
    #[inline(always)]
    fn into_u32(self) -> u32 {
        self as u32
    }
}

fn validate_dimensions(width: usize, height: usize) -> Result<usize, String> {
    if width == 0 || height == 0 {
        return Err("GIF dimensions must be positive".to_string());
    }
    if width > MAX_GIF_DIM || height > MAX_GIF_DIM {
        return Err(format!(
            "GIF dimensions {width}x{height} exceed 16-bit limit {MAX_GIF_DIM}"
        ));
    }
    let total = width
        .checked_mul(height)
        .ok_or_else(|| "GIF dimensions overflow".to_string())?;
    if total > MAX_HISTOGRAM_PIXELS {
        return Err(format!(
            "GIF frame pixel count {total} exceeds histogram limit {MAX_HISTOGRAM_PIXELS}"
        ));
    }
    Ok(total)
}

#[inline(always)]
fn write_u16_le(out: &mut Vec<u8>, value: u16) {
    out.push((value & 0xFF) as u8);
    out.push((value >> 8) as u8);
}

#[inline(always)]
fn premultiply_argb(pixel: u32) -> (u8, u8, u8) {
    let a = (pixel >> 24) & 0xFF;
    if a == 255 {
        return (
            ((pixel >> 16) & 0xFF) as u8,
            ((pixel >> 8) & 0xFF) as u8,
            (pixel & 0xFF) as u8,
        );
    }
    if a == 0 {
        return (0, 0, 0);
    }
    let r = (((pixel >> 16) & 0xFF) * a / 255) as u8;
    let g = (((pixel >> 8) & 0xFF) * a / 255) as u8;
    let b = ((pixel & 0xFF) * a / 255) as u8;
    (r, g, b)
}

#[inline(always)]
fn rgb_key(r: u8, g: u8, b: u8) -> usize {
    (((r >> 3) as usize) << 10) | (((g >> 3) as usize) << 5) | ((b >> 3) as usize)
}

#[inline(always)]
fn weighted_lum(r: i32, g: i32, b: i32) -> i32 {
    3 * r + 4 * g + 2 * b
}

/// Reusable per-worker scratch buffers to keep hot loops allocation-free and cache-resident.
struct FrameScratch {
    count: Vec<u32>,
    sum_r: Vec<u32>,
    sum_g: Vec<u32>,
    sum_b: Vec<u32>,
    key_to_index: Vec<i16>,
    present_bits: Box<[u64; BITSET_WORDS]>,
    indices: Vec<u8>,
    err_now: Vec<i32>,
    err_next: Vec<i32>,
    lzw_keys: Vec<i32>,
    lzw_codes: Vec<u16>,
    palette: [u32; MAX_PALETTE],
    pal_r: [i32; MAX_PALETTE],
    pal_g: [i32; MAX_PALETTE],
    pal_b: [i32; MAX_PALETTE],
    pal_lum: [i32; MAX_PALETTE],
    palette_len: usize,
}

impl FrameScratch {
    fn new(width: usize, total: usize) -> Self {
        let err_len = (width + 2) * 3;
        Self {
            count: vec![0u32; KEYS],
            sum_r: vec![0u32; KEYS],
            sum_g: vec![0u32; KEYS],
            sum_b: vec![0u32; KEYS],
            key_to_index: vec![-1i16; KEYS],
            present_bits: Box::new([0u64; BITSET_WORDS]),
            indices: vec![0u8; total],
            err_now: vec![0i32; err_len],
            err_next: vec![0i32; err_len],
            lzw_keys: vec![-1i32; HASH_SIZE],
            lzw_codes: vec![0u16; HASH_SIZE],
            palette: [0u32; MAX_PALETTE],
            pal_r: [0i32; MAX_PALETTE],
            pal_g: [0i32; MAX_PALETTE],
            pal_b: [0i32; MAX_PALETTE],
            pal_lum: [0i32; MAX_PALETTE],
            palette_len: 0,
        }
    }

    fn build_palette<T: ArgbWord>(&mut self, argb_pixels: &[T]) {
        self.count.fill(0);
        for &pixel in argb_pixels {
            let (r, g, b) = premultiply_argb(pixel.into_u32());
            let key = rgb_key(r, g, b);
            let c = self.count[key];
            if c == 0 {
                self.sum_r[key] = r as u32;
                self.sum_g[key] = g as u32;
                self.sum_b[key] = b as u32;
            } else {
                self.sum_r[key] += r as u32;
                self.sum_g[key] += g as u32;
                self.sum_b[key] += b as u32;
            }
            self.count[key] = c + 1;
        }

        let boxes = median_cut_boxes(&self.count);
        let len = boxes.len();

        let mut entries = [(0i32, 0i32, 0i32, 0i32, 0usize); MAX_PALETTE];
        for (i, b) in boxes.iter().enumerate() {
            let denom = b.pixels.max(1);
            let r: u64 = b.keys.iter().map(|&k| self.sum_r[k] as u64).sum::<u64>() / denom;
            let g: u64 = b.keys.iter().map(|&k| self.sum_g[k] as u64).sum::<u64>() / denom;
            let bl: u64 = b.keys.iter().map(|&k| self.sum_b[k] as u64).sum::<u64>() / denom;
            let ri = r as i32;
            let gi = g as i32;
            let bi = bl as i32;
            entries[i] = (ri, gi, bi, weighted_lum(ri, gi, bi), i);
        }

        entries[..len].sort_unstable_by_key(|e| e.3);

        self.palette = [0u32; MAX_PALETTE];
        self.palette_len = len;
        let mut box_to_sorted = [0i16; MAX_PALETTE];
        for (sorted_idx, &(r, g, b, lum, orig_idx)) in entries[..len].iter().enumerate() {
            self.palette[sorted_idx] = ((r as u32) << 16) | ((g as u32) << 8) | (b as u32);
            self.pal_r[sorted_idx] = r;
            self.pal_g[sorted_idx] = g;
            self.pal_b[sorted_idx] = b;
            self.pal_lum[sorted_idx] = lum;
            box_to_sorted[orig_idx] = sorted_idx as i16;
        }

        // Pre-seed the 5-bit RGB LUT directly from median-cut box assignments and record
        // populated bins in the 4 KB presence bitset for fast consecutive-frame reuse checks.
        self.key_to_index.fill(-1);
        self.present_bits.fill(0);
        for (orig_idx, b) in boxes.iter().enumerate() {
            let sorted_idx = box_to_sorted[orig_idx];
            for &k in &b.keys {
                self.key_to_index[k] = sorted_idx;
                self.present_bits[k >> 6] |= 1u64 << (k & 63);
            }
        }
    }

    #[inline]
    fn nearest_palette_index_for_key(&self, key: usize) -> usize {
        let r = (((key >> 10) & 31) * 8 + 4) as i32;
        let g = (((key >> 5) & 31) * 8 + 4) as i32;
        let b = ((key & 31) * 8 + 4) as i32;
        nearest_palette_index_luminance(
            &self.pal_r[..self.palette_len],
            &self.pal_g[..self.palette_len],
            &self.pal_b[..self.palette_len],
            &self.pal_lum[..self.palette_len],
            r,
            g,
            b,
        )
    }

    fn encode_with_current_palette<T: ArgbWord>(
        &mut self,
        argb_pixels: &[T],
        width: usize,
        height: usize,
        delay_cs: u16,
    ) -> Vec<u8> {
        let total = width * height;
        self.err_now.fill(0);
        self.err_next.fill(0);

        for y in 0..height {
            let row_offset = y * width;
            for x in 0..width {
                let idx = row_offset + x;
                let (base_r, base_g, base_b) = premultiply_argb(argb_pixels[idx].into_u32());
                let e = (x + 1) * 3;

                let wr = (base_r as i32 + self.err_now[e] / 16).clamp(0, 255) as u8;
                let wg = (base_g as i32 + self.err_now[e + 1] / 16).clamp(0, 255) as u8;
                let wb = (base_b as i32 + self.err_now[e + 2] / 16).clamp(0, 255) as u8;

                let key = rgb_key(wr, wg, wb);
                let cached = self.key_to_index[key];
                let pal_idx = if cached >= 0 {
                    cached as usize
                } else {
                    let best = self.nearest_palette_index_for_key(key);
                    self.key_to_index[key] = best as i16;
                    best
                };

                self.indices[idx] = pal_idx as u8;
                let er = wr as i32 - self.pal_r[pal_idx];
                let eg = wg as i32 - self.pal_g[pal_idx];
                let eb = wb as i32 - self.pal_b[pal_idx];

                if (er | eg | eb) != 0 {
                    self.err_now[e + 3] += er * 7;
                    self.err_now[e + 4] += eg * 7;
                    self.err_now[e + 5] += eb * 7;

                    self.err_next[e - 3] += er * 3;
                    self.err_next[e - 2] += eg * 3;
                    self.err_next[e - 1] += eb * 3;

                    self.err_next[e] += er * 5;
                    self.err_next[e + 1] += eg * 5;
                    self.err_next[e + 2] += eb * 5;

                    self.err_next[e + 3] += er;
                    self.err_next[e + 4] += eg;
                    self.err_next[e + 5] += eb;
                }
            }
            self.err_now.fill(0);
            std::mem::swap(&mut self.err_now, &mut self.err_next);
        }

        let mut out = Vec::with_capacity(total / 2 + 1024);

        // Graphic Control Extension (disposal method 1: do not dispose, no transparency).
        out.push(0x21);
        out.push(0xF9);
        out.push(0x04);
        out.push(0x04);
        write_u16_le(&mut out, delay_cs);
        out.push(0x00); // transparent color index (unused)
        out.push(0x00); // block terminator

        // Image Descriptor with 256-entry local color table (packed = 0x87).
        out.push(0x2C);
        write_u16_le(&mut out, 0);
        write_u16_le(&mut out, 0);
        write_u16_le(&mut out, width as u16);
        write_u16_le(&mut out, height as u16);
        out.push(0x87);

        for &entry in &self.palette {
            out.push(((entry >> 16) & 0xFF) as u8);
            out.push(((entry >> 8) & 0xFF) as u8);
            out.push((entry & 0xFF) as u8);
        }

        let mut writer = LzwWriter::new(&mut out, &mut self.lzw_keys, &mut self.lzw_codes);
        writer.encode(&self.indices);
        out
    }
}

/// Checks whether `curr` is visually close enough to `anchor` to reuse `anchor`'s
/// quantized palette and 5-bit RGB LUT without drift.
fn can_reuse_palette<T: ArgbWord>(
    anchor: &[T],
    curr: &[T],
    present_bits: &[u64; BITSET_WORDS],
) -> bool {
    let total = anchor.len();
    if total == 0 || curr.len() != total {
        return false;
    }
    let stride = (total / REUSE_SAMPLE_TARGET).max(1);
    let mut abs_diff_sum = 0u64;
    let mut overlap_hits = 0u64;
    let mut samples = 0u64;

    let mut idx = 0usize;
    while idx < total {
        let (ar, ag, ab) = premultiply_argb(anchor[idx].into_u32());
        let (cr, cg, cb) = premultiply_argb(curr[idx].into_u32());
        abs_diff_sum += (ar as i32 - cr as i32).unsigned_abs() as u64
            + (ag as i32 - cg as i32).unsigned_abs() as u64
            + (ab as i32 - cb as i32).unsigned_abs() as u64;
        let key = rgb_key(cr, cg, cb);
        if ((present_bits[key >> 6] >> (key & 63)) & 1) != 0 {
            overlap_hits += 1;
        }
        samples += 1;
        idx += stride;
    }

    if samples == 0 {
        return false;
    }
    let delta_ok = abs_diff_sum <= samples * 3 * REUSE_MAX_MEAN_CHANNEL_DELTA;
    let overlap_ok = overlap_hits * 100 >= samples * REUSE_MIN_BIN_OVERLAP_PCT;
    delta_ok && overlap_ok
}

/// Writes the GIF89a signature, Logical Screen Descriptor (no global color table),
/// and optional `NETSCAPE2.0` infinite-loop application extension.
pub fn write_gif_header(
    out: &mut Vec<u8>,
    width: usize,
    height: usize,
    loop_forever: bool,
) -> Result<(), String> {
    let _ = validate_dimensions(width, height)?;
    out.extend_from_slice(b"GIF89a");
    write_u16_le(out, width as u16);
    write_u16_le(out, height as u16);
    // Packed field 0x70: no GCT, 8-bit color resolution, unsorted.
    out.push(0x70);
    out.push(0x00); // background color index
    out.push(0x00); // pixel aspect ratio
    if loop_forever {
        out.extend_from_slice(&[0x21, 0xFF, 11]);
        out.extend_from_slice(b"NETSCAPE2.0");
        out.extend_from_slice(&[3, 1, 0, 0, 0]);
    }
    Ok(())
}

/// Encodes one ARGB (`0xAARRGGBB`) frame as a GIF89a Graphic Control Extension +
/// Image Descriptor with a 256-entry local color table + LZW image data block.
pub fn encode_frame_chunk(
    argb_pixels: &[u32],
    width: usize,
    height: usize,
    delay_cs: u16,
) -> Result<Vec<u8>, String> {
    encode_frame_chunk_words(argb_pixels, width, height, delay_cs)
}

/// Encodes one signed packed ARGB (`jint` / `0xAARRGGBB`) frame with zero copy.
pub(crate) fn encode_frame_chunk_i32(
    argb_pixels: &[i32],
    width: usize,
    height: usize,
    delay_cs: u16,
) -> Result<Vec<u8>, String> {
    encode_frame_chunk_words(argb_pixels, width, height, delay_cs)
}

fn encode_frame_chunk_words<T: ArgbWord>(
    argb_pixels: &[T],
    width: usize,
    height: usize,
    delay_cs: u16,
) -> Result<Vec<u8>, String> {
    let total = validate_dimensions(width, height)?;
    if argb_pixels.len() != total {
        return Err(format!(
            "argb_pixels length {} != {width}x{height} ({total})",
            argb_pixels.len()
        ));
    }
    let mut scratch = FrameScratch::new(width, total);
    scratch.build_palette(argb_pixels);
    Ok(scratch.encode_with_current_palette(argb_pixels, width, height, delay_cs))
}

fn encode_slice_with_reuse<T: ArgbWord>(
    frames: &[(&[T], u16)],
    width: usize,
    height: usize,
    total: usize,
) -> Vec<Vec<u8>> {
    let mut scratch = FrameScratch::new(width, total);
    let mut chunks = Vec::with_capacity(frames.len());
    let mut anchor: Option<&[T]> = None;

    for &(pixels, delay_cs) in frames {
        let reuse = anchor
            .map(|prev| can_reuse_palette(prev, pixels, &scratch.present_bits))
            .unwrap_or(false);
        if !reuse {
            scratch.build_palette(pixels);
            anchor = Some(pixels);
        }
        chunks.push(scratch.encode_with_current_palette(pixels, width, height, delay_cs));
    }
    chunks
}

/// Encodes a batch of signed packed ARGB frames into individual GIF89a frame chunks
/// using bounded multi-threading (`std::thread::scope`, 1..=4 workers) and visually
/// lossless consecutive-frame palette/LUT reuse within each worker.
pub fn encode_frames_batch(
    frames: &[(&[i32], u16)],
    width: usize,
    height: usize,
) -> Result<Vec<Vec<u8>>, String> {
    let total = validate_dimensions(width, height)?;
    if frames.is_empty() {
        return Ok(Vec::new());
    }
    for (idx, &(pixels, _)) in frames.iter().enumerate() {
        if pixels.len() != total {
            return Err(format!(
                "frame {idx} argb_pixels length {} != {width}x{height} ({total})",
                pixels.len()
            ));
        }
    }

    let worker_count = std::thread::available_parallelism()
        .map(|n| n.get())
        .unwrap_or(2)
        .clamp(1, MAX_BATCH_WORKERS)
        .min(frames.len());

    if worker_count <= 1 {
        return Ok(encode_slice_with_reuse(frames, width, height, total));
    }

    let chunk_size = frames.len().div_ceil(worker_count);
    let mut out = Vec::with_capacity(frames.len());
    std::thread::scope(|scope| {
        let handles: Vec<_> = frames
            .chunks(chunk_size)
            .map(|slice| {
                scope.spawn(move || encode_slice_with_reuse(slice, width, height, total))
            })
            .collect();
        for handle in handles {
            match handle.join() {
                Ok(mut part) => out.append(&mut part),
                Err(_) => return Err("GIF encoder worker thread panicked".to_string()),
            }
        }
        Ok(out)
    })
}

/// Encodes a complete multi-frame GIF89a byte stream.
pub fn encode_gif(
    frames: &[(&[u32], u16)],
    width: usize,
    height: usize,
    loop_forever: bool,
) -> Result<Vec<u8>, String> {
    if frames.is_empty() {
        return Err("GIF requires at least 1 frame".to_string());
    }
    let total = validate_dimensions(width, height)?;
    for (idx, &(pixels, _)) in frames.iter().enumerate() {
        if pixels.len() != total {
            return Err(format!(
                "frame {idx} argb_pixels length {} != {width}x{height} ({total})",
                pixels.len()
            ));
        }
    }
    let mut out = Vec::with_capacity(frames.len() * (total / 2 + 1024) + 32);
    write_gif_header(&mut out, width, height, loop_forever)?;
    for chunk in encode_slice_with_reuse(frames, width, height, total) {
        out.extend_from_slice(&chunk);
    }
    out.push(0x3B); // GIF trailer
    Ok(out)
}

/// Exact nearest-palette-index search over a palette sorted by ascending
/// `L = 3*r + 4*g + 2*b`.
///
/// By Cauchy-Schwarz: `(dL)^2 <= (3 + 4 + 2) * (3*dr^2 + 4*dg^2 + 2*db^2) = 9 * dist`,
/// so search terminates strictly once `dL * dL >= 9 * best_dist`.
fn nearest_palette_index_luminance(
    pal_r: &[i32],
    pal_g: &[i32],
    pal_b: &[i32],
    pal_lum: &[i32],
    r: i32,
    g: i32,
    b: i32,
) -> usize {
    let len = pal_lum.len();
    if len == 0 {
        return 0;
    }
    let q_lum = weighted_lum(r, g, b);
    let mid = pal_lum.partition_point(|&l| l < q_lum);

    let mut best_idx = 0usize;
    let mut best_dist = i32::MAX / 9;

    // Expand upward from `mid`.
    let mut hi = mid;
    while hi < len {
        let dl = pal_lum[hi] - q_lum;
        if dl * dl >= 9 * best_dist {
            break;
        }
        let dr = pal_r[hi] - r;
        let dg = pal_g[hi] - g;
        let db = pal_b[hi] - b;
        let dist = dr * dr * 3 + dg * dg * 4 + db * db * 2;
        if dist < best_dist {
            best_dist = dist;
            best_idx = hi;
        }
        hi += 1;
    }

    // Expand downward from `mid - 1`.
    let mut lo = mid;
    while lo > 0 {
        lo -= 1;
        let dl = q_lum - pal_lum[lo];
        if dl * dl >= 9 * best_dist {
            break;
        }
        let dr = pal_r[lo] - r;
        let dg = pal_g[lo] - g;
        let db = pal_b[lo] - b;
        let dist = dr * dr * 3 + dg * dg * 4 + db * db * 2;
        if dist < best_dist {
            best_dist = dist;
            best_idx = lo;
        }
    }

    best_idx
}

struct ColorBox {
    keys: Vec<usize>,
    pixels: u64,
}

fn median_cut_boxes(count: &[u32]) -> Vec<ColorBox> {
    let mut used = Vec::new();
    let mut total_pixels = 0u64;
    for (key, &c) in count.iter().enumerate() {
        if c > 0 {
            used.push(key);
            total_pixels += c as u64;
        }
    }

    if used.is_empty() {
        return vec![ColorBox {
            keys: Vec::new(),
            pixels: 0,
        }];
    }

    let mut boxes = vec![ColorBox {
        keys: used,
        pixels: total_pixels,
    }];

    while boxes.len() < MAX_PALETTE {
        let split_pos = boxes
            .iter()
            .enumerate()
            .filter(|(_, b)| b.keys.len() > 1)
            .max_by_key(|(_, b)| b.pixels)
            .map(|(idx, _)| idx);

        let Some(pos) = split_pos else {
            break;
        };

        let mut current = boxes.swap_remove(pos);

        let mut min_r = 31usize;
        let mut max_r = 0usize;
        let mut min_g = 31usize;
        let mut max_g = 0usize;
        let mut min_b = 31usize;
        let mut max_b = 0usize;

        for &k in &current.keys {
            let r = (k >> 10) & 31;
            let g = (k >> 5) & 31;
            let b = k & 31;
            if r < min_r {
                min_r = r;
            }
            if r > max_r {
                max_r = r;
            }
            if g < min_g {
                min_g = g;
            }
            if g > max_g {
                max_g = g;
            }
            if b < min_b {
                min_b = b;
            }
            if b > max_b {
                max_b = b;
            }
        }

        let span_r = max_r - min_r;
        let span_g = max_g - min_g;
        let span_b = max_b - min_b;
        let shift = if span_r >= span_g && span_r >= span_b {
            10
        } else if span_g >= span_b {
            5
        } else {
            0
        };

        current.keys.sort_unstable_by_key(|&k| (k >> shift) & 31);

        let half = current.pixels / 2;
        let mut seen = 0u64;
        let mut cut = current.keys.len() - 1;
        for (i, &k) in current.keys.iter().enumerate() {
            seen += count[k] as u64;
            if seen >= half {
                cut = i + 1;
                break;
            }
        }
        cut = cut.clamp(1, current.keys.len() - 1);

        let right_keys = current.keys.split_off(cut);
        let left_pixels: u64 = current.keys.iter().map(|&k| count[k] as u64).sum();
        let right_pixels = current.pixels - left_pixels;

        boxes.push(ColorBox {
            keys: current.keys,
            pixels: left_pixels,
        });
        boxes.push(ColorBox {
            keys: right_keys,
            pixels: right_pixels,
        });
    }

    boxes
}

struct LzwWriter<'a> {
    out: &'a mut Vec<u8>,
    keys: &'a mut [i32],
    codes: &'a mut [u16],
    block: [u8; 255],
    block_size: usize,
    acc: u32,
    acc_bits: u32,
    bits: u32,
    max_code: u32,
    free: u32,
    clearing: bool,
}

impl<'a> LzwWriter<'a> {
    fn new(out: &'a mut Vec<u8>, keys: &'a mut [i32], codes: &'a mut [u16]) -> Self {
        Self {
            out,
            keys,
            codes,
            block: [0u8; 255],
            block_size: 0,
            acc: 0,
            acc_bits: 0,
            bits: 9,
            max_code: 511,
            free: FIRST_FREE_CODE,
            clearing: false,
        }
    }

    #[inline(always)]
    fn emit_byte(&mut self, value: u8) {
        self.block[self.block_size] = value;
        self.block_size += 1;
        if self.block_size == 255 {
            self.flush_block();
        }
    }

    #[inline]
    fn flush_block(&mut self) {
        if self.block_size > 0 {
            self.out.push(self.block_size as u8);
            self.out.extend_from_slice(&self.block[..self.block_size]);
            self.block_size = 0;
        }
    }

    #[inline]
    fn put_code(&mut self, code: u32) {
        self.acc |= code << self.acc_bits;
        self.acc_bits += self.bits;
        while self.acc_bits >= 8 {
            self.emit_byte((self.acc & 0xFF) as u8);
            self.acc >>= 8;
            self.acc_bits -= 8;
        }
        if self.free > self.max_code || self.clearing {
            if self.clearing {
                self.bits = 9;
                self.max_code = 511;
                self.clearing = false;
            } else {
                self.bits += 1;
                self.max_code = if self.bits == 12 {
                    MAX_LZW_CODE
                } else {
                    (1 << self.bits) - 1
                };
            }
        }
    }

    fn encode(&mut self, data: &[u8]) {
        if data.is_empty() {
            return;
        }
        self.out.push(8); // LZW minimum code size for 256-color palette
        self.keys.fill(-1);

        self.put_code(CLEAR_CODE);
        let mut prefix = data[0] as u32;

        for &byte in &data[1..] {
            let c = byte as u32;
            let key = ((prefix << 8) | c) as i32;
            let mut h = ((key as u32).wrapping_mul(2_654_435_761) >> 18) as usize;
            while self.keys[h] != -1 && self.keys[h] != key {
                h = (h + 1) & (HASH_SIZE - 1);
            }
            if self.keys[h] == key {
                prefix = self.codes[h] as u32;
                continue;
            }
            self.put_code(prefix);
            prefix = c;
            if self.free < MAX_LZW_CODE {
                self.keys[h] = key;
                self.codes[h] = self.free as u16;
                self.free += 1;
            } else {
                self.keys.fill(-1);
                self.free = FIRST_FREE_CODE;
                self.clearing = true;
                self.put_code(CLEAR_CODE);
            }
        }

        self.put_code(prefix);
        self.put_code(EOI_CODE);
        if self.acc_bits > 0 {
            self.emit_byte((self.acc & 0xFF) as u8);
        }
        self.flush_block();
        self.out.push(0x00); // sub-block terminator
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn gradient_frame(width: usize, height: usize, offset: usize) -> Vec<u32> {
        let mut out = Vec::with_capacity(width * height);
        for y in 0..height {
            for x in 0..width {
                let r = (((x + offset * 3) * 255) / width.max(1)) & 0xFF;
                let g = (((y + offset * 5) * 255) / height.max(1)) & 0xFF;
                let b = (((x + y + offset * 7) * 255) / (width + height).max(1)) & 0xFF;
                out.push((0xFFu32 << 24) | ((r as u32) << 16) | ((g as u32) << 8) | (b as u32));
            }
        }
        out
    }

    fn count_gif_blocks(bytes: &[u8]) -> (usize, bool, bool) {
        assert!(bytes.len() >= 14);
        assert_eq!(&bytes[..6], b"GIF89a");
        let packed = bytes[10];
        let mut pos = 13usize;
        if (packed & 0x80) != 0 {
            pos += 3 * (1usize << ((packed & 0x07) + 1));
        }
        let mut frames = 0usize;
        let mut has_loop = false;
        let mut has_trailer = false;

        while pos < bytes.len() {
            match bytes[pos] {
                0x21 => {
                    pos += 1;
                    let label = bytes[pos];
                    pos += 1;
                    let mut first_block = true;
                    loop {
                        let block_len = bytes[pos] as usize;
                        pos += 1;
                        if block_len == 0 {
                            break;
                        }
                        if label == 0xFF
                            && first_block
                            && block_len == 11
                            && &bytes[pos..pos + 11] == b"NETSCAPE2.0"
                        {
                            has_loop = true;
                        }
                        first_block = false;
                        pos += block_len;
                    }
                }
                0x2C => {
                    let img_packed = bytes[pos + 9];
                    pos += 10;
                    if (img_packed & 0x80) != 0 {
                        pos += 3 * (1usize << ((img_packed & 0x07) + 1));
                    }
                    pos += 1; // LZW minimum code size
                    loop {
                        let block_len = bytes[pos] as usize;
                        pos += 1;
                        if block_len == 0 {
                            break;
                        }
                        pos += block_len;
                    }
                    frames += 1;
                }
                0x3B => {
                    has_trailer = true;
                    break;
                }
                other => panic!("unexpected GIF block introducer 0x{other:02X} at {pos}"),
            }
        }
        (frames, has_loop, has_trailer)
    }

    fn bench_frames_50x320x320_i32() -> Vec<Vec<i32>> {
        let w = 320usize;
        let h = 320usize;
        let box_sz = 64usize;
        (0..50usize)
            .map(|f| {
                let bx = (f * 5) % (w - box_sz);
                let by = (f * 3) % (h - box_sz);
                let mut frame = Vec::with_capacity(w * h);
                for y in 0..h {
                    let g = ((y * 255) / h) as u32;
                    for x in 0..w {
                        let px = if x >= bx && x < bx + box_sz && y >= by && y < by + box_sz {
                            if x < bx + 4 || x >= bx + box_sz - 4 || y < by + 4 || y >= by + box_sz - 4
                            {
                                0xFFFFFFFFu32
                            } else {
                                0xFFEF2D56u32
                            }
                        } else {
                            let r = (((x + f * 2) * 255) / w) & 0xFF;
                            let b = (((x + y + f) * 255) / (w + h)) & 0xFF;
                            (0xFFu32 << 24) | ((r as u32) << 16) | (g << 8) | (b as u32)
                        };
                        frame.push(px as i32);
                    }
                }
                frame
            })
            .collect()
    }

    #[test]
    fn encodes_three_gradient_frames_with_loop_extension() {
        let w = 24;
        let h = 16;
        let f0 = gradient_frame(w, h, 0);
        let f1 = gradient_frame(w, h, 4);
        let f2 = gradient_frame(w, h, 8);

        let bytes = encode_gif(&[(&f0, 10), (&f1, 10), (&f2, 10)], w, h, true).unwrap();
        assert!(bytes.starts_with(b"GIF89a"));
        assert!(bytes.windows(11).any(|win| win == b"NETSCAPE2.0"));
        assert_eq!(*bytes.last().unwrap(), 0x3B);

        let (frames, has_loop, has_trailer) = count_gif_blocks(&bytes);
        assert_eq!(frames, 3);
        assert!(has_loop);
        assert!(has_trailer);
    }

    #[test]
    fn omits_netscape_extension_when_loop_disabled() {
        let w = 16;
        let h = 16;
        let f0 = gradient_frame(w, h, 1);
        let f1 = gradient_frame(w, h, 5);

        let bytes = encode_gif(&[(&f0, 8), (&f1, 8)], w, h, false).unwrap();
        assert!(!bytes.windows(11).any(|win| win == b"NETSCAPE2.0"));

        let (frames, has_loop, has_trailer) = count_gif_blocks(&bytes);
        assert_eq!(frames, 2);
        assert!(!has_loop);
        assert!(has_trailer);
    }

    #[test]
    fn encodes_solid_single_color_frame_and_1x1() {
        let solid = vec![0xFFEF2D56u32; 16];
        let bytes = encode_gif(&[(&solid, 5)], 4, 4, true).unwrap();
        let (frames, has_loop, has_trailer) = count_gif_blocks(&bytes);
        assert_eq!(frames, 1);
        assert!(has_loop);
        assert!(has_trailer);

        let single = vec![0x80FFFFFFu32; 1];
        let one_px = encode_gif(&[(&single, 2)], 1, 1, false).unwrap();
        let (one_frames, _, one_trailer) = count_gif_blocks(&one_px);
        assert_eq!(one_frames, 1);
        assert!(one_trailer);
    }

    #[test]
    fn rejects_invalid_dimensions_and_mismatched_buffer() {
        assert!(encode_frame_chunk(&[], 0, 4, 10).is_err());
        assert!(encode_frame_chunk(&[], 4, 0, 10).is_err());
        assert!(encode_frame_chunk(&[0; 15], 4, 4, 10).is_err());
        assert!(encode_frames_batch(&[], 0, 4).is_err());
        assert!(encode_frames_batch(&[(&[0i32; 15], 10)], 4, 4).is_err());
        assert!(write_gif_header(&mut Vec::new(), 0, 10, true).is_err());
        assert!(write_gif_header(&mut Vec::new(), 70_000, 10, true).is_err());
    }

    #[test]
    fn luminance_search_matches_brute_force_distance() {
        let w = 64;
        let h = 64;
        let frame = gradient_frame(w, h, 3);
        let mut scratch = FrameScratch::new(w, w * h);
        scratch.build_palette(&frame);
        let len = scratch.palette_len;

        for r in (0..=255).step_by(17) {
            for g in (0..=255).step_by(17) {
                for b in (0..=255).step_by(17) {
                    let fast_idx = nearest_palette_index_luminance(
                        &scratch.pal_r[..len],
                        &scratch.pal_g[..len],
                        &scratch.pal_b[..len],
                        &scratch.pal_lum[..len],
                        r,
                        g,
                        b,
                    );
                    let fast_dist = (scratch.pal_r[fast_idx] - r).pow(2) * 3
                        + (scratch.pal_g[fast_idx] - g).pow(2) * 4
                        + (scratch.pal_b[fast_idx] - b).pow(2) * 2;
                    let brute_dist = (0..len)
                        .map(|i| {
                            (scratch.pal_r[i] - r).pow(2) * 3
                                + (scratch.pal_g[i] - g).pow(2) * 4
                                + (scratch.pal_b[i] - b).pow(2) * 2
                        })
                        .min()
                        .unwrap();
                    assert_eq!(fast_dist, brute_dist, "mismatch at rgb=({r},{g},{b})");
                }
            }
        }
    }

    #[test]
    fn encodes_batch_single_and_odd_counts_and_palette_reuse() {
        let w = 32;
        let h = 24;
        let f0: Vec<i32> = gradient_frame(w, h, 0).into_iter().map(|p| p as i32).collect();
        // Identical frame should trigger palette reuse.
        let f1 = f0.clone();
        // Subtle 1-LSB shift on red channel staying inside the same 5-bit bins triggers reuse.
        let f2: Vec<i32> = f0
            .iter()
            .map(|&p| {
                let u = p as u32;
                let r = (u >> 16) & 0xFF;
                let new_r = if (r & 7) < 7 {
                    r + 1
                } else {
                    r.saturating_sub(1)
                };
                ((u & 0xFF00_FFFF) | (new_r << 16)) as i32
            })
            .collect();
        // Distinct frame should rebuild palette cleanly.
        let f3: Vec<i32> = gradient_frame(w, h, 20).into_iter().map(|p| p as i32).collect();
        let f4: Vec<i32> = gradient_frame(w, h, 35).into_iter().map(|p| p as i32).collect();

        // Single-frame batch
        let one = encode_frames_batch(&[(&f0, 8)], w, h).unwrap();
        assert_eq!(one.len(), 1);
        let mut gif1 = Vec::new();
        write_gif_header(&mut gif1, w, h, true).unwrap();
        gif1.extend_from_slice(&one[0]);
        gif1.push(0x3B);
        let (cnt1, _, tr1) = count_gif_blocks(&gif1);
        assert_eq!(cnt1, 1);
        assert!(tr1);

        // Odd 5-frame batch with palette reuse & rebuilds
        let five = encode_frames_batch(&[(&f0, 8), (&f1, 8), (&f2, 8), (&f3, 8), (&f4, 8)], w, h)
            .unwrap();
        assert_eq!(five.len(), 5);
        let mut gif5 = Vec::new();
        write_gif_header(&mut gif5, w, h, true).unwrap();
        for c in &five {
            gif5.extend_from_slice(c);
        }
        gif5.push(0x3B);
        let (cnt5, has_loop, tr5) = count_gif_blocks(&gif5);
        assert_eq!(cnt5, 5);
        assert!(has_loop);
        assert!(tr5);

        // Empty batch returns empty vec.
        assert!(encode_frames_batch(&[], w, h).unwrap().is_empty());

        // Palette reuse check explicitly passes on identical/1-LSB-shifted and rejects drastic change.
        let mut scratch = FrameScratch::new(w, w * h);
        scratch.build_palette(&f0);
        assert!(can_reuse_palette(&f0, &f1, &scratch.present_bits));
        assert!(can_reuse_palette(&f0, &f2, &scratch.present_bits));
        assert!(!can_reuse_palette(&f0, &f3, &scratch.present_bits));
    }

    #[test]
    fn bench_optimized_50x320x320() {
        let frames = bench_frames_50x320x320_i32();
        let refs: Vec<(&[i32], u16)> = frames.iter().map(|f| (f.as_slice(), 10u16)).collect();

        let start_single = std::time::Instant::now();
        let single_chunks = encode_slice_with_reuse(&refs, 320, 320, 320 * 320);
        let single_ms = start_single.elapsed().as_secs_f64() * 1000.0;
        let single_bytes: usize = single_chunks.iter().map(|c| c.len()).sum();

        let start_batch = std::time::Instant::now();
        let batch_chunks = encode_frames_batch(&refs, 320, 320).unwrap();
        let batch_ms = start_batch.elapsed().as_secs_f64() * 1000.0;
        let batch_bytes: usize = batch_chunks.iter().map(|c| c.len()).sum();

        assert_eq!(batch_chunks.len(), 50);
        println!(
            "BENCH_AFTER_SINGLE: frames=50 320x320 total_ms={single_ms:.2} ms_per_frame={:.2} total_bytes={single_bytes}",
            single_ms / 50.0
        );
        println!(
            "BENCH_AFTER_BATCH: frames=50 320x320 total_ms={batch_ms:.2} ms_per_frame={:.2} total_bytes={batch_bytes}",
            batch_ms / 50.0
        );
    }
}
