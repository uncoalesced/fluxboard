# Engineered by uncoalesced
"""Download and stage permissive-licensed ONNX subject segmentation models for sticker-models-v1."""

from __future__ import annotations

import argparse
import hashlib
import shutil
import time
from dataclasses import dataclass
from pathlib import Path

import requests


@dataclass(frozen=True)
class ModelSource:
    model_id: str
    release_asset_name: str
    url: str
    license_name: str
    upstream_url: str


DEFAULT_SOURCES: tuple[ModelSource, ...] = (
    ModelSource(
        model_id="seg-fast",
        release_asset_name="u2netp.onnx",
        url="https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx",
        license_name="Apache-2.0",
        upstream_url="https://github.com/xuebinqin/U-2-Net",
    ),
    ModelSource(
        model_id="seg-balanced",
        release_asset_name="isnet-general-use-qdq-int8.onnx",
        url="https://huggingface.co/xrds/isnet-general-onnx-int8/resolve/main/onnx/model_quantized.onnx",
        license_name="MIT (weight-only QDQ of imgly/isnet-general-onnx); upstream DIS Apache-2.0",
        upstream_url="https://huggingface.co/xrds/isnet-general-onnx-int8",
    ),
    ModelSource(
        model_id="seg-studio",
        release_asset_name="birefnet-lite-512-fp16.onnx",
        url="https://huggingface.co/studioludens/birefnet-lite-512/resolve/main/onnx/model_fp16.onnx",
        license_name="MIT (Copyright 2024 ZhengPeng; 2026 Studio Ludens V.O.F.)",
        upstream_url="https://huggingface.co/studioludens/birefnet-lite-512",
    ),
)

THIRD_PARTY_NOTICES = """Third-Party Model Notices for FluxBoard sticker-models-v1
==========================================================

1. u2netp.onnx (tier: seg-fast)
   - Upstream: xuebinqin/U-2-Net (https://github.com/xuebinqin/U-2-Net)
   - Redistributed ONNX: danielgatis/rembg v0.0.0 (MIT)
   - License: Apache-2.0

2. isnet-general-use-qdq-int8.onnx (tier: seg-balanced)
   - Source: xrds/isnet-general-onnx-int8 (https://huggingface.co/xrds/isnet-general-onnx-int8)
   - Base model: imgly/isnet-general-onnx (Copyright (c) imgly GmbH, MIT)
   - Upstream architecture: xuebinqin/DIS (Apache-2.0)
   - License: MIT

3. birefnet-lite-512-fp16.onnx (tier: seg-studio)
   - Source: studioludens/birefnet-lite-512 (https://huggingface.co/studioludens/birefnet-lite-512)
   - Upstream: ZhengPeng7/BiRefNet_lite (https://github.com/ZhengPeng7/BiRefNet)
   - Copyright (c) 2024 ZhengPeng
   - Copyright (c) 2026 Studio Ludens V.O.F.
   - License: MIT
"""


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def download_file(url: str, dst: Path) -> int:
    tmp = dst.with_suffix(dst.suffix + ".part")
    t0 = time.time()
    total = 0
    with requests.get(url, stream=True, timeout=60, allow_redirects=True) as resp:
        resp.raise_for_status()
        with tmp.open("wb") as f:
            for chunk in resp.iter_content(chunk_size=1024 * 1024):
                if chunk:
                    f.write(chunk)
                    total += len(chunk)
    tmp.replace(dst)
    print(f"downloaded {dst.name} ({total:,} bytes) in {time.time() - t0:.1f}s")
    return total


def stage_models(output_dir: Path, source_dir: Path | None = None, force: bool = False) -> list[Path]:
    output_dir.mkdir(parents=True, exist_ok=True)
    staged: list[Path] = []
    for src in DEFAULT_SOURCES:
        dst = output_dir / src.release_asset_name
        if dst.is_file() and not force:
            print(f"exists {dst.name} ({dst.stat().st_size:,} bytes) sha256={sha256_file(dst)}")
            staged.append(dst)
            continue

        if source_dir is not None:
            local_candidate = source_dir / src.release_asset_name
            if not local_candidate.is_file():
                raise FileNotFoundError(f"Missing local model file: {local_candidate}")
            shutil.copy2(local_candidate, dst)
            print(f"staged {dst.name} ({dst.stat().st_size:,} bytes) from {local_candidate}")
        else:
            download_file(src.url, dst)

        print(f"  sha256={sha256_file(dst)} license={src.license_name}")
        staged.append(dst)

    notices_path = output_dir / "THIRD_PARTY_NOTICES.txt"
    notices_path.write_text(THIRD_PARTY_NOTICES, encoding="utf-8")
    print(f"wrote {notices_path.name}")
    return staged


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Download or stage flat ONNX segmentation assets for sticker-models-v1"
    )
    parser.add_argument("--out", type=Path, required=True, help="Output staging directory")
    parser.add_argument(
        "--source",
        type=Path,
        default=None,
        help="Optional local directory to copy from instead of downloading",
    )
    parser.add_argument("--force", action="store_true", help="Re-download or overwrite existing files")
    args = parser.parse_args()
    stage_models(args.out, source_dir=args.source, force=args.force)


if __name__ == "__main__":
    main()
