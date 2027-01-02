// Engineered by uncoalesced

//! Host unit tests and real-corpus replay regression suite for the Rust decoder.

use std::collections::{BTreeMap, HashMap};
use std::fs;
use std::path::PathBuf;
use std::time::Instant;

use super::bloom::{BloomOverlay, GLIDE_COST_PENALTY, TAP_SCORE_PENALTY};
use super::engine::NativeDecoder;
use super::flb2::Flb2Table;
use super::flc2::{CombinedDict, Flc2Trie, FLAG_SUPPRESSED, FLAG_TERMINAL, FLAG_TIER1, FLAG_VARIANT_PREFERRED};
use super::{candidate_flags, DecodeOptions, GlideSample, PrivacyMode, TapSample};

fn repo_root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .expect("rust/")
        .parent()
        .expect("repo root")
        .to_path_buf()
}

fn load_asset(name: &str) -> Vec<u8> {
    let path = repo_root()
        .join("keyboard-core")
        .join("src")
        .join("main")
        .join("assets")
        .join(name);
    fs::read(&path).unwrap_or_else(|e| panic!("failed to read {}: {e}", path.display()))
}

fn load_corpus(name: &str) -> String {
    let path = repo_root()
        .join("keyboard-core")
        .join("src")
        .join("test")
        .join("resources")
        .join("replay")
        .join(name);
    fs::read_to_string(&path).unwrap_or_else(|e| panic!("failed to read {}: {e}", path.display()))
}

#[test]
fn malformed_buffers_never_panic() {
    let short = [0u8; 4];
    assert!(Flc2Trie::parse(&short).is_err());
    assert!(Flb2Table::parse(&short).is_err());

    let mut bad_magic = [0u8; 24];
    bad_magic[..4].copy_from_slice(b"XXXX");
    assert!(Flc2Trie::parse(&bad_magic).is_err());
    assert!(Flb2Table::parse(&bad_magic).is_err());

    let mut bad_flc2_root = [0u8; 24];
    bad_flc2_root[..4].copy_from_slice(b"FLC2");
    bad_flc2_root[4] = 2;
    bad_flc2_root[8..12].copy_from_slice(&1u32.to_le_bytes());
    bad_flc2_root[12..16].copy_from_slice(&20u32.to_le_bytes());
    assert!(Flc2Trie::parse(&bad_flc2_root).is_err());

    // Valid header claiming 255 children inside a 20-byte buffer.
    let mut trunc = [0u8; 20];
    trunc[..4].copy_from_slice(b"FLC2");
    trunc[4] = 2;
    trunc[8..12].copy_from_slice(&1u32.to_le_bytes());
    trunc[12..16].copy_from_slice(&16u32.to_le_bytes());
    trunc[18] = 255;
    assert!(Flc2Trie::parse(&trunc).is_err());

    // FLB2 claiming huge record count overflows safely without panic.
    let mut bad_flb2 = [0u8; 16];
    bad_flb2[..4].copy_from_slice(b"FLB2");
    bad_flb2[4..8].copy_from_slice(&u32::MAX.to_le_bytes());
    assert!(Flb2Table::parse(&bad_flb2).is_err());

    assert!(NativeDecoder::from_bytes(trunc.to_vec(), None, None).is_err());
}

