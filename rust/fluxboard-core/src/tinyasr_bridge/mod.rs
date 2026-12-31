// Engineered by uncoalesced

//! Safe Rust bridge wrapping Telegram's Apache-2.0 `tinyasr` engine for FluxBoard.
//!
//! Ownership and lifetime safety:
//! - Loaded `tinyasr::Models` instances live behind `Arc<tinyasr::Models>`.
//! - Each live `SessionEntry` retains its own `Arc<tinyasr::Models>` clone alongside the
//!   `tinyasr::Session<'static>` created from that pinned allocation, and its `Drop` impl
//!   explicitly drops the `Session` before the `Arc<Models>`.
//! - Unloading a model handle removes it from the global handle table immediately without
//!   invalidating any in-flight session, preventing use-after-free on abrupt IME shutdown
//!   or rapid mic toggles.

pub mod jni;

use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

use tinyasr::{Event, Models, Options, Session, Word, DEFAULT_BEAM};

struct ModelSlot {
    models: Arc<Models>,
    configured_threads: usize,
}

struct SessionEntry {
    // Field order matters AND Drop explicitly drops `session` before `_model`.
    session: Option<Session<'static>>,
    _model: Arc<Models>,
}

// SAFETY: `SessionEntry` is always accessed exclusively under its per-session `Mutex`.
// `tinyasr::Session` holds no thread-local state that cannot move between threads when
// synchronized, and its underlying `Arc<Models>` is immutable and outlives `session`.
unsafe impl Send for SessionEntry {}

impl Drop for SessionEntry {
    fn drop(&mut self) {
        // Explicitly drop the borrowing session before `_model` is released.
        self.session.take();
    }
}

static NEXT_MODEL_HANDLE: AtomicI64 = AtomicI64::new(1);
static NEXT_SESSION_HANDLE: AtomicI64 = AtomicI64::new(1);

static MODEL_HANDLES: OnceLock<Mutex<HashMap<i64, Arc<Mutex<ModelSlot>>>>> = OnceLock::new();
static SESSION_HANDLES: OnceLock<Mutex<HashMap<i64, Arc<Mutex<SessionEntry>>>>> = OnceLock::new();

fn model_handles() -> &'static Mutex<HashMap<i64, Arc<Mutex<ModelSlot>>>> {
    MODEL_HANDLES.get_or_init(|| Mutex::new(HashMap::new()))
}

fn session_handles() -> &'static Mutex<HashMap<i64, Arc<Mutex<SessionEntry>>>> {
    SESSION_HANDLES.get_or_init(|| Mutex::new(HashMap::new()))
}

/// Validates that `lang` is a single non-empty language code supported by the loaded pack.
pub fn validate_single_language(lang: &str, supported: &[&str]) -> Result<String, String> {
    let trimmed = lang.trim();
    if trimmed.is_empty() {
        return Err(format!(
            "language code must not be empty; supported: {}",
            supported.join(", ")
        ));
    }
    if trimmed.contains([',', ';', ' ', '|', '+']) {
        return Err(format!(
            "exactly one language code is required (got '{trimmed}'); supported: {}",
            supported.join(", ")
        ));
    }
    let eq_norm = |a: &str, b: &str| {
        a.len() == b.len()
            && a.bytes().zip(b.bytes()).all(|(x, y)| {
                x.eq_ignore_ascii_case(&y)
                    || (matches!(x, b'-' | b'_') && matches!(y, b'-' | b'_'))
            })
    };
    if let Some(matched) = supported.iter().find(|c| eq_norm(c, trimmed)) {
        return Ok((*matched).to_string());
    }
    if let Some(matched) = supported.iter().find(|c| {
        c.split(['-', '_'])
            .next()
            .is_some_and(|base| eq_norm(base, trimmed))
    }) {
        return Ok((*matched).to_string());
    }
    Err(format!(
        "language '{trimmed}' is not supported by this pack (supported: {})",
        supported.join(", ")
    ))
}

