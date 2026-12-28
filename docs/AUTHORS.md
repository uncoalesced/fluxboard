<!-- Engineered by uncoalesced -->

# Authors

FluxBoard is written by two people.

**uncoalesced** — the keyboard and most of what sits under it. The IME itself,
prediction and autocorrect, glide typing, theming and layouts, the clipboard,
the data layer, device pairing and transfer, and the sticker pipeline.

**ZapCannonYT** — design tokens, sticker organisation, gallery import, the video
trim UI, and the research behind the segmentation and platform-compatibility
decisions. Documentation from here on.

Copyright 2026 uncoalesced and ZapCannonYT, under the [MIT licence](../LICENSE).

## Credit for contributions

Anyone who contributes keeps their own commit authorship, which is the record that
matters. This file lists the two people responsible for the project as a whole,
not everyone who has ever helped; for that, the contributors graph is accurate and
does not need maintaining by hand.

## A note on tooling

Parts of this project were written with the help of AI coding tools, which is
worth saying plainly rather than leaving people to guess from the commit style.
Every line was reviewed before it was committed, and the two names above are
accountable for all of it.

Earlier commits in this repository carried a `Co-Authored-By` trailer crediting an
AI model. It was added automatically by tooling rather than chosen, it made a
model look like a third member of the project, and it has been removed from the
history. Authorship here is human.

## Data & Vocabulary Attributions

Full notices and upstream URLs are recorded in [`THIRD_PARTY_NOTICES.txt`](../THIRD_PARTY_NOTICES.txt) and [`dictionary-tools/LICENSES.md`](../dictionary-tools/LICENSES.md).

### Dictionaries & Language Model (`"FLC2"` / `"FLB2"`)

- **AOSP LatinIME Wordlists (`en_US`, `en_GB`)** — Apache License 2.0, Copyright (C) The Android Open Source Project.
- **SCOWL 2020.12.07 + VarCon** (strictly capped at level 70) — MIT-like permissive / Public Domain / Ispell BSD-style collective license, Copyright 2000-2020 Kevin Atkinson, Benjamin Titze, and upstream public domain / permissive contributors.
- **12Dicts 6.0.2** (`2of12inf.txt`, `3of6game.txt`) — Public Domain, Alan Beale.
- **CSpell Dictionaries** (`en_US` additional, `en_GB` additional, `software-terms`) — MIT License, Copyright (c) Street Side Software.
- **US Census Bureau 1990 Name Lists** — Public Domain (US Government work), paired with MIT-licensed curated proper nouns.
- **GammaCorpus v2 50k** (`rubenroy/GammaCorpus-v2-50k`) — Apache License 2.0.
- **Formal Indian English Delta** (`dictionary-tools/build_en_in_dict.py`) — MIT License, Copyright (c) FluxBoard / uncoalesced contributors.

### Optional Sticker Segmentation Model

- **BiRefNet-Lite FP16 (Studio, 512px)** — MIT License, Copyright (c) 2024 ZhengPeng; Copyright (c) 2026 Studio Ludens V.O.F. (`studioludens/birefnet-lite-512`).

### Unified Mini Sticker Editor Adaptations

- **ImageToolbox** — Apache License 2.0, Copyright (c) T8RIN (`https://github.com/T8RIN/ImageToolbox`). Patterns adapted for weight-based WebP export scaling (`AndroidWeightImageScaler`), MediaStore gallery saving (`SavingFolder`), zoomable preview canvas, and erase/restore touch-up controls.
