// Engineered by uncoalesced

//! Native zero-copy spatial, tap, completion, and glide decoder (`FLC2` / `FLB2`).

pub mod bloom;
pub mod engine;
pub mod flb2;
pub mod flc2;
pub mod jni;

#[cfg(test)]
mod replay_tests;

pub const DECODER_ABI_VERSION: u32 = 1;

/// Privacy isolation mode supplied on every decode and learning call.
/// Unknown integer values fail closed to `SensitivePassword`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(u8)]
pub enum PrivacyMode {
    Normal = 0,
    Incognito = 1,
    SensitivePassword = 2,
}

impl PrivacyMode {
    pub fn from_i32(raw: i32) -> Self {
        match raw {
            0 => Self::Normal,
            1 => Self::Incognito,
            _ => Self::SensitivePassword,
        }
    }

    pub fn from_u8(raw: u8) -> Self {
        match raw {
            0 => Self::Normal,
            1 => Self::Incognito,
            _ => Self::SensitivePassword,
        }
    }

    pub fn allows_bloom_read(self) -> bool {
        !matches!(self, Self::SensitivePassword)
    }

    pub fn allows_bloom_write(self) -> bool {
        matches!(self, Self::Normal)
    }
}

/// Source tag matching Kotlin `CandidateSource`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum CandidateSource {
    BaseTrie = 0,
    NamesTrie = 1,
    Personal = 2,
    Contraction = 3,
    Split = 4,
    Merge = 5,
    Verbatim = 6,
}

/// Bitmask flags matching Kotlin `CandidateFlags`.
pub mod candidate_flags {
    pub const IS_VERBATIM: u8 = 1 << 0;
    pub const IS_EXACT_MATCH_PROMOTED: u8 = 1 << 1;
    pub const IS_KEYPRESS_CORRECTED: u8 = 1 << 2;
    pub const IS_SPACE_INFERRED: u8 = 1 << 3;
    pub const IS_AUTO_CAPITALIZED: u8 = 1 << 4;
    pub const IS_REJECTED_VETOED: u8 = 1 << 5;
}

/// Request option flags passed flat across JNI.
pub mod decode_flags {
    pub const AUTO_CORRECT_ENABLED: i32 = 1 << 0;
    pub const STARTS_CLAUSE: i32 = 1 << 1;
    pub const CAP_SENTENCE: i32 = 1 << 2;
}

/// Single scored candidate emitted by `NativeDecoder`.
#[derive(Debug, Clone, PartialEq)]
pub struct DecodeCandidate {
    pub text: String,
    pub score: f32,
    pub confidence_margin: f32,
    pub source: CandidateSource,
    pub flags: u8,
    pub edit_cost: f32,
}

/// Output of a tap, glide, or completion decode call.
#[derive(Debug, Clone, PartialEq)]
pub struct DecodeResponse {
    pub candidates: Vec<DecodeCandidate>,
    pub privacy_short_circuited: bool,
}

impl DecodeResponse {
    pub fn empty() -> Self {
        Self {
            candidates: Vec::new(),
            privacy_short_circuited: false,
        }
    }

    pub fn privacy_blocked() -> Self {
        Self {
            candidates: Vec::new(),
            privacy_short_circuited: true,
        }
    }

    /// Serializes candidates into compact newline/tab-delimited UTF-8:
    /// `text\tscore\tmargin\tsource_u8\tflags_u8\tedit_cost`
    pub fn to_wire_string(&self) -> String {
        use std::fmt::Write as _;

        if self.candidates.is_empty() {
            return String::new();
        }
        let mut out = String::with_capacity(self.candidates.len() * 48);
        for (i, c) in self.candidates.iter().enumerate() {
            if i > 0 {
                out.push('\n');
            }
            for ch in c.text.chars() {
                if ch == '\n' || ch == '\t' || ch == '\r' {
                    out.push(' ');
                } else {
                    out.push(ch);
                }
            }
            let _ = write!(
                out,
                "\t{:.5}\t{:.5}\t{}\t{}\t{:.5}",
                if c.score.is_finite() { c.score } else { 0.0 },
                if c.confidence_margin.is_finite() {
                    c.confidence_margin
                } else {
                    0.0
                },
                c.source as u8,
                c.flags,
                if c.edit_cost.is_finite() {
                    c.edit_cost
                } else {
                    0.0
                },
            );
        }
        out
    }
}

/// Key center position in key-width coordinates.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct KeyPos {
    pub ch: u16,
    pub x: f32,
    pub y: f32,
}

/// Dynamic, layout-agnostic keyboard geometry snapshot.
#[derive(Debug, Clone)]
pub struct KeyLayout {
    pub layout_id_hash: u64,
    keys: Vec<KeyPos>,
    ascii: [Option<(f32, f32)>; 128],
    neighbor_radius_sq: f32,
}

impl KeyLayout {
    pub const DEFAULT_NEIGHBOR_RADIUS: f32 = 1.3;

    /// Builds a layout from flat arrays of key code units and normalized positions.
    pub fn from_keys(layout_id_hash: u64, keys: Vec<KeyPos>) -> Self {
        let mut ascii = [None; 128];
        for k in &keys {
            if (k.ch as usize) < 128 {
                let lower = (k.ch as u8).to_ascii_lowercase() as usize;
                ascii[lower] = Some((k.x, k.y));
            }
        }
        Self {
            layout_id_hash,
            keys,
            ascii,
            neighbor_radius_sq: Self::DEFAULT_NEIGHBOR_RADIUS * Self::DEFAULT_NEIGHBOR_RADIUS,
        }
    }