/// Reads Android/Linux CPU capacities from `/sys/devices/system/cpu/cpuN/cpu_capacity`
/// and returns indices of big cores whose capacity is >= 90% of the maximum capacity.
pub fn detect_big_cores() -> Vec<usize> {
    let mut caps: Vec<(usize, u32)> = Vec::new();
    let mut max_cap: u32 = 0;

    for cpu in 0..256usize {
        let path = format!("/sys/devices/system/cpu/cpu{cpu}/cpu_capacity");
        let Ok(content) = std::fs::read_to_string(&path) else {
            if cpu == 0 {
                return Vec::new();
            }
            break;
        };
        let cap = content.trim().parse::<u32>().unwrap_or(0);
        if cap > max_cap {
            max_cap = cap;
        }
        caps.push((cpu, cap));
    }

    if max_cap == 0 {
        return Vec::new();
    }

    caps.into_iter()
        .filter(|&(_, cap)| cap.saturating_mul(10) >= max_cap.saturating_mul(9))
        .map(|(cpu, _)| cpu)
        .collect()
}

/// Pins the current thread to Android/Linux big cores via `sched_setaffinity`.
/// Returns the number of big cores pinned, or 0 if sysfs is unavailable.
pub fn pin_current_thread_to_big_cores() -> usize {
    #[cfg(any(target_os = "android", target_os = "linux"))]
    {
        let big = detect_big_cores();
        if big.is_empty() {
            return 0;
        }
        unsafe {
            let mut set: libc::cpu_set_t = std::mem::zeroed();
            libc::CPU_ZERO(&mut set);
            let mut count = 0usize;
            for cpu in big {
                if cpu < libc::CPU_SETSIZE as usize {
                    libc::CPU_SET(cpu, &mut set);
                    count += 1;
                }
            }
            if count > 0 {
                let _ = libc::sched_setaffinity(0, std::mem::size_of::<libc::cpu_set_t>(), &set);
            }
            count
        }
    }
    #[cfg(not(any(target_os = "android", target_os = "linux")))]
    {
        0
    }
}

/// Resolves the inference thread count from detected big cores with a safe 2..=4 fallback.
pub fn resolve_thread_count(big_cores: usize, available_cores: usize) -> usize {
    if big_cores > 0 {
        return big_cores.clamp(1, 8);
    }
    if available_cores <= 1 {
        1
    } else {
        available_cores.clamp(2, 4)
    }
}

/// Loads `.tzf` and `silero_vad.onnx` via disk-streaming load (`Models::load_file`).
/// `tinypar` paragraph splitting is intentionally left disabled for IME dictation.
pub fn load_model(asr_path: &str, vad_path: &str) -> Result<i64, String> {
    if asr_path.trim().is_empty() {
        return Err("asr model path is empty".to_string());
    }
    if vad_path.trim().is_empty() {
        return Err("vad model path is empty".to_string());
    }
    let models = Models::load_file(asr_path, vad_path)
        .map_err(|e| format!("failed to load tinyasr model: {e}"))?;
    let slot = Arc::new(Mutex::new(ModelSlot {
        models: Arc::new(models),
        configured_threads: 1,
    }));
    let mut map = model_handles()
        .lock()
        .map_err(|_| "tinyasr model table lock poisoned".to_string())?;
    let id = NEXT_MODEL_HANDLE.fetch_add(1, Ordering::Relaxed);
    map.insert(id, slot);
    Ok(id)
}

/// Pins the calling thread to big cores and configures tinyasr's thread pool.
/// Returns the configured thread count.
pub fn configure_threads(model_handle: i64) -> Result<i32, String> {
    if model_handle <= 0 {
        return Err("invalid tinyasr model handle".to_string());
    }
    let slot_arc = {
        let map = model_handles()
            .lock()
            .map_err(|_| "tinyasr model table lock poisoned".to_string())?;
        map.get(&model_handle)
            .cloned()
            .ok_or_else(|| "tinyasr model handle not found".to_string())?
    };

    let big = pin_current_thread_to_big_cores();
    let avail = std::thread::available_parallelism()
        .map(|n| n.get())
        .unwrap_or(2);
    let threads = resolve_thread_count(big, avail);

    let mut slot = slot_arc
        .lock()
        .map_err(|_| "tinyasr model slot lock poisoned".to_string())?;
    if let Some(models_mut) = Arc::get_mut(&mut slot.models) {
        models_mut.set_threads(threads);
        slot.configured_threads = threads;
    }
    Ok(slot.configured_threads as i32)
}

