# Engineered by uncoalesced
"""Build FluxBoard's two-tier shared core + 5 regional delta tries in `"FLC2"` format.

All sources are strictly Apache-2.0, MIT, or Public Domain / CC0:
- AOSP LatinIME wordlists (`en_US`, `en_GB`) [Apache-2.0] -- primary keyboard frequencies
- SCOWL 2020.12.07 levels 10..70 + VarCon [MIT-like / Public Domain / Ispell BSD-3-like]
  (HARD CAP at level 70; levels 80 and 95 are never read)
- 12Dicts 6.0.2 (`2of12inf.txt`, `3of6game.txt`) [Public Domain]
- CSpell English additional & software terms [MIT]
- US Census 1990 names [Public Domain] + optional CC0 Wikidata names + curated names [MIT]
- Formal Indian English delta (`build_en_in_dict.py`) [MIT, repo-authored; zero Hinglish/slang]

Output (`keyboard-core/src/main/assets/`):
- `dict_en_core.flc2`
- `dict_delta_en_US.flc2`
- `dict_delta_en_GB.flc2`
- `dict_delta_en_AU.flc2`
- `dict_delta_en_CA.flc2`
- `dict_delta_en_IN.flc2` (pre-merged `en_GB` delta + formal `en_IN` delta)

`"FLC2"` binary layout (all integers little-endian):
  Header (16 bytes):
    [4] "FLC2"
    [1] version = 2
    [1] flags (bit0 = is_delta)
    [2] reserved = 0
    [4] node_count: u32
    [4] root_offset: u32 (16)
  Node:
    [1] freq: u8
    [1] node_flags: u8
          0x01 IS_TERMINAL
          0x02 IS_TIER1
          0x04 IS_PROPER_NOUN
          0x08 IS_CONTRACTION
          0x10 IS_SUPPRESSED
          0x20 IS_VARIANT_PREFERRED
    [1] child_count: u8
    child_count * ([2] char_u16_le + [3] child_offset_u24_le), sorted by char_u16 ascending
"""

import argparse
from collections import deque
import os
import re
import struct
import sys

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
sys.path.insert(0, SCRIPT_DIR)

from build_en_in_dict import get_en_in_entries  # noqa: E402
from build_names_dict import TYPO_BLOCKLIST, load_all_proper_nouns  # noqa: E402

# FLC2 node flags
FLAG_TERMINAL = 0x01
FLAG_TIER1 = 0x02
FLAG_PROPER_NOUN = 0x04
FLAG_CONTRACTION = 0x08
FLAG_SUPPRESSED = 0x10
FLAG_VARIANT_PREFERRED = 0x20

# Strict SCOWL cap: never read level 80 or 95!
SCOWL_LEVELS_ALL = (10, 20, 35, 40, 50, 55, 60, 70)
SCOWL_LEVELS_TIER1 = (10, 20, 35, 40, 50, 55, 60)

TIER1_MIN_FREQ = 20
TIER1_MAX_FREQ = 255
TIER2_MIN_FREQ = 1
TIER2_MAX_FREQ = 19

MAX_U24 = 0xFFFFFF
HEADER_SIZE = 16

# Closed grammatical class of English contractions (MIT, repo-authored).
CONTRACTIONS = (
    "ain't", "aren't", "can't", "couldn't", "didn't", "doesn't", "don't", "hadn't",
    "hasn't", "haven't", "isn't", "mightn't", "mustn't", "needn't", "shan't",
    "shouldn't", "wasn't", "weren't", "won't", "wouldn't",
    "i'm", "you're", "we're", "they're",
    "i've", "you've", "we've", "they've", "could've", "should've", "would've", "must've",
    "i'll", "you'll", "he'll", "she'll", "it'll", "we'll", "they'll", "that'll",
    "there'll", "who'll",
    "i'd", "you'd", "he'd", "she'd", "it'd", "we'd", "they'd", "that'd", "there'd", "who'd",
    "he's", "she's", "it's", "that's", "there's", "here's", "what's", "who's", "let's",
    "where's", "when's", "how's", "why's", "one's", "nobody's", "everyone's",
    "o'clock", "y'all", "ma'am",
)
BARE_TO_CONTRACTION = {c.replace("'", ""): c for c in CONTRACTIONS}

