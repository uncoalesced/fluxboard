# Engineered by uncoalesced
"""Verify staged STT assets against model_manifest.json before release upload."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from hash_manifest import sha256_file

EXPECTED_BASE_URL = "https://github.com/uncoalesced/fluxboard/releases/download/models-v1/"


def verify(manifest_path: Path, assets_dir: Path | None = None) -> int:
    data = json.loads(manifest_path.read_text(encoding="utf-8"))
    errors: list[str] = []

    if data.get("baseUrl") != EXPECTED_BASE_URL:
        errors.append(f"Unexpected baseUrl: {data.get('baseUrl')}")

    for model in data.get("models", []):
        calc_total = 0
        for fspec in model.get("files", []):
            size = int(fspec["sizeBytes"])
            digest = str(fspec["sha256"])
            calc_total += size
            if len(digest) != 64:
                errors.append(f"Bad sha256 length for {fspec['releaseAssetName']}")
            if assets_dir is not None:
                candidate = assets_dir / fspec["releaseAssetName"]
                if not candidate.is_file():
                    errors.append(f"Missing staged file: {candidate}")
                else:
                    if candidate.stat().st_size != size:
                        errors.append(f"Size mismatch for {candidate.name}")
                    actual = sha256_file(candidate)
                    if actual.lower() != digest.lower():
                        errors.append(f"SHA-256 mismatch for {candidate.name}")
        if calc_total != int(model.get("diskBytes", -1)):
            errors.append(f"diskBytes mismatch for {model['id']}: {calc_total}")

    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    print(f"Verified {len(data.get('models', []))} models in {manifest_path.name}")
    return 0


def main() -> None:
    parser = argparse.ArgumentParser(description="Verify model_manifest.json integrity")
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--assets", type=Path, default=None)
    args = parser.parse_args()
    raise SystemExit(verify(args.manifest, args.assets))


if __name__ == "__main__":
    main()