/// Returns the list of language codes supported by the loaded pack.
pub fn supported_languages(model_handle: i64) -> Result<Vec<String>, String> {
    if model_handle <= 0 {
        return Err("invalid tinyasr model handle".to_string());
    }
    let slot_arc = {
        let map = model_handles()
            .lock()
            .map_err(|_| "tinyasr model table lock poisoned".to_string())?;
        map.get(&model_handle)
            .cloned()
            .ok_or_else(|| "tinyasr model handle not found".to_string())?
    };
    let slot = slot_arc
        .lock()
        .map_err(|_| "tinyasr model slot lock poisoned".to_string())?;
    Ok(slot
        .models
        .langs()
        .into_iter()
        .map(|s| s.to_string())
        .collect())
}

/// Starts a live TinyASR streaming session for a single validated language code.
pub fn session_start(model_handle: i64, lang_code: &str, beam_width: i32) -> Result<i64, String> {
    if model_handle <= 0 {
        return Err("invalid tinyasr model handle".to_string());
    }
    // Pin calling decode worker thread so lazy tinyasr worker threads inherit big-core affinity.
    let _ = pin_current_thread_to_big_cores();

    let model_arc = {
        let slot_arc = {
            let map = model_handles()
                .lock()
                .map_err(|_| "tinyasr model table lock poisoned".to_string())?;
            map.get(&model_handle)
                .cloned()
                .ok_or_else(|| "tinyasr model handle not found".to_string())?
        };
        let slot = slot_arc
            .lock()
            .map_err(|_| "tinyasr model slot lock poisoned".to_string())?;
        Arc::clone(&slot.models)
    };

    let langs = model_arc.langs();
    let canonical_lang = validate_single_language(lang_code, &langs)?;

    let mut opt = Options::default();
    opt.beam = if beam_width > 0 {
        beam_width as usize
    } else {
        DEFAULT_BEAM
    };

    // SAFETY: `model_arc` is stored inside `SessionEntry` alongside `session`, and `SessionEntry::drop`
    // guarantees `session` is dropped before `_model` is dropped. `Arc<Models>` keeps `Models` at a
    // stable heap address for the lifetime of `SessionEntry`.
    let model_ref: &'static Models = unsafe { &*(Arc::as_ptr(&model_arc)) };
    let session = Session::new(model_ref, &canonical_lang, opt)?;

    let entry = Arc::new(Mutex::new(SessionEntry {
        session: Some(session),
        _model: model_arc,
    }));

    let mut map = session_handles()
        .lock()
        .map_err(|_| "tinyasr session table lock poisoned".to_string())?;
    let id = NEXT_SESSION_HANDLE.fetch_add(1, Ordering::Relaxed);
    map.insert(id, entry);
    Ok(id)
}

/// Feeds 16 kHz mono float32 PCM samples in `[-1.0, 1.0]` into the live session and
/// returns a JSON payload describing committed/partial/EOU updates.
pub fn session_feed(session_handle: i64, pcm: &[f32]) -> Result<String, String> {
    if session_handle <= 0 {
        return Ok(empty_events_json());
    }
    let entry_arc = {
        let map = session_handles()
            .lock()
            .map_err(|_| "tinyasr session table lock poisoned".to_string())?;
        match map.get(&session_handle) {
            Some(e) => Arc::clone(e),
            None => return Ok(empty_events_json()),
        }
    };
    let mut entry = entry_arc
        .lock()
        .map_err(|_| "tinyasr session lock poisoned".to_string())?;
    let Some(session) = entry.session.as_mut() else {
        return Ok(empty_events_json());
    };
    let events = session.push(pcm);
    Ok(events_to_json(&events))
}