# Curated modern everyday words guaranteed in Tier 1 (CSpell MIT / standard modern English).
MODERN_TIER1_WORDS = (
    "podcast", "podcasts", "podcasting", "emoji", "emojis", "selfie", "selfies",
    "wifi", "bluetooth", "streaming", "livestream", "hashtag", "hashtags",
    "app", "apps", "smartphone", "smartphones", "tablet", "tablets", "emoji",
    "blog", "blogs", "blogger", "blogging", "vlog", "vlogs", "vlogger",
    "meme", "memes", "self", "screenshot", "screenshots", "playlist", "playlists",
    "download", "downloads", "downloaded", "downloading", "upload", "uploads",
    "uploaded", "uploading", "backup", "backups", "login", "logout", "signup",
    "onboarding", "offline", "online", "cloud", "chatbot", "avatar", "avatars",
    "username", "usernames", "passcode", "passkey", "biometric", "autofill",
    "autocorrect", "keyboard", "keyboards", "swipe", "swiped", "swiping",
    "github", "kotlin", "android", "linux", "gradle", "kotlin", "json", "yaml",
    "async", "await", "regex", "api", "sdk", "cli", "gui", "url", "urls", "vpn",
    "emoji", "pandemic", "lockdown", "telehealth", "hybrid", "remote",
    "fintech", "crypto", "blockchain", "startup", "startups", "freelance",
    "freelancer", "crowdfunding", "metadata", "dataset", "datasets", "microservice",
    "microservices", "webhook", "webhooks", "refactor", "refactored", "refactoring",
)

WORD_RE = re.compile(r"^[a-z]+(?:'[a-z]+)?$")


def is_valid_token(w):
    if not w or len(w) > 28:
        return False
    if len(w) == 1 and w not in ("a", "i"):
        return False
    if w in TYPO_BLOCKLIST:
        return False
    return bool(WORD_RE.match(w))


def parse_aosp_combined(path):
    """Parse AOSP LatinIME `.combined` file into (freqs, proper_hint, offensive).

    Returns:
      freqs: dict[lower_word -> max int freq 0..255]
      proper_hint: set of tokens seen only capitalized in AOSP (never lowercase)
      shortcuts: dict[bare_lower -> (target_lower, orig_freq)]
    """
    freqs = {}
    seen_lower = set()
    seen_upper = set()
    offensive = set()
    not_a_word = set()
    current_word = None
    current_freq = 0
    shortcuts = {}

    with open(path, "r", encoding="utf-8", errors="replace") as f:
        for raw in f:
            line = raw.strip()
            if line.startswith("word="):
                current_word = None
                parts = {}
                for item in line.split(","):
                    if "=" in item:
                        k, v = item.split("=", 1)
                        parts[k.strip()] = v.strip()
                word = parts.get("word", "")
                if not word:
                    continue
                try:
                    freq = int(parts.get("f", "0"))
                except ValueError:
                    freq = 0
                try:
                    orig_freq = int(parts.get("originalFreq", str(freq)))
                except ValueError:
                    orig_freq = freq

                lower = word.lower()
                if parts.get("not_a_word") == "true":
                    not_a_word.add(lower)
                    current_word = lower
                    current_freq = max(freq, orig_freq)
                    continue
                if parts.get("possibly_offensive") == "true":
                    offensive.add(lower)
                    continue
                if "nonword" in parts.get("flags", ""):
                    continue
                if not is_valid_token(lower):
                    continue

                if word[0].isupper() and word != lower:
                    seen_upper.add(lower)
                else:
                    seen_lower.add(lower)

                eff_freq = freq if freq > 0 else orig_freq
                if eff_freq > freqs.get(lower, -1):
                    freqs[lower] = eff_freq
            elif line.startswith("shortcut=") and current_word:
                if "f=whitelist" in line:
                    target = line.split(",", 1)[0].split("=", 1)[1].strip().lower()
                    if "'" in target and is_valid_token(target):
                        shortcuts[current_word] = (target, current_freq)

    for bad in offensive:
        freqs.pop(bad, None)

    proper_hint = seen_upper - seen_lower
    return freqs, proper_hint, shortcuts