#[test]
fn flc2_delta_suppression_and_regional_override() {
    let core_bytes = load_asset("dict_en_core.flc2");
    let us_bytes = load_asset("dict_delta_en_US.flc2");
    let gb_bytes = load_asset("dict_delta_en_GB.flc2");
    let in_bytes = load_asset("dict_delta_en_IN.flc2");

    let core = Flc2Trie::parse(&core_bytes).expect("core flc2");
    let us = Flc2Trie::parse(&us_bytes).expect("us delta");
    let gb = Flc2Trie::parse(&gb_bytes).expect("gb delta");
    let en_in = Flc2Trie::parse(&in_bytes).expect("in delta");

    let dict_us = CombinedDict::new(core, Some(us));
    let (_, f_us_color) = dict_us.lookup("color").expect("us color");
    let (_, f_us_colour) = dict_us.lookup("colour").expect("us colour");
    assert_ne!(f_us_color & FLAG_TIER1, 0);
    assert_ne!(f_us_color & FLAG_VARIANT_PREFERRED, 0);
    assert_eq!(f_us_colour & FLAG_TIER1, 0);

    let dict_gb = CombinedDict::new(core, Some(gb));
    let (_, f_gb_colour) = dict_gb.lookup("colour").expect("gb colour");
    let (_, f_gb_color) = dict_gb.lookup("color").expect("gb color");
    assert_ne!(f_gb_colour & FLAG_TIER1, 0);
    assert_eq!(f_gb_color & FLAG_TIER1, 0);

    let dict_in = CombinedDict::new(core, Some(en_in));
    assert!(dict_in.is_tier1("lakh"));
    assert!(dict_in.is_tier1("crore"));
    assert!(dict_in.is_tier1("prepone"));
    assert!(dict_in.is_tier1("colour"));

    // Synthetic FLAG_SUPPRESSED masks core entry.
    let mut syn_core = vec![0u8; 16 + 3 + 5 + 3];
    syn_core[..4].copy_from_slice(b"FLC2");
    syn_core[4] = 2;
    syn_core[8..12].copy_from_slice(&2u32.to_le_bytes());
    syn_core[12..16].copy_from_slice(&16u32.to_le_bytes());
    syn_core[18] = 1;
    syn_core[19..21].copy_from_slice(&(b'a' as u16).to_le_bytes());
    syn_core[21..24].copy_from_slice(&[24, 0, 0]);
    syn_core[24] = 200;
    syn_core[25] = FLAG_TERMINAL | FLAG_TIER1;

    let mut syn_delta = syn_core.clone();
    syn_delta[5] = 0x01;
    syn_delta[25] = FLAG_SUPPRESSED;

    let sc = Flc2Trie::parse(&syn_core).unwrap();
    let sd = Flc2Trie::parse(&syn_delta).unwrap();
    let combined = CombinedDict::new(sc, Some(sd));
    assert!(sc.lookup("a").is_some());
    assert!(!combined.has_word("a"));
}

#[test]
fn flb2_binary_search_returns_expected_followers() {
    let bytes = load_asset("bigram_lm.flb2");
    let table = Flb2Table::parse(&bytes).expect("flb2");
    assert!(table.record_count() > 0);
    assert!(table.follower_weight("thank", "you") > 150);
    assert!(table.follower_weight("going", "to") > 100);
    assert!(table.follower_weight("i", "am") > 100);
    assert!(table.follower_weight("hello", "there") > 0);
    // Clean conversational corpus must not carry Wikipedia/chemistry noise as top followers.
    assert_eq!(table.follower_weight("the", "reaction"), 0);
    assert_eq!(table.follower_weight("i", "is"), 0);
    assert_eq!(table.follower_weight("nonexistentwordxyz", "you"), 0);
}

#[test]
fn bloom_dual_context_and_decay_parity() {
    let mut bloom = BloomOverlay::new();
    let t0 = 1_700_000_000_000i64;
    bloom.record_override_or_revert("bhai", "bye", Some("hello"), None, t0, PrivacyMode::Normal);

    assert!(bloom.is_shielded_unigram("bhai"));
    assert!(bloom.is_rejected("bhai", "bye", t0));
    assert!((bloom.tap_rejection_penalty("bhai", "bye", t0) - TAP_SCORE_PENALTY).abs() < 1e-6);
    assert!((bloom.glide_rejection_penalty("bhai", "bye", t0) - GLIDE_COST_PENALTY).abs() < 1e-6);
    // "bye" in "okay bye" is NOT rejected.
    assert!(!bloom.is_rejected("bye", "bye", t0));
    assert!(bloom.bigram_boost(Some("hello"), "bhai") > 0.0);

    // 14-day half-life decay: after 15 days count 1 drops below 0.5 threshold.
    let after_15_days = t0 + 15 * 86_400_000i64;
    assert!(bloom.effective_rejection_count("bhai", "bye", after_15_days) < 0.5);

    // Incognito forbids all writes, including the volatile revert ring.
    bloom.record_commit("secret", Some("my"), None, 2, t0, PrivacyMode::Incognito);
    bloom.record_override_or_revert("incog", "bye", Some("my"), None, t0, PrivacyMode::Incognito);
    assert!(!bloom.is_shielded_unigram("secret"));
    assert_eq!(bloom.unigram_count(), 1); // only "bhai"
    assert_eq!(bloom.revert_ring_len(), 1); // only "bhai"->"bye"

    // SensitivePassword forbids everything including revert ring.
    bloom.record_override_or_revert(
        "pw1",
        "pw2",
        Some("x"),
        None,
        t0,
        PrivacyMode::SensitivePassword,
    );
    assert_eq!(bloom.revert_ring_len(), 1); // only "bhai"->"bye"

    bloom.clear_all();
    assert_eq!(bloom.unigram_count(), 0);
    assert_eq!(bloom.bigram_count(), 0);
    assert_eq!(bloom.rejection_count(), 0);
    assert_eq!(bloom.revert_ring_len(), 0);
}

