<!-- Engineered by uncoalesced -->
# Dictionary & Language Model Licenses

FluxBoard `v1.0.0-beta-03` builds its two-tier static dictionaries (`"FLC2"`) and
bigram language model (`"FLB2"`) exclusively from permissive, OSI-compatible and
Public Domain sources: Apache-2.0, MIT, MIT-like / Ispell BSD-3-like, and Public Domain / CC0.

Removed legacy sources:
- Legacy web 1T unigram/bigram frequency files (`count_1w.txt`, `count_2w.txt`) were removed from `dictionary-tools/`.
- Legacy regional gazetteer archive ingestion was removed from `build_names_dict.py`.
- All informal transliterated Hindi/slang word lists were removed from `build_en_in_dict.py`, `build_names_dict.py`, and `build_bigrams.py`.
- No attribution-required Creative Commons or share-alike datasets are used anywhere in the dictionary pipeline.

## Active Verified Sources

### 1. AOSP LatinIME English Wordlists (`en_US`, `en_GB`)
- **License:** Apache License 2.0
- **Source URLs:**
  - `https://android.googlesource.com/platform/packages/inputmethods/LatinIME/+/refs/heads/main/dictionaries/en_US_wordlist.combined.gz`
  - `https://android.googlesource.com/platform/packages/inputmethods/LatinIME/+/refs/heads/main/dictionaries/en_GB_wordlist.combined.gz`
- **Copyright:** Copyright (C) The Android Open Source Project.
- **Usage:** Primary keyboard-calibrated unigram frequencies (`f=0..255`), contraction shortcut calibration, and proper-noun casing hints.
- **Note:** The current AOSP `main` branch wordlists contain unigrams and shortcuts only (zero inline `bigram=` entries).

### 2. SCOWL 2020.12.07 + VarCon (Hard Cap at Level 70)
- **License:** MIT-like permissive / Public Domain / Ispell BSD-style collective license (full text preserved in `dictionary-tools/scowl/SCOWL-Copyright.txt`).
- **Source URLs:**
  - `https://sourceforge.net/projects/wordlist/files/SCOWL/2020.12.07/scowl-2020.12.07.tar.gz/download`
  - `https://github.com/en-wl/wordlist/releases/tag/rel-2020.12.07` (VarCon `varcon.txt`)
- **Copyright:** Copyright 2000-2020 Kevin Atkinson and upstream public domain / permissive contributors.
- **Usage:** Spelling authority and regional dialect overrides (`en_US`, `en_GB`, `en_AU`, `en_CA`, and `en_GB` base for `en_IN`). Strictly capped at level `70` (levels `80` and `95` are never read).

### 3. 12Dicts 6.0.2 (`2of12inf.txt`, `3of6game.txt`)
- **License:** Public Domain
- **Source URL:** `https://sourceforge.net/projects/wordlist/files/12Dicts/6.0/12dicts-6.0.2.zip/download`
- **Author:** Alan Beale.
- **Usage:** Tier 2 inflectional completeness tail.

### 4. CSpell Dictionaries (`en_US` additional, `en_GB` additional, `software-terms`)
- **License:** MIT License
- **Source URLs:**
  - `https://raw.githubusercontent.com/streetsidesoftware/cspell-dicts/main/dictionaries/en_US/src/additional_words.txt`
  - `https://raw.githubusercontent.com/streetsidesoftware/cspell-dicts/main/dictionaries/en_GB/src/additional_words.txt`
  - `https://raw.githubusercontent.com/streetsidesoftware/cspell-dicts/main/dictionaries/software-terms/dict/softwareTerms.txt`
  - `https://raw.githubusercontent.com/streetsidesoftware/cspell-dicts/main/dictionaries/en_US/LICENSE`
- **Copyright:** Copyright (c) Street Side Software.
- **Usage:** Modern everyday and software vocabulary absent from older spelling lists (Tier 2 tail, with curated modern words promoted to Tier 1).

### 5. US Census Bureau 1990 Name Lists + Curated Proper Nouns
- **License:** Public Domain (US Government work) for Census lists; MIT for repository-authored curated proper nouns; optional CC0 support when local Wikidata token files are supplied.
- **Source URLs:**
  - `https://www2.census.gov/topics/genealogy/1990surnames/dist.all.last`
  - `https://www2.census.gov/topics/genealogy/1990surnames/dist.male.first`
  - `https://www2.census.gov/topics/genealogy/1990surnames/dist.female.first`
- **Usage:** Folded into `dict_en_core.flc2` as Tier 2 entries flagged with `IS_PROPER_NOUN` (`0x04`).

### 6. Conversational Bigram Language Model (`bigram_lm.flb2`)
- **Anthropic `hh-rlhf` (helpful splits only: `helpful-base`, `helpful-online`, `helpful-rejection-sampled`)**
  - **License:** MIT License (`Copyright (c) 2022 Anthropic`)
  - **Source URLs:**
    - `https://github.com/anthropics/hh-rlhf/blob/master/LICENSE`
    - `https://huggingface.co/datasets/Anthropic/hh-rlhf`
  - **Usage:** Primary conversational English bigram backbone (`chosen` turns only, code blocks excluded, human turns weighted 3x, strict sentence-boundary splitting, filtered to `"FLC2"` vocabulary).
- **Google Research `GoEmotions` (`train.tsv`, `dev.tsv`, `test.tsv`)**
  - **License:** Apache License 2.0
  - **Source URLs:**
    - `https://github.com/google-research/google-research/blob/master/LICENSE`
    - `https://github.com/google-research/google-research/tree/master/goemotions`
  - **Usage:** Casual everyday conversational register booster (5x weighted, placeholders stripped, filtered to `"FLC2"` vocabulary). Only aggregated bigram weights are compiled into `bigram_lm.flb2`.

### 7. Formal Indian English Delta (`dictionary-tools/build_en_in_dict.py`)
- **License:** MIT License (original repository-authored word list).
- **Copyright:** Copyright (c) FluxBoard / uncoalesced contributors.
- **Usage:** Standard formal Indian English vocabulary (numbering/currency, civic/institutional terms, adopted culinary/textile/festival/cricket terms, and major cities/states/languages) pre-merged with the `en_GB` delta into `dict_delta_en_IN.flc2`.