    /// Standard FluxBoard QWERTY key-width coordinates (row offsets 0.0, 0.25, 0.75).
    pub fn default_qwerty() -> Self {
        let rows: [(&str, f32, f32); 3] = [
            ("qwertyuiop", 0.0, 0.0),
            ("asdfghjkl", 0.25, 1.0),
            ("zxcvbnm", 0.75, 2.0),
        ];
        let mut keys = Vec::with_capacity(26);
        for (row, x_off, y) in rows {
            for (col, ch) in row.chars().enumerate() {
                keys.push(KeyPos {
                    ch: ch as u16,
                    x: col as f32 + x_off,
                    y,
                });
            }
        }
        Self::from_keys(0, keys)
    }

    #[inline]
    pub fn pos(&self, ch: u16) -> Option<(f32, f32)> {
        if (ch as usize) < 128 {
            let lower = (ch as u8).to_ascii_lowercase() as usize;
            return self.ascii[lower];
        }
        self.keys.iter().find(|k| k.ch == ch).map(|k| (k.x, k.y))
    }

    #[inline]
    pub fn dist_sq(&self, a: u16, b: u16) -> Option<f32> {
        let (ax, ay) = self.pos(a)?;
        let (bx, by) = self.pos(b)?;
        let dx = ax - bx;
        let dy = ay - by;
        Some(dx * dx + dy * dy)
    }

    #[inline]
    pub fn are_adjacent(&self, a: u16, b: u16) -> bool {
        if a == b {
            return false;
        }
        self.dist_sq(a, b)
            .is_some_and(|d2| d2 <= self.neighbor_radius_sq)
    }

    /// Returns up to `max_keys` closest keys to `(x, y)` within `max_dist`, sorted ascending.
    pub fn nearest_keys(&self, x: f32, y: f32, max_dist: f32, max_keys: usize) -> Vec<(u16, f32)> {
        let max_d2 = max_dist * max_dist;
        let mut matches = Vec::with_capacity(8);
        for k in &self.keys {
            let dx = k.x - x;
            let dy = k.y - y;
            let d2 = dx * dx + dy * dy;
            if d2 <= max_d2 {
                matches.push((k.ch, d2.sqrt()));
            }
        }
        matches.sort_by(|a, b| a.1.total_cmp(&b.1));
        matches.truncate(max_keys);
        matches
    }

    pub fn keys(&self) -> &[KeyPos] {
        &self.keys
    }
}

/// One tap touch sample relative to the tapped key center.
#[derive(Debug, Clone, Copy)]
pub struct TapSample {
    pub ch: u16,
    pub offset_x: f32,
    pub offset_y: f32,
    pub timestamp_ms: i64,
}

/// One glide trajectory sample in key-width coordinates with monotonic timestamp.
#[derive(Debug, Clone, Copy)]
pub struct GlideSample {
    pub x: f32,
    pub y: f32,
    pub timestamp_ms: i64,
}

/// Per-request immutable decode options.
#[derive(Debug, Clone, Copy)]
pub struct DecodeOptions {
    pub max_candidates: usize,
    pub auto_correct_enabled: bool,
    pub starts_clause: bool,
    pub cap_sentence: bool,
    pub privacy_mode: PrivacyMode,
    pub now_ms: i64,
}

impl Default for DecodeOptions {
    fn default() -> Self {
        Self {
            max_candidates: 3,
            auto_correct_enabled: true,
            starts_clause: false,
            cap_sentence: false,
            privacy_mode: PrivacyMode::Normal,
            now_ms: 0,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{DecodeCandidate, DecodeResponse, KeyLayout, PrivacyMode, CandidateSource, DECODER_ABI_VERSION};

    #[test]
    fn decoder_abi_version_is_positive() {
        assert_eq!(DECODER_ABI_VERSION, 1);
    }

    #[test]
    fn privacy_mode_unknown_fails_closed() {
        assert_eq!(PrivacyMode::from_i32(0), PrivacyMode::Normal);
        assert_eq!(PrivacyMode::from_i32(1), PrivacyMode::Incognito);
        assert_eq!(PrivacyMode::from_i32(2), PrivacyMode::SensitivePassword);
        assert_eq!(PrivacyMode::from_i32(99), PrivacyMode::SensitivePassword);
        assert_eq!(PrivacyMode::from_i32(-1), PrivacyMode::SensitivePassword);
    }

    #[test]
    fn default_qwerty_adjacency_matches_stagger() {
        let layout = KeyLayout::default_qwerty();
        assert!(layout.are_adjacent(b'v' as u16, b'c' as u16));
        assert!(layout.are_adjacent(b'v' as u16, b'f' as u16));
        assert!(layout.are_adjacent(b'v' as u16, b'g' as u16));
        assert!(layout.are_adjacent(b'i' as u16, b'o' as u16));
        assert!(!layout.are_adjacent(b'q' as u16, b'm' as u16));
    }

    #[test]
    fn wire_string_sanitizes_delimiters() {
        let resp = DecodeResponse {
            candidates: vec![DecodeCandidate {
                text: "a\tb\nc".to_string(),
                score: 0.75,
                confidence_margin: 0.25,
                source: CandidateSource::Split,
                flags: 0x08,
                edit_cost: 0.1,
            }],
            privacy_short_circuited: false,
        };
        let wire = resp.to_wire_string();
        assert_eq!(wire.lines().count(), 1);
        assert_eq!(wire.split('\t').count(), 6);
    }
}
