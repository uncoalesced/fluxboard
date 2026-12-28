# Engineered by uncoalesced
"""Build the FLCT binary prefix trie for Indian English (`base_dict_en_IN.bin`).

Extends `base_dict_en_GB.bin` so every British/Commonwealth spelling preference
and secondary US fallback floor (freq=1) is preserved identically, then layers
curated Indian English vocabulary, foods, festivals, cricket terms, everyday
expressions, and finance/civic acronyms.

Usage:
    python dictionary-tools/build_en_in_dict.py
"""

import argparse
from collections import deque
import os
import struct
import sys

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
sys.path.insert(0, SCRIPT_DIR)

from build_flictionary import normalize_freq, write_flictionary  # noqa: E402

DEFAULT_BASE_GB = os.path.join(
    REPO_ROOT, "keyboard-core", "src", "main", "assets", "base_dict_en_GB.bin"
)
DEFAULT_CORPUS = os.path.join(SCRIPT_DIR, "count_1w.txt")
DEFAULT_OUTPUT = os.path.join(
    REPO_ROOT, "keyboard-core", "src", "main", "assets", "base_dict_en_IN.bin"
)

# High-frequency everyday Indian English words (curated floor 160 when missing
# from the US-skewed count_1w web corpus, or boosted to at least 150).
CORE_EN_IN_WORDS = (
    # Numbering & currency
    "lakh", "lakhs", "crore", "crores", "rupee", "rupees", "paisa", "paise",
    "crorepati",
    # Everyday Indian English verbs/nouns/campus/transport/office
    "prepone", "preponed", "prepones", "preponing",
    "autorickshaw", "rickshaw", "hostel", "tiffin", "bungalow", "veranda",
    "verandah", "canteen", "petrol", "lorry", "queue", "tyre", "tyres",
    "cheque", "cheques", "footpath", "flyover", "puncture", "inverter",
    "geyser", "almirah", "godown", "chemist", "optician", "scooty", "tempo",
    "passout", "topper", "backlog", "marksheet", "hallticket", "tuition",
    "fresher", "revaluation", "convent", "flatmate", "outstation", "biodata",
    "timepass", "jugaad", "pucca", "kachcha", "bandh", "hartal", "dharna",
    "lathi", "challan", "chowkidar", "peon", "aunty", "kirana", "bazaar",
    "mandi", "dhaba", "dabba", "dabbawala", "coolie", "monsoon", "kharif",
    "rabi", "panchayat", "tehsil", "taluka", "zilla", "sarpanch",
    # Food & drink
    "chai", "roti", "rotis", "naan", "paneer", "biryani", "biriyani", "masala",
    "samosa", "samosas", "dosa", "dosas", "idli", "idlis", "paratha", "parathas",
    "dal", "chutney", "lassi", "tandoori", "tikka", "chapati", "chapathi",
    "pulao", "pakora", "pakoda", "puri", "poori", "upma", "vada", "uttapam",
    "sambar", "rasam", "halwa", "jalebi", "ladoo", "laddu", "barfi", "kheer",
    "raita", "papad", "achaar", "ghee", "atta", "maida", "besan", "jeera",
    "haldi", "adrak", "korma", "vindaloo", "rajma", "chole", "bhature", "poha",
    "dhokla", "khichdi", "payasam", "kulfi", "kadai", "tawa", "thali", "chaat",
    "bhel", "golgappa", "phuchka", "momos", "chowmein", "namkeen", "murukku",
    "bhujia", "chikki", "modak", "rasgulla", "rasmalai", "shrikhand", "basundi",
    "falooda", "thandai", "sharbat", "kaapi", "elaichi", "laung", "dalchini",
    "garam", "khari", "rusk", "tadka", "gulab", "jamun", "kofta", "palak",
    "aloo", "gobi", "bhindi", "baingan", "karela", "methi", "sabzi", "sabji",
    "appam", "puttu", "avial", "pongal",
    # Clothing & textiles
    "kurta", "kurti", "saree", "sarees", "sari", "salwar", "dupatta", "dhoti",
    "sherwani", "lehenga", "chappal", "chappals", "mojari", "jutti",
    "kolhapuri", "bangle", "bangles", "kangan", "mangalsutra", "payal",
    "jhumka", "bindi", "churidar", "palazzo", "lungi", "veshti", "mundu",
    "gamcha", "pagdi", "topi", "khadi", "banarasi", "kanjeevaram", "pashmina",
    "kalamkari", "ikat", "bandhani", "chikankari", "zari", "zardozi", "handloom",
    # Festivals, greetings & common expressions
    "diwali", "deepavali", "holi", "ganesh", "ganesha", "navratri", "navaratri",
    "durga", "dussehra", "vijayadashami", "onam", "vishu", "rakhi",
    "rakshabandhan", "baisakhi", "lohri", "makar", "sankranti", "ugadi",
    "gudi", "padwa", "mahashivratri", "janmashtami", "eid", "namaste",
    "namaskar", "vanakkam", "namaskaram", "dhanyawad", "shukriya", "yaar",
    "bhai", "bhaiya", "bhaiyya", "didi", "beta", "dada", "bhabhi", "chacha",
    "mama", "nani", "dadi", "acha", "achha", "accha", "arre", "arrey", "theek",
    "haan", "nahi", "chalo", "bilkul", "pakka", "matlab", "zyada", "thoda",
    "paani", "khana", "ghar", "kaam", "dost",
    # Culture, wellness & spirituality
    "puja", "pooja", "aarti", "mandir", "masjid", "gurudwara", "ashram",
    "dharma", "karma", "guru", "swami", "pandit", "mantra", "prasad", "tilak",
    "mehndi", "mehendi", "rangoli", "diya", "diyas", "toran", "kumkum",
    "shaadi", "baraat", "sangeet", "mandap", "pheras", "muhurat", "jyotish",
    "kundli", "vastu", "ayurveda", "ayurvedic", "yoga", "pranayama", "asana",
    "chakra", "tulsi", "neem", "ashwagandha", "amla", "desi", "videshi",
    "bharat", "bollywood", "tollywood", "kollywood", "carnatic", "hindustani",
    "tabla", "sitar", "veena", "mridangam", "bhajan", "ghazal", "qawwali",
    # Cricket & games
    "cricket", "wicket", "wickets", "bowler", "bowlers", "batsman", "batsmen",
    "batter", "batters", "sixer", "sixers", "googly", "doosra", "yorker",
    "bouncer", "crease", "innings", "stumps", "lbw", "overs", "allrounder",
    "fielder", "runout", "legbye", "noball", "freehit", "kabaddi", "carrom",
    "ludo", "ranji", "ipl", "bcci",
    # Civic, finance & digital India
    "aadhaar", "aadhar", "upi", "neft", "rtgs", "imps", "ifsc", "gst", "emi",
    "kyc", "irctc", "tatkal", "isro", "drdo", "cbse", "icse", "ncert", "upsc",
    "neet", "rbi", "sebi", "trai", "bsnl", "colony", "enclave", "nagar",
    "vihar", "chowk", "ghat", "maidan", "haveli", "chawl",
    # Major cities, states & languages (lowercase matching base_dict format)
    "mumbai", "delhi", "bengaluru", "bangalore", "kolkata", "calcutta",
    "chennai", "madras", "hyderabad", "pune", "ahmedabad", "jaipur", "lucknow",
    "kochi", "cochin", "thiruvananthapuram", "trivandrum", "surat", "indore",
    "bhopal", "patna", "nagpur", "varanasi", "amritsar", "chandigarh", "noida",
    "gurgaon", "gurugram", "thane", "vadodara", "goa", "kerala", "karnataka",
    "maharashtra", "gujarat", "rajasthan", "punjab", "haryana", "assam",
    "odisha", "bihar", "jharkhand", "telangana", "uttarakhand", "himachal",
    "kashmir", "ladakh", "sikkim", "meghalaya", "manipur", "mizoram",
    "nagaland", "tripura", "tamil", "telugu", "hindi", "marathi", "bengali",
    "gujarati", "kannada", "malayalam", "punjabi", "odia", "assamese",
    "sanskrit", "urdu", "konkani", "tulu",
)

