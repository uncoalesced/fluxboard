// Engineered by uncoalesced

//! `BloomOverlay`: personal memory, rejection cache (exact parity with Kotlin
//! `BloomRejectionCache`), session revert ring, adaptive threshold offset, and
//! layout-agnostic `AdaptiveSpatialModel`.

use std::collections::{HashMap, VecDeque};

use super::PrivacyMode;

pub const MAX_PERSONAL_UNIGRAMS: usize = 5_000;
pub const MAX_PERSONAL_BIGRAMS: usize = 10_000;
pub const MAX_PERSONAL_TRIGRAMS: usize = 10_000;
pub const MAX_REJECTIONS: usize = 2_000;
pub const MAX_REVERT_RING: usize = 8;
pub const MAX_SPATIAL_ENTRIES: usize = 512;

/// Rejection cache constants matching `BloomRejectionCache.kt`.
pub const REJECTION_HALF_LIFE_DAYS: f64 = 14.0;
pub const REJECTION_ACTIVE_THRESHOLD: f32 = 0.5;
pub const TAP_SCORE_PENALTY: f32 = 0.25;
pub const GLIDE_COST_PENALTY: f32 = 12.0;
const MAX_REJECTION_COUNT: u8 = 255;
const MS_PER_DAY: f64 = 86_400_000.0;
const SHIELD_PROMOTE_COUNT: u32 = 3;

#[derive(Debug, Clone)]
pub struct UnigramEntry {
    pub count: u32,
    pub shielded: bool,
    pub last_used_ms: i64,
}

#[derive(Debug, Clone)]
pub struct CountEntry {
    pub count: u32,
    pub last_used_ms: i64,
}

#[derive(Debug, Clone, Copy)]
pub struct RejectionEntry {
    pub count: u8,
    pub last_used_ms: i64,
}

#[derive(Debug, Clone)]
pub struct RevertEntry {
    pub typed: String,
    pub rejected: String,
    pub prev_word: Option<String>,
}

/// Per-`(layout_id_hash, char)` online spatial mean/variance statistics (Welford's algorithm).
#[derive(Debug, Clone, Copy, Default)]
pub struct SpatialKeyStats {
    pub tap_mean_dx: f32,
    pub tap_mean_dy: f32,
    tap_m2_x: f32,
    tap_m2_y: f32,
    pub tap_count: u32,
    pub glide_mean_dx: f32,
    pub glide_mean_dy: f32,
    pub glide_count: u32,
}

impl SpatialKeyStats {
    pub fn record_tap(&mut self, dx: f32, dy: f32) {
        if !dx.is_finite() || !dy.is_finite() {
            return;
        }
        let dx = dx.clamp(-0.6, 0.6);
        let dy = dy.clamp(-0.6, 0.6);
        self.tap_count = self.tap_count.saturating_add(1);
        let n = self.tap_count as f32;
        let delta_x = dx - self.tap_mean_dx;
        self.tap_mean_dx += delta_x / n;
        let delta_x2 = dx - self.tap_mean_dx;
        self.tap_m2_x += delta_x * delta_x2;

        let delta_y = dy - self.tap_mean_dy;
        self.tap_mean_dy += delta_y / n;
        let delta_y2 = dy - self.tap_mean_dy;
        self.tap_m2_y += delta_y * delta_y2;
    }

    pub fn record_glide(&mut self, dx: f32, dy: f32) {
        if !dx.is_finite() || !dy.is_finite() {
            return;
        }
        let dx = dx.clamp(-0.75, 0.75);
        let dy = dy.clamp(-0.75, 0.75);
        self.glide_count = self.glide_count.saturating_add(1);
        let alpha = (1.0 / self.glide_count as f32).max(0.08);
        self.glide_mean_dx += alpha * (dx - self.glide_mean_dx);
        self.glide_mean_dy += alpha * (dy - self.glide_mean_dy);
    }

