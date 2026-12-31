# TinyASR Vendored Provenance

- Upstream repository: https://github.com/dkaraush/tinyasr
- Pinned commit: `c2e03f26442ab2e4b9e14c3919a85eede2f86d84` (after Apache-2.0 relicensing commit `ded454fb883c967cbb970a866170ada4b7f85fc9`)
- License: Apache-2.0 (see `LICENSE` and `Cargo.toml` in this directory)
- Vendored scope: source-only crate (`Cargo.toml`, `LICENSE`, `README.md`, `include/`, `src/`). The ~1.3 GB `models/` directory in upstream git is intentionally omitted; FluxBoard downloads verified model packs on demand from `uncoalesced/fluxboard` pre-release `models-tinyasr-v1`.
