<!-- Engineered by uncoalesced -->

# Architecture

What the code actually does, as of `v1.0.0-beta-03`. Where a decision looks odd, the
reason is usually that the obvious version was tried and broke something.

## Principles

Everything works offline. The only network code in the app is device-to-device
transfer and optional user-initiated downloads of speech (`models-v1`) and
background-removal (`sticker-models-v1`) models from pinned GitHub release URLs;
nothing about typing, speech decoding, or sticker cutout touches the network.

No telemetry, no analytics, no crash reporter, no Play Services. This is checked
against the built APK in CI rather than trusted.

State flows one way. ViewModels hold `StateFlow`, the UI collects it, events go
back up as function calls. ViewModels hold no Context and no View.

Room is the source of truth for anything queryable. Large binaries live on disk and
Room indexes them.

## Modules

```
app  ──────────► sticker-core ────► native-core
 │  ────────────► keyboard-core ──► sticker-core
 │  │                              ├──► sherpa-onnx
 │  │                              └──► native-core
 └  ────────────► transfer
```

There are 7 Gradle modules (`:app`, `:keyboard-core`, `:sticker-core`, `:native-core`,
`:transfer`, `:sherpa-onnx`, and `:baselineprofile`). `app` is the settings, Theme Studio,
`KeyboardTestOverlay`, and sticker-management UI, and the only module with an
Activity (aside from `RecordAudioPermissionActivity` for mic requests).
`keyboard-core` is the IME: prediction, autocorrect, glide, `InputConnectionController`,
offline voice session control, theming, layouts, clipboard, haptics. `native-core`
wraps the shared Rust crate (`rust/fluxboard-core`, built as `libfluxboard_core.so`
with `panic = "unwind"` and 16 KB ELF page alignment) providing zero-copy `mmap`
`"FLC2"`/`"FLB2"` decoding (`decoder`) and sticker matte/outline post-processing
(`sticker_fx`), with pure-Kotlin fallbacks whenever native code is unavailable.
`sherpa-onnx` wraps the static native AAR for offline speech recognition and Silero
VAD v5. `sticker-core` is the data layer and image pipeline. `transfer` is pairing
and migration.

`keyboard-core` depends on `sticker-core` because the keyboard renders the sticker
library inside its emoji picker.

## Tech stack

Kotlin, Rust (`:native-core` with `jni` 0.21 and `libc` 0.2), Jetpack Compose with
Material 3, Hilt, Room, Coroutines and Flow. Local LAN transfer uses standard sockets
and ECDH/AES encryption inside `transfer` (no OkHttp or Retrofit). AGP 9 with its
built-in Kotlin support, JDK 17, min SDK 26, compile SDK 36, target SDK 37 (`arm64-v8a` release target).

Preferences are `SharedPreferences`, not DataStore. Each setter publishes to its
own `StateFlow` directly. There is deliberately no
`OnSharedPreferenceChangeListener`: those are held weakly, R8 removes the field
that keeps one alive, and the result was a release build where no setting took
effect until the process restarted. A CI check rejects reintroducing one.

Image work uses the pure-Rust `gif_encoder` inside `:native-core` (`libfluxboard_core.so`, GIF89a with zero extra dependencies), Android's built-in WebP encoder muxed by our pure-Kotlin
zero-dependency `AnimatedWebPMuxer` (RFC 9649, no extra native `.so` libraries),
`:native-core` (`sticker_fx` Euclidean distance transform for outlines and matte
post-processing with Kotlin fallback), and optional Play-Services-free ONNX Runtime
(`onnxruntime-android` v1.23.0) subject segmentation via `OnnxSubjectSegmenter` and
`SegmentationModelStore`. Editing flows live inside the unified `StickerStudioScreen`
(with `Cutout`, `Erase`, `Crop`, `Outline`, `Text`, `Filters`, and `Export` tabs), using
Fast/Balanced/Studio Apache-2.0/MIT ONNX models downloaded on demand or sideloaded locally
with a manual eraser fallback.

## The keyboard hosts Compose itself