    pub fn tap_variance(&self) -> (f32, f32) {
        if self.tap_count < 2 {
            return (0.08, 0.08);
        }
        let denom = (self.tap_count - 1) as f32;
        (
            (self.tap_m2_x / denom).clamp(0.01, 0.5),
            (self.tap_m2_y / denom).clamp(0.01, 0.5),
        )
    }
}

/// Layout-agnostic adaptive spatial model keyed by `(layout_id_hash, char)`.
#[derive(Debug, Default)]
pub struct AdaptiveSpatialModel {
    stats: HashMap<(u64, u16), SpatialKeyStats>,
}

impl AdaptiveSpatialModel {
    pub fn record(&mut self, layout_id_hash: u64, ch: u16, dx: f32, dy: f32, is_glide: bool) {
        let key = (layout_id_hash, ch);
        if !self.stats.contains_key(&key) && self.stats.len() >= MAX_SPATIAL_ENTRIES {
            let victim = self
                .stats
                .iter()
                .min_by_key(|(_, s)| s.tap_count.saturating_add(s.glide_count))
                .map(|(k, _)| *k);
            if let Some(k) = victim {
                self.stats.remove(&k);
            }
        }
        let entry = self.stats.entry(key).or_default();
        if is_glide {
            entry.record_glide(dx, dy);
        } else {
            entry.record_tap(dx, dy);
        }
    }

    pub fn tap_offset(&self, layout_id_hash: u64, ch: u16) -> (f32, f32) {
        match self.stats.get(&(layout_id_hash, ch)) {
            Some(s) if s.tap_count >= 3 => (s.tap_mean_dx, s.tap_mean_dy),
            _ => (0.0, 0.0),
        }
    }

    pub fn glide_offset(&self, layout_id_hash: u64, ch: u16) -> (f32, f32) {
        match self.stats.get(&(layout_id_hash, ch)) {
            Some(s) if s.glide_count >= 2 => (s.glide_mean_dx, s.glide_mean_dy),
            _ => (0.0, 0.0),
        }
    }

    pub fn stats_for(&self, layout_id_hash: u64, ch: u16) -> Option<SpatialKeyStats> {
        self.stats.get(&(layout_id_hash, ch)).copied()
    }

    pub fn clear(&mut self) {
        self.stats.clear();
    }

    pub fn len(&self) -> usize {
        self.stats.len()
    }

    pub fn is_empty(&self) -> bool {
        self.stats.is_empty()
    }
}

/// Personal adaptation overlay held under `RwLock` inside `NativeDecoder`.
///
/// Bigrams, trigrams, and rejections are nested by lookup prefix so hot-path
/// scoring and next-word predictions run in O(1) with zero heap `String`
/// allocations per lookup.
#[derive(Debug, Default)]
pub struct BloomOverlay {
    unigrams: HashMap<String, UnigramEntry>,
    bigrams: HashMap<String, HashMap<String, CountEntry>>,
    bigram_total: usize,
    trigrams: HashMap<String, HashMap<String, HashMap<String, CountEntry>>>,
    trigram_total: usize,
    rejections: HashMap<String, HashMap<String, RejectionEntry>>,
    rejection_total: usize,
    revert_ring: VecDeque<RevertEntry>,
    adaptive_threshold_offset: f32,
    pub spatial: AdaptiveSpatialModel,
}

impl BloomOverlay {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn clear_all(&mut self) {
        self.unigrams.clear();
        self.bigrams.clear();
        self.bigram_total = 0;
        self.trigrams.clear();
        self.trigram_total = 0;
        self.rejections.clear();
        self.rejection_total = 0;
        self.revert_ring.clear();
        self.adaptive_threshold_offset = 0.0;
        self.spatial.clear();
    }

    pub fn clear_revert_ring(&mut self) {
        self.revert_ring.clear();
    }

    pub fn adaptive_threshold_offset(&self) -> f32 {
        self.adaptive_threshold_offset
    }