def load_scowl_words(scowl_final_dir, prefixes, max_level=70):
    """Load SCOWL words strictly capped at `max_level <= 70`."""
    assert max_level <= 70, f"SCOWL hard cap violated: max_level={max_level} > 70"
    words = set()
    contractions = set()
    proper_nouns = set()

    for prefix in prefixes:
        for level in SCOWL_LEVELS_ALL:
            if level > max_level:
                continue
            path = os.path.join(scowl_final_dir, f"{prefix}.{level}")
            if not os.path.exists(path):
                continue
            is_contraction = prefix.endswith("-contractions")
            is_proper = prefix.endswith("-proper-names")
            with open(path, "r", encoding="latin-1") as f:
                for raw in f:
                    w = raw.strip().lower()
                    if not w or w.endswith("'s"):
                        continue
                    if not is_valid_token(w):
                        continue
                    words.add(w)
                    if is_contraction and "'" in w:
                        contractions.add(w)
                    if is_proper:
                        proper_nouns.add(w)
    return words, contractions, proper_nouns


def load_12dicts(dicts_dir):
    """Load Public Domain 12Dicts 6.0.2 (`2of12inf.txt`, `3of6game.txt`)."""
    words = set()
    candidates = [
        os.path.join(dicts_dir, "American", "2of12inf.txt"),
        os.path.join(dicts_dir, "International", "3of6game.txt"),
    ]
    for path in candidates:
        if not os.path.exists(path):
            continue
        with open(path, "r", encoding="latin-1") as f:
            for raw in f:
                # 12Dicts marks annotations with trailing %, !, $, =, &, #, etc.
                w = raw.strip().rstrip("%!$=&#+~").lower()
                if is_valid_token(w):
                    words.add(w)
    return words


def load_cspell_words(sources_dir):
    """Load MIT-licensed CSpell additional words and clean alphabetic software terms."""
    words = set()
    for fn in ("cspell_additional_words.txt", "cspell_en_GB_additional.txt", "cspell_softwareTerms.txt"):
        path = os.path.join(sources_dir, fn)
        if not os.path.exists(path):
            continue
        with open(path, "r", encoding="utf-8", errors="replace") as f:
            for raw in f:
                w = raw.strip()
                if not w or w.startswith("#") or w.startswith("!"):
                    continue
                if w.startswith("'") or " " in w or "-" in w or "/" in w:
                    continue
                # Skip hex/leet noise in softwareTerms.txt
                if not w.isascii() or not all(c.isalpha() or c == "'" for c in w):
                    continue
                wl = w.lower()
                if len(wl) < 3 and wl not in ("ai", "go", "io", "os", "ui", "ux", "vr", "ar", "ci", "cd", "db", "vm"):
                    continue
                if is_valid_token(wl):
                    words.add(wl)
    return words


def parse_varcon(varcon_path, max_level=70):
    """Parse VarCon into per-locale `(preferred_word, set_of_other_variants)` mappings.

    Locale keys:
      'A' -> en_US
      'B' -> en_GB (and base for en_IN)
      'C' -> en_CA
      'D' -> en_AU
    Only considers entries up to SCOWL `max_level <= 70`.
    """
    assert max_level <= 70
    level_re = re.compile(r"\(level\s+(\d+)\)")
    current_level = 50
    records = []

    if not os.path.exists(varcon_path):
        return records

    with open(varcon_path, "r", encoding="utf-8", errors="replace") as f:
        for raw in f:
            line = raw.strip()
            if not line:
                continue
            if line.startswith("#"):
                m = level_re.search(line)
                if m:
                    current_level = int(m.group(1))
                else:
                    current_level = 50
                continue
            if current_level > max_level:
                continue
            # Preserve universal polysemous words: skip VarCon lines marked with sense splits (`| :1`)
            if "|" in line:
                continue
            main = line.strip()
            if "/" not in main:
                continue
            primary = {}  # code -> word
            all_words = set()
            for chunk in main.split("/"):
                if ":" not in chunk:
                    continue
                tags_str, word_str = chunk.split(":", 1)
                w = word_str.strip().lower()
                if not is_valid_token(w) or w.endswith("'s"):
                    continue
                all_words.add(w)
                for tag in tags_str.strip().split():
                    if tag in ("A", "B", "C", "D") and tag not in primary:
                        primary[tag] = w
            if len(all_words) < 2 or not primary:
                continue
            records.append((current_level, primary, all_words))
    return records


