// Engineered by uncoalesced

//! Spatial tap, prefix completion, and primitive-array glide beam decoder backed by
//! zero-copy `mmap` (`AssetFileDescriptor` on Android/Unix) or in-memory buffers.

use std::collections::HashMap;
use std::sync::atomic::{AtomicU8, Ordering};
use std::sync::{Arc, RwLock};

use super::bloom::BloomOverlay;
use super::flb2::Flb2Table;
use super::flc2::{CombinedDict, Flc2Trie, FLAG_TIER1};
use super::{
    candidate_flags, CandidateSource, DecodeCandidate, DecodeOptions, DecodeResponse, GlideSample,
    KeyLayout, PrivacyMode, TapSample,
};

const MAX_EDIT_WORD_LEN: usize = 32;
const GLIDE_RESAMPLE_POINTS: usize = 30;
const GLIDE_BEAM_WIDTH: usize = 192;
const GLIDE_MAX_RESCORE: usize = 96;

/// Backing storage for an `"FLC2"` or `"FLB2"` asset: either heap-owned bytes or a
/// read-only memory mapping (`PROT_READ | MAP_PRIVATE`) created from an Android fd.
pub enum MappedAsset {
    Owned(Vec<u8>),
    #[cfg(unix)]
    Mmap {
        ptr: *mut u8,
        map_len: usize,
        data_offset: usize,
        data_len: usize,
    },
}

// SAFETY: `Mmap` maps read-only pages (`PROT_READ | MAP_PRIVATE`) and is unmapped only in `Drop`.
unsafe impl Send for MappedAsset {}
unsafe impl Sync for MappedAsset {}

impl MappedAsset {
    pub fn from_vec(bytes: Vec<u8>) -> Self {
        Self::Owned(bytes)
    }

    #[inline]
    pub fn as_slice(&self) -> &[u8] {
        match self {
            Self::Owned(v) => v.as_slice(),
            #[cfg(unix)]
            Self::Mmap {
                ptr,
                data_offset,
                data_len,
                ..
            } => unsafe { std::slice::from_raw_parts(ptr.add(*data_offset), *data_len) },
        }
    }

    /// Maps `[offset .. offset + len)` from `fd` without copying bytes or taking fd ownership.
    /// Aligns the mapping offset down to the OS page size (supporting 4 KB and 16 KB pages).
    #[cfg(unix)]
    pub fn from_fd(fd: i32, offset: u64, len: usize) -> Result<Self, String> {
        if fd < 0 {
            return Err("invalid file descriptor".to_string());
        }
        if len == 0 {
            return Err("asset length must be positive".to_string());
        }
        let mut st: libc::stat = unsafe { std::mem::zeroed() };
        if unsafe { libc::fstat(fd, &mut st) } != 0 {
            let err = std::io::Error::last_os_error();
            return Err(format!("fstat failed: {err}"));
        }
        if st.st_size < 0 {
            return Err("negative file size from fstat".to_string());
        }
        let file_size = st.st_size as u64;
        let end = offset
            .checked_add(len as u64)
            .ok_or_else(|| "asset range overflow".to_string())?;
        if end > file_size {
            return Err("asset range exceeds file size".to_string());
        }

        let page_raw = unsafe { libc::sysconf(libc::_SC_PAGESIZE) };
        if page_raw <= 0 {
            return Err("failed to query OS page size".to_string());
        }
        let page_size = page_raw as u64;
        let page_mask = page_size - 1;
        let aligned_offset = offset & !page_mask;
        let data_offset = (offset - aligned_offset) as usize;
        let map_len = len
            .checked_add(data_offset)
            .ok_or_else(|| "mmap length overflow".to_string())?;
        if map_len > isize::MAX as usize {
            return Err("mmap length exceeds isize::MAX".to_string());
        }
        let off_t_val: libc::off_t = aligned_offset
            .try_into()
            .map_err(|_| "mmap offset exceeds off_t range".to_string())?;

        let mapped = unsafe {
            libc::mmap(
                std::ptr::null_mut(),
                map_len,
                libc::PROT_READ,
                libc::MAP_PRIVATE,
                fd,
                off_t_val,
            )
        };
        if mapped.is_null() || mapped == libc::MAP_FAILED {
            let err = std::io::Error::last_os_error();
            return Err(format!("mmap failed: {err}"));
        }
        Ok(Self::Mmap {
            ptr: mapped as *mut u8,
            map_len,
            data_offset,
            data_len: len,
        })
    }

    #[cfg(not(unix))]
    pub fn from_fd(_fd: i32, _offset: u64, _len: usize) -> Result<Self, String> {
        Err("fd mmap is only supported on Unix/Android targets".to_string())
    }
}

impl Drop for MappedAsset {
    fn drop(&mut self) {
        #[cfg(unix)]
        if let Self::Mmap { ptr, map_len, .. } = *self {
            if !ptr.is_null() && map_len > 0 {
                unsafe {
                    libc::munmap(ptr as *mut libc::c_void, map_len);
                }
            }
        }
    }
}

/// Thread-safe native decoder combining zero-copy `"FLC2"` / `"FLB2"` assets with
/// `BloomOverlay` and dynamic `KeyLayout`.
pub struct NativeDecoder {
    core: MappedAsset,
    delta: Option<MappedAsset>,
    bigram: Option<MappedAsset>,
    bloom: RwLock<BloomOverlay>,
    layout: RwLock<Arc<KeyLayout>>,
    privacy_mode: AtomicU8,
}

impl NativeDecoder {
    /// Validates headers eagerly so malformed buffers fail cleanly at creation time.
    pub fn new(
        core: MappedAsset,
        delta: Option<MappedAsset>,
        bigram: Option<MappedAsset>,
    ) -> Result<Self, String> {
        Flc2Trie::parse(core.as_slice()).map_err(|e| format!("invalid core FLC2: {e}"))?;
        if let Some(ref d) = delta {
            Flc2Trie::parse(d.as_slice()).map_err(|e| format!("invalid delta FLC2: {e}"))?;
        }
        if let Some(ref b) = bigram {
            Flb2Table::parse(b.as_slice()).map_err(|e| format!("invalid FLB2: {e}"))?;
        }
        Ok(Self {
            core,
            delta,
            bigram,
            bloom: RwLock::new(BloomOverlay::new()),
            layout: RwLock::new(Arc::new(KeyLayout::default_qwerty())),
            privacy_mode: AtomicU8::new(PrivacyMode::Normal as u8),
        })
    }

    pub fn from_bytes(
        core: Vec<u8>,
        delta: Option<Vec<u8>>,
        bigram: Option<Vec<u8>>,
    ) -> Result<Self, String> {
        Self::new(
            MappedAsset::from_vec(core),
            delta.map(MappedAsset::from_vec),
            bigram.map(MappedAsset::from_vec),
        )
    }

    #[cfg(unix)]
    #[allow(clippy::too_many_arguments)]
    pub fn from_fds(
        core_fd: i32,
        core_offset: u64,
        core_len: usize,
        delta_fd: i32,
        delta_offset: u64,
        delta_len: usize,
        bigram_fd: i32,
        bigram_offset: u64,
        bigram_len: usize,
    ) -> Result<Self, String> {
        let core = MappedAsset::from_fd(core_fd, core_offset, core_len)
            .map_err(|e| format!("core mmap failed: {e}"))?;
        let delta = if delta_fd >= 0 && delta_len > 0 {
            Some(
                MappedAsset::from_fd(delta_fd, delta_offset, delta_len)
                    .map_err(|e| format!("delta mmap failed: {e}"))?,
            )
        } else {
            None
        };
        let bigram = if bigram_fd >= 0 && bigram_len > 0 {
            Some(
                MappedAsset::from_fd(bigram_fd, bigram_offset, bigram_len)
                    .map_err(|e| format!("bigram mmap failed: {e}"))?,
            )
        } else {
            None
        };
        Self::new(core, delta, bigram)
    }