An IME is a Service, not an Activity, so `StickyKeysIME` implements the Lifecycle,
ViewModelStore, and SavedStateRegistry owners itself so a `ComposeView` can live
inside it.

The owners have to be set on `window.window.decorView`, not on the `ComposeView`
that gets returned. `setInputView()` inserts that view into the framework's own
decor, and `AbstractComposeView` resolves its recomposer by walking up from the
decor root, so tags on our own view are never in the search path. Getting this
wrong produces a keyboard that never appears and a crash on the main thread that
reads like nothing happening.

The IME's ViewModels are built by a hand-written factory in the service rather than
by Hilt. Adding a constructor parameter to one means editing that factory.

## One height for every mode

`rememberImePanelHeight()` is the single source: a dimension resource with a
landscape override, plus the number row's own height when it is on, scaled by the
user's height preference, with a floor and a window cap.

Every mode uses it, so switching between typing, emoji, clipboard, and text editing
never resizes the window. The number row adds height rather than dividing the
existing space, because drawing it inside a fixed panel cost every key a fifth of
its height.

The quick-access toolbar lives outside that fixed panel, in an outer Column. It
grows the window upward. Putting it inside means its height can only come from the
key grid, which squashes every key and shifts the board under the user's thumbs.

## Gestures

`KeyGestures.kt` holds one press state machine, not per-key handlers. Its
thresholds and pure decisions are in `KeyGestureRules.kt`, the long-press
alternates in `KeyAlternates.kt`, and the space-bar scrub in `ScrubGesture.kt`. It replaces
`clickable` rather than sitting beside it, because two detectors both claim the
down event, which is why the button role and click action are restated in
`semantics` or the keys become unreachable in TalkBack.

Four outcomes: repeat for backspace, an alternates strip for long-press,
positional scrubbing on the space bar, and glide.

Glide belongs to the key that received the touch. `GlideTracker` holds only the
thing one key cannot know, which is where the other keys are, and each key
registers its own rectangle from the `onGloballyPositioned` it already had. A press
becomes a glide when it leaves its own key's bounds rather than after a fixed
pixel distance, because the same distance means different things on a narrow key
and a wide one.

Keys register the character they currently type, lowercased. Registering the
shifted form meant every glide decoded to nothing while shift was armed, silently.

The caret and composing state are owned by `InputConnectionController`
(`ime/ic/`), never moved with `KEYCODE_DPAD_*`. A DPAD event is a focus-navigation
event that editors happen to interpret as caret movement, and at the end of the
text it falls through to the host window's focus search and moves focus out of the
field entirely. `CommitStrategySelector` picks one of four editor commit strategies
per `EditorProfile`: `StandardComposingStrategy`, `ChatEditorStrategy`,
`ChromiumWebViewStrategy`, and `TerminalLiteralStrategy`, paired with
`PhantomSpaceController`, predicted-caret tracking, API 33/34 dispatch, password/PIN
privacy isolation, and a runtime `useComposingMode` kill-switch.

## Prediction

Static dictionaries use a two-tier uncompressed binary layout so `:native-core` can
`mmap` them directly out of the APK (`noCompress += listOf("flc2", "flb2")`): one
shared English core (`dict_en_core.flc2`), five compact regional dialect deltas
(`dict_delta_en_US.flc2`, `en_GB`, `en_AU`, `en_CA`, `en_IN`) resolved through
`EnglishVariant` and `VarConVariantTable`, and a bigram language model
(`bigram_lm.flb2`). All assets are generated strictly from Apache-2.0, MIT, and
Public Domain sources (see `dictionary-tools/LICENSES.md` and
`THIRD_PARTY_NOTICES.txt`).

`DecodeCoordinator` routes touch, literal, and glide requests to `RustDecoderEngine`
(`:native-core` `decoder` module, zero-copy `mmap` over `"FLC2"`/`"FLB2"` with
`panic = "unwind"` JNI guards) and falls back transparently to
`KotlinBloomDecoderEngine` if the native library is unavailable or fails to open.

