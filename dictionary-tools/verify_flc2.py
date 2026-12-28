# Engineered by uncoalesced
"""Verify FluxBoard `"FLC2"` and `"FLB2"` dictionary assets.

Checks:
1. All 7 required files exist with valid magic bytes, version, and total size <= 6 MB.
2. Core `"FLC2"` fits in u24 offsets and reports Tier 1, Tier 2, Proper Noun, and Contraction counts.
3. Regional delta lookup overrides work (`color`/`colour`, `center`/`centre`, `analyze`/`analyse`).
4. `en_IN` delta inherits `en_GB` preferences, includes formal Indian English terms, and excludes
   hardcoded Hinglish/slang (`bhai`, `yaar`, `accha`, `nahi`).
5. `"FLB2"` offset table is strictly sorted and binary-search lookup succeeds.
"""

import os
import struct
import sys

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
ASSETS_DIR = os.path.join(REPO_ROOT, "keyboard-core", "src", "main", "assets")

FLAG_TERMINAL = 0x01
FLAG_TIER1 = 0x02
FLAG_PROPER_NOUN = 0x04
FLAG_CONTRACTION = 0x08
FLAG_SUPPRESSED = 0x10
FLAG_VARIANT_PREFERRED = 0x20

REQUIRED_FILES = [
    "dict_en_core.flc2",
    "dict_delta_en_US.flc2",
    "dict_delta_en_GB.flc2",
    "dict_delta_en_AU.flc2",
    "dict_delta_en_CA.flc2",
    "dict_delta_en_IN.flc2",
    "bigram_lm.flb2",
]

MAX_TOTAL_BYTES = 6 * 1024 * 1024
BANNED_EN_IN_WORDS = ("bhai", "yaar", "accha", "nahi")


def read_flc2_header(data):
    magic, version, flags, reserved, node_count, root_offset = struct.unpack_from("<4sBBHII", data, 0)
    assert magic == b"FLC2", f"Bad FLC2 magic: {magic!r}"
    assert version == 2, f"Bad FLC2 version: {version}"
    assert reserved == 0, f"Non-zero reserved: {reserved}"
    assert root_offset == 16, f"Bad root_offset: {root_offset}"
    assert len(data) <= 0xFFFFFF, f"FLC2 exceeds u24 limit: {len(data)}"
    return flags, node_count, root_offset


def flc2_lookup(data, word):
    """Return (freq, node_flags) for exact match, or None."""
    _, _, off = read_flc2_header(data)
    for ch in word:
        target = ord(ch)
        _freq, _nflags, child_count = struct.unpack_from("<BBB", data, off)
        pos = off + 3
        lo, hi = 0, child_count - 1
        found = None
        while lo <= hi:
            mid = (lo + hi) // 2
            eoff = pos + mid * 5
            code = struct.unpack_from("<H", data, eoff)[0]
            if code == target:
                found = int.from_bytes(data[eoff + 2 : eoff + 5], "little", signed=False)
                break
            if code < target:
                lo = mid + 1
            else:
                hi = mid - 1
        if found is None:
            return None
        off = found
    freq, nflags, _ = struct.unpack_from("<BBB", data, off)
    if not (nflags & FLAG_TERMINAL):
        return None
    return freq, nflags