#[test]
fn sensitive_password_zero_read_zero_write_invariant() {
    let decoder = NativeDecoder::from_bytes(
        load_asset("dict_en_core.flc2"),
        Some(load_asset("dict_delta_en_US.flc2")),
        Some(load_asset("bigram_lm.flb2")),
    )
    .expect("decoder");

    let opts = DecodeOptions {
        privacy_mode: PrivacyMode::SensitivePassword,
        ..DecodeOptions::default()
    };
    decoder.record_commit("mysecret", Some("pw"), None, 3, 1_000, PrivacyMode::SensitivePassword);
    decoder.record_override_or_revert("mysecret", "sec", Some("pw"), None, 1_000, PrivacyMode::SensitivePassword);
    decoder.record_spatial_sample(0, b'a' as u16, 0.1, 0.1, false, PrivacyMode::SensitivePassword);
    assert_eq!(decoder.bloom_counts(), (0, 0, 0, 0, 0, 0));

    let tap = decoder.decode_tap("hellp", None, None, &[], opts);
    assert!(tap.privacy_short_circuited);
    assert!(tap.candidates.is_empty());

    let glide = decoder.decode_glide(
        &[
            GlideSample { x: 8.0, y: 0.0, timestamp_ms: 0 },
            GlideSample { x: 7.25, y: 1.0, timestamp_ms: 200 },
        ],
        None,
        None,
        opts,
    );
    assert!(glide.privacy_short_circuited);
    assert!(glide.candidates.is_empty());

    let comp = decoder.decode_completions("hel", None, None, opts);
    assert!(comp.privacy_short_circuited);
    assert!(comp.candidates.is_empty());
}

#[test]
fn incognito_revert_does_not_leak_into_normal_mode() {
    let decoder = NativeDecoder::from_bytes(
        load_asset("dict_en_core.flc2"),
        Some(load_asset("dict_delta_en_US.flc2")),
        Some(load_asset("bigram_lm.flb2")),
    )
    .expect("decoder");

    decoder.set_privacy_mode(PrivacyMode::Incognito);
    decoder.record_override_or_revert(
        "incogword",
        "hello",
        Some("say"),
        None,
        1_000,
        PrivacyMode::Incognito,
    );
    assert_eq!(decoder.bloom_counts(), (0, 0, 0, 0, 0, 0));

    // Returning to Normal mode must show zero rejection or revert residue from Incognito.
    decoder.set_privacy_mode(PrivacyMode::Normal);
    let resp = decoder.decode_tap(
        "hellp",
        Some("say"),
        None,
        &[],
        DecodeOptions {
            privacy_mode: PrivacyMode::Normal,
            now_ms: 1_000,
            ..DecodeOptions::default()
        },
    );
    let top = resp.candidates.first().expect("candidate");
    assert_eq!(top.text, "hello");
    assert_eq!(top.flags & candidate_flags::IS_REJECTED_VETOED, 0);
}