`PredictionEngine` coordinates `PersonalLearningEngine` across in-memory L1 caches
(`BloomPersonalLexicon` with prefix bucketing, `BloomPersonalBigramCache`, and
recency-decayed `BloomPersonalTrigramCache`), `BloomRejectionCache` (bounded,
persistent `(typedLower, wrongLower)` rejection suppression so undoing one correction
never penalizes the target word globally), and Room L2 storage (`PersonalWordEntity`,
`PersonalBigramEntity` in `keyboard_database`). `PersonalLearningEngine` isolates
single-occurrence out-of-vocabulary typos via OOV typo quarantine until repeated and
applies 14-day smooth exponential decay alongside capacity pruning.

On-device adaptive spatial, trajectory, and threshold modeling sits in
`BloomSpatialProfile` (`bloom_profile.bin` per-key glide centroid offsets with
snapshot/rollback on revert), `SmartKeyHitbox` (adaptive 2D Gaussian tap
centroids and X/Y variances in `bloom_tap_profile.bin`, plus context-weighted
boundary hit-testing near key borders), `BloomMemoryVault` v3 (`bloom_user_memory.bin`
SHA-256-verified unified snapshot including `BloomRejectionCache` entries, coalesced
off the keystroke hot path and deleted atomically with the other `.bin` stores via
`BloomStateFiles` on clear), `BloomAdaptiveThreshold` (local autocorrect threshold
calibration tuned from accept/revert feedback), `BloomTrajectoryAligner` and
`BloomTypeDecoder` (SHARK² dual-channel shape/location matching with curvature/dwell
weighting, soft endpoint priors, 48-point arc-length resampling, and top-K LM-reranked
DTW glide beam search), `BloomTriggerPredictor` (multi-gate autocorrect commit
scoring), and `BloomRevertHistory` (session-scoped undo suppression). The glide decoder
(`GlideDecoder`) and spelling correction (`SpellingCorrector`, including omitted-space
splitting and merge recovery) are plain Kotlin classes with no Android dependencies,
built from a function that hands out cursors so JVM tests can run against the
shipped dictionary binaries directly. `Flictionary.kt` describes the trie format
and holds the exact-word lookup they share.

Edit costs are weighted by key geometry (`SmartKeyHitbox` and `KeyProximity`)
rather than uniform, with branch-and-bound pruning inside `dfsEditDistance`.
Uniform costs make every one-edit candidate a tie, which hands the decision to raw
frequency and picks the commoner word over the one the user's finger explains.

Several repairs sit outside the edit-distance trie walk: case is restored from the
typed word, adjacent transpositions pair swapped touch coordinates, and compound
run-on space splitting separates missing-space joins (`alot`, `thankyou`,
`goodmorning`, `ofcourse`, `inorder`, and mispressed space-neighbour joins) with
full multi-word Backspace and suggestion-chip undo.

Key commits are synchronous. Space and word-ending punctuation commit first, then
apply any correction as a follow-up edit guarded by a generation token. A key
commit never waits on a suspending lookup.

## Privacy gates

`IncognitoState` is one singleton flag, read by the learning gate, clipboard
capture, and the lock indicator. There is deliberately not a second copy.

`fieldKindFor(inputType)` classifies the field. It exists because
`IME_FLAG_NO_PERSONALIZED_LEARNING` has to be set by the host app and Android's own
text fields do not set it for passwords.

Write gating and read gating are separate on purpose. Incognito suspends writes and
leaves reads working, which is right for a field the host merely asked not to learn
from and wrong for a password. All privacy-gated states (password, PIN, and
credential fields, `IME_FLAG_NO_PERSONALIZED_LEARNING`, and manual Private Mode)
disable word/bigram learning, hitbox calibration, adaptive threshold updates, and
context-weighted hit-testing; sensitive fields and manual Private Mode suppress
suggestions, autocorrect, and glide decoding as well.

## Themes and layouts

Both are JSON: shipped presets in assets, user copies in `filesDir`, with the active
one named by an id in preferences.