    pub fn set_adaptive_threshold_offset(&mut self, offset: f32) {
        if offset.is_finite() {
            self.adaptive_threshold_offset = offset.clamp(-0.25, 0.35);
        }
    }

    pub fn unigram_count(&self) -> usize {
        self.unigrams.len()
    }

    pub fn bigram_count(&self) -> usize {
        self.bigram_total
    }

    pub fn trigram_count(&self) -> usize {
        self.trigram_total
    }

    pub fn rejection_count(&self) -> usize {
        self.rejection_total
    }

    pub fn revert_ring_len(&self) -> usize {
        self.revert_ring.len()
    }

    /// Bulk-hydrates persisted personal unigrams, bigrams, trigrams, and rejections from
    /// a compact tab/newline wire payload in a single write-lock acquisition:
    /// - `U\t<word>\t<count>\t<shielded 0|1>\t<last_used_ms>`
    /// - `B\t<prev>\t<next>\t<count>\t<last_used_ms>`
    /// - `T\t<two>\t<prev>\t<next>\t<count>\t<last_used_ms>`
    /// - `R\t<typed>\t<rejected>\t<count>\t<last_used_ms>`
    pub fn hydrate_wire(&mut self, payload: &str) {
        for raw_line in payload.lines() {
            let line = raw_line.trim_end_matches('\r');
            if line.is_empty() {
                continue;
            }
            let mut parts = line.split('\t');
            let Some(kind) = parts.next() else {
                continue;
            };
            match kind {
                "U" => {
                    let (Some(word), Some(cnt_s), Some(sh_s), Some(ts_s)) =
                        (parts.next(), parts.next(), parts.next(), parts.next())
                    else {
                        continue;
                    };
                    let w = word.trim().to_lowercase();
                    let count = cnt_s.parse::<u32>().unwrap_or(0);
                    let shielded = sh_s == "1";
                    let ts = ts_s.parse::<i64>().unwrap_or(0);
                    if w.is_empty() || count == 0 {
                        continue;
                    }
                    let existing = self.unigrams.get(&w).map_or(0, |e| e.count);
                    if count > existing || (shielded && !self.is_shielded_unigram(&w)) {
                        let delta = count.saturating_sub(existing);
                        self.upsert_unigram(&w, delta, shielded, ts);
                    }
                }
                "B" => {
                    let (Some(prev), Some(next), Some(cnt_s), Some(ts_s)) =
                        (parts.next(), parts.next(), parts.next(), parts.next())
                    else {
                        continue;
                    };
                    let p = prev.trim().to_lowercase();
                    let n = next.trim().to_lowercase();
                    let count = cnt_s.parse::<u32>().unwrap_or(0);
                    let ts = ts_s.parse::<i64>().unwrap_or(0);
                    if p.is_empty() || n.is_empty() || count == 0 {
                        continue;
                    }
                    let existing = self
                        .bigrams
                        .get(&p)
                        .and_then(|m| m.get(&n))
                        .map_or(0, |e| e.count);
                    if count > existing {
                        self.upsert_bigram(&p, &n, count - existing, ts);
                    }
                }
                "T" => {
                    let (Some(two), Some(prev), Some(next), Some(cnt_s), Some(ts_s)) = (
                        parts.next(),
                        parts.next(),
                        parts.next(),
                        parts.next(),
                        parts.next(),
                    ) else {
                        continue;
                    };
                    let t = two.trim().to_lowercase();
                    let p = prev.trim().to_lowercase();
                    let n = next.trim().to_lowercase();
                    let count = cnt_s.parse::<u32>().unwrap_or(0);
                    let ts = ts_s.parse::<i64>().unwrap_or(0);
                    if t.is_empty() || p.is_empty() || n.is_empty() || count == 0 {
                        continue;
                    }
                    let existing = self
                        .trigrams
                        .get(&p)
                        .and_then(|m| m.get(&t))
                        .and_then(|m| m.get(&n))
                        .map_or(0, |e| e.count);
                    if count > existing {
                        self.upsert_trigram(&t, &p, &n, count - existing, ts);
                    }
                }
                "R" => {
                    let (Some(typed), Some(rejected), Some(cnt_s), Some(ts_s)) =
                        (parts.next(), parts.next(), parts.next(), parts.next())
                    else {
                        continue;
                    };
                    let t = typed.trim().to_lowercase();
                    let r = rejected.trim().to_lowercase();
                    let count = cnt_s.parse::<u32>().unwrap_or(0).min(MAX_REJECTION_COUNT as u32) as u8;
                    let ts = ts_s.parse::<i64>().unwrap_or(0);
                    if t.is_empty() || r.is_empty() || count == 0 {
                        continue;
                    }
                    self.hydrate_rejection(&t, &r, count, ts);
                }
                _ => {}
            }
        }
    }

