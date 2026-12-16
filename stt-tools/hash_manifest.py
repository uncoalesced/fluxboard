# Engineered by uncoalesced
"""Compute SHA-256 and byte sizes for staged STT model assets and update model_manifest.json."""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def update_manifest(manifest_path: Path, assets_dir: Path, vad_file: Path | None) -> None:
    data = json.loads(manifest_path.read_text(encoding="utf-8"))
    if vad_file is not None and vad_file.is_file():
        data["vad"]["sizeBytes"] = vad_file.stat().st_size
        data["vad"]["sha256"] = sha256_file(vad_file)

    for model in data["models"]:
        total = 0
        for file_spec in model["files"]:
            asset_path = assets_dir / file_spec["releaseAssetName"]
            if asset_path.is_file():
                size = asset_path.stat().st_size
                file_spec["sizeBytes"] = size
                file_spec["sha256"] = sha256_file(asset_path)
            total += file_spec["sizeBytes"]
        model["diskBytes"] = total

    manifest_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(description="Update SHA-256 hashes in model_manifest.json")
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument("--vad", type=Path, default=None)
    args = parser.parse_args()
    update_manifest(args.manifest, args.assets, args.vad)


if __name__ == "__main__":
    main()
