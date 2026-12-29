// Engineered by uncoalesced

//! Pure-Rust GIF89a animated encoder (zero external crates).
//!
//! Adapted from AbsentMotion's `GifWriter.kt` (Apache-2.0):
//! - 5-bit RGB (32768-bin) histogram
//! - Median-Cut palette quantization (up to 256 local color table entries)
//! - Floyd-Steinberg error diffusion with bucket cache and weighted RGB distance
//! - 12-bit LZW compression with clear code 256, EOI 257, and 255-byte sub-blocks

pub mod jni;

pub const GIF_ENCODER_ABI_VERSION: u32 = 1;

const KEYS: usize = 32_768;
const MAX_PALETTE: usize = 256;
const MAX_GIF_DIM: usize = 65_535;
const HASH_SIZE: usize = 16_384;
const CLEAR_CODE: u32 = 256;
const EOI_CODE: u32 = 257;
const FIRST_FREE_CODE: u32 = 258;
const MAX_LZW_CODE: u32 = 4096;

fn validate_dimensions(width: usize, height: usize) -> Result<usize, String> {
    if width == 0 || height == 0 {
        return Err("GIF dimensions must be positive".to_string());
    }
    if width > MAX_GIF_DIM || height > MAX_GIF_DIM {
        return Err(format!(
            "GIF dimensions {width}x{height} exceed 16-bit limit {MAX_GIF_DIM}"
        ));
    }
    width
        .checked_mul(height)
        .ok_or_else(|| "GIF dimensions overflow".to_string())
}

#[inline]
fn write_u16_le(out: &mut Vec<u8>, value: u16) {
    out.push((value & 0xFF) as u8);
    out.push((value >> 8) as u8);
}

#[inline]
fn premultiply_argb(pixel: u32) -> (u8, u8, u8) {
    let a = (pixel >> 24) & 0xFF;
    let r = (((pixel >> 16) & 0xFF) * a / 255) as u8;
    let g = (((pixel >> 8) & 0xFF) * a / 255) as u8;
    let b = ((pixel & 0xFF) * a / 255) as u8;
    (r, g, b)
}

