<!-- Engineered by uncoalesced -->
<p align="center">
  <img src="assets/banner.png" alt="fluxboard v1.0.0-beta-03: a privacy-first keyboard with built-in stickers and GIFs" width="100%">
</p>

<p align="center">
  <a href="https://github.com/uncoalesced/fluxboard/releases/tag/v1.0.0-beta-03"><img alt="Version v1.0.0-beta-03" src="https://img.shields.io/badge/version-v1.0.0--beta--03-AD2F4A?labelColor=333333&style=flat-square"></a>
  <a href="https://github.com/uncoalesced/fluxboard/actions/workflows/ci.yml"><img alt="CI status" src="https://img.shields.io/github/actions/workflow/status/uncoalesced/fluxboard/ci.yml?branch=main&label=CI&labelColor=333333&style=flat-square"></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/github/license/uncoalesced/fluxboard?color=4B4B4B&labelColor=333333&style=flat-square"></a>
  <a href="https://github.com/uncoalesced/fluxboard/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/uncoalesced/fluxboard?color=4B4B4B&labelColor=333333&style=flat-square"></a>
  <img alt="Language: Kotlin" src="https://img.shields.io/github/languages/top/uncoalesced/fluxboard?logo=kotlin&logoColor=FDFFFC&color=4B4B4B&labelColor=333333&style=flat-square">
  <img alt="Platform: Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-4B4B4B?logo=android&logoColor=FDFFFC&labelColor=333333&style=flat-square">
  <img alt="Telemetry: zero" src="https://img.shields.io/badge/telemetry-zero-4B4B4B?labelColor=333333&style=flat-square">
</p>

<p align="center">
  <a href="#install">Install</a> ·
  <a href="#what-it-does">Features</a> ·
  <a href="#themes">Themes</a> ·
  <a href="#privacy-you-can-verify">Privacy</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="#contributing">Contributing</a> ·
  <a href="https://github.com/uncoalesced/fluxboard/issues/new/choose">Report a bug</a>
</p>

---

Your keyboard sees everything: every message, every search, every half-typed thought you deleted before sending. Most keyboards ship that somewhere.

FluxBoard keeps it on your phone. It has no analytics, no crash reporter, no ad SDK and no Google Play Services. The dictionary it builds from your typing stays in the app's private storage. You get glide typing, autocorrect that learns from you, themes you can edit down to the key and a built-in sticker studio. It is free, open source and needs no account.

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" alt="Typing with the GameBoy DMG theme" width="19%">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" alt="The Atari Retro theme" width="19%">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" alt="The keyboard panel for emoji and stickers" width="19%">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" alt="Theme Studio controls" width="19%">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" alt="Choosing a theme" width="19%">
</p>

</p>
<p align="center">
  <a href="https://rookieenough.github.io/Orion-Data/app/?id=fluxboard">
    <img src="https://raw.githubusercontent.com/RookieEnough/Orion-Store/main/assets/orion-badge.png" alt="Get it on Orion Store" height="48">
  </a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.uncoalesced.stickykeys%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Funcoalesced%2Ffluxboard%22%2C%22author%22%3A%22uncoalesced%22%2C%22name%22%3A%22FluxBoard%22%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%2C%5C%22autoApkFilterByArch%5C%22%3Atrue%7D%22%7D">
    <img src="assets/badge_obtainium.png" alt="Get it on Obtainium" height="48">
  </a>
  <a href="https://alternativeto.net/software/fluxboard/about/">
    <img src="https://img.shields.io/badge/AlternativeTo-FluxBoard-0092DB?style=for-the-badge&logo=alternativeto&logoColor=white" alt="FluxBoard on AlternativeTo" height="48">
  </a>
  <a href="https://fluxboard.en.uptodown.com/android">
    <img src="https://img.shields.io/badge/Uptodown-FluxBoard-00AAD5?style=for-the-badge" alt="Get it on Uptodown" height="48">
  </a>
</p>

## Install

v1.0.0-beta-03 needs Android 8.0 (API 26) or newer on 64-bit (`arm64-v8a`) or 32-bit (`armeabi-v7a`) devices.