    fn dict(&self) -> Option<CombinedDict<'_>> {
        let core = Flc2Trie::parse(self.core.as_slice()).ok()?;
        let delta = self
            .delta
            .as_ref()
            .and_then(|d| Flc2Trie::parse(d.as_slice()).ok());
        Some(CombinedDict::new(core, delta))
    }

    fn bigram_table(&self) -> Option<Flb2Table<'_>> {
        self.bigram
            .as_ref()
            .and_then(|b| Flb2Table::parse(b.as_slice()).ok())
    }

    pub fn set_key_layout(&self, layout: KeyLayout) {
        if let Ok(mut guard) = self.layout.write() {
            *guard = Arc::new(layout);
        }
    }

    pub fn set_privacy_mode(&self, mode: PrivacyMode) {
        let prev = PrivacyMode::from_u8(self.privacy_mode.swap(mode as u8, Ordering::AcqRel));
        if prev == PrivacyMode::Incognito || mode == PrivacyMode::SensitivePassword {
            if let Ok(mut guard) = self.bloom.write() {
                guard.clear_revert_ring();
            }
        }
    }

    fn effective_privacy(&self, requested: PrivacyMode) -> PrivacyMode {
        let global = PrivacyMode::from_u8(self.privacy_mode.load(Ordering::Acquire));
        match (global, requested) {
            (PrivacyMode::SensitivePassword, _) | (_, PrivacyMode::SensitivePassword) => {
                PrivacyMode::SensitivePassword
            }
            (PrivacyMode::Incognito, _) | (_, PrivacyMode::Incognito) => PrivacyMode::Incognito,
            _ => PrivacyMode::Normal,
        }
    }

    pub fn clear_bloom(&self) {
        if let Ok(mut guard) = self.bloom.write() {
            guard.clear_all();
        }
    }

    pub fn hydrate_bloom(&self, wire: &str) {
        if wire.is_empty() {
            return;
        }
        if let Ok(mut guard) = self.bloom.write() {
            guard.hydrate_wire(wire);
        }
    }

    pub fn update_threshold(&self, offset: f32) {
        if let Ok(mut guard) = self.bloom.write() {
            guard.set_adaptive_threshold_offset(offset);
        }
    }

    pub fn record_commit(
        &self,
        word: &str,
        prev_word: Option<&str>,
        two_words_back: Option<&str>,
        increment: u32,
        now_ms: i64,
        privacy_mode: PrivacyMode,
    ) {
        let privacy = self.effective_privacy(privacy_mode);
        if !privacy.allows_bloom_write() {
            return;
        }
        if let Ok(mut guard) = self.bloom.write() {
            guard.record_commit(word, prev_word, two_words_back, increment, now_ms, privacy);
        }
    }

    pub fn record_override_or_revert(
        &self,
        typed_word: &str,
        rejected_correction: &str,
        prev_word: Option<&str>,
        two_words_back: Option<&str>,
        now_ms: i64,
        privacy_mode: PrivacyMode,
    ) {
        let privacy = self.effective_privacy(privacy_mode);
        if !privacy.allows_bloom_write() {
            return;
        }
        if let Ok(mut guard) = self.bloom.write() {
            guard.record_override_or_revert(
                typed_word,
                rejected_correction,
                prev_word,
                two_words_back,
                now_ms,
                privacy,
            );
        }
    }

    pub fn record_spatial_sample(
        &self,
        layout_id_hash: u64,
        ch: u16,
        dx: f32,
        dy: f32,
        is_glide: bool,
        privacy_mode: PrivacyMode,
    ) {
        let privacy = self.effective_privacy(privacy_mode);
        if !privacy.allows_bloom_write() {
            return;
        }
        if let Ok(mut guard) = self.bloom.write() {
            guard.record_spatial_sample(layout_id_hash, ch, dx, dy, is_glide, privacy);
        }
    }

    #[cfg(test)]
    pub(crate) fn bloom_counts(&self) -> (usize, usize, usize, usize, usize, usize) {
        let g = self.bloom.read().expect("bloom lock poisoned");
        (
            g.unigram_count(),
            g.bigram_count(),
            g.trigram_count(),
            g.rejection_count(),
            g.revert_ring_len(),
            g.spatial.len(),
        )
    }

    /// Decodes a tap sequence using weighted Damerau-Levenshtein over `FLC2`,
    /// apostrophe-less contraction expansion, 2-word split inference, and `BloomOverlay`.
    #[allow(clippy::too_many_arguments)]
    pub fn decode_tap(
        &self,
        typed_text: &str,
        prev_word: Option<&str>,
        two_words_back: Option<&str>,
        _tap_samples: &[TapSample],
        options: DecodeOptions,
    ) -> DecodeResponse {
        let privacy = self.effective_privacy(options.privacy_mode);
        if !privacy.allows_bloom_read() {
            return DecodeResponse::privacy_blocked();
        }
        let max_cands = options.max_candidates.clamp(1, 16);
        let typed_trimmed = typed_text.trim();
        if typed_trimmed.is_empty() {
            return DecodeResponse::empty();
        }
        let typed_lower = typed_trimmed.to_lowercase();
        let prev_l = prev_word
            .map(|s| s.trim().to_lowercase())
            .filter(|s| !s.is_empty());
        let two_l = two_words_back
            .map(|s| s.trim().to_lowercase())
            .filter(|s| !s.is_empty());

        let Some(dict) = self.dict() else {
            return DecodeResponse::empty();
        };
        let flb2 = self.bigram_table();
        let layout = self
            .layout
            .read()
            .map(|g| Arc::clone(&*g))
            .unwrap_or_else(|_| Arc::new(KeyLayout::default_qwerty()));
        let bloom = match self.bloom.read() {
            Ok(g) => g,
            Err(_) => return DecodeResponse::empty(),
        };

        let exact_dict = dict.lookup(&typed_lower);
        let is_in_dict = exact_dict.is_some();
        let is_tier1_exact = exact_dict.is_some_and(|(_, f)| (f & FLAG_TIER1) != 0);
        let is_shielded = bloom.is_shielded_unigram(&typed_lower);
        let threshold_offset = bloom.adaptive_threshold_offset();

        let mut scored: HashMap<String, DecodeCandidate> = HashMap::with_capacity(24);

        // 1. Standalone "i" -> "I" promotion.
        if typed_lower == "i" {
            let mut flags = candidate_flags::IS_AUTO_CAPITALIZED;
            let mut score = 0.96_f32;
            if bloom.is_rejected(&typed_lower, "i", options.now_ms) {
                flags |= candidate_flags::IS_REJECTED_VETOED;
                score -= bloom.tap_rejection_penalty(&typed_lower, "i", options.now_ms);
            }
            scored.insert(
                "I".to_string(),
                DecodeCandidate {
                    text: "I".to_string(),
                    score,
                    confidence_margin: 0.0,
                    source: CandidateSource::Contraction,
                    flags,
                    edit_cost: 0.0,
                },
            );
            return finalize_response(scored, max_cands);
        }

        // 2. Context-aware bare contraction expansion ("ill" -> "I'll", "cant" -> "can't", etc.).
        let contraction_target = lookup_contraction_expansion(&typed_lower, prev_l.as_deref());
        let mut contraction_applied = false;
        if let Some(target_lower) = contraction_target {
            if dict.has_word(target_lower) && !is_shielded {
                let display = apply_casing(target_lower, options.starts_clause || options.cap_sentence, typed_trimmed);
                let mut flags = candidate_flags::IS_KEYPRESS_CORRECTED;
                let mut score = 0.94_f32
                    + flb2_context_bonus(flb2, prev_l.as_deref(), target_lower)
                    + bloom.bigram_boost(prev_l.as_deref(), target_lower)
                    + bloom.trigram_boost(two_l.as_deref(), prev_l.as_deref(), target_lower);
                if bloom.is_rejected(&typed_lower, target_lower, options.now_ms) {
                    flags |= candidate_flags::IS_REJECTED_VETOED;
                    score -= bloom.tap_rejection_penalty(&typed_lower, target_lower, options.now_ms);
                } else {
                    contraction_applied = true;
                }
                scored.insert(
                    display.clone(),
                    DecodeCandidate {
                        text: display,
                        score: score.clamp(0.0, 1.5),
                        confidence_margin: 0.0,
                        source: CandidateSource::Contraction,
                        flags,
                        edit_cost: 0.12,
                    },
                );
            }
        }

        // 3. Exact match (Tier 1, Tier 2 shield, or shielded personal unigram).
        if is_in_dict || is_shielded {
            let exact_freq = exact_dict.map_or(140, |(fr, _)| fr);
            let mut flags = candidate_flags::IS_VERBATIM;
            let mut score = if is_shielded {
                0.98
            } else if is_tier1_exact {
                0.86 + (exact_freq as f32 / 255.0) * 0.14
            } else {
                // Tier 2 recognition shield: protects valid rare words from false autocorrect.
                0.84 + (exact_freq as f32 / 255.0) * 0.08
            };
            score += flb2_context_bonus(flb2, prev_l.as_deref(), &typed_lower) * 0.4
                + bloom.personal_unigram_boost(&typed_lower)
                + bloom.bigram_boost(prev_l.as_deref(), &typed_lower) * 0.6
                + bloom.trigram_boost(two_l.as_deref(), prev_l.as_deref(), &typed_lower) * 0.6;
            if contraction_applied {
                // Bare contraction like "ill" (outside "feel ill") yields to "I'll".
                score = 0.56;
            } else {
                flags |= candidate_flags::IS_EXACT_MATCH_PROMOTED;
            }
            let display = apply_casing(&typed_lower, options.starts_clause || options.cap_sentence, typed_trimmed);
            scored.insert(
                display.clone(),
                DecodeCandidate {
                    text: display,
                    score: score.clamp(0.0, 1.5),
                    confidence_margin: 0.0,
                    source: if is_shielded {
                        CandidateSource::Personal
                    } else {
                        CandidateSource::Verbatim
                    },
                    flags,
                    edit_cost: 0.0,
                },
            );
        } else {
            // Preserve verbatim as a fallback option when not in dictionary.
            let display = apply_casing(&typed_lower, options.starts_clause || options.cap_sentence, typed_trimmed);
            scored.insert(
                display.clone(),
                DecodeCandidate {
                    text: display,
                    score: 0.20,
                    confidence_margin: 0.0,
                    source: CandidateSource::Verbatim,
                    flags: candidate_flags::IS_VERBATIM,
                    edit_cost: 0.0,
                },
            );
        }

        // 4. Fast path vs edit-distance search:
        //    - Valid Tier 1 exact words skip expensive trie edit DFS (just offer fast prefix completions).
        //    - Tier 2 words are shielded except for the short-word 1-edit guard against freq>=210 Tier 1
        //      words (e.g. "nad" -> "and") or ultra-low-freq split artifacts (e.g. "thankyou" -> "thank you").
        let exact_freq = exact_dict.map_or(0, |(fr, _)| fr);
        let tier2_short_guard = !is_tier1_exact
            && is_in_dict
            && !contraction_applied
            && typed_lower.len() <= 4
            && exact_freq <= 10;
        let tier2_split_guard = !is_tier1_exact
            && is_in_dict
            && !contraction_applied
            && typed_lower.len() >= 6
            && exact_freq <= 2;

        if is_tier1_exact && !contraction_applied && !is_shielded && max_cands > 1 {
            // Cheap prefix completions fill slots 2..max_cands without slowing down tap decode.
            let mut pref_hits = Vec::with_capacity(max_cands * 2);
            if let Some(delta) = dict.delta {
                delta.collect_prefix(&typed_lower, max_cands, true, 6, &mut pref_hits);
            }
            dict.core
                .collect_prefix(&typed_lower, max_cands, true, 6, &mut pref_hits);
            for (word, freq, _) in pref_hits {
                if !dict.is_tier1(&word) {
                    continue;
                }
                let display = apply_casing(&word, options.starts_clause || options.cap_sentence, typed_trimmed);
                let s = (0.45 + (freq as f32 / 255.0) * 0.25).min(0.72);
                scored.entry(display.clone()).or_insert(DecodeCandidate {
                    text: display,
                    score: s,
                    confidence_margin: 0.0,
                    source: CandidateSource::BaseTrie,
                    flags: 0,
                    edit_cost: 0.0,
                });
            }
        }

        let need_edits = !is_shielded
            && !contraction_applied
            && (!is_in_dict || tier2_short_guard || tier2_split_guard);
        if need_edits && options.auto_correct_enabled && typed_lower.chars().count() <= MAX_EDIT_WORD_LEN {
            if !is_in_dict || tier2_short_guard {
                let typed_u16: Vec<u16> = typed_lower.encode_utf16().collect();
                let max_cost = if tier2_short_guard {
                    0.50
                } else if typed_u16.len() <= 4 {
                    1.45
                } else {
                    1.95
                };
                let prune_bonus = if tier2_short_guard { 0.45 } else { 0.0 };
                let mut hits: Vec<(String, f32, u8)> = Vec::with_capacity(48);
                let mut seen_edit: HashMap<String, f32> = HashMap::new();

                if let Some(delta) = dict.delta {
                    edit_search_trie(&delta, &typed_u16, max_cost, prune_bonus, &layout, true, &mut hits);
                }
                edit_search_trie(&dict.core, &typed_u16, max_cost, prune_bonus, &layout, true, &mut hits);

                for (word, cost, _raw_freq) in hits {
                    if word == typed_lower {
                        continue;
                    }
                    // Verify effective Tier 1 status and frequency after delta overrides/suppression.
                    let Some((eff_freq, eff_flags)) = dict.lookup(&word) else {
                        continue;
                    };
                    if (eff_flags & FLAG_TIER1) == 0 {
                        continue;
                    }
                    if tier2_short_guard && eff_freq < 210 {
                        continue;
                    }
                    let freq = eff_freq;
                    let prev_best = seen_edit.get(&word).copied().unwrap_or(f32::MAX);
                    if cost >= prev_best {
                        continue;
                    }
                    seen_edit.insert(word.clone(), cost);

                    let freq_score = freq as f32 / 255.0;
                    let edit_penalty = cost * 0.28;
                    let ctx_bonus = flb2_context_bonus(flb2, prev_l.as_deref(), &word)
                        + bloom.bigram_boost(prev_l.as_deref(), &word)
                        + bloom.trigram_boost(two_l.as_deref(), prev_l.as_deref(), &word);
                    let personal_bonus = bloom.personal_unigram_boost(&word);
                    let mut score = (0.58 + 0.34 * freq_score - edit_penalty + ctx_bonus
                        + personal_bonus
                        - threshold_offset * 0.5)
                        .clamp(0.0, 1.5);
                    if tier2_short_guard && eff_freq >= 210 && cost <= 0.50 {
                        // Short-word 1-edit guard: promote ultra-high-frequency Tier 1 word (e.g. "nad"->"and").
                        score = score.max(0.95);
                    } else if is_in_dict {
                        score = score.min(0.72);
                    }

                    let mut flags = candidate_flags::IS_KEYPRESS_CORRECTED;
                    if bloom.is_rejected(&typed_lower, &word, options.now_ms) {
                        flags |= candidate_flags::IS_REJECTED_VETOED;
                        score = (score - bloom.tap_rejection_penalty(&typed_lower, &word, options.now_ms))
                            .max(0.0);
                    }

                    let display = apply_casing(&word, options.starts_clause || options.cap_sentence, typed_trimmed);
                    let entry = scored.get(&display);
                    if entry.is_none_or(|e| score > e.score) {
                        scored.insert(
                            display.clone(),
                            DecodeCandidate {
                                text: display,
                                score,
                                confidence_margin: 0.0,
                                source: CandidateSource::BaseTrie,
                                flags,
                                edit_cost: cost,
                            },
                        );
                    }
                }
            }

            // 5. Also consider shielded personal unigrams within edit distance.
            if !is_in_dict {
                let typed_u16: Vec<u16> = typed_lower.encode_utf16().collect();
                let max_cost = if typed_u16.len() <= 4 { 1.45 } else { 1.95 };
                for (word, uni) in bloom.shielded_unigrams() {
                    if !uni.shielded || word == typed_lower {
                        continue;
                    }
                    let word_u16: Vec<u16> = word.encode_utf16().collect();
                    let cost = damerau_levenshtein_spatial(&typed_u16, &word_u16, &layout);
                    if cost > max_cost {
                        continue;
                    }
                    let mut score =
                        (0.68 - cost * 0.26 + bloom.personal_unigram_boost(word)).clamp(0.0, 1.5);
                    let mut flags = candidate_flags::IS_KEYPRESS_CORRECTED;
                    if bloom.is_rejected(&typed_lower, word, options.now_ms) {
                        flags |= candidate_flags::IS_REJECTED_VETOED;
                        score = (score - bloom.tap_rejection_penalty(&typed_lower, word, options.now_ms))
                            .max(0.0);
                    }
                    let display = apply_casing(word, options.starts_clause || options.cap_sentence, typed_trimmed);
                    if scored.get(&display).is_none_or(|e| score > e.score) {
                        scored.insert(
                            display.clone(),
                            DecodeCandidate {
                                text: display,
                                score,
                                confidence_margin: 0.0,
                                source: CandidateSource::Personal,
                                flags,
                                edit_cost: cost,
                            },
                        );
                    }
                }
            }

            // 6. Two-word split inference ("alot" -> "a lot", "thankyou" -> "thank you").
            if (!is_in_dict || tier2_split_guard) && typed_lower.len() >= 4 && typed_lower.is_ascii() {
                if let Some((split_text, split_score)) =
                    find_best_split(&typed_lower, &dict, flb2, prev_l.as_deref(), tier2_split_guard)
                {
                    let display = apply_casing(&split_text, options.starts_clause || options.cap_sentence, typed_trimmed);
                    let mut flags = candidate_flags::IS_SPACE_INFERRED;
                    let mut s = if tier2_split_guard { split_score.max(0.95) } else { split_score };
                    if bloom.is_rejected(&typed_lower, &split_text, options.now_ms) {
                        flags |= candidate_flags::IS_REJECTED_VETOED;
                        s = (s - bloom.tap_rejection_penalty(&typed_lower, &split_text, options.now_ms))
                            .max(0.0);
                    }
                    scored.insert(
                        display.clone(),
                        DecodeCandidate {
                            text: display,
                            score: s,
                            confidence_margin: 0.0,
                            source: CandidateSource::Split,
                            flags,
                            edit_cost: 0.35,
                        },
                    );
                }
            }
        }

        finalize_response(scored, max_cands)
    }

    /// Primitive-array glide beam decoder (zero per-edge `String` allocation).
    pub fn decode_glide(
        &self,
        samples: &[GlideSample],
        prev_word: Option<&str>,
        two_words_back: Option<&str>,
        options: DecodeOptions,
    ) -> DecodeResponse {
        let privacy = self.effective_privacy(options.privacy_mode);
        if !privacy.allows_bloom_read() {
            return DecodeResponse::privacy_blocked();
        }
        if samples.len() < 2 {
            return DecodeResponse::empty();
        }
        let max_cands = options.max_candidates.clamp(1, 16);
        let prev_l = prev_word
            .map(|s| s.trim().to_lowercase())
            .filter(|s| !s.is_empty());
        let two_l = two_words_back
            .map(|s| s.trim().to_lowercase())
            .filter(|s| !s.is_empty());

        let Some(dict) = self.dict() else {
            return DecodeResponse::empty();
        };
        let flb2 = self.bigram_table();
        let layout = self
            .layout
            .read()
            .map(|g| Arc::clone(&*g))
            .unwrap_or_else(|_| Arc::new(KeyLayout::default_qwerty()));
        let bloom = match self.bloom.read() {
            Ok(g) => g,
            Err(_) => return DecodeResponse::empty(),
        };

        // Arc-length resample preserving endpoints and sharp turns.
        let (traj, path_len) = resample_trajectory(samples, GLIDE_RESAMPLE_POINTS);
        if traj.len() < 2 || path_len < 0.25 {
            return DecodeResponse::empty();
        }

        // Precompute adaptive key positions + flat distance table `[26 * n]` for ASCII a..z.
        let n = traj.len();
        let mut key_pos = [(0.0_f32, 0.0_f32); 26];
        let mut key_present = [false; 26];
        let mut dist_table = vec![10.0_f32; 26 * n];
        for i in 0..26u8 {
            let ch = (b'a' + i) as u16;
            if let Some((kx, ky)) = layout.pos(ch) {
                let (ox, oy) = bloom.spatial.glide_offset(layout.layout_id_hash, ch);
                let ax = kx + ox;
                let ay = ky + oy;
                key_pos[i as usize] = (ax, ay);
                key_present[i as usize] = true;
                let base = (i as usize) * n;
                for (t, &(tx, ty)) in traj.iter().enumerate() {
                    let dx = ax - tx;
                    let dy = ay - ty;
                    dist_table[base + t] = (dx * dx + dy * dy).sqrt();
                }
            }
        }

        // Compute turn-angle indicator (0 = straight, 1 = sharp reversal) at each interior sample.
        let mut turn = vec![0.0_f32; n];
        for t in 1..n - 1 {
            let (ax, ay) = (traj[t].0 - traj[t - 1].0, traj[t].1 - traj[t - 1].1);
            let (bx, by) = (traj[t + 1].0 - traj[t].0, traj[t + 1].1 - traj[t].1);
            let la = (ax * ax + ay * ay).sqrt();
            let lb = (bx * bx + by * by).sqrt();
            if la > 1e-4 && lb > 1e-4 {
                let cos = ((ax * bx + ay * by) / (la * lb)).clamp(-1.0, 1.0);
                turn[t] = (1.0 - cos) * 0.5;
            }
        }

        // Candidate start and end keys (nearest to endpoints).
        let start_keys = layout.nearest_keys(traj[0].0, traj[0].1, 1.6, 5);
        let end_keys = layout.nearest_keys(traj[n - 1].0, traj[n - 1].1, 1.6, 5);
        if start_keys.is_empty() || end_keys.is_empty() {
            return DecodeResponse::empty();
        }
        let mut is_end_key = [false; 26];
        for &(ch, _) in &end_keys {
            if (b'a' as u16..=b'z' as u16).contains(&ch) {
                is_end_key[(ch - b'a' as u16) as usize] = true;
            }
        }

        // Run zero-allocation primitive-array beam search over core (and delta if present).
        let mut raw_words: HashMap<String, (f32, u8)> = HashMap::with_capacity(64);
        run_glide_beam(
            &dict.core,
            &traj,
            &dist_table,
            &turn,
            &start_keys,
            &is_end_key,
            path_len,
            &mut raw_words,
        );
        if let Some(delta) = dict.delta {
            run_glide_beam(
                &delta,
                &traj,
                &dist_table,
                &turn,
                &start_keys,
                &is_end_key,
                path_len,
                &mut raw_words,
            );
        }

        // Also allow short-glide direct 2-letter dictionary hits between start_keys & end_keys
        // (covers wide horizontal pairs like "to" or "of" up to ~7 key widths).
        if path_len <= 7.0 {
            for &(sc, sd) in &start_keys {
                for &(ec, ed) in &end_keys {
                    if sc == ec || !(b'a' as u16..=b'z' as u16).contains(&sc) || !(b'a' as u16..=b'z' as u16).contains(&ec) {
                        continue;
                    }
                    let mut buf = [0u8; 2];
                    buf[0] = sc as u8;
                    buf[1] = ec as u8;
                    if let Ok(word) = std::str::from_utf8(&buf) {
                        if let Some((freq, flags)) = dict.lookup(word) {
                            if (flags & FLAG_TIER1) != 0 {
                                let est = sd + ed;
                                raw_words
                                    .entry(word.to_string())
                                    .and_modify(|e| {
                                        if est < e.0 {
                                            *e = (est, freq);
                                        }
                                    })
                                    .or_insert((est, freq));
                            }
                        }
                    }
                }
            }
        }

        // Filter to effective Tier 1 words and re-score with exact polyline shape alignment.
        let mut survivors: Vec<(String, f32, u8)> = raw_words
            .into_iter()
            .filter_map(|(w, (beam_cost, _))| {
                let (freq, flags) = dict.lookup(&w)?;
                if (flags & FLAG_TIER1) == 0 {
                    return None;
                }
                Some((w, beam_cost, freq))
            })
            .collect();
        survivors.sort_by(|a, b| a.1.total_cmp(&b.1));
        survivors.truncate(GLIDE_MAX_RESCORE);

        let mut rescored: HashMap<String, DecodeCandidate> = HashMap::with_capacity(survivors.len());
        let cap = options.starts_clause || options.cap_sentence;
        for (word, _beam_cost, freq) in survivors {
            let cost = glide_shape_cost(
                &word,
                &traj,
                &key_pos,
                &key_present,
                path_len,
                freq,
                flb2,
                &bloom,
                prev_l.as_deref(),
                two_l.as_deref(),
            );
            let score = (1.0 / (1.0 + cost.max(0.0) * 0.22)).clamp(0.0, 1.0);
            // Glide-level rejection requires a dedicated gesture/target key contract (follow-up).
            let flags = candidate_flags::IS_KEYPRESS_CORRECTED;
            let display = apply_casing(&word, cap, "");
            rescored.insert(
                display.clone(),
                DecodeCandidate {
                    text: display,
                    score,
                    confidence_margin: 0.0,
                    source: CandidateSource::BaseTrie,
                    flags,
                    edit_cost: cost,
                },
            );
        }

        finalize_response(rescored, max_cands)
    }

    /// Returns prefix completions (when `prefix` is non-empty) or next-word predictions
    /// (when `prefix` is empty), merging `FLB2` and `BloomOverlay`.
    pub fn decode_completions(
        &self,
        prefix: &str,
        prev_word: Option<&str>,
        two_words_back: Option<&str>,
        options: DecodeOptions,
    ) -> DecodeResponse {
        let privacy = self.effective_privacy(options.privacy_mode);
        if !privacy.allows_bloom_read() {
            return DecodeResponse::privacy_blocked();
        }
        let max_cands = options.max_candidates.clamp(1, 16);
        let prefix_l = prefix.trim().to_lowercase();
        let prev_l = prev_word
            .map(|s| s.trim().to_lowercase())
            .filter(|s| !s.is_empty());
        let two_l = two_words_back
            .map(|s| s.trim().to_lowercase())
            .filter(|s| !s.is_empty());

        let Some(dict) = self.dict() else {
            return DecodeResponse::empty();
        };
        let flb2 = self.bigram_table();
        let bloom = match self.bloom.read() {
            Ok(g) => g,
            Err(_) => return DecodeResponse::empty(),
        };

        let mut scored: HashMap<String, DecodeCandidate> = HashMap::new();

        if prefix_l.is_empty() {
            // Next-word predictions from Bloom trigrams/bigrams + FLB2 bigrams.
            if let Some(prev) = prev_l.as_deref() {
                for (word, boost) in bloom.next_word_predictions(prev, two_l.as_deref(), max_cands * 2) {
                    let display = apply_casing(&word, options.cap_sentence, "");
                    scored.insert(
                        display.clone(),
                        DecodeCandidate {
                            text: display,
                            score: (boost + 0.10).clamp(0.0, 1.5),
                            confidence_margin: 0.0,
                            source: CandidateSource::Personal,
                            flags: 0,
                            edit_cost: 0.0,
                        },
                    );
                }
                if let Some(table) = flb2 {
                    let iter = table.followers(prev).or_else(|| {
                        if prev.contains('\'') {
                            let stripped: String = prev.chars().filter(|&c| c != '\'').collect();
                            table.followers(&stripped)
                        } else {
                            None
                        }
                    });
                    if let Some(iter) = iter {
                        for (word, wt) in iter {
                            let s = 0.30 + (wt as f32 / 255.0) * 0.60;
                            let display = apply_casing(word, options.cap_sentence, "");
                            scored
                                .entry(display.clone())
                                .and_modify(|e| {
                                    e.score = (e.score + s * 0.5).clamp(0.0, 1.5);
                                })
                                .or_insert(DecodeCandidate {
                                    text: display,
                                    score: s,
                                    confidence_margin: 0.0,
                                    source: CandidateSource::BaseTrie,
                                    flags: 0,
                                    edit_cost: 0.0,
                                });
                        }
                    }
                }
            }
            return finalize_response(scored, max_cands);
        }

        // Prefix completions from Bloom personal unigrams, delta, and core tries.
        for (word, s) in bloom.prefix_unigrams(&prefix_l, max_cands * 2) {
            let bonus = flb2_context_bonus(flb2, prev_l.as_deref(), &word)
                + bloom.bigram_boost(prev_l.as_deref(), &word)
                + bloom.trigram_boost(two_l.as_deref(), prev_l.as_deref(), &word);
            let display = apply_casing(&word, options.cap_sentence, prefix);
            scored.insert(
                display.clone(),
                DecodeCandidate {
                    text: display,
                    score: (s + bonus).clamp(0.0, 1.5),
                    confidence_margin: 0.0,
                    source: CandidateSource::Personal,
                    flags: 0,
                    edit_cost: 0.0,
                },
            );
        }

        let mut trie_hits = Vec::with_capacity(max_cands * 4);
        if let Some(delta) = dict.delta {
            delta.collect_prefix(&prefix_l, max_cands * 3, true, 12, &mut trie_hits);
        }
        dict.core
            .collect_prefix(&prefix_l, max_cands * 3, true, 12, &mut trie_hits);

        for (word, _raw_freq, _) in trie_hits {
            let Some((eff_freq, eff_flags)) = dict.lookup(&word) else {
                continue;
            };
            if (eff_flags & FLAG_TIER1) == 0 {
                continue;
            }
            let freq = eff_freq;
            let bonus = flb2_context_bonus(flb2, prev_l.as_deref(), &word)
                + bloom.bigram_boost(prev_l.as_deref(), &word)
                + bloom.trigram_boost(two_l.as_deref(), prev_l.as_deref(), &word);
            let mut s = (0.30 + (freq as f32 / 255.0) * 0.58 + bonus).clamp(0.0, 1.5);
            let mut flags = 0u8;
            if bloom.is_rejected(&prefix_l, &word, options.now_ms) {
                flags |= candidate_flags::IS_REJECTED_VETOED;
                s = (s - bloom.tap_rejection_penalty(&prefix_l, &word, options.now_ms)).max(0.0);
            }
            let display = apply_casing(&word, options.cap_sentence, prefix);
            scored
                .entry(display.clone())
                .and_modify(|e| {
                    if s > e.score {
                        e.score = s;
                    }
                })
                .or_insert(DecodeCandidate {
                    text: display,
                    score: s,
                    confidence_margin: 0.0,
                    source: CandidateSource::BaseTrie,
                    flags,
                    edit_cost: 0.0,
                });
        }

        finalize_response(scored, max_cands)
    }
}

