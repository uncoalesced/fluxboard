# Engineered by uncoalesced
"""Formal Indian English vocabulary delta for FluxBoard `en_IN`.

Contains strictly standard formal Indian English entries layered on top of the
`en_GB` regional delta inside `dict_delta_en_IN.flc2`:
- Numbering and currency terms
- Formal civic, transport, education, and office vocabulary
- Adopted Indian culinary, textile, festival, and cricket terminology
- Major Indian cities, states, and languages (marked as proper nouns)
- Civic, finance, and institutional acronyms

Zero romanized Hindi/Hinglish or slang entries are included here.
License: MIT (original repository-authored word list).
"""

# Formal Indian English words (general vocabulary, Tier 1 in en_IN delta)
FORMAL_EN_IN_WORDS = (
    # Numbering & currency
    "lakh", "lakhs", "crore", "crores", "rupee", "rupees", "paisa", "paise",
    "crorepati",
    # Formal civic, transport, education, and office terms
    "prepone", "preponed", "prepones", "preponing",
    "autorickshaw", "rickshaw", "hostel", "tiffin", "bungalow", "veranda",
    "verandah", "canteen", "petrol", "lorry", "queue", "tyre", "tyres",
    "cheque", "cheques", "footpath", "flyover", "puncture", "inverter",
    "geyser", "almirah", "godown", "chemist", "optician", "scooty", "tempo",
    "backlog", "marksheet", "tuition", "fresher", "revaluation", "convent",
    "flatmate", "outstation", "biodata", "monsoon", "kharif", "rabi",
    "panchayat", "tehsil", "taluka", "zilla", "sarpanch", "bandh", "hartal",
    "dharna", "lathi", "challan", "kirana", "bazaar", "mandi", "colony",
    "enclave", "nagar", "vihar", "chowk", "ghat", "maidan", "haveli", "chawl",
    # Adopted Indian foods & culinary terms
    "chai", "roti", "rotis", "naan", "paneer", "biryani", "biriyani", "masala",
    "samosa", "samosas", "dosa", "dosas", "idli", "idlis", "paratha", "parathas",
    "dal", "chutney", "lassi", "tandoori", "tikka", "chapati", "chapathi",
    "pulao", "pakora", "pakoda", "puri", "poori", "upma", "vada", "uttapam",
    "sambar", "rasam", "halwa", "jalebi", "ladoo", "laddu", "barfi", "kheer",
    "raita", "papad", "ghee", "korma", "vindaloo", "rajma", "chole", "bhature",
    "poha", "dhokla", "khichdi", "payasam", "kulfi", "thali", "chaat",
    "namkeen", "murukku", "bhujia", "modak", "rasgulla", "rasmalai",
    "shrikhand", "basundi", "falooda", "sharbat", "tamarind", "jaggery",
    "appam", "puttu", "avial", "pongal",
    # Textiles & attire
    "kurta", "kurti", "saree", "sarees", "sari", "salwar", "dupatta", "dhoti",
    "sherwani", "lehenga", "bangle", "bangles", "lungi", "veshti", "mundu",
    "khadi", "pashmina", "handloom", "bindi", "churidar", "bandhani", "zari",
    # Festivals, culture & classical arts
    "diwali", "deepavali", "holi", "navratri", "navaratri", "dussehra",
    "vijayadashami", "onam", "vishu", "baisakhi", "lohri", "sankranti",
    "ugadi", "mahashivratri", "janmashtami", "eid", "ayurveda", "ayurvedic",
    "yoga", "pranayama", "asana", "chakra", "tulsi", "neem", "ashwagandha",
    "amla", "carnatic", "hindustani", "tabla", "sitar", "veena", "mridangam",
    "bhajan", "ghazal", "qawwali", "rangoli", "mehndi", "mehendi", "dharma",
    "karma", "guru", "mantra", "ashram", "bollywood", "tollywood", "kollywood",
    # Cricket & sports
    "cricket", "wicket", "wickets", "bowler", "bowlers", "batsman", "batsmen",
    "batter", "batters", "sixer", "sixers", "googly", "doosra", "yorker",
    "bouncer", "crease", "innings", "stumps", "lbw", "overs", "allrounder",
    "fielder", "runout", "legbye", "noball", "freehit", "kabaddi", "carrom",
    "ludo",
    # Civic & finance acronyms (general terms)
    "aadhaar", "upi", "neft", "rtgs", "imps", "ifsc", "gst", "emi", "kyc",
    "tatkal",
)

# Proper nouns (cities, states, regions, languages, named institutions) stored with IS_PROPER_NOUN=1
FORMAL_EN_IN_PROPER_NOUNS = (
    # Named institutions & competitions
    "irctc", "isro", "drdo", "cbse", "icse", "ncert", "upsc", "neet",
    "rbi", "sebi", "trai", "bsnl", "ranji", "ipl", "bcci",
    # Cities, states, regions, languages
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

# Priority everyday formal Indian English terms given a stronger Tier 1 frequency floor.
PRIORITY_EN_IN_WORDS = frozenset({
    "lakh", "lakhs", "crore", "crores", "rupee", "rupees", "paisa", "paise",
    "prepone", "preponed", "prepones", "preponing", "autorickshaw", "tiffin",
    "chai", "roti", "naan", "paneer", "biryani", "masala", "samosa", "dosa",
    "idli", "paratha", "kurta", "saree", "diwali", "holi", "sixer",
    "aadhaar", "upi", "dhokla", "poha", "bengaluru", "gurugram", "kolkata",
    "chennai", "mumbai",
})

DEFAULT_EN_IN_FREQ = 148
PRIORITY_EN_IN_FREQ = 160


def get_en_in_entries():
    """Return mapping of lowercase token -> (freq, is_proper_noun)."""
    entries = {}
    for w in FORMAL_EN_IN_WORDS:
        clean = w.strip().lower()
        if clean and clean.isascii() and clean.isalpha():
            freq = PRIORITY_EN_IN_FREQ if clean in PRIORITY_EN_IN_WORDS else DEFAULT_EN_IN_FREQ
            entries[clean] = (freq, False)
    for w in FORMAL_EN_IN_PROPER_NOUNS:
        clean = w.strip().lower()
        if clean and clean.isascii() and clean.isalpha():
            freq = PRIORITY_EN_IN_FREQ if clean in PRIORITY_EN_IN_WORDS else DEFAULT_EN_IN_FREQ
            entries[clean] = (freq, True)
    return entries


if __name__ == "__main__":
    data = get_en_in_entries()
    print(f"Formal en_IN delta entries: {len(data)}")