    /// Records a committed word and its n-gram context. No-op outside `PrivacyMode::Normal`.
    pub fn record_commit(
        &mut self,
        word: &str,
        prev_word: Option<&str>,
        two_words_back: Option<&str>,
        increment: u32,
        now_ms: i64,
        privacy: PrivacyMode,
    ) {
        if !privacy.allows_bloom_write() {
            return;
        }
        let w = word.trim().to_lowercase();
        if w.is_empty() || increment == 0 {
            return;
        }
        let prev_l = prev_word.map(|p| p.trim().to_lowercase()).filter(|s| !s.is_empty());
        let two_l = two_words_back
            .map(|p| p.trim().to_lowercase())
            .filter(|s| !s.is_empty());

        self.upsert_unigram(&w, increment, false, now_ms);
        if let Some(p) = prev_l.as_deref() {
            self.upsert_bigram(p, &w, increment, now_ms);
            if let Some(t) = two_l.as_deref() {
                self.upsert_trigram(t, p, &w, increment, now_ms);
            }
        }
    }

    /// Synchronous 1-try override / backspace-revert feedback loop.
    ///
    /// Scopes rejection strictly to `(typed, rejected)` so rejecting `"bhai" -> "bye"`
    /// never suppresses `"bye"` in `"okay bye"`. Strict no-op outside `PrivacyMode::Normal`
    /// so incognito/sensitive sessions never leak into subsequent normal decodes.
    pub fn record_override_or_revert(
        &mut self,
        typed_word: &str,
        rejected_correction: &str,
        prev_word: Option<&str>,
        two_words_back: Option<&str>,
        now_ms: i64,
        privacy: PrivacyMode,
    ) {
        if !privacy.allows_bloom_write() {
            return;
        }
        let t = typed_word.trim().to_lowercase();
        let r = rejected_correction.trim().to_lowercase();
        if t.is_empty() || r.is_empty() || t == r {
            return;
        }
        let prev_l = prev_word.map(|p| p.trim().to_lowercase()).filter(|s| !s.is_empty());
        let two_l = two_words_back
            .map(|p| p.trim().to_lowercase())
            .filter(|s| !s.is_empty());

        if self.revert_ring.len() >= MAX_REVERT_RING {
            self.revert_ring.pop_front();
        }
        self.revert_ring.push_back(RevertEntry {
            typed: t.clone(),
            rejected: r.clone(),
            prev_word: prev_l.clone(),
        });

        // 1. Record persistent rejection pair (count >= 1 immediately vetoes auto-commit).
        self.record_rejection(&t, &r, now_ms);

        // 2. Promote typed word to shielded personal unigram immediately (1 try!).
        self.upsert_unigram(&t, SHIELD_PROMOTE_COUNT, true, now_ms);

        // 3. Roll back wrong contextual bigram and accelerate (prev, typed) with increment = 2.
        if let Some(p) = prev_l.as_deref() {
            let mut remove_prev = false;
            if let Some(followers) = self.bigrams.get_mut(p) {
                if let Some(entry) = followers.get_mut(&r) {
                    if entry.count <= 2 {
                        followers.remove(&r);
                        self.bigram_total = self.bigram_total.saturating_sub(1);
                    } else {
                        entry.count -= 2;
                    }
                }
                remove_prev = followers.is_empty();
            }
            if remove_prev {
                self.bigrams.remove(p);
            }
            self.upsert_bigram(p, &t, 2, now_ms);
            if let Some(two) = two_l.as_deref() {
                self.upsert_trigram(two, p, &t, 2, now_ms);
            }
        }
    }