#[test]
fn delta_can_lower_core_tier1_frequency() {
    // Build synthetic 1-word core trie ("a", freq=220, Tier 1) and delta ("a", freq=30, Tier 1)
    // plus a sibling ("b", freq=100, Tier 1) so prefix "" / edit scores reflect delta freq=30.
    let mut core = vec![0u8; 16 + 3 + 5 + 3];
    core[..4].copy_from_slice(b"FLC2");
    core[4] = 2;
    core[8..12].copy_from_slice(&2u32.to_le_bytes());
    core[12..16].copy_from_slice(&16u32.to_le_bytes());
    core[18] = 1;
    core[19..21].copy_from_slice(&(b'a' as u16).to_le_bytes());
    core[21..24].copy_from_slice(&[24, 0, 0]);
    core[24] = 220;
    core[25] = FLAG_TERMINAL | FLAG_TIER1;

    let mut delta = core.clone();
    delta[5] = 0x01;
    delta[24] = 30;
    delta[25] = FLAG_TERMINAL | FLAG_TIER1;

    let core_only = NativeDecoder::from_bytes(core.clone(), None, None).expect("core-only");
    let with_delta = NativeDecoder::from_bytes(core, Some(delta), None).expect("with-delta");

    let opts = DecodeOptions::default();

    // Compare edit score for "a" when typing "s" (adjacent to 'a' on QWERTY).
    let tap_core = core_only.decode_tap("s", None, None, &[], opts);
    let tap_delta = with_delta.decode_tap("s", None, None, &[], opts);
    let score_core = tap_core
        .candidates
        .iter()
        .find(|c| c.text == "a")
        .expect("core 'a'")
        .score;
    let score_delta = tap_delta
        .candidates
        .iter()
        .find(|c| c.text == "a")
        .expect("delta 'a'")
        .score;
    assert!(
        score_delta < score_core,
        "expected delta freq 30 ({score_delta}) < core freq 220 ({score_core})"
    );
}

#[test]
fn adaptive_spatial_model_caps_entries() {
    let mut bloom = BloomOverlay::new();
    for i in 0..600u16 {
        bloom.record_spatial_sample(1, i, 0.1, 0.1, false, PrivacyMode::Normal);
    }
    assert_eq!(bloom.spatial.len(), super::bloom::MAX_SPATIAL_ENTRIES);
}

#[cfg(unix)]
#[test]
fn mapped_asset_from_fd_handles_unaligned_offset_and_rejects_eof() {
    use std::io::Write;
    use std::os::unix::io::AsRawFd;

    let path = std::env::temp_dir().join("fluxboard_mmap_unaligned_test.bin");
    let payload = load_asset("dict_delta_en_US.flc2");
    let mut file = fs::OpenOptions::new()
        .create(true)
        .truncate(true)
        .read(true)
        .write(true)
        .open(&path)
        .expect("temp file");
    let pad = [0xAAu8; 37];
    file.write_all(&pad).expect("pad");
    file.write_all(&payload).expect("payload");
    file.flush().expect("flush");

    let fd = file.as_raw_fd();
    let mapped = super::engine::MappedAsset::from_fd(fd, pad.len() as u64, payload.len())
        .expect("unaligned mmap");
    assert_eq!(mapped.as_slice(), payload.as_slice());

    // Past-EOF must fail cleanly before calling mmap.
    assert!(
        super::engine::MappedAsset::from_fd(fd, pad.len() as u64, payload.len() + 1).is_err()
    );
    drop(mapped);
    drop(file);
    let _ = fs::remove_file(&path);
}

// --- Minimal RFC 8259 JSON parser (zero extra dependencies) ---

#[derive(Clone)]
enum Json {
    Null,
    Bool(bool),
    Num(f64),
    Str(String),
    Arr(Vec<Json>),
    Obj(HashMap<String, Json>),
}

