# Engineered by uncoalesced
"""Compute SHA-256 and byte sizes for staged ONNX segmentation assets and update segmentation_manifest.json."""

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


def inspect_onnx_io(path: Path) -> dict[str, object] | None:
    try:
        import onnxruntime as ort
    except ImportError:
        return None

    opts = ort.SessionOptions()
    opts.log_severity_level = 3
    sess = ort.InferenceSession(str(path), sess_options=opts, providers=["CPUExecutionProvider"])
    inputs = [{"name": i.name, "shape": list(i.shape), "type": i.type} for i in sess.get_inputs()]
    outputs = [{"name": o.name, "shape": list(o.shape), "type": o.type} for o in sess.get_outputs()]
    return {"inputs": inputs, "outputs": outputs}


def update_manifest(manifest_path: Path, assets_dir: Path, inspect_onnx: bool = False) -> None:
    data = json.loads(manifest_path.read_text(encoding="utf-8"))

    for model in data["models"]:
        total = 0
        for file_spec in model["files"]:
            asset_path = assets_dir / file_spec["releaseAssetName"]
            if asset_path.is_file():
                size = asset_path.stat().st_size
                file_spec["sizeBytes"] = size
                file_spec["sha256"] = sha256_file(asset_path)
                if inspect_onnx and asset_path.suffix == ".onnx":
                    io_info = inspect_onnx_io(asset_path)
                    if io_info is not None:
                        print(f"[{model['id']}] {asset_path.name}:")
                        print(f"  inputs:  {io_info['inputs']}")
                        print(f"  outputs: {io_info['outputs'][:2]}")
            total += int(file_spec["sizeBytes"])
        model["diskBytes"] = total

    manifest_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Update SHA-256 hashes and byte sizes in segmentation_manifest.json"
    )
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument(
        "--inspect-onnx",
        action="store_true",
        help="Print ONNX input/output tensor specs using onnxruntime if installed",
    )
    args = parser.parse_args()
    update_manifest(args.manifest, args.assets, inspect_onnx=args.inspect_onnx)


if __name__ == "__main__":
    main()