Resolution never leaves the active value unset and repairs the stored id when it
points at nothing, or every launch rediscovers the same dangling pointer. Files that
cannot be parsed, or that parse but fail validation, are renamed rather than re-read
and re-skipped forever.

`KeyboardTheme.sanitized()` drops override combinations that paint invisible keys,
such as a glyph colour equal to the key fill, which two colour pickers defaulting to
the same swatch reach in two taps. It drops only the offending override.

A bad theme survives force-stop, cache clearing, and reboot, because the id is in
preferences and the file is in `filesDir`. That is why there is also a reset button.

## Content provider

`.sticker` is an extension `MimeTypeMap` cannot resolve, so the stock `FileProvider`
answered null for `getType()` on every sticker this app has produced. Apps that
resolve a URI's own type before accepting content refuse that.

`StickerFileProvider` reads the type from the file's magic bytes rather than from
Room, because a content provider can be queried without the rest of the app being
alive. It is registered in `keyboard-core`'s manifest, which is where the provider
authority lives.

## Generated assets

The dictionary, emoji data, and launcher icons are generated offline by the Python
tooling in `dictionary-tools/`, `emoji-tools/`, and `icon-tools/`, and committed.
Optional speech and sticker segmentation release manifests are staged and verified
with `stt-tools/` and `sticker-tools/`. Nothing is fetched unless the user
explicitly starts a model download.

Emoji ship as categorisation data only. Android draws the glyphs from its own font,
and `EmojiRepository` filters by `Paint.hasGlyph()` rather than an SDK version table,
because font coverage tracks the system font and OEMs update that on their own
schedule.

## Where things are

The keyboard's own code is in `keyboard-core/.../ime/`, the prediction engine in
`keyboard-core/.../domain/engine/`, and the settings app in `app/.../ui/screens/`.

| Looking for | File |
|---|---|
| The keyboard board and its state wiring | `ime/TypingKeyboardView.kt` |
| One key, its glyph and press feedback | `ime/KeyboardKey.kt` |
| The suggestion strip's chips | `ime/SuggestionStrip.kt` |
| The glide trail drawn over the keys | `ime/GlideTrail.kt` |
| The handlers every key is wired with | `ime/KeyHandlers.kt` |
| What a key press does | `ime/KeyPressHandling.kt` |
| Press, hold and glide detection | `ime/KeyGestures.kt`, thresholds in `ime/KeyGestureRules.kt` |
| Long-press alternates | `ime/KeyAlternates.kt` |
| Word boundaries and sentence starts | `ime/TextBeforeCursor.kt` |
| Building the IME's ViewModels | `ime/ImeViewModelFactory.kt` |
| Sending a sticker into the editor | `ime/StickerCommit.kt` |
| InputConnection strategies and composing | `ime/ic/InputConnectionController.kt` |
| Rust/Kotlin decoder routing | `domain/decoder/DecodeCoordinator.kt`, `RustDecoderEngine.kt` |
| Persistent rejected-pair cache | `domain/engine/BloomRejectionCache.kt` |
| Glide decoding | `domain/engine/GlideDecoder.kt` |
| Autocorrect | `domain/engine/SpellingCorrector.kt` |
| In-app keyboard test overlay | `app/.../ui/components/KeyboardTestOverlay.kt` |
| Shared Rust native core | `rust/fluxboard-core/` (`:native-core`) |
| Pure-Kotlin animated WebP muxer | `sticker-core/.../animation/AnimatedWebPMuxer.kt` |
| A settings screen's state | `ui/screens/<Name>ViewModel.kt`, beside `<Name>Screen.kt` |

Conventions for new code, from ADR 0001 (`docs/adr/`):

- One file per thing a reader would search for, named after it.
- Pure logic, with no Compose and no Android, goes in its own file with a test that
  calls it directly. Thresholds live beside the logic that reads them.
- A screen's ViewModel and UI state go in `<Name>ViewModel.kt`; the composables in
  `<Name>Screen.kt`.
- Moving code never widens visibility past what the new file needs.