/// Finishes the live session, triggering TinyASR's full-context second pass, and
/// returns finalized punctuated/capitalized text in the JSON payload.
pub fn session_finish(session_handle: i64) -> Result<String, String> {
    if session_handle <= 0 {
        return Ok(empty_events_json());
    }
    let entry_arc = {
        let map = session_handles()
            .lock()
            .map_err(|_| "tinyasr session table lock poisoned".to_string())?;
        match map.get(&session_handle) {
            Some(e) => Arc::clone(e),
            None => return Ok(empty_events_json()),
        }
    };
    let mut entry = entry_arc
        .lock()
        .map_err(|_| "tinyasr session lock poisoned".to_string())?;
    let Some(session) = entry.session.as_mut() else {
        return Ok(empty_events_json());
    };
    let events = session.finish();
    Ok(events_to_json(&events))
}

/// Idempotent, null-safe session teardown.
pub fn session_destroy(session_handle: i64) {
    if session_handle <= 0 {
        return;
    }
    let removed = session_handles()
        .lock()
        .ok()
        .and_then(|mut map| map.remove(&session_handle));
    if let Some(entry_arc) = removed {
        if let Ok(mut entry) = entry_arc.lock() {
            entry.session.take();
        }
    }
}

/// Idempotent, null-safe model unload. In-flight sessions retain their `Arc<Models>`
/// until destroyed so abrupt shutdown cannot cause use-after-free.
pub fn unload_model(model_handle: i64) {
    if model_handle <= 0 {
        return;
    }
    if let Ok(mut map) = model_handles().lock() {
        map.remove(&model_handle);
    }
}

fn empty_events_json() -> String {
    r#"{"committed":"","partial":"","open":"","tail":"","has_commit":false,"is_replace":false,"has_partial":false,"eou":false,"eou_p":0.000}"#.to_string()
}

fn append_words(out: &mut String, words: &[Word]) {
    for w in words {
        if !w.join && !out.is_empty() {
            out.push(' ');
        }
        out.push_str(&w.text);
    }
}

fn json_escape(s: &str, out: &mut String) {
    out.push('"');
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => {
                use std::fmt::Write;
                let _ = write!(out, "\\u{:04x}", c as u32);
            }
            c => out.push(c),
        }
    }
    out.push('"');
}