fn finalize_response(
    map: HashMap<String, DecodeCandidate>,
    max_candidates: usize,
) -> DecodeResponse {
    let mut list: Vec<DecodeCandidate> = map.into_values().collect();
    list.sort_by(|a, b| {
        b.score
            .total_cmp(&a.score)
            .then_with(|| a.edit_cost.total_cmp(&b.edit_cost))
            .then_with(|| a.text.cmp(&b.text))
    });
    for i in 0..list.len() {
        let margin = if i + 1 < list.len() {
            (list[i].score - list[i + 1].score).max(0.0)
        } else {
            list[i].score.max(0.0)
        };
        list[i].confidence_margin = if margin.is_finite() { margin } else { 0.0 };
    }
    list.truncate(max_candidates);
    DecodeResponse {
        candidates: list,
        privacy_short_circuited: false,
    }
}

fn flb2_context_bonus(table: Option<Flb2Table<'_>>, prev: Option<&str>, word: &str) -> f32 {
    let (Some(tbl), Some(p)) = (table, prev) else {
        return 0.0;
    };
    let mut wt = tbl.follower_weight(p, word);
    if wt == 0 && p.contains('\'') {
        let stripped: String = p.chars().filter(|&c| c != '\'').collect();
        wt = tbl.follower_weight(&stripped, word);
    }
    if wt == 0 {
        0.0
    } else {
        (wt as f32 / 255.0) * 0.22
    }
}

