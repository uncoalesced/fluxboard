// Engineered by uncoalesced

//! Exact Euclidean Distance Transform (Felzenszwalb-Huttenlocher 1D parabolic envelope)
//! for crisp, O(W * H) sticker outlines and soft shadows.

const INF: f32 = 1.0e20;

/// Computes the 1D squared distance transform of `f` into `d`.
/// `v` must have length >= `f.len()` and `z` must have length >= `f.len() + 1`.
fn edt_1d(f: &[f32], d: &mut [f32], v: &mut [usize], z: &mut [f32]) {
    let n = f.len();
    if n == 0 {
        return;
    }

    let mut k: usize = 0;
    let mut initialized = false;

    for (q, &fq) in f.iter().enumerate() {
        if fq >= INF {
            continue;
        }
        if !initialized {
            v[0] = q;
            z[0] = f32::NEG_INFINITY;
            z[1] = f32::INFINITY;
            initialized = true;
            continue;
        }

        let qf = q as f32;
        let s = loop {
            let r = v[k];
            let rf = r as f32;
            let intersect = ((fq + qf * qf) - (f[r] + rf * rf)) / (2.0 * (qf - rf));
            if intersect <= z[k] {
                if k == 0 {
                    break intersect;
                }
                k -= 1;
            } else {
                break intersect;
            }
        };
        k += 1;
        v[k] = q;
        z[k] = s;
        z[k + 1] = f32::INFINITY;
    }

    if !initialized {
        d[..n].fill(INF);
        return;
    }

    k = 0;
    for (q, out) in d.iter_mut().take(n).enumerate() {
        let qf = q as f32;
        while z[k + 1] < qf {
            k += 1;
        }
        let r = v[k];
        let dx = qf - r as f32;
        *out = dx * dx + f[r];
    }
}

/// Returns the Euclidean distance (in pixels) from each pixel to the nearest foreground
/// pixel (`alpha >= threshold`). If no foreground pixels exist, entries are `f32::INFINITY`.
pub fn distance_to_foreground(
    alpha: &[u8],
    width: usize,
    height: usize,
    threshold: u8,
) -> Vec<f32> {
    let total = width.saturating_mul(height);
    if total == 0 || alpha.len() < total {
        return Vec::new();
    }

    let mut grid = vec![INF; total];
    let mut has_fg = false;
    for (dst, &a) in grid.iter_mut().zip(alpha.iter().take(total)) {
        if a >= threshold {
            *dst = 0.0;
            has_fg = true;
        }
    }
    if !has_fg {
        grid.fill(f32::INFINITY);
        return grid;
    }

    let max_dim = width.max(height);
    let mut f = vec![0.0_f32; max_dim];
    let mut d = vec![0.0_f32; max_dim];
    let mut v = vec![0usize; max_dim];
    let mut z = vec![0.0_f32; max_dim + 1];

    // Transform along columns.
    for x in 0..width {
        for y in 0..height {
            f[y] = grid[y * width + x];
        }
        edt_1d(&f[..height], &mut d[..height], &mut v[..height], &mut z[..=height]);
        for y in 0..height {
            grid[y * width + x] = d[y];
        }
    }

    // Transform along rows.
    for y in 0..height {
        let row = y * width;
        f[..width].copy_from_slice(&grid[row..row + width]);
        edt_1d(&f[..width], &mut d[..width], &mut v[..width], &mut z[..=width]);
        grid[row..row + width].copy_from_slice(&d[..width]);
    }

    for dist in &mut grid {
        *dist = dist.max(0.0).sqrt();
    }
    grid
}

#[cfg(test)]
mod tests {
    use super::distance_to_foreground;

    #[test]
    fn edt_single_center_pixel_matches_euclidean_distance() {
        let mut alpha = vec![0u8; 5 * 5];
        alpha[2 * 5 + 2] = 255;

        let dist = distance_to_foreground(&alpha, 5, 5, 128);
        assert_eq!(dist.len(), 25);
        assert!((dist[2 * 5 + 2] - 0.0).abs() < 1e-4);
        assert!((dist[2 * 5 + 3] - 1.0).abs() < 1e-4);
        assert!((dist[1 * 5 + 1] - 2.0_f32.sqrt()).abs() < 1e-4);
        assert!((dist[0] - 8.0_f32.sqrt()).abs() < 1e-4);
    }

    #[test]
    fn edt_empty_alpha_returns_infinity() {
        let alpha = vec![0u8; 4 * 4];
        let dist = distance_to_foreground(&alpha, 4, 4, 128);
        assert!(dist.iter().all(|v| v.is_infinite()));
    }
}