    pub fn record_spatial_sample(
        &mut self,
        layout_id_hash: u64,
        ch: u16,
        dx: f32,
        dy: f32,
        is_glide: bool,
        privacy: PrivacyMode,
    ) {
        if !privacy.allows_bloom_write() {
            return;
        }
        self.spatial.record(layout_id_hash, ch, dx, dy, is_glide);
    }

    pub fn clear_rejection(&mut self, typed: &str, accepted: &str, privacy: PrivacyMode) {
        if !privacy.allows_bloom_write() {
            return;
        }
        let t = typed.trim().to_lowercase();
        let a = accepted.trim().to_lowercase();
        let mut remove_outer = false;
        if let Some(inner) = self.rejections.get_mut(&t) {
            if inner.remove(&a).is_some() {
                self.rejection_total = self.rejection_total.saturating_sub(1);
            }
            remove_outer = inner.is_empty();
        }
        if remove_outer {
            self.rejections.remove(&t);
        }
    }

    pub fn is_shielded_unigram(&self, word: &str) -> bool {
        self.unigrams.get(word).is_some_and(|e| e.shielded)
    }

    pub fn is_recently_reverted(&self, typed: &str, candidate: &str) -> bool {
        self.revert_ring
            .iter()
            .any(|e| e.typed == typed && e.rejected == candidate)
    }

    pub fn effective_rejection_count(&self, typed: &str, candidate: &str, now_ms: i64) -> f32 {
        let Some(rec) = self.rejections.get(typed).and_then(|m| m.get(candidate)) else {
            return 0.0;
        };
        Self::decayed_count(rec, now_ms)
    }

    pub fn is_rejected(&self, typed: &str, candidate: &str, now_ms: i64) -> bool {
        if self.is_recently_reverted(typed, candidate) {
            return true;
        }
        self.effective_rejection_count(typed, candidate, now_ms) >= REJECTION_ACTIVE_THRESHOLD
    }

    pub fn tap_rejection_penalty(&self, typed: &str, candidate: &str, now_ms: i64) -> f32 {
        if self.is_rejected(typed, candidate, now_ms) {
            TAP_SCORE_PENALTY
        } else {
            0.0
        }
    }

    pub fn glide_rejection_penalty(&self, typed: &str, candidate: &str, now_ms: i64) -> f32 {
        if self.is_rejected(typed, candidate, now_ms) {
            GLIDE_COST_PENALTY
        } else {
            0.0
        }
    }

    pub fn personal_unigram_boost(&self, word: &str) -> f32 {
        let Some(e) = self.unigrams.get(word) else {
            return 0.0;
        };
        let base = ((e.count as f32).ln_1p() * 0.045).min(0.22);
        if e.shielded {
            (base + 0.08).min(0.28)
        } else {
            base
        }
    }

    pub fn bigram_boost(&self, prev_word: Option<&str>, candidate: &str) -> f32 {
        let Some(prev) = prev_word else {
            return 0.0;
        };
        match self.bigrams.get(prev).and_then(|m| m.get(candidate)) {
            Some(e) => ((e.count as f32).ln_1p() * 0.08).min(0.26),
            None => 0.0,
        }
    }

