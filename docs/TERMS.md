<!-- Engineered by uncoalesced -->

# Terms and conditions

Last updated 18 November 2026. Applies to FluxBoard `v1.0.0` and later.

FluxBoard is free MIT-licensed software with no accounts and no service behind it,
so most of what a normal terms document exists to cover does not apply here.
There is nothing to subscribe to, nothing to cancel, and no data of yours held
anywhere we could withhold.

What follows is short on purpose.

## The licence is the real agreement

The software is provided under the [MIT licence](../LICENSE). You may use, copy,
modify, and redistribute it, including commercially, provided the copyright notice
and licence text travel with it.

Where this document and the MIT licence disagree, the licence wins.

## No warranty

Stated in the licence and repeated here because it matters more for a keyboard
than for most software:

> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
> IMPLIED.

This software has bugs we know about, listed in the README, and bugs we do
not. An input method sits between you and everything you type, so a defect can
mean a mistyped message, a lost draft, or text going somewhere you did not
intend. We test on real hardware and we write down what we could not verify, but
we cannot promise correctness.

Do not rely on it for anything where a typing error would be expensive, and do
not treat the clipboard history as a backup of anything.

## No liability

To the extent the law allows, the authors are not liable for any loss arising from
using this software. That includes lost or corrupted text, lost stickers, and
anything that follows from a bug.

The parts of consumer law where you live that cannot be excluded by agreement are
not excluded by this. If your jurisdiction gives you rights this paragraph appears
to remove, you keep them.

## What is yours

Everything you make with it. Stickers, themes, layouts, your dictionary. No
licence to any of it is claimed, and none of it is transmitted anywhere, so no
such licence would be any use.

## What you are responsible for

- What you type, send, and share, and any consequences of it.
- Having the right to use images you import as stickers. The app cannot tell
  whether a picture is yours.
- Anything you build on a fork. If you distribute a modified version, the
  modifications are yours, and it needs to be clear it is not this build.

## Age

Not directed at children under 13, and there is nothing to register for. Anyone
can install it; nothing is collected from anyone.

## No support commitment

Two people work on this in their own time. Issues get read and most get answered,
but there is no response-time promise and no obligation to fix any particular bug
or accept any particular patch.

Security reports are the exception in practice: [SECURITY.md](SECURITY.md) sets
out how to send one privately and what to expect.

## Pre-release and debug builds

Builds whose version string contains `ALPHA`, `BETA`, or `-testing` are
pre-release builds:

- Experimental features and rough edges are more likely to reach shipped APKs.
- Debug builds use a separate signing key from stable release APKs, and `v1.0.0`
  uses a rotated release signing key compared with `v0.1.7.5-BETA` and earlier,
  so switching keys requires migrating data over Wi-Fi transfer and uninstalling
  the older build once.

The app checks whether it is a pre-release from its version string rather than
from a separate flag, so a stable release build cannot label itself as a
pre-release by mistake.

## If these terms change

Changes get committed to this file with the date above updated, and noted in
[CHANGELOG.md](CHANGELOG.md) if they are material. There is no mechanism for
retroactive terms here: the version you have is governed by the file that shipped
with it, and the git history shows what that said.

## Contact

The [issue tracker](https://github.com/uncoalesced/fluxboard/issues).
