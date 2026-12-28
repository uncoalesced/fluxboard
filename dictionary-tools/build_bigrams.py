# Engineered by uncoalesced
"""Build FluxBoard's zero-copy `"FLB2"` bigram language model (`bigram_lm.flb2`).

Replaces the removed non-permissive corpus bigram pipeline. Uses strictly
Apache-2.0 / MIT / Public Domain data:
- `GammaCorpus-v2-50k` (`gammacorpus-v2-50k.jsonl`) [Apache-2.0] conversational English
- Formal English & formal Indian English conversational/cultural pairs [MIT, repo-authored]
  (zero Hinglish/romanized Hindi or slang entries)

Both halves of every bigram must exist in our clean `"FLC2"` vocabulary (`dict_en_core.flc2`
or `dict_delta_en_IN.flc2`) so typos never pollute next-word prediction.

`"FLB2"` binary layout (all integers little-endian):
  [4]  "FLB2"
  [4]  record_count: u32
  [record_count * 4]  sorted u32 record_offsets (sorted lexicographically by prev_word UTF-8)
  records:
    [1] prev_word_len: u8
    [prev_word_len] prev_word (UTF-8)
    [1] follower_count: u8 (<= MAX_FOLLOWERS)
    follower_count * (
      [1] next_word_len: u8
      [next_word_len] next_word (UTF-8)
      [1] weight: u8 (1..255, normalized per prev_word against its top follower)
    )
"""

import argparse
from collections import Counter, defaultdict
import json
import math
import os
import re
import struct
import sys

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
sys.path.insert(0, SCRIPT_DIR)

MAX_FOLLOWERS = 8
MAX_PREV_WORDS = 20_000
MAX_WORD_BYTES = 255

TOKEN_RE = re.compile(r"[a-z]+(?:'[a-z]+)?")

# Formal English & formal Indian English conversational bigram boosts (MIT, repo-authored).
# Zero Hinglish/romanized Hindi or slang.
SEEDED_FORMAL_BIGRAMS = [
    ("good", "morning", 500),
    ("good", "afternoon", 250),
    ("good", "evening", 300),
    ("good", "night", 450),
    ("happy", "birthday", 400),
    ("happy", "anniversary", 250),
    ("happy", "diwali", 200),
    ("happy", "holi", 160),
    ("happy", "onam", 150),
    ("happy", "pongal", 150),
    ("happy", "eid", 180),
    ("thank", "you", 1200),
    ("okay", "bye", 300),
    ("see", "you", 500),
    ("going", "to", 1200),
    ("going", "home", 400),
    ("going", "office", 180),
    ("flight", "to", 350),
    ("flight", "delhi", 120),
    ("flight", "mumbai", 120),
    ("flight", "bengaluru", 120),
    ("flight", "hyderabad", 100),
    ("flight", "chennai", 100),
    ("flight", "kochi", 90),
    ("train", "to", 250),
    ("masala", "dosa", 140),
    ("masala", "chai", 130),
    ("paneer", "tikka", 120),
    ("butter", "chicken", 150),
    ("butter", "naan", 130),
    ("in", "delhi", 180),
    ("in", "mumbai", 180),
    ("in", "bengaluru", 160),
    ("in", "chennai", 150),
    ("in", "hyderabad", 150),
    ("in", "kolkata", 150),
    ("in", "kerala", 140),
]


def load_flc2_vocab(path):
    """Read all terminal words from an FLC2 trie into a lowercase set."""
    with open(path, "rb") as f:
        data = f.read()
    magic, version, _flags, _res, _node_count, root_offset = struct.unpack_from("<4sBBHII", data, 0)
    if magic != b"FLC2" or version != 2:
        raise ValueError(f"{path} is not a valid FLC2 trie")
    vocab = set()
    stack = [(root_offset, "")]
    while stack:
        off, prefix = stack.pop()
        _freq, nflags, child_count = struct.unpack_from("<BBB", data, off)
        if nflags & 0x01:
            vocab.add(prefix)
        pos = off + 3
        for _ in range(child_count):
            code = struct.unpack_from("<H", data, pos)[0]
            child_off = int.from_bytes(data[pos + 2 : pos + 5], "little", signed=False)
            pos += 5
            stack.append((child_off, prefix + chr(code)))
    return vocab


def normalize_weight(count, local_max):
    if local_max <= 0:
        return 1
    return max(1, min(255, int((math.log(count + 1) / math.log(local_max + 1)) * 255)))