fn apply_casing(word_lower: &str, capitalize: bool, typed_ref: &str) -> String {
    if word_lower == "i" {
        return "I".to_string();
    }
    if let Some(rest) = word_lower.strip_prefix("i'") {
        return format!("I'{rest}");
    }
    let want_cap = capitalize
        || typed_ref
            .chars()
            .next()
            .is_some_and(|c| c.is_ascii_uppercase());
    if !want_cap {
        return word_lower.to_string();
    }
    let mut chars = word_lower.chars();
    match chars.next() {
        Some(first) => {
            let mut out = String::with_capacity(word_lower.len());
            out.extend(first.to_uppercase());
            out.push_str(chars.as_str());
            out
        }
        None => String::new(),
    }
}

fn is_ill_adjective_context(prev: Option<&str>) -> bool {
    matches!(
        prev,
        Some(
            "feel"
                | "felt"
                | "feels"
                | "feeling"
                | "am"
                | "was"
                | "is"
                | "are"
                | "been"
                | "be"
                | "look"
                | "looks"
                | "looked"
                | "very"
                | "too"
                | "so"
                | "quite"
                | "got"
                | "getting"
                | "become"
                | "became"
                | "grow"
                | "grew"
                | "fall"
                | "fell"
                | "fallen"
                | "mentally"
                | "physically"
                | "terminally"
                | "chronically"
                | "severely"
                | "critically"
        )
    )
}