# Floor normalized frequency (1-255) for newly added Indian English words that
# do not appear in count_1w.txt (median of base_dict_en_GB.bin is 133).
MISSING_CORPUS_DEFAULT_FREQ = 148
# High-priority everyday words kept at a slightly stronger floor when absent.
PRIORITY_MISSING_WORDS = frozenset({
    "lakh", "lakhs", "crore", "crores", "rupee", "rupees", "paisa", "paise",
    "prepone", "preponed", "prepones", "preponing", "chai", "roti", "naan",
    "paneer", "biryani", "masala", "samosa", "dosa", "idli", "paratha",
    "kurta", "saree", "diwali", "holi", "ganesh", "namaste", "sixer",
    "autorickshaw", "tiffin", "chappal", "jugaad", "aadhaar", "upi", "dhokla",
    "poha", "bengaluru", "gurugram", "kolkata", "chennai", "mumbai",
})
PRIORITY_MISSING_FREQ = 160
MAX_ADDED_CORPUS_FREQ = 200


def load_flct_words(path):
    """Read all (word -> normalized_freq) entries from an existing FLCT trie."""
    with open(path, "rb") as f:
        data = f.read()
    if data[:4] != b"FLCT":
        raise ValueError(f"{path} is not a valid FLCT dictionary")

    words = {}
    stack = [(4, "")]
    while stack:
        offset, prefix = stack.pop()
        freq, is_terminal, child_count = struct.unpack_from(">BBB", data, offset)
        if is_terminal:
            words[prefix] = freq
        pos = offset + 3
        for _ in range(child_count):
            ch = data[pos : pos + 2].decode("utf-16-be")
            child_offset = struct.unpack_from(">I", data, pos + 2)[0]
            pos += 6
            stack.append((child_offset, prefix + ch))
    return words