def build_flc2_bytes(entries, is_delta=False):
    """Build BFS-flattened little-endian `"FLC2"` trie bytes.

    `entries`: dict[word -> (freq_u8, node_flags_u8)]
    """
    class Node:
        __slots__ = ("children", "freq", "flags", "offset")

        def __init__(self):
            self.children = {}
            self.freq = 0
            self.flags = 0
            self.offset = 0

    root = Node()
    for word, (freq, flags) in entries.items():
        cur = root
        for ch in word:
            nxt = cur.children.get(ch)
            if nxt is None:
                nxt = Node()
                cur.children[ch] = nxt
            cur = nxt
        cur.flags = flags | FLAG_TERMINAL
        cur.freq = max(0, min(255, int(freq)))

    nodes = []
    queue = deque([root])
    while queue:
        node = queue.popleft()
        nodes.append(node)
        if len(node.children) > 255:
            sys.exit(f"Node has {len(node.children)} children; FLC2 allows 255.")
        for ch, child in sorted(node.children.items()):
            if ord(ch) > 0xFFFF:
                sys.exit(f"Non-BMP char U+{ord(ch):X} not supported in FLC2.")
            queue.append(child)

    offset = HEADER_SIZE
    for node in nodes:
        node.offset = offset
        offset += 3 + len(node.children) * 5

    if offset > MAX_U24:
        sys.exit(f"FLC2 trie exceeds u24 max offset: {offset} > {MAX_U24}")

    out = bytearray(offset)
    hdr_flags = 0x01 if is_delta else 0x00
    struct.pack_into("<4sBBHII", out, 0, b"FLC2", 2, hdr_flags, 0, len(nodes), HEADER_SIZE)

    for node in nodes:
        pos = node.offset
        items = sorted(node.children.items())
        struct.pack_into("<BBB", out, pos, node.freq, node.flags, len(items))
        pos += 3
        for ch, child in items:
            struct.pack_into("<H", out, pos, ord(ch))
            out[pos + 2 : pos + 5] = child.offset.to_bytes(3, "little", signed=False)
            pos += 5

    return bytes(out), len(nodes)


# Words that have distinct common meanings in all English dialects; never demote
# either spelling to Tier 2 solely due to a dialectal single-sense variant pair.
POLYSEMOUS_KEEP_TIER1 = frozenset({
    "check", "cheque", "tire", "tyre", "program", "programme",
    "license", "licence", "practice", "practise", "story", "storey",
    "meter", "metre", "draft", "draught", "curb", "kerb", "gage", "gauge",
    "mold", "mould", "plow", "plough", "ton", "tonne", "mom", "mum",
})