fn lookup_contraction_expansion(typed_lower: &str, prev_word: Option<&str>) -> Option<&'static str> {
    if typed_lower == "ill" {
        return if is_ill_adjective_context(prev_word) {
            None
        } else {
            Some("i'll")
        };
    }
    match typed_lower {
        "cant" => Some("can't"),
        "wont" => Some("won't"),
        "dont" => Some("don't"),
        "itll" => Some("it'll"),
        "im" => Some("i'm"),
        "didnt" => Some("didn't"),
        "doesnt" => Some("doesn't"),
        "isnt" => Some("isn't"),
        "arent" => Some("aren't"),
        "wasnt" => Some("wasn't"),
        "werent" => Some("weren't"),
        "hasnt" => Some("hasn't"),
        "havent" => Some("haven't"),
        "hadnt" => Some("hadn't"),
        "shouldnt" => Some("shouldn't"),
        "wouldnt" => Some("wouldn't"),
        "couldnt" => Some("couldn't"),
        "mightnt" => Some("mightn't"),
        "mustnt" => Some("mustn't"),
        "neednt" => Some("needn't"),
        "youre" => Some("you're"),
        "theyre" => Some("they're"),
        "youll" => Some("you'll"),
        "theyll" => Some("they'll"),
        "thatll" => Some("that'll"),
        "therell" => Some("there'll"),
        "wholl" => Some("who'll"),
        "ive" => Some("i've"),
        "youve" => Some("you've"),
        "weve" => Some("we've"),
        "theyve" => Some("they've"),
        "couldve" => Some("could've"),
        "shouldve" => Some("should've"),
        "wouldve" => Some("would've"),
        "mustve" => Some("must've"),
        "youd" => Some("you'd"),
        "theyd" => Some("they'd"),
        "thatd" => Some("that'd"),
        "thered" => Some("there'd"),
        "whod" => Some("who'd"),
        "hes" => Some("he's"),
        "shes" => Some("she's"),
        "thats" => Some("that's"),
        "theres" => Some("there's"),
        "heres" => Some("here's"),
        "whats" => Some("what's"),
        "whos" => Some("who's"),
        "lets" => Some("let's"),
        "wheres" => Some("where's"),
        "whens" => Some("when's"),
        "hows" => Some("how's"),
        "whys" => Some("why's"),
        "aint" => Some("ain't"),
        "yall" => Some("y'all"),
        "oclock" => Some("o'clock"),
        _ => None,
    }
}