| Source | Status | How to get it |
|---|---|---|
| GitHub Releases | Available | Download `FluxBoard-v1.0.0-beta-03-arm64-v8a-release.apk` (most modern phones) or `FluxBoard-v1.0.0-beta-03-armeabi-v7a-release.apk` from [v1.0.0-beta-03](https://github.com/uncoalesced/fluxboard/releases/tag/v1.0.0-beta-03) |
| Obtainium | Available | Add `https://github.com/uncoalesced/fluxboard` as an app source |
| Komi Store | Available | Search for FluxBoard, or add `uncoalesced/fluxboard` |
| F-Droid | Planned | Store metadata already lives in [`fastlane/`](fastlane/metadata/android/en-US) |

GitHub, Obtainium and Komi Store all deliver the same signed APK, so they update each other. GitHub shows a SHA-256 digest beside the file if you want to check it. F-Droid builds from source and signs with its own key, so an F-Droid install won't update over one from the other sources, and the reverse.

After installing:

1. Open FluxBoard and follow the setup prompts.
2. Enable it in your phone's keyboard settings.
3. Pick it as your default keyboard when asked.

## What it does

### Typing

- Glide typing that handles doubled letters, rounded corners and fast swipes. "to" and "too" trace the same path, so the other reading waits in the suggestion strip.
- Autocorrect and next-word prediction run entirely on the device across US, UK, Australian, Canadian, and Indian English variants auto-detected from your phone locale. Corrections are weighted by where keys actually sit, so "vall" becomes "call" and "dont" becomes "don't".
- On-device offline voice typing powered by Apache-2.0 TinyASR (streaming + full-context second-pass dictation, ~32 MB `en-ru-uk` pack + 2 MB Silero VAD) with legacy `sherpa-onnx` Moonshine and Parakeet models also supported. Speech models stay in private storage and can be downloaded over Wi-Fi or sideloaded locally from Settings.
- A dedicated bottom-left **Test Keyboard** button opens an in-app overlay so you can test typing, glide, themes, and layout changes without switching apps.
- Space-bar cursor scrubbing, a text-editing panel, and hold-backspace-then-swipe to delete whole words.
- A dedicated number pad (`1234`) with a field-aware scrollable operator column alongside symbol pages.
- Long-press any key for its symbols. The digits carry superscripts and fractions, and `$` offers currencies sorted by locale.
- Emoji picker with search, recents and an emoticons tab, a one-tap clipboard paste chip in the suggestion strip beside persistent clipboard history that only you can clear, and media controls for whatever is playing.

### Making it yours

- Edit every colour, the key shapes, fonts, a background image and the haze behind the keys.
- Remap the layout, including the symbol pages, and add a number row.
- Set height, key size and bottom gap on three separate sliders, or resize straight from the keyboard.
- Haptics with a strength slider, and typing stats (keys and words) that stay on the device.

### Stickers

- Cut a sticker out of a screenshot or photo using crop plus optional Play-Services-free ONNX background removal (`Fast` 4.6 MB, `Balanced` 44 MB, or `Studio` 98 MB open-licensed models downloaded on demand or sideloaded locally, with a Scan-and-Lift preview) and a manual eraser. Edit it later, sort it into categories and send it from the keyboard over Android `commitContent`.
- Trim a video clip and export it as a GIF (pure-Rust GIF89a encoder inside `libfluxboard_core.so`, zero extra dependencies) or an animated WebP (pure-Kotlin zero-dependency `AnimatedWebPMuxer` over Android's built-in WebP encoder, 16 KB aligned).
- Move your whole library to a new phone over local Wi-Fi (LAN only), paired with a QR code.

## Themes

<p align="center">
  <img src="assets/screenshots/themes-grid.png" alt="FluxBoard theme presets shown on the keyboard and labelled with their name" width="100%">
</p>

There are 72 built-in theme presets, from ZapCannonYT, GameBoy DMG and Atari Retro to Pastel Macaron, Ceramic Mechanical, Slate Ombre, Blush Porcelain, Smoked Glass, Paper Minimal and AMOLED Dark, with Light/Dark gallery filters and Theme Studio controls.

### Customize a theme

<p align="center">
  <img src="assets/screenshots/customize/1.png" alt="Step 1: open a theme in Theme Studio" width="30%">
  <img src="assets/screenshots/customize/2.png" alt="Step 2: pick a colour for the Enter key" width="30%">
  <img src="assets/screenshots/customize/3.png" alt="Step 3: the result on the keyboard, after also changing the spacebar colour and key style" width="30%">
</p>

1. Open FluxBoard, go to Themes and pick the preset closest to what you want.
2. Tap Customize. Theme Studio has four tabs: Colors, Keys & Style, Background, and Text & Manage. Enter, the spacebar and the modifier keys each take their own colour, corners and bevel are sliders, and a photo can sit behind the keys.
3. Tap the preview keys to feel the result, or use Full Test to type on the whole keyboard.

Editing a preset makes your own copy, so the original stays as it was. You can duplicate a theme to try a variation, or reset your edits.

## Privacy you can verify

Two of FluxBoard's biggest privacy claims are checked by the build, so breaking either one stops a release.

- Every release APK is unpacked, and its DEX files and R8 mapping are scanned. Any Play Services, ML Kit, Firebase or `datatransport` class fails the build. The check includes a positive control, so a broken scan fails loudly instead of passing.
- The usage log that tester builds keep is absent from release builds as a class, not just switched off by a flag.
- In a password or PIN field, FluxBoard stops learning, suggesting, autocorrecting, glide-decoding and capturing the clipboard. A numeric PIN field gets a digits-only pad. A private-mode switch covers everything else.
- Your personal dictionary and clipboard history are kept out of Android's cloud backup.

The full picture, including every permission and why it exists, is in [PRIVACY.md](docs/PRIVACY.md). See also [SECURITY.md](docs/SECURITY.md) and [TERMS.md](docs/TERMS.md).

## Build from source

You need JDK 17+ and the Android SDK for API 36. The `sherpa-onnx` static runtime AAR is fetched from upstream and verified against its pinned SHA-256 rather than checked into git:

```bash
git clone https://github.com/uncoalesced/fluxboard.git
cd fluxboard
mkdir -p sherpa-onnx/libs
curl -fsSL -o sherpa-onnx/libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar
echo "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087  sherpa-onnx/libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar" | sha256sum -c -
./gradlew assembleDebug
```

`./gradlew build` runs the same gate as CI: ktlint, the unit suite across all modules, lint, and the release build with its privacy checks.

Release signing reads a `keystore.properties` at the repo root that points at a keystore kept outside it. Neither is committed. Without the file the release build comes out unsigned instead of failing, so fresh clones, CI and F-Droid just work.

### Packaging details

| | |
|---|---|
| Application ID | `com.uncoalesced.stickykeys` |
| Version | v1.0.0-beta-03 |
| Min / compile / target SDK | 26 (Android 8.0) / 36 / 37 (Android 17) |
| License | [MIT](LICENSE) |
| Source tag | Each release is tagged with its version name |
| Store metadata | [`fastlane/metadata/android/en-US`](fastlane/metadata/android/en-US) |
| Language | Kotlin and Rust (`:native-core`). Python is used only for offline dictionary, emoji, STT/segmentation manifest, and icon tooling. |

## Under the hood

| Layer | Choice |
|---|---|
| UI | Jetpack Compose, including inside the keyboard itself |
| Architecture | MVVM with unidirectional data flow |
| DI | Hilt (the IME's own ViewModels are built by hand) |
| Persistence | Room for anything queryable, files on disk for sticker bytes, voice models, and cutout models |
| Native core | `:native-core` (shared Rust `libfluxboard_core.so`, 16 KB ELF aligned): zero-copy `mmap` `"FLC2"`/`"FLB2"` decoder + `sticker_fx` image post-processing + `gif_encoder` (pure-Rust GIF89a encoder) |
| Speech | `sherpa-onnx` v2.0.4 + bundled Silero VAD v5 (optional `en-*` models downloaded from `models-v1` or sideloaded on demand) |
| Sticker cutout | `onnxruntime-android` v1.23.0 (optional Apache-2.0/MIT `Fast`/`Balanced`/`Studio` models downloaded from `sticker-models-v1` or sideloaded on demand) + manual eraser fallback |
| Animation export | Pure-Rust GIF89a encoder in `libfluxboard_core.so` (GIF) + pure-Kotlin `AnimatedWebPMuxer` (animated WebP, zero extra native `.so` deps) |
| Concurrency | Coroutines and Flow |
| Transfer | Encrypted local Wi-Fi (LAN) device-to-device migration using standard sockets |
| Size | `arm64-v8a` (64-bit) release APK (~58.4 MB) stays well under the CI-enforced 100 MB ceiling (32-bit `armeabi-v7a` is omitted for `v1.0.0-beta-03`) |

The 7 Gradle modules are `app` (settings, Theme Studio, Test Keyboard overlay, and sticker management), `keyboard-core` (the IME, prediction, theming, clipboard, voice session), `sticker-core` (data layer and image pipeline), `native-core` (shared Rust `libfluxboard_core.so` decoder, `sticker_fx`, and `gif_encoder` wrapper), `transfer` (device-to-device migration), `sherpa-onnx` (static AAR wrapper), and `baselineprofile`. More in [ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Contributing

Contributions are welcome. [CONTRIBUTING.md](docs/CONTRIBUTING.md) covers the build, the house style and the few non-negotiables. The main one: nothing may add telemetry or a Play Services dependency. See also [CODE_OF_CONDUCT.md](docs/CODE_OF_CONDUCT.md) and [ACCESSIBILITY.md](docs/ACCESSIBILITY.md) (we are actively looking for contributors and testers to help make FluxBoard easier to use with TalkBack, Switch Access, and on-device TTS).

Bug reports from real devices are the most useful thing you can send. There are issue templates for general bugs, keyboard problems and feature ideas.

## Standing on shoulders

- [FlorisBoard](https://github.com/florisboard/florisboard), the main reference for building an Android IME, and for its theming and dictionary approach.
- [EweSticker](https://github.com/FredHappyface/Android.EweSticker), prior art for a sticker keyboard and multi-format sticker handling.
- [LocalSend](https://github.com/localsend/localsend), the model for serverless transfer between devices on a network.
- [ZXing](https://github.com/journeyapps/zxing-android-embedded) and [qrcode-kotlin](https://github.com/g0dkar/qrcode-kotlin) for QR pairing. Both are Apache-2.0 and neither needs Play Services.
- **Dictionary & LM data (strict Apache-2.0 / MIT / Public Domain):** [AOSP LatinIME](https://android.googlesource.com/platform/packages/inputmethods/LatinIME/) (`en_US`, `en_GB`, Apache-2.0), SCOWL 2020.12.07 + VarCon (capped at level 70, MIT-like / PD / Ispell BSD-style), 12Dicts 6.0.2 (Public Domain), [CSpell](https://github.com/streetsidesoftware/cspell-dicts) (MIT), US Census 1990 names (Public Domain), [GammaCorpus v2 50k](https://huggingface.co/datasets/rubenroy/GammaCorpus-v2-50k) (Apache-2.0), and FluxBoard's formal Indian English delta (MIT).
- **Optional sticker segmentation models (`sticker-models-v1`):** U2NetP (Apache-2.0, ONNX via `rembg` MIT), ISNet General INT8 QDQ (MIT, upstream DIS Apache-2.0), and BiRefNet-Lite FP16 (MIT). Full notices in [`THIRD_PARTY_NOTICES.txt`](THIRD_PARTY_NOTICES.txt).

## License

[MIT](LICENSE). Copyright 2026 uncoalesced and ZapCannonYT. See [AUTHORS.md](docs/AUTHORS.md) and [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt).

Using the app is also covered by [TERMS.md](docs/TERMS.md), which mostly repeats the MIT license: no warranty, and you're responsible for what you type.

---

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" alt="FluxBoard icon" width="64">
  <br>
  <sub>FluxBoard v1.0.0-beta-03</sub>
</p>