def build_regional_delta(
    locale_code,
    varcon_records,
    core_entries,
    dialect_preferred_words,
    other_dialect_words,
    extra_entries=None,
):
    """Construct delta dict[word -> (freq, flags)] overriding `core_entries`."""
    delta = {}

    # 1. VarCon spelling preference rules (exact regional overrides)
    for level, primary, all_words in varcon_records:
        # In VarCon, 'D' (Australian) inherits 'B' (British) when not separately specified.
        pref = primary.get(locale_code) or (primary.get("B") if locale_code == "D" else None)
        if not pref:
            continue
        # Determine target Tier 1 frequency from whichever variant is strongest in core
        max_core_freq = max((core_entries[w][0] for w in all_words if w in core_entries), default=0)
        pref_core = core_entries.get(pref)
        pref_preserved = (pref_core[1] & (FLAG_PROPER_NOUN | FLAG_CONTRACTION)) if pref_core else 0
        if max_core_freq >= TIER1_MIN_FREQ:
            target_freq = max(TIER1_MIN_FREQ, max_core_freq)
            pref_flags = FLAG_TERMINAL | FLAG_TIER1 | FLAG_VARIANT_PREFERRED | pref_preserved
        elif pref_core is not None and (pref_core[1] & FLAG_TIER1):
            target_freq = max(TIER1_MIN_FREQ, pref_core[0])
            pref_flags = FLAG_TERMINAL | FLAG_TIER1 | FLAG_VARIANT_PREFERRED | pref_preserved
        else:
            # Even low-frequency VarCon pairs still tag preference in Tier 2
            target_freq = max(TIER2_MIN_FREQ, min(TIER2_MAX_FREQ, max_core_freq or 10))
            pref_flags = FLAG_TERMINAL | FLAG_VARIANT_PREFERRED | pref_preserved

        if pref_core is None or pref_core[0] != target_freq or (pref_core[1] & FLAG_TIER1) != (pref_flags & FLAG_TIER1) or not (pref_core[1] & FLAG_VARIANT_PREFERRED):
            delta[pref] = (target_freq, pref_flags)

        for alt in all_words:
            if alt == pref or alt in POLYSEMOUS_KEEP_TIER1:
                continue
            # Only demote alternates that are not also marked primary for this locale
            alt_core = core_entries.get(alt)
            alt_preserved = (alt_core[1] & (FLAG_PROPER_NOUN | FLAG_CONTRACTION)) if alt_core else 0
            if alt_core is not None and (alt_core[1] & FLAG_TIER1):
                delta[alt] = (TIER2_MIN_FREQ, FLAG_TERMINAL | alt_preserved)
            elif alt not in delta:
                delta[alt] = (TIER2_MIN_FREQ, FLAG_TERMINAL | alt_preserved)

    # 2. SCOWL dialect-only words not already covered cleanly
    for w in dialect_preferred_words:
        if w in delta:
            continue
        c = core_entries.get(w)
        if c is not None and (c[1] & FLAG_TIER1):
            continue
        if w not in core_entries:
            delta[w] = (12, FLAG_TERMINAL)

    # 3. Demote pure foreign-dialect-only words that are not valid preferred forms here
    foreign_only = other_dialect_words - dialect_preferred_words
    for w in foreign_only:
        if w in delta or w in POLYSEMOUS_KEEP_TIER1:
            continue
        c = core_entries.get(w)
        if c is not None and (c[1] & FLAG_TIER1):
            preserved = c[1] & (FLAG_PROPER_NOUN | FLAG_CONTRACTION)
            delta[w] = (TIER2_MIN_FREQ, FLAG_TERMINAL | preserved)

    # 4. Locale-specific additions (e.g. formal Indian English merged on top of en_GB)
    if extra_entries:
        for w, (freq, is_proper) in extra_entries.items():
            c = core_entries.get(w)
            preserved = (c[1] & (FLAG_PROPER_NOUN | FLAG_CONTRACTION)) if c is not None else 0
            flags = FLAG_TERMINAL | FLAG_TIER1 | FLAG_VARIANT_PREFERRED | preserved
            if is_proper:
                flags |= FLAG_PROPER_NOUN
            base_freq = max(freq, c[0]) if (c is not None and (c[1] & FLAG_TIER1)) else freq
            delta[w] = (min(255, max(TIER1_MIN_FREQ, base_freq)), flags)

    return delta


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sources-dir", default=r"E:\gtmp\dict-sources")
    parser.add_argument(
        "--output-dir",
        default=os.path.join(REPO_ROOT, "keyboard-core", "src", "main", "assets"),
    )
    args = parser.parse_args()

    sdir = args.sources_dir
    out_dir = args.output_dir
    os.makedirs(out_dir, exist_ok=True)

    scowl_final = os.path.join(sdir, "scowl_2020", "scowl-2020.12.07", "final")
    varcon_path = os.path.join(sdir, "scowl_gh", "wordlist-rel-2020.12.07", "varcon", "varcon.txt")
    dicts_dir = os.path.join(sdir, "12dicts")

    print("1. Parsing AOSP LatinIME wordlists [Apache-2.0]...")
    aosp_us, proper_us, shortcuts_us = parse_aosp_combined(os.path.join(sdir, "en_US_wordlist.combined"))
    aosp_gb, proper_gb, shortcuts_gb = parse_aosp_combined(os.path.join(sdir, "en_GB_wordlist.combined"))
    print(f"   AOSP en_US: {len(aosp_us)} valid tokens, {len(shortcuts_us)} contraction shortcuts")
    print(f"   AOSP en_GB: {len(aosp_gb)} valid tokens, {len(shortcuts_gb)} contraction shortcuts")

    aosp_merged = {}
    for w, f in aosp_us.items():
        aosp_merged[w] = f
    for w, f in aosp_gb.items():
        if f > aosp_merged.get(w, -1):
            aosp_merged[w] = f
    aosp_proper_hints = proper_us & proper_gb

    print("2. Loading SCOWL 2020.12.07 (hard cap level <= 70)...")
    core_prefixes = (
        "english-words", "english-contractions", "english-proper-names",
        "american-words", "american-proper-names",
        "british-words", "british-proper-names",
        "australian-words", "australian-contractions", "australian-proper-names",
        "canadian-words", "canadian-contractions", "canadian-proper-names",
    )
    scowl_t1_words, scowl_t1_contr, scowl_t1_proper = load_scowl_words(scowl_final, core_prefixes, max_level=60)
    scowl_all_words, scowl_all_contr, scowl_all_proper = load_scowl_words(scowl_final, core_prefixes, max_level=70)
    print(f"   SCOWL <=60: {len(scowl_t1_words)} words; SCOWL <=70: {len(scowl_all_words)} words ({len(scowl_all_proper)} proper)")

    scowl_us, _, _ = load_scowl_words(scowl_final, ("american-words",), max_level=70)
    scowl_gb, _, _ = load_scowl_words(scowl_final, ("british-words",), max_level=70)
    scowl_au, _, _ = load_scowl_words(scowl_final, ("australian-words",), max_level=70)
    scowl_ca, _, _ = load_scowl_words(scowl_final, ("canadian-words",), max_level=70)

    print("3. Loading 12Dicts 6.0.2 [Public Domain]...")
    words_12d = load_12dicts(dicts_dir)
    print(f"   12Dicts 6.0.2: {len(words_12d)} valid tokens")

    print("4. Loading CSpell English & software terms [MIT]...")
    cspell_words = load_cspell_words(sdir)
    print(f"   CSpell MIT: {len(cspell_words)} valid tokens")

    print("5. Loading PD Census 1990 + curated global/Indian proper nouns...")
    proper_names = load_all_proper_nouns(sdir, max_surnames=20_000, max_given=6_000)
    print(f"   PD/CC0/MIT proper nouns: {len(proper_names)} tokens")

    print("6. Assembling two-tier shared core dictionary...")
    core_entries = {}
    all_contractions = set(CONTRACTIONS) | scowl_all_contr

    # A. Tier 1: AOSP keyboard-calibrated words intersecting SCOWL <= 60 (or modern curated list).
    #    Keep roughly 65k-75k highest-value Tier 1 entries (freq 20..255).
    tier1_candidates = []
    for w, afreq in aosp_merged.items():
        if w in scowl_t1_words and afreq >= 1:
            is_prop = (w in scowl_t1_proper or w in aosp_proper_hints) and w not in ("i", "a")
            is_contr = w in all_contractions
            tier1_candidates.append((w, afreq, is_prop, is_contr))
    tier1_candidates.sort(key=lambda x: (-x[1], x[0]))

    TIER1_TARGET = 70_000
    for w, afreq, is_prop, is_contr in tier1_candidates[:TIER1_TARGET]:
        # Scale AOSP freq into [20..255] linearly preserving AOSP ordering
        norm_f = max(TIER1_MIN_FREQ, min(TIER1_MAX_FREQ, afreq))
        flags = FLAG_TERMINAL | FLAG_TIER1
        if is_prop:
            flags |= FLAG_PROPER_NOUN
        if is_contr:
            flags |= FLAG_CONTRACTION
        core_entries[w] = (norm_f, flags)

    # B. Ensure all closed-class contractions are Tier 1 with real AOSP stripped frequency!
    all_shortcuts = {**shortcuts_gb, **shortcuts_us}
    for c in sorted(CONTRACTIONS):
        bare = c.replace("'", "")
        sf = all_shortcuts.get(bare, (c, 0))[1]
        af = max(aosp_merged.get(c, 0), aosp_merged.get(bare, 0), sf, 120)
        norm_f = max(TIER1_MIN_FREQ, min(TIER1_MAX_FREQ, af))
        core_entries[c] = (norm_f, FLAG_TERMINAL | FLAG_TIER1 | FLAG_CONTRACTION)

    # C. Ensure curated modern everyday terms are Tier 1.
    for w in MODERN_TIER1_WORDS:
        if w in core_entries and (core_entries[w][1] & FLAG_TIER1):
            continue
        af = max(aosp_merged.get(w, 0), 95)
        core_entries[w] = (max(TIER1_MIN_FREQ, min(TIER1_MAX_FREQ, af)), FLAG_TERMINAL | FLAG_TIER1)

    # D. Tier 2 tail (freq 1..19, IS_TIER1 = 0):
    #    1) Remaining SCOWL <= 70 words
    #    2) 12Dicts 6.0.2 inflectional tail
    #    3) Remaining clean AOSP words (recognition shield)
    #    4) Clean CSpell MIT words
    #    5) PD Census + curated proper nouns (with IS_PROPER_NOUN=1)
    def add_tier2(word, freq, is_proper=False, is_contr=False):
        if word in core_entries:
            # Never demote an existing Tier 1 word! Just enrich proper-noun/contraction metadata if appropriate
            return
        flags = FLAG_TERMINAL
        if is_proper:
            flags |= FLAG_PROPER_NOUN
        if is_contr:
            flags |= FLAG_CONTRACTION
        core_entries[word] = (max(TIER2_MIN_FREQ, min(TIER2_MAX_FREQ, freq)), flags)

    for w in scowl_all_words:
        af = aosp_merged.get(w, 0)
        t2_f = max(TIER2_MIN_FREQ, min(TIER2_MAX_FREQ, (af // 13) + 1))
        add_tier2(w, t2_f, is_proper=(w in scowl_all_proper), is_contr=(w in all_contractions))

    for w in words_12d:
        af = aosp_merged.get(w, 0)
        t2_f = max(TIER2_MIN_FREQ, min(TIER2_MAX_FREQ, (af // 13) + 1))
        add_tier2(w, t2_f)

    # Remaining AOSP words (avoid adding bare contractions missing apostrophes)
    for w, af in aosp_merged.items():
        if w in BARE_TO_CONTRACTION and w not in scowl_all_words:
            continue
        t2_f = max(TIER2_MIN_FREQ, min(TIER2_MAX_FREQ, (af // 13) + 1))
        add_tier2(w, t2_f, is_proper=(w in aosp_proper_hints))

    for w in cspell_words:
        add_tier2(w, 6)

    for w in proper_names:
        add_tier2(w, 8, is_proper=True)

    # Ensure core stats are reported cleanly
    t1_count = sum(1 for _, fl in core_entries.values() if fl & FLAG_TIER1)
    t2_count = len(core_entries) - t1_count
    prop_count = sum(1 for _, fl in core_entries.values() if fl & FLAG_PROPER_NOUN)
    contr_count = sum(1 for _, fl in core_entries.values() if fl & FLAG_CONTRACTION)
    print(f"   Core total={len(core_entries)} (Tier1={t1_count}, Tier2={t2_count}, Proper={prop_count}, Contr={contr_count})")

    # Write shared core trie
    core_bytes, core_nodes = build_flc2_bytes(core_entries, is_delta=False)
    core_path = os.path.join(out_dir, "dict_en_core.flc2")
    with open(core_path, "wb") as f:
        f.write(core_bytes)
    print(f"   Wrote {core_path}: {len(core_bytes)} bytes ({len(core_bytes)/1024/1024:.2f} MB), {core_nodes} nodes")

    # 7. Parse VarCon and emit 5 regional deltas
    print("7. Parsing VarCon & building 5 regional delta tries...")
    varcon_records = parse_varcon(varcon_path, max_level=70)
    print(f"   VarCon records (level <= 70): {len(varcon_records)}")

    all_dialect_union = scowl_us | scowl_gb | scowl_au | scowl_ca
    en_in_extra = get_en_in_entries()

    # Enforce explicit regional core spelling sanity on en_US/en_GB/en_AU/en_CA/en_IN
    delta_specs = [
        ("en_US", "A", scowl_us, all_dialect_union, None),
        ("en_GB", "B", scowl_gb, all_dialect_union, None),
        ("en_AU", "D", scowl_au, all_dialect_union, None),
        ("en_CA", "C", scowl_ca, all_dialect_union, None),
        ("en_IN", "B", scowl_gb, all_dialect_union, en_in_extra),
    ]

    total_bytes = len(core_bytes)
    for loc_name, vcode, pref_words, all_dial, extra in delta_specs:
        delta_map = build_regional_delta(
            locale_code=vcode,
            varcon_records=varcon_records,
            core_entries=core_entries,
            dialect_preferred_words=pref_words,
            other_dialect_words=all_dial,
            extra_entries=extra,
        )
        dbytes, dnodes = build_flc2_bytes(delta_map, is_delta=True)
        dpath = os.path.join(out_dir, f"dict_delta_{loc_name}.flc2")
        with open(dpath, "wb") as f:
            f.write(dbytes)
        total_bytes += len(dbytes)
        print(f"   Wrote dict_delta_{loc_name}.flc2: {len(delta_map)} overrides, {dnodes} nodes, {len(dbytes)} bytes ({len(dbytes)/1024:.1f} KB)")

    print(f"Total FLC2 size (core + 5 deltas): {total_bytes} bytes ({total_bytes/1024/1024:.2f} MB)")


if __name__ == "__main__":
    main()