const NEIGHBOR_RADIUS_SQ: f32 =
    KeyLayout::DEFAULT_NEIGHBOR_RADIUS * KeyLayout::DEFAULT_NEIGHBOR_RADIUS;

#[inline]
fn substitution_cost(typed_ch: u16, cand_ch: u16, layout: &KeyLayout) -> f32 {
    if typed_ch == cand_ch {
        return 0.0;
    }
    if let Some(d2) = layout.dist_sq(typed_ch, cand_ch) {
        if d2 <= NEIGHBOR_RADIUS_SQ {
            return 0.32 + 0.14 * d2.sqrt();
        }
    }
    1.05
}

fn damerau_levenshtein_spatial(a: &[u16], b: &[u16], layout: &KeyLayout) -> f32 {
    let m = a.len();
    let n = b.len();
    if m > MAX_EDIT_WORD_LEN || n > MAX_EDIT_WORD_LEN {
        return 99.0;
    }
    let mut prev2 = [0.0_f32; MAX_EDIT_WORD_LEN + 1];
    let mut prev = [0.0_f32; MAX_EDIT_WORD_LEN + 1];
    let mut curr = [0.0_f32; MAX_EDIT_WORD_LEN + 1];
    for j in 0..=n {
        prev[j] = j as f32 * 0.90;
    }
    for i in 1..=m {
        curr[0] = i as f32 * 0.90;
        for j in 1..=n {
            let sub = prev[j - 1] + substitution_cost(a[i - 1], b[j - 1], layout);
            let del = prev[j] + 0.90;
            let ins = curr[j - 1] + 0.90;
            let mut best = sub.min(del).min(ins);
            if i >= 2 && j >= 2 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1] {
                best = best.min(prev2[j - 2] + 0.45);
            }
            curr[j] = best;
        }
        prev2 = prev;
        prev = curr;
    }
    prev[n]
}

/// Bounded recursive weighted Damerau-Levenshtein DFS over an `"FLC2"` trie.
/// Reuses a single `Vec<u16>` path buffer and a flat scratch DP table (stride `m + 1`).
fn edit_search_trie(
    trie: &Flc2Trie<'_>,
    typed: &[u16],
    max_cost: f32,
    prune_bonus: f32,
    layout: &KeyLayout,
    tier1_only: bool,
    out: &mut Vec<(String, f32, u8)>,
) {
    let m = typed.len();
    if m == 0 || m > MAX_EDIT_WORD_LEN {
        return;
    }
    let stride = m + 1;
    let max_depth = (m + 2).min(MAX_EDIT_WORD_LEN);
    let mut dp_buf = vec![0.0_f32; (max_depth + 1) * stride];
    for (j, slot) in dp_buf.iter_mut().enumerate().take(m + 1) {
        *slot = j as f32 * 0.90;
    }
    // Precompute per-typed-position ASCII substitution costs once per call (avoids per-cell dist_sq).
    let mut typed_sub = vec![[1.05_f32; 26]; m];
    for (j, &tc) in typed.iter().enumerate() {
        for cand_i in 0..26u8 {
            typed_sub[j][cand_i as usize] = substitution_cost(tc, (b'a' + cand_i) as u16, layout);
        }
    }
    let mut path_buf: Vec<u16> = Vec::with_capacity(max_depth);
    let mut visited = 0usize;
    let max_visited = 12_000usize;

    #[allow(clippy::too_many_arguments)]
    fn dfs(
        trie: &Flc2Trie<'_>,
        node_off: u32,
        typed: &[u16],
        typed_sub: &[[f32; 26]],
        dp_buf: &mut [f32],
        depth: usize,
        stride: usize,
        prev_ch: u16,
        max_cost: f32,
        prune_bonus: f32,
        layout: &KeyLayout,
        tier1_only: bool,
        path_buf: &mut Vec<u16>,
        out: &mut Vec<(String, f32, u8)>,
        visited: &mut usize,
        max_visited: usize,
    ) {
        if *visited >= max_visited {
            return;
        }
        *visited += 1;
        let Some(node) = trie.node_at(node_off) else {
            return;
        };
        let m = typed.len();
        let prev_base = depth * stride;
        let cur_full_cost = dp_buf[prev_base + m];
        if depth > 0
            && (node.flags & super::flc2::FLAG_TERMINAL) != 0
            && (node.flags & super::flc2::FLAG_SUPPRESSED) == 0
            && (!tier1_only || (node.flags & FLAG_TIER1) != 0)
            && cur_full_cost <= max_cost
        {
            if let Ok(word) = String::from_utf16(path_buf) {
                out.push((word, cur_full_cost, node.freq));
            }
        }
        if depth >= m + 2 || depth >= MAX_EDIT_WORD_LEN {
            return;
        }

        let curr_base = (depth + 1) * stride;
        let prev2_base = depth.saturating_sub(1) * stride;
        let has_prev2 = depth >= 1;

        for idx in 0..node.child_count as usize {
            let Some((ch, child_off)) = trie.child_entry(&node, idx) else {
                continue;
            };
            let is_az = (b'a' as u16..=b'z' as u16).contains(&ch);
            let ch_az = if is_az { (ch - b'a' as u16) as usize } else { 0 };
            let first_val = dp_buf[prev_base] + 0.90;
            dp_buf[curr_base] = first_val;
            let mut row_min = first_val;
            for j in 1..=m {
                let sc = if is_az {
                    typed_sub[j - 1][ch_az]
                } else {
                    substitution_cost(typed[j - 1], ch, layout)
                };
                let sub = dp_buf[prev_base + j - 1] + sc;
                let del = dp_buf[prev_base + j] + 0.90;
                let ins = dp_buf[curr_base + j - 1] + 0.90;
                let mut best = sub.min(del).min(ins);
                if j >= 2 && has_prev2 && typed[j - 1] == prev_ch && typed[j - 2] == ch {
                    best = best.min(dp_buf[prev2_base + j - 2] + 0.45);
                }
                dp_buf[curr_base + j] = best;
                if best < row_min {
                    row_min = best;
                }
            }
            // Allow transposition lookahead (`ab` -> `ba`) to pass depth `i` before closing at `i+1`.
            let transposition_possible =
                prune_bonus > 0.0 && depth + 1 < m && typed[depth + 1] == ch && dp_buf[prev_base + depth] <= max_cost;
            if row_min <= max_cost || transposition_possible {
                path_buf.push(ch);
                dfs(
                    trie,
                    child_off,
                    typed,
                    typed_sub,
                    dp_buf,
                    depth + 1,
                    stride,
                    ch,
                    max_cost,
                    prune_bonus,
                    layout,
                    tier1_only,
                    path_buf,
                    out,
                    visited,
                    max_visited,
                );
                path_buf.pop();
            }
        }
    }

    dfs(
        trie,
        trie.root_offset(),
        typed,
        &typed_sub,
        &mut dp_buf,
        0,
        stride,
        0,
        max_cost,
        prune_bonus,
        layout,
        tier1_only,
        &mut path_buf,
        out,
        &mut visited,
        max_visited,
    );
}

