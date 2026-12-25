# Engineered by uncoalesced
"""Enrich every single emoji in emoji_data.txt with CLDR English keywords and synonyms."""

from __future__ import annotations

import argparse
import xml.etree.ElementTree as ET
from pathlib import Path

CONVERSATIONAL_SYNONYMS: dict[str, list[str]] = {
    "😀": ["happy", "smile", "grin", "cheerful", "joy"],
    "😃": ["happy", "smile", "excited", "yay"],
    "😄": ["happy", "laugh", "haha", "glad"],
    "😁": ["grin", "teeth", "happy", "cheese"],
    "😆": ["laugh", "haha", "lol", "xd"],
    "😅": ["awkward", "phew", "nervous", "sweat", "relief"],
    "🤣": ["rofl", "lmao", "lol", "hilarious", "funny", "laughing"],
    "😂": ["lol", "lmao", "laugh", "haha", "funny", "crying laughing", "tears"],
    "🙃": ["sarcasm", "silly", "upside down", "ironic"],
    "🫠": ["melt", "awkward", "embarrassed", "overwhelmed"],
    "😉": ["wink", "flirt", "jk", "kidding"],
    "😊": ["blush", "happy", "warm", "sweet", "cute"],
    "😇": ["angel", "innocent", "halo", "blessed"],
    "🥰": ["love", "adore", "crush", "hearts", "wholesome"],
    "😍": ["love", "crush", "heart eyes", "obsessed", "gorgeous"],
    "🤩": ["starstruck", "amazed", "wow", "excited"],
    "😘": ["kiss", "love", "muah", "xoxo"],
    "🥹": ["touched", "emotional", "grateful", "teary", "aww", "pleading"],
    "🥺": ["pleading", "puppy eyes", "please", "beg", "cute", "sad", "aww"],
    "😋": ["yummy", "tasty", "delicious", "hungry"],
    "😜": ["crazy", "goofy", "playful", "wink"],
    "🤪": ["crazy", "wild", "unhinged", "goofy", "wack"],
    "🤗": ["hug", "warm", "embrace", "welcome"],
    "🤭": ["oops", "giggle", "teehee", "secret"],
    "🤫": ["shh", "quiet", "secret", "silence"],
    "🤔": ["think", "hmm", "wonder", "curious", "sus"],
    "🫡": ["salute", "respect", "yes sir", "aye"],
    "🤐": ["zip", "quiet", "secret", "mute"],
    "🤨": ["sus", "suspicious", "skeptical", "really", "rock"],
    "😐": ["meh", "deadpan", "awkward", "blank", "bruh"],
    "😑": ["annoyed", "bruh", "done", "expressionless"],
    "🙄": ["eyeroll", "whatever", "annoyed", "ugh"],
    "😬": ["cringe", "awkward", "yikes", "oof"],
    "😌": ["relieved", "peaceful", "calm", "zen"],
    "😔": ["sad", "down", "disappointed", "sorry"],
    "😪": ["sleepy", "tired", "exhausted"],
    "😴": ["sleep", "zzz", "tired", "nap", "snore"],
    "🤢": ["sick", "gross", "nausea", "ew"],
    "🤮": ["vomit", "puke", "gross", "sick"],
    "🤧": ["sneeze", "sick", "cold", "tissue"],
    "🥵": ["hot", "sweating", "spicy", "heat"],
    "🥶": ["cold", "freezing", "chill", "brr"],
    "🤯": ["mind blown", "shocked", "woah", "boom"],
    "🥳": ["party", "celebrate", "birthday", "congrats", "woohoo"],
    "😎": ["cool", "sunglasses", "chill", "swag", "boss"],
    "🤓": ["nerd", "geek", "smart", "actually"],
    "😕": ["confused", "unsure", "hmm"],
    "😟": ["worried", "anxious", "nervous"],
    "😮": ["wow", "surprised", "omg", "gasp"],
    "😳": ["blush", "embarrassed", "shocked", "flushed"],
    "😦": ["shocked", "frown", "gasp"],
    "😢": ["sad", "cry", "tear", "hurt"],
    "😭": ["cry", "sob", "bawling", "sad", "tears", "dramatic"],
    "😱": ["scream", "scared", "omg", "horror", "shock"],
    "😤": ["angry", "frustrated", "hmph", "proud"],
    "😡": ["mad", "angry", "furious", "rage"],
    "🤬": ["curse", "swear", "furious", "mad"],
    "💀": ["skull", "dead", "dying", "lmao", "rip", "hilarious"],
    "☠️": ["pirate", "danger", "skull", "dead"],
    "💩": ["poop", "crap", "shit", "turd"],
    "🤡": ["clown", "fool", "circus", "joke"],
    "👻": ["ghost", "boo", "spooky", "halloween"],
    "👽": ["alien", "ufo", "space"],
    "🤖": ["robot", "bot", "ai", "tech"],
    "💋": ["kiss", "lips", "lipstick"],
    "💯": ["100", "perfect", "facts", "keep it real", "agree"],
    "💢": ["anger", "mad", "anime"],
    "💥": ["boom", "bang", "explosion", "impact"],
    "💫": ["sparkle", "dizzy", "star"],
    "💦": ["sweat", "water", "splash"],
    "💨": ["fast", "wind", "dash", "run"],
    "💤": ["sleep", "zzz", "nap", "tired"],
    "👋": ["wave", "hello", "hi", "bye"],
    "👌": ["ok", "okay", "perfect", "nice"],
    "✌️": ["peace", "victory", "two"],
    "🤞": ["luck", "fingers crossed", "hope", "wish"],
    "🤟": ["love you", "rock", "ily"],
    "🤘": ["rock", "metal", "party"],
    "👍": ["thumbs up", "yes", "ok", "good", "like", "agree", "nice"],
    "👎": ["thumbs down", "no", "bad", "dislike", "boo"],
    "👏": ["clap", "applause", "bravo", "congrats"],
    "🙌": ["yay", "hooray", "praise", "celebrate"],
    "🫶": ["love", "heart hands", "care"],
    "🤝": ["handshake", "deal", "agree", "team"],
    "🙏": ["pray", "please", "thanks", "grateful", "namaste", "pleading", "hope"],
    "💪": ["strong", "muscle", "flex", "gym", "power"],
    "🧠": ["brain", "smart", "think", "big brain"],
    "👀": ["eyes", "look", "watching", "tea", "sus"],
    "❤️": ["love", "heart", "red heart", "romance", "like"],
    "🩷": ["pink heart", "love", "cute"],
    "🧡": ["orange heart", "love"],
    "💛": ["yellow heart", "love", "friendship"],
    "💚": ["green heart", "love", "jealous"],
    "💙": ["blue heart", "love", "trust"],
    "🩵": ["light blue heart", "love"],
    "💜": ["purple heart", "love", "bts"],
    "🖤": ["black heart", "dark", "love", "goth"],
    "🤍": ["white heart", "pure", "love"],
    "💔": ["heartbreak", "broken heart", "sad", "hurt"],
    "❤️‍🔥": ["fire heart", "passion", "love"],
    "💕": ["hearts", "love", "affection"],
    "💖": ["sparkle heart", "love", "cute"],
    "✨": ["sparkles", "magic", "shine", "clean", "aesthetic"],
    "🔥": ["fire", "lit", "hot", "flame", "awesome", "slay"],
    "⭐": ["star", "favorite", "gold"],
    "🌟": ["glow", "star", "shine"],
    "🌈": ["rainbow", "pride", "colorful"],
    "☀️": ["sun", "sunny", "summer", "warm"],
    "🌙": ["moon", "night", "sleep"],
    "⚡": ["lightning", "fast", "electric", "energy", "zap"],
    "🎉": ["party", "confetti", "celebrate", "congrats", "birthday"],
    "🎊": ["celebrate", "party", "confetti"],
    "🎁": ["gift", "present", "birthday", "surprise"],
    "🏆": ["trophy", "win", "winner", "champion", "first"],
    "👑": ["crown", "king", "queen", "royalty", "boss"],
    "💎": ["diamond", "gem", "rich", "rare"],
    "💸": ["money", "spend", "broke", "cash"],
    "💰": ["money", "bag", "rich", "cash"],
    "☕": ["coffee", "cafe", "morning", "tea", "espresso"],
    "🍵": ["tea", "matcha", "green tea", "sip"],
    "🍕": ["pizza", "food", "slice", "dinner"],
    "🍔": ["burger", "food", "lunch"],
    "🍟": ["fries", "food", "chips"],
    "🚀": ["rocket", "launch", "space", "fast", "moon"],
    "🚗": ["car", "drive", "road"],
    "✈️": ["plane", "flight", "travel", "trip"],
    "🏠": ["home", "house"],
    "📱": ["phone", "mobile", "smartphone", "cell"],
    "💻": ["laptop", "computer", "code", "work"],
    "🎵": ["music", "song", "note"],
    "🎶": ["music", "melody", "sing"],
    "🎧": ["headphones", "music", "listen"],
    "📸": ["camera", "photo", "snap"],
    "🗑️": ["trash", "delete", "bin", "garbage"],
    "✅": ["check", "done", "yes", "correct", "verified"],
    "❌": ["cross", "no", "wrong", "cancel", "error"],
    "⚠️": ["warning", "alert", "caution"],
    "🚩": ["red flag", "warning", "sus"],
}