impl Json {
    fn as_str(&self) -> Option<&str> {
        match self {
            Json::Str(s) => Some(s.as_str()),
            _ => None,
        }
    }
    fn as_bool(&self) -> Option<bool> {
        match self {
            Json::Bool(b) => Some(*b),
            _ => None,
        }
    }
    fn as_f64(&self) -> Option<f64> {
        match self {
            Json::Num(n) => Some(*n),
            _ => None,
        }
    }
    fn as_arr(&self) -> Option<&[Json]> {
        match self {
            Json::Arr(a) => Some(a.as_slice()),
            _ => None,
        }
    }
    fn as_obj(&self) -> Option<&HashMap<String, Json>> {
        match self {
            Json::Obj(o) => Some(o),
            _ => None,
        }
    }
}

struct JsonParser<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl<'a> JsonParser<'a> {
    fn parse(input: &'a str) -> Json {
        let mut p = Self {
            bytes: input.as_bytes(),
            pos: 0,
        };
        p.value()
    }
    fn skip_ws(&mut self) {
        while self.pos < self.bytes.len() && self.bytes[self.pos].is_ascii_whitespace() {
            self.pos += 1;
        }
    }
    fn expect(&mut self, b: u8) {
        assert_eq!(self.bytes.get(self.pos).copied(), Some(b), "JSON expect {} at {}", b as char, self.pos);
        self.pos += 1;
    }
    fn value(&mut self) -> Json {
        self.skip_ws();
        match self.bytes[self.pos] {
            b'{' => {
                self.pos += 1;
                let mut m = HashMap::new();
                self.skip_ws();
                if self.bytes[self.pos] == b'}' {
                    self.pos += 1;
                    return Json::Obj(m);
                }
                loop {
                    self.skip_ws();
                    let k = self.string();
                    self.skip_ws();
                    self.expect(b':');
                    let v = self.value();
                    m.insert(k, v);
                    self.skip_ws();
                    match self.bytes[self.pos] {
                        b',' => self.pos += 1,
                        b'}' => {
                            self.pos += 1;
                            return Json::Obj(m);
                        }
                        other => panic!("unexpected JSON token {} at {}", other as char, self.pos),
                    }
                }
            }
            b'[' => {
                self.pos += 1;
                let mut a = Vec::new();
                self.skip_ws();
                if self.bytes[self.pos] == b']' {
                    self.pos += 1;
                    return Json::Arr(a);
                }
                loop {
                    a.push(self.value());
                    self.skip_ws();
                    match self.bytes[self.pos] {
                        b',' => self.pos += 1,
                        b']' => {
                            self.pos += 1;
                            return Json::Arr(a);
                        }
                        other => panic!("unexpected JSON token {} at {}", other as char, self.pos),
                    }
                }
            }
            b'"' => Json::Str(self.string()),
            b't' => {
                self.pos += 4;
                Json::Bool(true)
            }
            b'f' => {
                self.pos += 5;
                Json::Bool(false)
            }
            b'n' => {
                self.pos += 4;
                Json::Null
            }
            b'-' | b'0'..=b'9' => {
                let start = self.pos;
                while self.pos < self.bytes.len() {
                    let b = self.bytes[self.pos];
                    if b.is_ascii_digit() || matches!(b, b'-' | b'+' | b'.' | b'e' | b'E') {
                        self.pos += 1;
                    } else {
                        break;
                    }
                }
                let s = std::str::from_utf8(&self.bytes[start..self.pos]).unwrap();
                Json::Num(s.parse::<f64>().unwrap())
            }
            other => panic!("unexpected char {} at {}", other as char, self.pos),
        }
    }
    fn string(&mut self) -> String {
        self.expect(b'"');
        let mut s = String::new();
        while self.pos < self.bytes.len() {
            let b = self.bytes[self.pos];
            self.pos += 1;
            if b == b'"' {
                return s;
            }
            if b == b'\\' {
                let esc = self.bytes[self.pos];
                self.pos += 1;
                match esc {
                    b'"' => s.push('"'),
                    b'\\' => s.push('\\'),
                    b'/' => s.push('/'),
                    b'n' => s.push('\n'),
                    b'r' => s.push('\r'),
                    b't' => s.push('\t'),
                    b'u' => {
                        let hex = std::str::from_utf8(&self.bytes[self.pos..self.pos + 4]).unwrap();
                        self.pos += 4;
                        if let Some(ch) = char::from_u32(u32::from_str_radix(hex, 16).unwrap()) {
                            s.push(ch);
                        }
                    }
                    other => s.push(other as char),
                }
            } else {
                s.push(b as char);
            }
        }
        panic!("unterminated JSON string");
    }
}