fn find_best_split(
    typed: &str,
    dict: &CombinedDict<'_>,
    flb2: Option<Flb2Table<'_>>,
    prev_word: Option<&str>,
    require_strong_bigram: bool,
) -> Option<(String, f32)> {
    let mut best: Option<(String, f32)> = None;
    for split_at in 1..typed.len() {
        let left = &typed[..split_at];
        let right = &typed[split_at..];
        if (left.len() == 1 && left != "a" && left != "i")
            || (right.len() == 1 && right != "a" && right != "i")
        {
            continue;
        }
        let (Some((lf, lflags)), Some((rf, rflags))) = (dict.lookup(left), dict.lookup(right))
        else {
            continue;
        };
        if (lflags & FLAG_TIER1) == 0 || (rflags & FLAG_TIER1) == 0 {
            continue;
        }
        let pair_wt = flb2.map_or(0, |t| t.follower_weight(left, right));
        let prev_wt = prev_word
            .and_then(|p| flb2.map(|t| t.follower_weight(p, left)))
            .unwrap_or(0);
        if require_strong_bigram && pair_wt < 180 {
            continue;
        }
        // Require either a known bigram or two high-frequency Tier 1 words.
        if pair_wt == 0 && (lf < 120 || rf < 120) {
            continue;
        }
        let score = 0.60
            + ((lf as f32 + rf as f32) / 510.0) * 0.22
            + (pair_wt as f32 / 255.0) * 0.28
            + (prev_wt as f32 / 255.0) * 0.08;
        if best.as_ref().is_none_or(|(_, bs)| score > *bs) {
            best = Some((format!("{left} {right}"), score.clamp(0.0, 1.5)));
        }
    }
    best
}

/// Resamples a raw glide trace uniformly by arc length while keeping start/end points.
fn resample_trajectory(samples: &[GlideSample], target_n: usize) -> (Vec<(f32, f32)>, f32) {
    let mut cum = Vec::with_capacity(samples.len());
    cum.push(0.0_f32);
    let mut total = 0.0_f32;
    for i in 1..samples.len() {
        let dx = samples[i].x - samples[i - 1].x;
        let dy = samples[i].y - samples[i - 1].y;
        total += (dx * dx + dy * dy).sqrt();
        cum.push(total);
    }
    if total < 1e-4 {
        return (vec![(samples[0].x, samples[0].y)], 0.0);
    }
    let m = target_n.max(2);
    let mut out = Vec::with_capacity(m);
    let mut seg = 0usize;
    for k in 0..m {
        let target_d = total * (k as f32 / (m - 1) as f32);
        while seg + 1 < cum.len() - 1 && cum[seg + 1] < target_d {
            seg += 1;
        }
        let seg_len = (cum[seg + 1] - cum[seg]).max(1e-6);
        let alpha = ((target_d - cum[seg]) / seg_len).clamp(0.0, 1.0);
        let x = samples[seg].x + alpha * (samples[seg + 1].x - samples[seg].x);
        let y = samples[seg].y + alpha * (samples[seg + 1].y - samples[seg].y);
        out.push((x, y));
    }
    (out, total)
}

#[derive(Clone, Copy)]
struct BeamNode {
    node_off: u32,
    parent: u32,
    traj_idx: u16,
    ch: u8,
    depth: u8,
    cost: f32,
}