    pub fn trigram_boost(
        &self,
        two_words_back: Option<&str>,
        prev_word: Option<&str>,
        candidate: &str,
    ) -> f32 {
        let (Some(two), Some(prev)) = (two_words_back, prev_word) else {
            return 0.0;
        };
        match self
            .trigrams
            .get(prev)
            .and_then(|m| m.get(two))
            .and_then(|m| m.get(candidate))
        {
            Some(e) => ((e.count as f32).ln_1p() * 0.10).min(0.30),
            None => 0.0,
        }
    }

    pub fn shielded_unigrams(&self) -> impl Iterator<Item = (&str, &UnigramEntry)> {
        self.unigrams.iter().map(|(k, v)| (k.as_str(), v))
    }

    pub fn prefix_unigrams(&self, prefix: &str, max_results: usize) -> Vec<(String, f32)> {
        let mut matches: Vec<(String, f32)> = self
            .unigrams
            .iter()
            .filter(|(w, _)| w.starts_with(prefix) && w.as_str() != prefix)
            .map(|(w, e)| {
                let score = 0.35 + ((e.count as f32).ln_1p() * 0.12).min(0.55)
                    + if e.shielded { 0.08 } else { 0.0 };
                (w.clone(), score)
            })
            .collect();
        matches.sort_by(|a, b| b.1.total_cmp(&a.1));
        matches.truncate(max_results);
        matches
    }

    pub fn next_word_predictions(
        &self,
        prev_word: &str,
        two_words_back: Option<&str>,
        max_results: usize,
    ) -> Vec<(String, f32)> {
        let mut scores: HashMap<&str, f32> = HashMap::new();
        if let Some(followers) = self.bigrams.get(prev_word) {
            for (next, e) in followers {
                let s = 0.45 + ((e.count as f32).ln_1p() * 0.14).min(0.50);
                *scores.entry(next.as_str()).or_insert(0.0) += s;
            }
        }
        if let Some(two) = two_words_back {
            if let Some(followers) = self.trigrams.get(prev_word).and_then(|m| m.get(two)) {
                for (next, e) in followers {
                    let s = 0.30 + ((e.count as f32).ln_1p() * 0.16).min(0.45);
                    *scores.entry(next.as_str()).or_insert(0.0) += s;
                }
            }
        }
        let mut out: Vec<(String, f32)> = scores
            .into_iter()
            .map(|(w, s)| (w.to_string(), s))
            .collect();
        out.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
        out.truncate(max_results);
        out
    }

    fn decayed_count(record: &RejectionEntry, now_ms: i64) -> f32 {
        if now_ms <= 0 || record.last_used_ms <= 0 {
            return record.count as f32;
        }
        let age_days = (now_ms.saturating_sub(record.last_used_ms)).max(0) as f64 / MS_PER_DAY;
        let decay = 2.0_f64.powf(-age_days / REJECTION_HALF_LIFE_DAYS);
        (record.count as f64 * decay) as f32
    }

    fn record_rejection(&mut self, typed: &str, rejected: &str, now_ms: i64) {
        let exists = self
            .rejections
            .get(typed)
            .is_some_and(|m| m.contains_key(rejected));
        if !exists && self.rejection_total >= MAX_REJECTIONS {
            self.evict_one_rejection(now_ms);
        }
        let inner = if let Some(m) = self.rejections.get_mut(typed) {
            m
        } else {
            self.rejections.entry(typed.to_string()).or_default()
        };
        if let Some(entry) = inner.get_mut(rejected) {
            entry.count = entry.count.saturating_add(1).min(MAX_REJECTION_COUNT);
            entry.last_used_ms = now_ms;
        } else {
            inner.insert(
                rejected.to_string(),
                RejectionEntry {
                    count: 1,
                    last_used_ms: now_ms,
                },
            );
            self.rejection_total += 1;
        }
    }