/// Serializes TinyASR events into a compact JSON object consumed by Kotlin `TinyAsrEngine`.
pub fn events_to_json(events: &[Event]) -> String {
    let mut committed = String::new();
    let mut has_commit = false;
    let mut is_replace = false;
    let mut open_text = String::new();
    let mut tail_text = String::new();
    let mut partial_text = String::new();
    let mut has_partial = false;
    let mut eou = false;
    let mut eou_p: f32 = 0.0;

    for ev in events {
        match ev {
            Event::Commit(words) => {
                if !words.is_empty() {
                    append_words(&mut committed, words);
                    has_commit = true;
                }
            }
            Event::Replace(words) => {
                committed.clear();
                append_words(&mut committed, words);
                has_commit = !committed.is_empty();
                is_replace = true;
            }
            Event::Partial { open, tail } => {
                open_text.clear();
                tail_text.clear();
                partial_text.clear();
                append_words(&mut open_text, open);
                append_words(&mut tail_text, tail);
                append_words(&mut partial_text, open);
                append_words(&mut partial_text, tail);
                has_partial = true;
            }
            Event::Eou { p, .. } => {
                eou_p = *p;
                if *p > 0.5 {
                    eou = true;
                }
            }
        }
    }

    let safe_p = if eou_p.is_finite() { eou_p } else { 0.0 };
    let mut out = String::with_capacity(
        committed.len() + partial_text.len() + open_text.len() + tail_text.len() + 128,
    );
    out.push_str("{\"committed\":");
    json_escape(&committed, &mut out);
    out.push_str(",\"partial\":");
    json_escape(&partial_text, &mut out);
    out.push_str(",\"open\":");
    json_escape(&open_text, &mut out);
    out.push_str(",\"tail\":");
    json_escape(&tail_text, &mut out);
    out.push_str(",\"has_commit\":");
    out.push_str(if has_commit { "true" } else { "false" });
    out.push_str(",\"is_replace\":");
    out.push_str(if is_replace { "true" } else { "false" });
    out.push_str(",\"has_partial\":");
    out.push_str(if has_partial { "true" } else { "false" });
    out.push_str(",\"eou\":");
    out.push_str(if eou { "true" } else { "false" });
    out.push_str(",\"eou_p\":");
    out.push_str(&format!("{safe_p:.3}"));
    out.push('}');
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validate_single_language_enforces_exact_single_code() {
        let supported = ["en", "ru", "uk"];
        assert_eq!(validate_single_language("en", &supported), Ok("en".to_string()));
        assert_eq!(validate_single_language(" EN ", &supported), Ok("en".to_string()));
        assert!(validate_single_language("", &supported).is_err());
        assert!(validate_single_language("   ", &supported).is_err());
        assert!(validate_single_language("en,ru", &supported).is_err());
        assert!(validate_single_language("en ru", &supported).is_err());
        assert!(validate_single_language("de", &supported).is_err());
    }

    #[test]
    fn resolve_thread_count_uses_big_cores_or_safe_fallback() {
        assert_eq!(resolve_thread_count(2, 8), 2);
        assert_eq!(resolve_thread_count(4, 8), 4);
        assert_eq!(resolve_thread_count(0, 8), 4);
        assert_eq!(resolve_thread_count(0, 2), 2);
        assert_eq!(resolve_thread_count(0, 1), 1);
    }

    #[test]
    fn events_to_json_joins_words_and_escapes_strings() {
        let events = vec![
            Event::Commit(vec![
                Word {
                    text: "Hello,".to_string(),
                    start: 0.0,
                    end: 0.4,
                    join: false,
                },
                Word {
                    text: "\"world\"!".to_string(),
                    start: 0.4,
                    end: 0.9,
                    join: false,
                },
            ]),
            Event::Partial {
                open: vec![Word {
                    text: "Testing".to_string(),
                    start: 1.0,
                    end: 1.3,
                    join: false,
                }],
                tail: vec![Word {
                    text: "...".to_string(),
                    start: 1.3,
                    end: 1.5,
                    join: true,
                }],
            },
            Event::Eou { at: 1.5, p: 0.875 },
        ];
        let json = events_to_json(&events);
        assert!(json.contains(r#""committed":"Hello, \"world\"!""#));
        assert!(json.contains(r#""partial":"Testing...""#));
        assert!(json.contains(r#""has_commit":true"#));
        assert!(json.contains(r#""is_replace":false"#));
        assert!(json.contains(r#""has_partial":true"#));
        assert!(json.contains(r#""eou":true"#));
        assert!(json.contains(r#""eou_p":0.875"#));
    }

    #[test]
    fn events_to_json_sets_is_replace_on_replace_event() {
        let events = vec![
            Event::Commit(vec![Word {
                text: "draft".to_string(),
                start: 0.0,
                end: 0.3,
                join: false,
            }]),
            Event::Replace(vec![
                Word {
                    text: "Final".to_string(),
                    start: 0.0,
                    end: 0.4,
                    join: false,
                },
                Word {
                    text: "text.".to_string(),
                    start: 0.4,
                    end: 0.8,
                    join: false,
                },
            ]),
        ];
        let json = events_to_json(&events);
        assert!(json.contains(r#""committed":"Final text.""#));
        assert!(json.contains(r#""has_commit":true"#));
        assert!(json.contains(r#""is_replace":true"#));
        assert!(empty_events_json().contains(r#""is_replace":false"#));
    }

    #[test]
    fn destroy_and_unload_are_idempotent_and_null_safe() {
        session_destroy(0);
        session_destroy(-1);
        session_destroy(999_999);
        unload_model(0);
        unload_model(-1);
        unload_model(999_999);
        assert_eq!(session_feed(0, &[0.0; 160]).unwrap(), empty_events_json());
        assert_eq!(session_finish(0).unwrap(), empty_events_json());
    }
}
