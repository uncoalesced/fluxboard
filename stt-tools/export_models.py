# Engineered by uncoalesced
"""Stage upstream sherpa-onnx ONNX speech models under flat release asset filenames."""

from __future__ import annotations

import argparse
import shutil
from pathlib import Path

DEFAULT_MAP = {
    "moonshine-tiny-en": [
        "encoder_model.ort",
        "decoder_model_merged.ort",
        "tokens.txt",
    ],
    "moonshine-base-en": [
        "encoder_model.ort",
        "decoder_model_merged.ort",
        "tokens.txt",
    ],
    "parakeet-tdt-110m-en-int8": [
        "encoder.int8.onnx",
        "decoder.int8.onnx",
        "joiner.int8.onnx",
        "tokens.txt",
    ],
    "parakeet-tdt-0.6b-redux-int8": [
        "encoder.int8.onnx",
        "decoder.int8.onnx",
        "joiner.int8.onnx",
        "tokens.txt",
    ],
    "parakeet-tdt-0.6b-v2-int8": [
        "encoder.int8.onnx",
        "decoder.int8.onnx",
        "joiner.int8.onnx",
        "tokens.txt",
    ],
}


def stage_models(source_root: Path, output_dir: Path) -> list[Path]:
    output_dir.mkdir(parents=True, exist_ok=True)
    staged: list[Path] = []
    for model_id, filenames in DEFAULT_MAP.items():
        model_dir = source_root / model_id
        if not model_dir.is_dir():
            continue
        prefix = (
            "parakeet-tdt-0.6b-v2"
            if model_id == "parakeet-tdt-0.6b-v2-int8"
            else model_id
        )
        for filename in filenames:
            src = model_dir / filename
            if not src.is_file():
                raise FileNotFoundError(f"Missing expected model file: {src}")
            dst = output_dir / f"{prefix}-{filename}"
            shutil.copy2(src, dst)
            staged.append(dst)
    return staged


def main() -> None:
    parser = argparse.ArgumentParser(description="Stage flat STT assets for models-v1 release")
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    staged = stage_models(args.source, args.out)
    for item in staged:
        print(f"staged {item.name} ({item.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