    fn hydrate_rejection(&mut self, typed: &str, rejected: &str, count: u8, last_used_ms: i64) {
        let exists = self
            .rejections
            .get(typed)
            .is_some_and(|m| m.contains_key(rejected));
        if !exists && self.rejection_total >= MAX_REJECTIONS {
            self.evict_one_rejection(last_used_ms);
        }
        let inner = if let Some(m) = self.rejections.get_mut(typed) {
            m
        } else {
            self.rejections.entry(typed.to_string()).or_default()
        };
        if let Some(entry) = inner.get_mut(rejected) {
            entry.count = entry.count.max(count);
            entry.last_used_ms = entry.last_used_ms.max(last_used_ms);
        } else {
            inner.insert(
                rejected.to_string(),
                RejectionEntry {
                    count,
                    last_used_ms,
                },
            );
            self.rejection_total += 1;
        }
    }

    fn evict_one_rejection(&mut self, now_ms: i64) {
        let victim = self
            .rejections
            .iter()
            .flat_map(|(t, inner)| inner.iter().map(move |(r, rec)| (t, r, rec)))
            .min_by(|a, b| {
                let ea = Self::decayed_count(a.2, now_ms);
                let eb = Self::decayed_count(b.2, now_ms);
                ea.total_cmp(&eb)
                    .then_with(|| a.2.last_used_ms.cmp(&b.2.last_used_ms))
            })
            .map(|(t, r, _)| (t.clone(), r.clone()));
        if let Some((t, r)) = victim {
            let mut remove_outer = false;
            if let Some(inner) = self.rejections.get_mut(&t) {
                if inner.remove(&r).is_some() {
                    self.rejection_total = self.rejection_total.saturating_sub(1);
                }
                remove_outer = inner.is_empty();
            }
            if remove_outer {
                self.rejections.remove(&t);
            }
        }
    }

    fn upsert_unigram(&mut self, word: &str, increment: u32, shield: bool, now_ms: i64) {
        if !self.unigrams.contains_key(word) && self.unigrams.len() >= MAX_PERSONAL_UNIGRAMS {
            let victim = self
                .unigrams
                .iter()
                .min_by(|a, b| {
                    a.1.shielded
                        .cmp(&b.1.shielded)
                        .then_with(|| a.1.count.cmp(&b.1.count))
                        .then_with(|| a.1.last_used_ms.cmp(&b.1.last_used_ms))
                })
                .map(|(k, _)| k.clone());
            if let Some(k) = victim {
                self.unigrams.remove(&k);
            }
        }
        let entry = self
            .unigrams
            .entry(word.to_string())
            .or_insert(UnigramEntry {
                count: 0,
                shielded: false,
                last_used_ms: now_ms,
            });
        entry.count = entry.count.saturating_add(increment);
        if shield {
            entry.shielded = true;
            if entry.count < SHIELD_PROMOTE_COUNT {
                entry.count = SHIELD_PROMOTE_COUNT;
            }
        }
        entry.last_used_ms = now_ms;
    }

    fn upsert_bigram(&mut self, prev: &str, next: &str, increment: u32, now_ms: i64) {
        let exists = self
            .bigrams
            .get(prev)
            .is_some_and(|m| m.contains_key(next));
        if !exists && self.bigram_total >= MAX_PERSONAL_BIGRAMS {
            let victim = self
                .bigrams
                .iter()
                .flat_map(|(p, inner)| inner.iter().map(move |(n, e)| (p, n, e)))
                .min_by(|a, b| {
                    a.2.count
                        .cmp(&b.2.count)
                        .then_with(|| a.2.last_used_ms.cmp(&b.2.last_used_ms))
                })
                .map(|(p, n, _)| (p.clone(), n.clone()));
            if let Some((p, n)) = victim {
                let mut remove_outer = false;
                if let Some(inner) = self.bigrams.get_mut(&p) {
                    if inner.remove(&n).is_some() {
                        self.bigram_total = self.bigram_total.saturating_sub(1);
                    }
                    remove_outer = inner.is_empty();
                }
                if remove_outer {
                    self.bigrams.remove(&p);
                }
            }
        }
        let inner = if let Some(m) = self.bigrams.get_mut(prev) {
            m
        } else {
            self.bigrams.entry(prev.to_string()).or_default()
        };
        if let Some(entry) = inner.get_mut(next) {
            entry.count = entry.count.saturating_add(increment);
            entry.last_used_ms = now_ms;
        } else {
            inner.insert(
                next.to_string(),
                CountEntry {
                    count: increment,
                    last_used_ms: now_ms,
                },
            );
            self.bigram_total += 1;
        }
    }