struct CaseOutcome {
    mode: String,
    split: String,
    tags: Vec<String>,
    top1: bool,
    top3: bool,
    fpr: bool,
    is_bloom: bool,
    bloom_ok: bool,
    ms: f64,
}

fn percentile(sorted: &[f64], q: f64) -> f64 {
    if sorted.is_empty() {
        return 0.0;
    }
    let rank = (q * sorted.len() as f64).ceil() as usize;
    sorted[rank.clamp(1, sorted.len()) - 1]
}

fn print_metrics_row(label: &str, slice: &[&CaseOutcome]) {
    let n = slice.len();
    let t1 = slice.iter().filter(|r| r.top1).count();
    let t3 = slice.iter().filter(|r| r.top3).count();
    let fp = slice.iter().filter(|r| r.fpr).count();
    let bl_total = slice.iter().filter(|r| r.is_bloom).count();
    let bl_pass = slice.iter().filter(|r| r.is_bloom && r.bloom_ok).count();
    let mut tap_ms: Vec<f64> = slice.iter().filter(|r| r.mode == "TAP").map(|r| r.ms).collect();
    let mut gld_ms: Vec<f64> = slice.iter().filter(|r| r.mode == "GLIDE").map(|r| r.ms).collect();
    tap_ms.sort_by(|a, b| a.total_cmp(b));
    gld_ms.sort_by(|a, b| a.total_cmp(b));
    let bl_txt = if bl_total == 0 {
        "-".to_string()
    } else {
        format!("{bl_pass}/{bl_total}")
    };
    let short = &label[..label.len().min(20)];
    println!(
        "{short:<20} {n:>5} {:>6.1}% {:>6.1}% {:>6.1}% {bl_txt:>6} {:>6.2}ms {:>6.2}ms {:>6.2}ms {:>6.2}ms {:>6.2}ms {:>6.2}ms",
        100.0 * t1 as f64 / n.max(1) as f64,
        100.0 * t3 as f64 / n.max(1) as f64,
        100.0 * fp as f64 / n.max(1) as f64,
        percentile(&tap_ms, 0.50),
        percentile(&tap_ms, 0.95),
        percentile(&tap_ms, 0.99),
        percentile(&gld_ms, 0.50),
        percentile(&gld_ms, 0.95),
        percentile(&gld_ms, 0.99),
    );
}

fn simulate_policy_auto_commit(resp: &super::DecodeResponse) -> Option<String> {
    let top = resp.candidates.first()?;
    if (top.flags & candidate_flags::IS_REJECTED_VETOED) != 0 {
        return None;
    }
    if (top.flags & (candidate_flags::IS_VERBATIM | candidate_flags::IS_EXACT_MATCH_PROMOTED)) != 0 {
        return None;
    }
    if top.score >= 0.45 && top.confidence_margin >= 0.08 {
        Some(top.text.clone())
    } else {
        None
    }
}