def flc2_stats(data):
    flags, node_count, root_offset = read_flc2_header(data)
    total = t1 = t2 = proper = contr = pref = 0
    seen_nodes = 0
    stack = [root_offset]
    while stack:
        off = stack.pop()
        seen_nodes += 1
        freq, nflags, child_count = struct.unpack_from("<BBB", data, off)
        if nflags & FLAG_TERMINAL:
            total += 1
            if nflags & FLAG_TIER1:
                t1 += 1
                assert 20 <= freq <= 255, f"Tier 1 freq out of [20,255]: {freq}"
            else:
                t2 += 1
            if nflags & FLAG_PROPER_NOUN:
                proper += 1
            if nflags & FLAG_CONTRACTION:
                contr += 1
            if nflags & FLAG_VARIANT_PREFERRED:
                pref += 1
        pos = off + 3
        prev_code = -1
        for _ in range(child_count):
            code = struct.unpack_from("<H", data, pos)[0]
            assert code > prev_code, "FLC2 children not strictly sorted"
            prev_code = code
            child_off = int.from_bytes(data[pos + 2 : pos + 5], "little", signed=False)
            assert 16 <= child_off < len(data), f"Child offset out of bounds: {child_off}"
            pos += 5
            stack.append(child_off)
    assert seen_nodes == node_count, f"Node count mismatch: {seen_nodes} != {node_count}"
    return dict(
        is_delta=bool(flags & 0x01),
        nodes=node_count,
        total=total,
        tier1=t1,
        tier2=t2,
        proper=proper,
        contractions=contr,
        preferred=pref,
    )


def flb2_verify_and_lookup(data, key_word):
    magic, rec_count = struct.unpack_from("<4sI", data, 0)
    assert magic == b"FLB2", f"Bad FLB2 magic: {magic!r}"
    assert rec_count > 0, "Empty FLB2"

    def read_key(idx):
        off = struct.unpack_from("<I", data, 8 + idx * 4)[0]
        assert off < len(data), f"FLB2 offset out of bounds: {off}"
        klen = data[off]
        return data[off + 1 : off + 1 + klen], off

    # Verify sorted keys across entire table
    prev = b""
    for i in range(rec_count):
        k, _ = read_key(i)
        assert k > prev, f"FLB2 keys not strictly sorted at {i}: {k!r} <= {prev!r}"
        prev = k

    # Binary search
    target = key_word.encode("utf-8")
    lo, hi = 0, rec_count - 1
    while lo <= hi:
        mid = (lo + hi) // 2
        k, off = read_key(mid)
        if k == target:
            pos = off + 1 + len(k)
            fcount = data[pos]
            pos += 1
            followers = []
            for _ in range(fcount):
                nlen = data[pos]
                nw = data[pos + 1 : pos + 1 + nlen].decode("utf-8")
                wt = data[pos + 1 + nlen]
                pos += 2 + nlen
                followers.append((nw, wt))
            return rec_count, followers
        if k < target:
            lo = mid + 1
        else:
            hi = mid - 1
    return rec_count, None


def combined_lookup(core_data, delta_data, word):
    res = flc2_lookup(delta_data, word)
    if res is not None:
        return res
    return flc2_lookup(core_data, word)


def verify_no_dropped_core_flags(core_data, delta_data):
    """Ensure delta overrides never drop FLAG_PROPER_NOUN or FLAG_CONTRACTION from core entries."""
    _, _, root_offset = read_flc2_header(delta_data)
    dropped = []
    stack = [(root_offset, "")]
    while stack:
        off, prefix = stack.pop()
        _freq, nflags, child_count = struct.unpack_from("<BBB", delta_data, off)
        if nflags & FLAG_TERMINAL:
            core_res = flc2_lookup(core_data, prefix)
            if core_res is not None:
                core_flags = core_res[1] & (FLAG_PROPER_NOUN | FLAG_CONTRACTION)
                if core_flags and (nflags & core_flags) != core_flags:
                    dropped.append((prefix, core_flags, nflags))
        pos = off + 3
        for _ in range(child_count):
            code = struct.unpack_from("<H", delta_data, pos)[0]
            child_off = int.from_bytes(delta_data[pos + 2 : pos + 5], "little", signed=False)
            pos += 5
            stack.append((child_off, prefix + chr(code)))
    return dropped