def load_corpus_freqs(path):
    """Load lowercase token counts and max count from count_1w.txt."""
    freqs = {}
    max_freq = 0
    if not os.path.exists(path):
        return freqs, max_freq
    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            parts = line.strip().split()
            if len(parts) < 2:
                continue
            try:
                count = int(parts[1])
            except ValueError:
                continue
            word = parts[0].lower()
            if count > freqs.get(word, 0):
                freqs[word] = count
            if count > max_freq:
                max_freq = count
    return freqs, max_freq


def build_trie_from_normalized(word_freqs):
    """Build BFS-flattened FLCT trie nodes from already-normalized 1-255 freqs."""
    class Node:
        __slots__ = ("children", "freq", "is_terminal", "offset")

        def __init__(self):
            self.children = {}
            self.freq = 0
            self.is_terminal = False
            self.offset = -1

    root = Node()
    for word, norm_freq in word_freqs.items():
        current = root
        for char in word:
            child = current.children.get(char)
            if child is None:
                child = Node()
                current.children[char] = child
            current = child
        current.is_terminal = True
        if norm_freq > current.freq:
            current.freq = norm_freq

    nodes = []
    queue = deque([root])
    while queue:
        node = queue.popleft()
        nodes.append(node)
        if len(node.children) > 255:
            sys.exit(f"Node has {len(node.children)} children; format allows 255.")
        for char, child in sorted(node.children.items()):
            if ord(char) > 0xFFFF:
                sys.exit(
                    f"Character U+{ord(char):X} is outside BMP; format stores UTF-16."
                )
            queue.append(child)

    offset = 4
    for node in nodes:
        node.offset = offset
        offset += 3 + (len(node.children) * 6)

    print(f"Total words: {len(word_freqs)}")
    print(f"Total nodes: {len(nodes)}")
    print(f"Expected file size: {offset} bytes ({offset / 1024 / 1024:.2f} MB)")
    return nodes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-gb", default=DEFAULT_BASE_GB)
    parser.add_argument("--corpus", default=DEFAULT_CORPUS)
    parser.add_argument("--output", default=DEFAULT_OUTPUT)
    args = parser.parse_args()

    words = load_flct_words(args.base_gb)
    base_count = len(words)
    print(f"Loaded {base_count} en-GB base entries from {args.base_gb}")

    corpus_freqs, max_freq = load_corpus_freqs(args.corpus)
    added = 0
    boosted = 0

    for raw_word in dict.fromkeys(w.strip().lower() for w in CORE_EN_IN_WORDS):
        if not raw_word or not raw_word.isascii() or not raw_word.isalpha():
            raise ValueError(f"Invalid en-IN word entry: {raw_word!r}")

        corpus_count = corpus_freqs.get(raw_word, 0)
        if corpus_count > 0 and max_freq > 0:
            target = min(MAX_ADDED_CORPUS_FREQ, normalize_freq(corpus_count, max_freq))
        else:
            target = (
                PRIORITY_MISSING_FREQ
                if raw_word in PRIORITY_MISSING_WORDS
                else MISSING_CORPUS_DEFAULT_FREQ
            )

        existing = words.get(raw_word)
        if existing is None:
            words[raw_word] = target
            added += 1
        elif raw_word in PRIORITY_MISSING_WORDS and existing < PRIORITY_MISSING_FREQ:
            words[raw_word] = PRIORITY_MISSING_FREQ
            boosted += 1

    print(f"Added {added} new en-IN entries; boosted {boosted} priority entries")
    nodes = build_trie_from_normalized(words)
    write_flictionary(nodes, args.output)


if __name__ == "__main__":
    main()