#[test]
fn replay_baseline_corpora_metrics_and_budgets() {
    let core_bytes = load_asset("dict_en_core.flc2");
    let flb2_bytes = load_asset("bigram_lm.flb2");
    let deltas: HashMap<&str, Vec<u8>> = [
        ("en-US", load_asset("dict_delta_en_US.flc2")),
        ("en-GB", load_asset("dict_delta_en_GB.flc2")),
        ("en-AU", load_asset("dict_delta_en_AU.flc2")),
        ("en-CA", load_asset("dict_delta_en_CA.flc2")),
        ("en-IN", load_asset("dict_delta_en_IN.flc2")),
    ]
    .into_iter()
    .collect();

    let decoders: HashMap<&str, NativeDecoder> = deltas
        .iter()
        .map(|(&loc, dbytes)| {
            (
                loc,
                NativeDecoder::from_bytes(
                    core_bytes.clone(),
                    Some(dbytes.clone()),
                    Some(flb2_bytes.clone()),
                )
                .expect("decoder init"),
            )
        })
        .collect();

    let corpora = [
        "baseline_tap_corpus.json",
        "baseline_glide_corpus.json",
        "baseline_bloom_corpus.json",
    ];
    let mut outcomes = Vec::new();
    let now_ms = 1_700_000_000_000i64;

    for name in corpora {
        let json = JsonParser::parse(&load_corpus(name));
        let cases = json
            .as_obj()
            .and_then(|o| o.get("cases"))
            .and_then(|v| v.as_arr())
            .expect("cases array");
        for case_val in cases {
            let obj = case_val.as_obj().expect("case obj");
            let id = obj.get("id").and_then(|v| v.as_str()).unwrap_or("");
            let split = obj.get("split").and_then(|v| v.as_str()).unwrap_or("tuning").to_string();
            let mode = obj.get("mode").and_then(|v| v.as_str()).unwrap_or("TAP").to_string();
            let locale = obj.get("localeTag").and_then(|v| v.as_str()).unwrap_or("en-US");
            let prev = obj.get("previousWord").and_then(|v| v.as_str());
            let two = obj.get("twoWordsBack").and_then(|v| v.as_str());
            let typed = obj.get("typedText").and_then(|v| v.as_str()).unwrap_or("");
            let expected = obj.get("expectedWord").and_then(|v| v.as_str()).unwrap_or("");
            let expect_ac = obj.get("expectAutoCommit").and_then(|v| v.as_bool()).unwrap_or(false);
            let is_bloom = obj.get("isBloomAdaptationCase").and_then(|v| v.as_bool()).unwrap_or(false);
            let tags: Vec<String> = obj
                .get("tags")
                .and_then(|v| v.as_arr())
                .map(|arr| {
                    arr.iter()
                        .filter_map(|t| t.as_str().map(|s| s.to_string()))
                        .collect()
                })
                .unwrap_or_default();

            let decoder = decoders.get(locale).unwrap_or_else(|| &decoders["en-US"]);
            if is_bloom {
                decoder.clear_bloom();
                if let Some(setup) = obj.get("bloomSetup").and_then(|v| v.as_obj()) {
                    let s_prev = setup.get("previousWord").and_then(|v| v.as_str());
                    let s_two = setup.get("twoWordsBack").and_then(|v| v.as_str());
                    let s_typed = setup.get("typedWord").and_then(|v| v.as_str()).unwrap_or("");
                    let s_rej = setup.get("rejectedCorrection").and_then(|v| v.as_str()).unwrap_or("");
                    decoder.record_override_or_revert(
                        s_typed,
                        s_rej,
                        s_prev,
                        s_two,
                        now_ms,
                        PrivacyMode::Normal,
                    );
                }
            }

            let opts = DecodeOptions {
                max_candidates: 3,
                auto_correct_enabled: true,
                starts_clause: prev.is_none(),
                cap_sentence: expected.chars().next().is_some_and(|c| c.is_uppercase()),
                privacy_mode: PrivacyMode::Normal,
                now_ms,
            };

            let start = Instant::now();
            let resp = if mode == "GLIDE" {
                let gsamples: Vec<GlideSample> = obj
                    .get("glideSamples")
                    .and_then(|v| v.as_arr())
                    .map(|arr| {
                        arr.iter()
                            .filter_map(|s| s.as_obj())
                            .map(|m| GlideSample {
                                x: m.get("x").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
                                y: m.get("y").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
                                timestamp_ms: m.get("uptimeMs").and_then(|v| v.as_f64()).unwrap_or(0.0) as i64,
                            })
                            .collect()
                    })
                    .unwrap_or_default();
                decoder.decode_glide(&gsamples, prev, two, opts)
            } else {
                let tsamples: Vec<TapSample> = obj
                    .get("tapSamples")
                    .and_then(|v| v.as_arr())
                    .map(|arr| {
                        arr.iter()
                            .filter_map(|s| s.as_obj())
                            .map(|m| TapSample {
                                ch: m
                                    .get("char")
                                    .and_then(|v| v.as_str())
                                    .and_then(|s| s.chars().next())
                                    .unwrap_or('\0') as u16,
                                offset_x: m.get("offsetX").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
                                offset_y: m.get("offsetY").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32,
                                timestamp_ms: m.get("uptimeMs").and_then(|v| v.as_f64()).unwrap_or(0.0) as i64,
                            })
                            .collect()
                    })
                    .unwrap_or_default();
                decoder.decode_tap(typed, prev, two, &tsamples, opts)
            };
            let ms = start.elapsed().as_secs_f64() * 1000.0;

            let matches = |actual: &str| {
                if expected.chars().any(|c| c.is_uppercase()) {
                    actual == expected
                } else {
                    actual.eq_ignore_ascii_case(expected)
                }
            };
            let top1 = resp.candidates.first().is_some_and(|c| matches(&c.text));
            let top3 = resp.candidates.iter().take(3).any(|c| matches(&c.text));
            let ac = simulate_policy_auto_commit(&resp);
            let fpr = !expect_ac
                && ac
                    .as_deref()
                    .is_some_and(|w| !w.eq_ignore_ascii_case(typed));
            let bloom_ok = if !is_bloom {
                false
            } else if expect_ac {
                ac.as_deref().is_some_and(matches)
            } else {
                !fpr && top1
            };

            if !top1 {
                let got: Vec<&str> = resp.candidates.iter().map(|c| c.text.as_str()).collect();
                println!("MISS {id} ({mode} {locale} typed={typed:?} prev={prev:?}): expected={expected:?}, got={got:?}");
            }

            if is_bloom {
                decoder.clear_bloom();
            }

            outcomes.push(CaseOutcome {
                mode,
                split,
                tags,
                top1,
                top3,
                fpr,
                is_bloom,
                bloom_ok,
                ms,
            });
        }
    }

    println!("=== TrajectoryReplayHarness Report [rust_fluxboard_core] ===");
    println!(
        "{:<20} {:>5} {:>7} {:>7} {:>7} {:>6} {:>7} {:>7} {:>7} {:>7} {:>7} {:>7}",
        "slice", "n", "top1", "top3", "fpr", "bloom", "tapP50", "tapP95", "tapP99", "gldP50", "gldP95", "gldP99"
    );
    println!("{}", "-".repeat(104));
    let all_refs: Vec<&CaseOutcome> = outcomes.iter().collect();
    print_metrics_row("overall", &all_refs);

    let mut by_split: BTreeMap<String, Vec<&CaseOutcome>> = BTreeMap::new();
    let mut by_tag: BTreeMap<String, Vec<&CaseOutcome>> = BTreeMap::new();
    for r in &outcomes {
        by_split.entry(r.split.clone()).or_default().push(r);
        for t in &r.tags {
            by_tag.entry(t.clone()).or_default().push(r);
        }
    }
    for (k, v) in &by_split {
        print_metrics_row(&format!("split:{k}"), v);
    }
    for (k, v) in &by_tag {
        print_metrics_row(&format!("tag:{k}"), v);
    }

    let mut tap_ms: Vec<f64> = outcomes.iter().filter(|r| r.mode == "TAP").map(|r| r.ms).collect();
    let mut gld_ms: Vec<f64> = outcomes.iter().filter(|r| r.mode == "GLIDE").map(|r| r.ms).collect();
    tap_ms.sort_by(|a, b| a.total_cmp(b));
    gld_ms.sort_by(|a, b| a.total_cmp(b));
    let tap_p95 = percentile(&tap_ms, 0.95);
    let gld_p95 = percentile(&gld_ms, 0.95);

    let bloom_total = outcomes.iter().filter(|r| r.is_bloom).count();
    let bloom_pass = outcomes.iter().filter(|r| r.is_bloom && r.bloom_ok).count();
    assert_eq!(bloom_pass, bloom_total, "All Bloom dual-context cases must pass");

    assert!(tap_p95 <= 10.0, "p95 tap latency {tap_p95:.2}ms exceeded 10ms budget");
    assert!(gld_p95 <= 25.0, "p95 glide latency {gld_p95:.2}ms exceeded 25ms budget");
}
