# Engineered by uncoalesced
"""Verify staged ONNX segmentation assets and schema integrity of segmentation_manifest.json."""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

from hash_manifest import sha256_file

EXPECTED_BASE_URL = "https://github.com/uncoalesced/fluxboard/releases/download/sticker-models-v1/"
HEX_SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
ALLOWED_TIERS = {"FAST", "BALANCED", "STUDIO"}
DISALLOWED_LICENSE_TOKENS = ("agpl", "gpl", "non-commercial", "noncommercial", "nc-", "bria")

REQUIRED_TENSOR_FIELDS = (
    "inputName",
    "inputShape",
    "inputWidth",
    "inputHeight",
    "inputLayout",
    "inputDtype",
    "colorOrder",
    "rescaleFactor",
    "mean",
    "std",
    "outputName",
    "outputShape",
    "outputDtype",
    "applySigmoid",
    "minMaxNormalize",
)


def _check_tensor(model_id: str, tensor: object, errors: list[str]) -> None:
    if not isinstance(tensor, dict):
        errors.append(f"Missing or invalid tensor metadata for {model_id}")
        return
    for key in REQUIRED_TENSOR_FIELDS:
        if key not in tensor:
            errors.append(f"Missing tensor.{key} for {model_id}")
    if len(tensor.get("mean", [])) != 3 or len(tensor.get("std", [])) != 3:
        errors.append(f"tensor.mean and tensor.std must have 3 elements for {model_id}")
    if tensor.get("inputLayout") != "NCHW":
        errors.append(f"Expected NCHW inputLayout for {model_id}, got {tensor.get('inputLayout')}")
    if not isinstance(tensor.get("applySigmoid"), bool):
        errors.append(f"tensor.applySigmoid must be boolean for {model_id}")
    if not isinstance(tensor.get("minMaxNormalize"), bool):
        errors.append(f"tensor.minMaxNormalize must be boolean for {model_id}")


def verify(manifest_path: Path, assets_dir: Path | None = None) -> int:
    data = json.loads(manifest_path.read_text(encoding="utf-8"))
    errors: list[str] = []

    if data.get("schemaVersion") != 1:
        errors.append(f"Unexpected schemaVersion: {data.get('schemaVersion')}")

    base_url = data.get("baseUrl", "")
    if not isinstance(base_url, str) or not base_url.startswith("https://"):
        errors.append(f"baseUrl must be HTTPS: {base_url}")
    elif base_url != EXPECTED_BASE_URL:
        errors.append(f"Unexpected baseUrl: {base_url}")

    models = data.get("models", [])
    if not isinstance(models, list) or not models:
        errors.append("Manifest must contain a non-empty models list")

    seen_ids: set[str] = set()
    for model in models:
        model_id = str(model.get("id", ""))
        if not model_id or model_id in seen_ids:
            errors.append(f"Duplicate or empty model id: {model_id!r}")
        seen_ids.add(model_id)

        if model.get("tier") not in ALLOWED_TIERS:
            errors.append(f"Unexpected tier for {model_id}: {model.get('tier')}")

        license_text = str(model.get("license", "")).lower()
        if not license_text:
            errors.append(f"Missing license for {model_id}")
        for bad in DISALLOWED_LICENSE_TOKENS:
            if bad in license_text:
                errors.append(f"Disallowed/non-permissive license token {bad!r} for {model_id}: {license_text}")

        _check_tensor(model_id, model.get("tensor"), errors)

        calc_total = 0
        files = model.get("files", [])
        if not files:
            errors.append(f"No files listed for {model_id}")
        for fspec in files:
            name = str(fspec.get("releaseAssetName", ""))
            if not name or "/" in name or "\\" in name or ".." in name:
                errors.append(f"Invalid releaseAssetName for {model_id}: {name!r}")
            size = int(fspec["sizeBytes"])
            if size <= 0:
                errors.append(f"Non-positive sizeBytes for {name}: {size}")
            digest = str(fspec["sha256"]).lower()
            if not HEX_SHA256_RE.match(digest):
                errors.append(f"Bad sha256 hex format for {name}: {digest!r}")
            calc_total += size

            if assets_dir is not None:
                candidate = assets_dir / name
                if not candidate.is_file():
                    errors.append(f"Missing staged file: {candidate}")
                else:
                    actual_size = candidate.stat().st_size
                    if actual_size != size:
                        errors.append(f"Size mismatch for {candidate.name}: expected {size}, got {actual_size}")
                    actual_hash = sha256_file(candidate)
                    if actual_hash.lower() != digest:
                        errors.append(f"SHA-256 mismatch for {candidate.name}: expected {digest}, got {actual_hash}")

        if calc_total != int(model.get("diskBytes", -1)):
            errors.append(f"diskBytes mismatch for {model_id}: sum={calc_total} manifest={model.get('diskBytes')}")

    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    print(f"Verified {len(models)} segmentation models in {manifest_path.name}")
    return 0


def main() -> None:
    parser = argparse.ArgumentParser(description="Verify segmentation_manifest.json integrity")
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--assets", type=Path, default=None)
    args = parser.parse_args()
    raise SystemExit(verify(args.manifest, args.assets))


if __name__ == "__main__":
    main()
