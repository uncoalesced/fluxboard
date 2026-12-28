# Engineered by uncoalesced
"""Safely upload verified flat ONNX segmentation assets to GitHub release sticker-models-v1 via gh CLI."""

from __future__ import annotations

import argparse
import json
import subprocess
from pathlib import Path

from verify_manifest import verify


def collect_release_files(manifest_path: Path, assets_dir: Path) -> list[Path]:
    data = json.loads(manifest_path.read_text(encoding="utf-8"))
    files: list[Path] = []
    for model in data.get("models", []):
        for fspec in model.get("files", []):
            candidate = assets_dir / fspec["releaseAssetName"]
            if candidate.is_file():
                files.append(candidate)
    notices = assets_dir / "THIRD_PARTY_NOTICES.txt"
    if notices.is_file():
        files.append(notices)
    return files


def release_exists(tag: str) -> bool:
    result = subprocess.run(
        ["gh", "release", "view", tag],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        check=False,
    )
    return result.returncode == 0


def main() -> None:
    parser = argparse.ArgumentParser(description="Publish sticker-models-v1 release assets")
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument("--tag", default="sticker-models-v1")
    parser.add_argument("--title", default="Sticker Segmentation Models v1")
    parser.add_argument(
        "--notes",
        default="On-device permissive-licensed (MIT / Apache-2.0) ONNX subject segmentation models for FluxBoard.",
    )
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    if verify(args.manifest, args.assets) != 0:
        raise SystemExit(1)

    files = collect_release_files(args.manifest, args.assets)
    if not files:
        raise SystemExit("No verified release files found to upload.")

    create_cmd = ["gh", "release", "create", args.tag, "--title", args.title, "--notes", args.notes]
    upload_cmd = ["gh", "release", "upload", args.tag, *(str(f) for f in files), "--clobber"]

    if args.dry_run:
        print("DRY RUN (create if missing):", " ".join(create_cmd))
        print("DRY RUN (upload):", " ".join(upload_cmd))
        return

    if not release_exists(args.tag):
        subprocess.run(create_cmd, check=True)
    subprocess.run(upload_cmd, check=True)


if __name__ == "__main__":
    main()
