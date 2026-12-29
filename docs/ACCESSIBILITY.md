<!-- Engineered by uncoalesced -->

# Accessibility

FluxBoard is a keyboard that people interact with hundreds of times a day. A keyboard that only works well for sighted, two-handed touch typists leaves a lot of people behind. We want FluxBoard to be genuinely usable for disabled people, and we are treating accessibility as real engineering work rather than an afterthought.

This document lays out what works today, what we plan to build next, where the current gaps are, and how you can help us get it right.

## What works today

- **On-device offline voice typing:** FluxBoard runs `sherpa-onnx` with bundled Silero VAD v5 and five downloadable or sideloadable English speech models (Moonshine Tiny, Moonshine Base, Parakeet TDT 110M, Parakeet TDT 0.6B v2, and Parakeet TDT 0.6B Redux). Users who prefer or need hands-free input can dictate directly inside any text field without sending audio to a remote server.
- **Sizing and one-handed reach:** Keyboard height, key size, and bottom spacing can be adjusted independently in Settings or resized directly from the keyboard toolbar. Left-handed and right-handed one-handed docking modes narrow the key grid into a framed panel with a side rail for switching sides or expanding back to full width.
- **High-contrast theming:** Theme Studio lets you set keycap, text, border, accent, and background colors directly. The 32 built-in presets include Light, Paper Minimal, and AMOLED Dark options.
- **Cursor and text navigation:** Bottom navigation arrow keys and a hold-to-scrub 2D spacebar trackpad let you move line-by-line and character-by-character without tapping small text handles inside the host app.
- **Tactile feedback:** Haptic feedback is configurable via a strength slider in Settings.

## Where we want to go

We want FluxBoard to work well for people with visual, motor, and speech-related disabilities while keeping every feature private and on-device. Our planned roadmap includes:

- **On-device text-to-speech (TTS) feedback:** Optional spoken key labels, word confirmations, and readback for typed or dictated text using local Android TTS engines, with zero cloud dependency.
- **Full TalkBack and screen-reader coverage:** Complete, predictable semantic labels, explore-by-touch support, and clean focus traversal across the typing keys, suggestion strip, clipboard panel, sticker picker, and settings screens.
- **Switch Access and external-input support:** Reliable focus order and activation paths for Android Switch Access and hardware keyboards.
- **Reduced-motion support:** Respecting Android's system reduced-motion / animator-duration settings so visual effects (such as the voice typing and sticker cutout aurora animations) switch cleanly to static indicators.
- **Larger touch-target and simplified-layout presets:** Dedicated presets for users who need larger keys, wider hit areas, or fewer simultaneous toolbar controls.

## We are looking for contributors and testers

We are a small team at uncoalesced, and we do not use TalkBack, Switch Access, or assistive voice workflows as our own daily drivers. Guessing at accessibility from documentation produces bad software.

If you are a disabled user, rely on assistive technology on Android, or have experience building accessible Jetpack Compose and Android IME interfaces, we would genuinely like to work with you:

- **Test and report barriers:** Open an issue using the [keyboard issue template](https://github.com/uncoalesced/fluxboard/issues/new/choose) and tell us what broke, which Android version and assistive tool you used (for example TalkBack, Switch Access, or magnification), and what you expected to happen.
- **Design and review flows:** Help us review semantics, focus order, TTS readback behavior, and high-contrast defaults before we ship them.
- **Write code:** PRs for Compose semantics, TalkBack support, on-device TTS integration, reduced-motion handling, or accessible layout presets are high priority and welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) for the build setup and house rules.

## Known gaps right now

Being direct about what is not finished yet:

- The Jetpack Compose IME key grid and sticker/GIF picker have not yet gone through a full TalkBack or Switch Access audit.
- On-device TTS readback is not implemented yet.
- The voice typing and cutout aurora animations do not yet disable themselves automatically when Android's animator duration scale is set to zero.
- Some secondary controls in Theme Studio and Sticker Studio still need explicit content descriptions and minimum touch-target audits.

If you hit an accessibility blocker that is not listed here, please file an issue so we can track it and fix it.
