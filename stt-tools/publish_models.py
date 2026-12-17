# Engineered by uncoalesced
"""Upload verified flat STT assets to the GitHub models-v1 release tag via gh CLI."""

from __future__ import annotations

import argparse
import subprocess
from pathlib import Path

from verify_manifest import verify


def main() -> None:
    parser = argparse.ArgumentParser(description="Publish models-v1 release assets")
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument("--tag", default="models-v1")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    if verify(args.manifest, args.assets) != 0:
        raise SystemExit(1)

    files = sorted(p for p in args.assets.iterdir() if p.is_file())
    cmd = ["gh", "release", "upload", args.tag, *(str(f) for f in files), "--clobber"]
    if args.dry_run:
        print("DRY RUN:", " ".join(cmd))
        return
    subprocess.run(cmd, check=True)


if __name__ == "__main__":
    main()