#[inline]
fn rgb_key(r: u8, g: u8, b: u8) -> usize {
    (((r >> 3) as usize) << 10) | (((g >> 3) as usize) << 5) | ((b >> 3) as usize)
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
    let total = validate_dimensions(width, height)?;
    if argb_pixels.len() != total {
        return Err(format!(
            "argb_pixels length {} != {width}x{height} ({total})",
            argb_pixels.len()
        ));
    }

    let mut count = vec![0u32; KEYS];
    let mut sum_r = vec![0u64; KEYS];
    let mut sum_g = vec![0u64; KEYS];
    let mut sum_b = vec![0u64; KEYS];

    for &pixel in argb_pixels {
        let (r, g, b) = premultiply_argb(pixel);
        let key = rgb_key(r, g, b);
        count[key] += 1;
        sum_r[key] += r as u64;
        sum_g[key] += g as u64;
        sum_b[key] += b as u64;
    }

    let (palette, palette_len) = median_cut(&count, &sum_r, &sum_g, &sum_b);

    let mut key_to_index = vec![-1i16; KEYS];
    let mut indices = vec![0u8; total];
    let err_len = (width + 2) * 3;
    let mut err_now = vec![0i32; err_len];
    let mut err_next = vec![0i32; err_len];

    for y in 0..height {
        let row_offset = y * width;
        for x in 0..width {
            let idx = row_offset + x;
            let (base_r, base_g, base_b) = premultiply_argb(argb_pixels[idx]);
            let e = (x + 1) * 3;

            let wr = (base_r as i32 + err_now[e] / 16).clamp(0, 255) as u8;
            let wg = (base_g as i32 + err_now[e + 1] / 16).clamp(0, 255) as u8;
            let wb = (base_b as i32 + err_now[e + 2] / 16).clamp(0, 255) as u8;

            let key = rgb_key(wr, wg, wb);
            let cached = key_to_index[key];
            let pal_idx = if cached >= 0 {
                cached as usize
            } else {
                let best = nearest_palette_index(
                    &palette[..palette_len],
                    &count,
                    &sum_r,
                    &sum_g,
                    &sum_b,
                    key,
                );
                key_to_index[key] = best as i16;
                best
            };

            indices[idx] = pal_idx as u8;
            let entry = palette[pal_idx];
            let pr = ((entry >> 16) & 0xFF) as i32;
            let pg = ((entry >> 8) & 0xFF) as i32;
            let pb = (entry & 0xFF) as i32;

            let er = wr as i32 - pr;
            let eg = wg as i32 - pg;
            let eb = wb as i32 - pb;

            err_now[e + 3] += er * 7;
            err_now[e + 4] += eg * 7;
            err_now[e + 5] += eb * 7;

            err_next[e - 3] += er * 3;
            err_next[e - 2] += eg * 3;
            err_next[e - 1] += eb * 3;

            err_next[e] += er * 5;
            err_next[e + 1] += eg * 5;
            err_next[e + 2] += eb * 5;

            err_next[e + 3] += er;
            err_next[e + 4] += eg;
            err_next[e + 5] += eb;
        }
        err_now.fill(0);
        std::mem::swap(&mut err_now, &mut err_next);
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

    for &entry in &palette {
        out.push(((entry >> 16) & 0xFF) as u8);
        out.push(((entry >> 8) & 0xFF) as u8);
        out.push((entry & 0xFF) as u8);
    }

    lzw_encode(&indices, &mut out);
    Ok(out)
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
    let mut out = Vec::with_capacity(frames.len() * (width.saturating_mul(height) / 2 + 1024) + 32);
    write_gif_header(&mut out, width, height, loop_forever)?;
    for &(pixels, delay_cs) in frames {
        let chunk = encode_frame_chunk(pixels, width, height, delay_cs)?;
        out.extend_from_slice(&chunk);
    }
    out.push(0x3B); // GIF trailer
    Ok(out)
}

fn nearest_palette_index(
    palette: &[u32],
    count: &[u32],
    sum_r: &[u64],
    sum_g: &[u64],
    sum_b: &[u64],
    key: usize,
) -> usize {
    let (r, g, b) = if count[key] > 0 {
        let c = count[key] as u64;
        (
            (sum_r[key] / c) as i32,
            (sum_g[key] / c) as i32,
            (sum_b[key] / c) as i32,
        )
    } else {
        (
            (((key >> 10) & 31) * 8 + 4) as i32,
            (((key >> 5) & 31) * 8 + 4) as i32,
            ((key & 31) * 8 + 4) as i32,
        )
    };

    let mut best_idx = 0usize;
    let mut best_dist = i32::MAX;
    for (i, &c) in palette.iter().enumerate() {
        let dr = ((c >> 16) & 0xFF) as i32 - r;
        let dg = ((c >> 8) & 0xFF) as i32 - g;
        let db = (c & 0xFF) as i32 - b;
        let dist = dr * dr * 3 + dg * dg * 4 + db * db * 2;
        if dist < best_dist {
            best_dist = dist;
            best_idx = i;
        }
    }
    best_idx
}

struct ColorBox {
    keys: Vec<usize>,
    pixels: u64,
}

fn median_cut(
    count: &[u32],
    sum_r: &[u64],
    sum_g: &[u64],
    sum_b: &[u64],
) -> ([u32; MAX_PALETTE], usize) {
    let mut used = Vec::new();
    let mut total_pixels = 0u64;
    for (key, &c) in count.iter().enumerate() {
        if c > 0 {
            used.push(key);
            total_pixels += c as u64;
        }
    }

    if used.is_empty() {
        return ([0u32; MAX_PALETTE], 1);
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

    let mut palette = [0u32; MAX_PALETTE];
    for (i, b) in boxes.iter().enumerate() {
        let denom = b.pixels.max(1);
        let r: u64 = b.keys.iter().map(|&k| sum_r[k]).sum::<u64>() / denom;
        let g: u64 = b.keys.iter().map(|&k| sum_g[k]).sum::<u64>() / denom;
        let bl: u64 = b.keys.iter().map(|&k| sum_b[k]).sum::<u64>() / denom;
        palette[i] = ((r as u32) << 16) | ((g as u32) << 8) | (bl as u32);
    }

    (palette, boxes.len())
}

struct LzwWriter<'a> {
    out: &'a mut Vec<u8>,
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
    fn new(out: &'a mut Vec<u8>) -> Self {
        Self {
            out,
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

    fn emit_byte(&mut self, value: u8) {
        self.block[self.block_size] = value;
        self.block_size += 1;
        if self.block_size == 255 {
            self.flush_block();
        }
    }

    fn flush_block(&mut self) {
        if self.block_size > 0 {
            self.out.push(self.block_size as u8);
            self.out.extend_from_slice(&self.block[..self.block_size]);
            self.block_size = 0;
        }
    }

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
        self.out.push(8); // LZW minimum code size for 256-color palette
        let mut keys = vec![-1i32; HASH_SIZE];
        let mut codes = vec![0u16; HASH_SIZE];

        self.put_code(CLEAR_CODE);
        let mut prefix = data[0] as u32;

        for &byte in &data[1..] {
            let c = byte as u32;
            let key = ((prefix << 8) | c) as i32;
            let mut h = ((key as u32).wrapping_mul(2_654_435_761) >> 18) as usize;
            while keys[h] != -1 && keys[h] != key {
                h = (h + 1) & (HASH_SIZE - 1);
            }
            if keys[h] == key {
                prefix = codes[h] as u32;
                continue;
            }
            self.put_code(prefix);
            prefix = c;
            if self.free < MAX_LZW_CODE {
                keys[h] = key;
                codes[h] = self.free as u16;
                self.free += 1;
            } else {
                keys.fill(-1);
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

fn lzw_encode(indices: &[u8], out: &mut Vec<u8>) {
    if indices.is_empty() {
        return;
    }
    let mut writer = LzwWriter::new(out);
    writer.encode(indices);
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
        assert!(write_gif_header(&mut Vec::new(), 0, 10, true).is_err());
        assert!(write_gif_header(&mut Vec::new(), 70_000, 10, true).is_err());
    }
}
