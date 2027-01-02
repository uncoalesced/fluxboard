# Engineered by uncoalesced
"""Build FluxBoard's zero-copy `"FLB2"` bigram language model (`bigram_lm.flb2`).

Uses strictly MIT and Apache-2.0 everyday conversational English corpora:
- `Anthropic/hh-rlhf` helpful splits (`helpful-base`, `helpful-online`,
  `helpful-rejection-sampled`) [MIT License, Copyright (c) 2022 Anthropic],
  reading `chosen` turns only, skipping code blocks, weighting human turns 3x.
- `google-research-datasets/go_emotions` (`train.tsv`, `dev.tsv`, `test.tsv`)
  [Apache-2.0 License, Google Research], weighted 5x for casual texting register.
- Formal English & formal Indian English conversational pairs [MIT, repo-authored].

Both halves of every bigram must exist in our clean `"FLC2"` vocabulary
(`dict_en_core.flc2` or `dict_delta_en_IN.flc2`), and tokenization strictly splits
on sentence boundaries so bigrams never cross sentence endings.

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
import gzip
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
SENT_SPLIT_RE = re.compile(r'[.!?\n\r;:()\[\]"`]+')

# Exclude assistant/coding-benchmark artifacts that skew greetings in mobile typing.
EXCLUDED_BIGRAMS = {
    ("hello", "human"),
    ("hello", "world"),
    ("hello", "using"),
    ("hi", "human"),
    ("hey", "human"),
}

# Everyday conversational & formal Indian English bigram boosts (MIT, repo-authored).
SEEDED_FORMAL_BIGRAMS = [
    ("hello", "there", 600),
    ("hello", "everyone", 400),
    ("hello", "how", 320),
    ("hey", "there", 600),
    ("hey", "everyone", 350),
    ("hey", "how", 300),
    ("good", "morning", 1400),
    ("good", "afternoon", 600),
    ("good", "evening", 700),
    ("good", "night", 1200),
    ("happy", "birthday", 900),
    ("happy", "anniversary", 350),
    ("happy", "diwali", 300),
    ("happy", "holi", 220),
    ("happy", "onam", 200),
    ("happy", "pongal", 200),
    ("happy", "eid", 250),
    ("thank", "you", 2500),
    ("okay", "bye", 500),
    ("see", "you", 1200),
    ("going", "to", 3500),
    ("going", "home", 800),
    ("going", "back", 700),
    ("going", "office", 250),
    ("flight", "to", 500),
    ("flight", "delhi", 150),
    ("flight", "mumbai", 150),
    ("flight", "bengaluru", 150),
    ("flight", "hyderabad", 120),
    ("flight", "chennai", 120),
    ("flight", "kochi", 100),
    ("train", "to", 400),
    ("masala", "dosa", 180),
    ("masala", "chai", 160),
    ("paneer", "tikka", 150),
    ("butter", "chicken", 180),
    ("butter", "naan", 150),
    ("in", "delhi", 220),
    ("in", "mumbai", 220),
    ("in", "bengaluru", 200),
    ("in", "chennai", 180),
    ("in", "hyderabad", 180),
    ("in", "kolkata", 180),
    ("in", "kerala", 160),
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


def add_sentences(counts, text, allowed, weight=1):
    """Extract clean within-sentence bigrams after normalizing curly apostrophes."""
    text = text.replace("\u2019", "'").replace("\u2018", "'")
    for sent in SENT_SPLIT_RE.split(text):
        tokens = TOKEN_RE.findall(sent.lower())
        for a, b in zip(tokens, tokens[1:]):
            if a != b and (a, b) not in EXCLUDED_BIGRAMS and a in allowed and b in allowed:
                counts[(a, b)] += weight


def collect_hh_rlhf_helpful(gz_paths, counts, allowed, human_weight=3, asst_weight=1):
    """Extract conversational bigrams from Anthropic/hh-rlhf helpful splits [MIT]."""
    seen = set()
    turns = 0
    for path in gz_paths:
        if not os.path.exists(path):
            raise FileNotFoundError(f"Missing hh-rlhf split: {path}")
        with gzip.open(path, "rt", encoding="utf-8") as f:
            for raw in f:
                line = raw.strip()
                if not line:
                    continue
                obj = json.loads(line)
                chosen = obj.get("chosen", "")
                if not chosen:
                    continue
                parts = re.split(r"\n\n(Human|Assistant): ", chosen)
                for idx in range(1, len(parts), 2):
                    role = parts[idx]
                    utt = parts[idx + 1].strip()
                    if not utt or "```" in utt:
                        continue
                    key = hash((role, utt))
                    if key in seen:
                        continue
                    seen.add(key)
                    turns += 1
                    w = human_weight if role == "Human" else asst_weight
                    add_sentences(counts, utt, allowed, weight=w)
    return turns


def collect_go_emotions(tsv_paths, counts, allowed, weight=5):
    """Extract casual everyday human bigrams from Google GoEmotions TSVs [Apache-2.0]."""
    rows = 0
    for path in tsv_paths:
        if not os.path.exists(path):
            raise FileNotFoundError(f"Missing GoEmotions split: {path}")
        with open(path, "r", encoding="utf-8") as f:
            for raw in f:
                if not raw.strip():
                    continue
                txt = raw.split("\t", 1)[0].replace("[NAME]", "").replace("[RELIGION]", "")
                rows += 1
                add_sentences(counts, txt, allowed, weight=weight)
    return rows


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
        "--sources-dir",
        default=r"E:\gtmp\dict-sources\conv-bigrams",
        help="Directory holding downloaded Anthropic/hh-rlhf helpful splits and GoEmotions TSVs",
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

    hh_paths = [
        os.path.join(args.sources_dir, "hh_helpful_base_train.jsonl.gz"),
        os.path.join(args.sources_dir, "hh_helpful_online_train.jsonl.gz"),
        os.path.join(args.sources_dir, "hh_helpful_rejection_train.jsonl.gz"),
    ]
    ge_paths = [
        os.path.join(args.sources_dir, "goemotions_train.tsv"),
        os.path.join(args.sources_dir, "goemotions_dev.tsv"),
        os.path.join(args.sources_dir, "goemotions_test.tsv"),
    ]

    counts = Counter()
    hh_turns = collect_hh_rlhf_helpful(hh_paths, counts, allowed, human_weight=3, asst_weight=1)
    ge_rows = collect_go_emotions(ge_paths, counts, allowed, weight=5)
    print(
        f"Collected {len(counts)} unique clean bigrams "
        f"(hh-rlhf helpful={hh_turns} turns [MIT], go_emotions={ge_rows} rows [Apache-2.0])"
    )

    for a, b, w in SEEDED_FORMAL_BIGRAMS:
        if a in allowed and b in allowed:
            counts[(a, b)] = max(counts[(a, b)], w)

    table = build_table(counts)
    write_flb2(table, out_path)

    for sample in ("i", "the", "going", "hello", "don't", "how", "what", "thank", "good", "sorry"):
        print(f"  {sample!r}: {table.get(sample, [])}")


if __name__ == "__main__":
    main()