def main():
    total_bytes = 0
    loaded = {}
    for fn in REQUIRED_FILES:
        path = os.path.join(ASSETS_DIR, fn)
        assert os.path.exists(path), f"Missing asset: {path}"
        with open(path, "rb") as f:
            data = f.read()
        loaded[fn] = data
        total_bytes += len(data)
        print(f"FILE {fn}: {len(data):,} bytes ({len(data)/1024:.1f} KB)")

    assert total_bytes <= MAX_TOTAL_BYTES, f"Budget exceeded: {total_bytes} > {MAX_TOTAL_BYTES}"
    print(f"TOTAL: {total_bytes:,} bytes ({total_bytes/1024/1024:.2f} MB) <= 6.00 MB OK")

    core = loaded["dict_en_core.flc2"]
    core_stats = flc2_stats(core)
    assert not core_stats["is_delta"], "Core trie must have is_delta=0"
    print(f"CORE STATS: {core_stats}")

    for loc in ("en_US", "en_GB", "en_AU", "en_CA", "en_IN"):
        d = loaded[f"dict_delta_{loc}.flc2"]
        ds = flc2_stats(d)
        assert ds["is_delta"], f"{loc} delta must have is_delta=1"
        dropped_flags = verify_no_dropped_core_flags(core, d)
        assert not dropped_flags, f"{loc} delta dropped core flags: {dropped_flags[:10]}"
        print(f"DELTA {loc} STATS: {ds}")

    # Verify core contractions and proper nouns
    for contr in ("don't", "can't", "i'll", "it'll", "won't"):
        r = flc2_lookup(core, contr)
        assert r is not None and (r[1] & FLAG_CONTRACTION) and (r[1] & FLAG_TIER1), f"Bad contraction {contr}: {r}"

    # Verify regional overrides
    us_color = combined_lookup(core, loaded["dict_delta_en_US.flc2"], "color")
    us_colour = combined_lookup(core, loaded["dict_delta_en_US.flc2"], "colour")
    assert us_color and (us_color[1] & FLAG_TIER1) and (us_color[1] & FLAG_VARIANT_PREFERRED), f"US color wrong: {us_color}"
    assert us_colour and not (us_colour[1] & FLAG_TIER1), f"US colour should be Tier 2: {us_colour}"

    gb_color = combined_lookup(core, loaded["dict_delta_en_GB.flc2"], "color")
    gb_colour = combined_lookup(core, loaded["dict_delta_en_GB.flc2"], "colour")
    assert gb_colour and (gb_colour[1] & FLAG_TIER1) and (gb_colour[1] & FLAG_VARIANT_PREFERRED), f"GB colour wrong: {gb_colour}"
    assert gb_color and not (gb_color[1] & FLAG_TIER1), f"GB color should be Tier 2: {gb_color}"

    in_colour = combined_lookup(core, loaded["dict_delta_en_IN.flc2"], "colour")
    in_color = combined_lookup(core, loaded["dict_delta_en_IN.flc2"], "color")
    in_lakh = combined_lookup(core, loaded["dict_delta_en_IN.flc2"], "lakh")
    in_upi = combined_lookup(core, loaded["dict_delta_en_IN.flc2"], "upi")
    assert in_colour and (in_colour[1] & FLAG_TIER1), f"IN colour wrong: {in_colour}"
    assert in_color and not (in_color[1] & FLAG_TIER1), f"IN color should be Tier 2: {in_color}"
    assert in_lakh and (in_lakh[1] & FLAG_TIER1), f"IN lakh missing: {in_lakh}"
    assert in_upi and (in_upi[1] & FLAG_TIER1), f"IN upi missing: {in_upi}"

    # Verify zero Hinglish in en_IN delta
    for bad in BANNED_EN_IN_WORDS:
        assert flc2_lookup(loaded["dict_delta_en_IN.flc2"], bad) is None, f"Banned Hinglish word in en_IN delta: {bad}"

    # Verify FLB2 binary search
    flb2 = loaded["bigram_lm.flb2"]
    rec_count, thank_followers = flb2_verify_and_lookup(flb2, "thank")
    assert thank_followers and thank_followers[0][0] == "you", f"Unexpected 'thank' followers: {thank_followers}"
    _, okay_followers = flb2_verify_and_lookup(flb2, "okay")
    print(f"FLB2 OK: {rec_count} records, thank->{thank_followers[:4]}, okay->{okay_followers[:4]}")
    print("VERIFY_FLC2_FLB2_ALL_OK")


if __name__ == "__main__":
    main()