    fn upsert_trigram(
        &mut self,
        two: &str,
        prev: &str,
        next: &str,
        increment: u32,
        now_ms: i64,
    ) {
        let exists = self
            .trigrams
            .get(prev)
            .and_then(|m| m.get(two))
            .is_some_and(|m| m.contains_key(next));
        if !exists && self.trigram_total >= MAX_PERSONAL_TRIGRAMS {
            let victim = self
                .trigrams
                .iter()
                .flat_map(|(p, by_two)| {
                    by_two
                        .iter()
                        .flat_map(move |(t, by_next)| by_next.iter().map(move |(n, e)| (p, t, n, e)))
                })
                .min_by(|a, b| {
                    a.3.count
                        .cmp(&b.3.count)
                        .then_with(|| a.3.last_used_ms.cmp(&b.3.last_used_ms))
                })
                .map(|(p, t, n, _)| (p.clone(), t.clone(), n.clone()));
            if let Some((p, t, n)) = victim {
                let mut remove_prev = false;
                if let Some(by_two) = self.trigrams.get_mut(&p) {
                    let mut remove_two = false;
                    if let Some(by_next) = by_two.get_mut(&t) {
                        if by_next.remove(&n).is_some() {
                            self.trigram_total = self.trigram_total.saturating_sub(1);
                        }
                        remove_two = by_next.is_empty();
                    }
                    if remove_two {
                        by_two.remove(&t);
                    }
                    remove_prev = by_two.is_empty();
                }
                if remove_prev {
                    self.trigrams.remove(&p);
                }
            }
        }
        let by_two = if let Some(m) = self.trigrams.get_mut(prev) {
            m
        } else {
            self.trigrams.entry(prev.to_string()).or_default()
        };
        let by_next = if let Some(m) = by_two.get_mut(two) {
            m
        } else {
            by_two.entry(two.to_string()).or_default()
        };
        if let Some(entry) = by_next.get_mut(next) {
            entry.count = entry.count.saturating_add(increment);
            entry.last_used_ms = now_ms;
        } else {
            by_next.insert(
                next.to_string(),
                CountEntry {
                    count: increment,
                    last_used_ms: now_ms,
                },
            );
            self.trigram_total += 1;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn nested_maps_serve_o1_predictions_and_hydrate_wire() {
        let mut bloom = BloomOverlay::new();
        bloom.hydrate_wire(
            "U\tfluxboard\t4\t1\t1000\n\
             B\tgood\tmorning\t5\t1000\n\
             T\thave\ta\tgreat\t3\t1000\n\
             R\tbhai\tbye\t2\t1000\n",
        );
        assert_eq!(bloom.unigram_count(), 1);
        assert_eq!(bloom.bigram_count(), 1);
        assert_eq!(bloom.trigram_count(), 1);
        assert_eq!(bloom.rejection_count(), 1);
        assert!(bloom.is_shielded_unigram("fluxboard"));
        assert!(bloom.bigram_boost(Some("good"), "morning") > 0.0);
        assert!(bloom.trigram_boost(Some("have"), Some("a"), "great") > 0.0);
        assert!(bloom.is_rejected("bhai", "bye", 1000));

        let next = bloom.next_word_predictions("a", Some("have"), 3);
        assert_eq!(next.first().map(|(w, _)| w.as_str()), Some("great"));
    }
}