/// Zero-per-edge-`String`-allocation beam search directly over an `"FLC2"` trie.
#[allow(clippy::too_many_arguments)]
fn run_glide_beam(
    trie: &Flc2Trie<'_>,
    traj: &[(f32, f32)],
    dist_table: &[f32],
    turn: &[f32],
    start_keys: &[(u16, f32)],
    is_end_key: &[bool; 26],
    path_len: f32,
    out: &mut HashMap<String, (f32, u8)>,
) {
    let n = traj.len();
    let last_idx = n - 1;
    let max_depth = (path_len * 1.45 + 3.5).ceil().clamp(4.0, 22.0) as u8;
    let mut arena: Vec<BeamNode> = Vec::with_capacity(GLIDE_BEAM_WIDTH * 8);
    let mut frontier: Vec<u32> = Vec::with_capacity(GLIDE_BEAM_WIDTH);
    let mut next_frontier: Vec<(u32, f32)> = Vec::with_capacity(GLIDE_BEAM_WIDTH * 4);

    let Some(root) = trie.node_at(trie.root_offset()) else {
        return;
    };

    for &(sk, sdist) in start_keys {
        if !(b'a' as u16..=b'z' as u16).contains(&sk) {
            continue;
        }
        if let Some(child_off) = trie.find_child(&root, sk) {
            let idx = arena.len() as u32;
            arena.push(BeamNode {
                node_off: child_off,
                parent: u32::MAX,
                traj_idx: 0,
                ch: sk as u8,
                depth: 1,
                cost: sdist * 1.6,
            });
            frontier.push(idx);
        }
    }

    // Allow jumping across long horizontal segments (e.g. "p->l->a->y", "w->o->r->k", "f->r->o->m").
    let step_window = last_idx;

    while !frontier.is_empty() {
        next_frontier.clear();
        for &state_idx in &frontier {
            let state = arena[state_idx as usize];
            let Some(node) = trie.node_at(state.node_off) else {
                continue;
            };

            // Emit terminal candidate when ending near the final trajectory sample.
            if state.depth >= 2
                && (node.flags & super::flc2::FLAG_TERMINAL) != 0
                && (node.flags & super::flc2::FLAG_SUPPRESSED) == 0
                && (node.flags & FLAG_TIER1) != 0
                && is_end_key[(state.ch - b'a') as usize]
            {
                let end_d = dist_table[(state.ch - b'a') as usize * n + last_idx];
                let tail_gap = (last_idx.saturating_sub(state.traj_idx as usize)) as f32 * 0.25;
                let total_cost = state.cost + end_d * 2.2 + tail_gap - (node.freq as f32 / 255.0) * 1.1;
                if total_cost < 14.0 {
                    let word = reconstruct_beam_word(&arena, state_idx);
                    out.entry(word)
                        .and_modify(|e| {
                            if total_cost < e.0 {
                                *e = (total_cost, node.freq);
                            }
                        })
                        .or_insert((total_cost, node.freq));
                }
            }

            if state.depth >= max_depth {
                continue;
            }

            let t0 = state.traj_idx as usize;
            let t_end = (t0 + step_window).min(last_idx);
            for ci in 0..node.child_count as usize {
                let Some((ch_u16, child_off)) = trie.child_entry(&node, ci) else {
                    continue;
                };
                if !(b'a' as u16..=b'z' as u16).contains(&ch_u16) {
                    continue;
                }
                let ch_b = ch_u16 as u8;
                let k_idx = (ch_b - b'a') as usize;
                let row = k_idx * n;

                // Double letter: allow staying at the same trajectory index with minimal cost.
                if ch_b == state.ch {
                    let c_next = state.cost + 0.04;
                    if c_next < 13.0 {
                        let new_idx = arena.len() as u32;
                        arena.push(BeamNode {
                            node_off: child_off,
                            parent: state_idx,
                            traj_idx: state.traj_idx,
                            ch: ch_b,
                            depth: state.depth + 1,
                            cost: c_next,
                        });
                        next_frontier.push((new_idx, c_next - (state.traj_idx as f32) * 0.06));
                    }
                    continue;
                }

                // Choose best forward point along trajectory within window.
                // Only accumulate turns STRICTLY between `t0` and `t` so jumping off a corner
                // key (`e` in "hello") never penalizes the true next letter (`l`).
                let mut best_t = t0;
                let mut best_step_cost = f32::MAX;
                let mut skipped_turn = 0.0_f32;
                for (t, &turn_val) in turn.iter().enumerate().take(t_end + 1).skip(t0) {
                    let d = dist_table[row + t];
                    let step_c = d * 1.35 + skipped_turn * 1.15;
                    if step_c < best_step_cost {
                        best_step_cost = step_c;
                        best_t = t;
                    }
                    if t > t0 {
                        skipped_turn += turn_val;
                    }
                }
                let point_d = dist_table[row + best_t];
                if point_d > 1.35 {
                    continue;
                }
                let c_next = state.cost + best_step_cost + 0.04;
                if c_next < 13.5 {
                    // Gentle progress reward keeps both long-segment and corner-dense words in beam.
                    let rank = c_next - (best_t as f32) * 0.06;
                    let new_idx = arena.len() as u32;
                    arena.push(BeamNode {
                        node_off: child_off,
                        parent: state_idx,
                        traj_idx: best_t as u16,
                        ch: ch_b,
                        depth: state.depth + 1,
                        cost: c_next,
                    });
                    next_frontier.push((new_idx, rank));
                }
            }
        }

        next_frontier.sort_by(|a, b| a.1.total_cmp(&b.1));
        frontier.clear();
        for &(idx, _) in next_frontier.iter().take(GLIDE_BEAM_WIDTH) {
            frontier.push(idx);
        }
    }
}

fn reconstruct_beam_word(arena: &[BeamNode], mut idx: u32) -> String {
    let mut bytes = Vec::with_capacity(16);
    while idx != u32::MAX {
        let node = arena[idx as usize];
        bytes.push(node.ch);
        idx = node.parent;
    }
    bytes.reverse();
    String::from_utf8(bytes).unwrap_or_default()
}

/// Full-path polyline distance + frequency + language-model rescore.
#[allow(clippy::too_many_arguments)]
fn glide_shape_cost(
    word: &str,
    traj: &[(f32, f32)],
    key_pos: &[(f32, f32); 26],
    key_present: &[bool; 26],
    path_len: f32,
    freq: u8,
    flb2: Option<Flb2Table<'_>>,
    bloom: &BloomOverlay,
    prev_word: Option<&str>,
    two_words_back: Option<&str>,
) -> f32 {
    let mut pts: Vec<(f32, f32)> = Vec::with_capacity(word.len());
    let mut word_len = 0.0_f32;
    for b in word.bytes() {
        if !(b'a'..=b'z').contains(&b) {
            return 99.0;
        }
        let k = (b - b'a') as usize;
        if !key_present[k] {
            return 99.0;
        }
        let p = key_pos[k];
        if let Some(&prev) = pts.last() {
            let dx = p.0 - prev.0;
            let dy = p.1 - prev.1;
            let seg = (dx * dx + dy * dy).sqrt();
            if seg > 1e-4 {
                word_len += seg;
                pts.push(p);
            }
        } else {
            pts.push(p);
        }
    }
    if pts.is_empty() {
        return 99.0;
    }

    // Endpoint distances (heavily weighted: anchors start and end letters).
    let start_d = hypot(pts[0].0 - traj[0].0, pts[0].1 - traj[0].1);
    let last_p = pts[pts.len() - 1];
    let last_t = traj[traj.len() - 1];
    let end_d = hypot(last_p.0 - last_t.0, last_p.1 - last_t.1);

    // Symmetric shape alignment: resample ideal word polyline to same count as `traj`.
    let ideal = resample_polyline(&pts, traj.len());
    let mut shape_sum = 0.0_f32;
    for (p, q) in ideal.iter().zip(traj.iter()) {
        shape_sum += hypot(p.0 - q.0, p.1 - q.1);
    }
    let avg_shape = shape_sum / traj.len() as f32;

    // Monotonic point-to-key alignment check (penalizes skipping a sharp corner).
    let mut ptr = 0usize;
    let mut key_miss_sum = 0.0_f32;
    for &kp in &pts {
        let mut best_d = f32::MAX;
        let mut best_t = ptr;
        for (t, &tp) in traj.iter().enumerate().skip(ptr) {
            let d = hypot(kp.0 - tp.0, kp.1 - tp.1);
            if d < best_d {
                best_d = d;
                best_t = t;
            }
        }
        key_miss_sum += best_d;
        ptr = best_t;
    }
    let avg_key_miss = key_miss_sum / pts.len() as f32;

    let len_ratio_pen = ((word_len - path_len).abs() / (path_len.max(1.0))).min(1.5) * 1.4;
    let freq_bonus = (freq as f32 / 255.0) * 1.15;
    let ctx_bonus = (flb2_context_bonus(flb2, prev_word, word)
        + bloom.bigram_boost(prev_word, word)
        + bloom.trigram_boost(two_words_back, prev_word, word))
        * 2.0;
    (start_d * 3.0 + end_d * 3.0 + avg_shape * 4.5 + avg_key_miss * 1.8 + len_ratio_pen
        - freq_bonus
        - ctx_bonus)
        .max(0.0)
}

fn resample_polyline(pts: &[(f32, f32)], target_n: usize) -> Vec<(f32, f32)> {
    if pts.len() <= 1 || target_n <= 1 {
        return vec![pts[0]; target_n.max(1)];
    }
    let mut cum = Vec::with_capacity(pts.len());
    cum.push(0.0_f32);
    let mut total = 0.0_f32;
    for i in 1..pts.len() {
        total += hypot(pts[i].0 - pts[i - 1].0, pts[i].1 - pts[i - 1].1);
        cum.push(total);
    }
    if total < 1e-4 {
        return vec![pts[0]; target_n];
    }
    let mut out = Vec::with_capacity(target_n);
    let mut seg = 0usize;
    for k in 0..target_n {
        let d = total * (k as f32 / (target_n - 1) as f32);
        while seg + 1 < cum.len() - 1 && cum[seg + 1] < d {
            seg += 1;
        }
        let seg_len = (cum[seg + 1] - cum[seg]).max(1e-6);
        let alpha = ((d - cum[seg]) / seg_len).clamp(0.0, 1.0);
        out.push((
            pts[seg].0 + alpha * (pts[seg + 1].0 - pts[seg].0),
            pts[seg].1 + alpha * (pts[seg + 1].1 - pts[seg].1),
        ));
    }
    out
}

#[inline]
fn hypot(dx: f32, dy: f32) -> f32 {
    (dx * dx + dy * dy).sqrt()
}