def strip_fe0f(s: str) -> str:
    return s.replace("\ufe0f", "")


def load_cldr_annotations(paths: list[Path]) -> dict[str, list[str]]:
    annotations: dict[str, list[str]] = {}
    for path in paths:
        if not path.is_file():
            continue
        tree = ET.parse(path)
        for elem in tree.getroot().findall(".//annotation"):
            cp = elem.attrib.get("cp", "")
            if not cp or not elem.text:
                continue
            is_tts = elem.attrib.get("type") == "tts"
            parts = [p.strip().lower() for p in elem.text.split("|") if p.strip()]
            for key in (cp, strip_fe0f(cp)):
                bucket = annotations.setdefault(key, [])
                if is_tts:
                    for p in parts:
                        if p not in bucket:
                            bucket.append(p)
                else:
                    for p in parts:
                        if p not in bucket:
                            bucket.append(p)
    return annotations


def enrich(emoji_data_path: Path, cldr_dir: Path) -> tuple[int, int]:
    cldr = load_cldr_annotations([cldr_dir / "en.xml", cldr_dir / "en_derived.xml"])
    lines = emoji_data_path.read_text(encoding="utf-8").splitlines()
    out_lines: list[str] = []
    current_group = ""
    total = 0
    cldr_hits = 0

    for line in lines:
        if not line:
            continue
        if line.startswith("#") and "\t" not in line:
            current_group = line[1:].strip().lower()
            out_lines.append(line)
            continue

        parts = line.split("\t")
        if len(parts) < 3:
            continue
        glyph, version, name = parts[0], parts[1], parts[2]
        total += 1

        kw: list[str] = []
        seen: set[str] = set()

        def add_kw(term: str) -> None:
            t = term.strip().lower()
            if t and t not in seen:
                seen.add(t)
                kw.append(t)

        # 1. Conversational synonyms
        for syn in CONVERSATIONAL_SYNONYMS.get(glyph, []):
            add_kw(syn)
        for syn in CONVERSATIONAL_SYNONYMS.get(strip_fe0f(glyph), []):
            add_kw(syn)

        # 2. Official Unicode CLDR annotations
        cldr_terms = cldr.get(glyph) or cldr.get(strip_fe0f(glyph)) or []
        if cldr_terms:
            cldr_hits += 1
        for term in cldr_terms:
            add_kw(term)

        # 3. Fallback guarantee from name + group so 100% of emojis have keywords
        for token in name.replace(":", " ").replace("-", " ").replace(",", " ").split():
            if len(token) >= 2:
                add_kw(token)
        for gtok in current_group.replace("&", " ").split():
            if len(gtok) >= 3:
                add_kw(gtok)

        if not kw:
            add_kw(name)

        out_lines.append(f"{glyph}\t{version}\t{name}\t{', '.join(kw)}")

    emoji_data_path.write_text("\n".join(out_lines) + "\n", encoding="utf-8", newline="\n")
    return total, cldr_hits


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--emoji-data",
        type=Path,
        default=Path("keyboard-core/src/main/assets/emoji_data.txt"),
    )
    parser.add_argument("--cldr-dir", type=Path, default=Path("E:/gtmp/cldr"))
    args = parser.parse_args()
    total, cldr_hits = enrich(args.emoji_data, args.cldr_dir)
    print(f"Enriched {total} emojis (CLDR hits: {cldr_hits}, 100% non-empty keywords)")


if __name__ == "__main__":
    main()