def collect_gamma_bigrams(jsonl_path, allowed):
    """Extract word bigrams from Apache-2.0 GammaCorpus-v2-50k JSONL."""
    counts = Counter()
    with open(jsonl_path, "r", encoding="utf-8") as f:
        for raw in f:
            line = raw.strip()
            if not line:
                continue
            obj = json.loads(line)
            for turn in obj.get("conversation", ()):
                for role in ("input", "output"):
                    text = turn.get(role, "")
                    if not text:
                        continue
                    tokens = TOKEN_RE.findall(text.lower())
                    for a, b in zip(tokens, tokens[1:]):
                        if a != b and a in allowed and b in allowed:
                            counts[(a, b)] += 1
    return counts


def build_table(counts, max_prev_words=MAX_PREV_WORDS, max_followers=MAX_FOLLOWERS):
    grouped = defaultdict(dict)
    prev_totals = Counter()
    for (prev_w, next_w), c in counts.items():
        if len(prev_w.encode("utf-8")) > MAX_WORD_BYTES or len(next_w.encode("utf-8")) > MAX_WORD_BYTES:
            continue
        if c > grouped[prev_w].get(next_w, 0):
            grouped[prev_w][next_w] = c
        prev_totals[prev_w] += c

    selected_prevs = [w for w, _ in prev_totals.most_common(max_prev_words)]
    table = {}
    for prev_w in selected_prevs:
        followers = grouped[prev_w]
        # Filter noisy singletons once a previous word has enough evidence
        top = sorted(followers.items(), key=lambda kv: (-kv[1], kv[0]))
        if prev_totals[prev_w] >= 10:
            filtered = [(w, c) for w, c in top if c >= 2]
            if filtered:
                top = filtered
        top = top[:max_followers]
        if not top:
            continue
        local_max = top[0][1]
        table[prev_w] = [(w, normalize_weight(c, local_max)) for w, c in top]
    return table


def write_flb2(table, output_path):
    sorted_prevs = sorted(table.keys(), key=lambda w: w.encode("utf-8"))
    record_count = len(sorted_prevs)
    header_size = 8 + record_count * 4

    records_buf = bytearray()
    offsets = []
    for prev_w in sorted_prevs:
        offsets.append(header_size + len(records_buf))
        prev_b = prev_w.encode("utf-8")
        followers = table[prev_w]
        records_buf.append(len(prev_b))
        records_buf.extend(prev_b)
        records_buf.append(len(followers))
        for next_w, weight in followers:
            next_b = next_w.encode("utf-8")
            records_buf.append(len(next_b))
            records_buf.extend(next_b)
            records_buf.append(weight)

    with open(output_path, "wb") as f:
        f.write(struct.pack("<4sI", b"FLB2", record_count))
        for off in offsets:
            f.write(struct.pack("<I", off))
        f.write(records_buf)

    total = header_size + len(records_buf)
    print(f"Wrote {output_path}: {record_count} records, {total} bytes ({total/1024:.1f} KB)")
    return total


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--corpus",
        default=r"E:\gtmp\dict-sources\gammacorpus-v2-50k.jsonl",
        help="Path to Apache-2.0 GammaCorpus-v2-50k JSONL",
    )
    parser.add_argument(
        "--assets-dir",
        default=os.path.join(REPO_ROOT, "keyboard-core", "src", "main", "assets"),
    )
    parser.add_argument("--output", default=None)
    args = parser.parse_args()

    out_path = args.output or os.path.join(args.assets_dir, "bigram_lm.flb2")
    core_path = os.path.join(args.assets_dir, "dict_en_core.flc2")
    en_in_path = os.path.join(args.assets_dir, "dict_delta_en_IN.flc2")

    allowed = load_flc2_vocab(core_path)
    if os.path.exists(en_in_path):
        allowed.update(load_flc2_vocab(en_in_path))
    print(f"Allowed vocabulary from FLC2 assets: {len(allowed)} words")

    counts = collect_gamma_bigrams(args.corpus, allowed)
    print(f"Collected {len(counts)} unique clean bigrams from GammaCorpus-v2-50k [Apache-2.0]")

    for a, b, w in SEEDED_FORMAL_BIGRAMS:
        if a in allowed and b in allowed:
            counts[(a, b)] = max(counts[(a, b)], w)

    table = build_table(counts)
    # Keep FLB2 around ~1 MB so core + 5 deltas + FLB2 stay comfortably under the 6 MB total budget.
    write_flb2(table, out_path)

    for sample in ("thank", "how", "going", "good", "okay"):
        print(f"  {sample!r}: {table.get(sample, [])}")


if __name__ == "__main__":
    main()
