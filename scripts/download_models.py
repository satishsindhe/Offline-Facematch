"""
scripts/download_models.py
──────────────────────────
Download the InsightFace buffalo_sc model pack to the local models/ directory.

Usage
-----
    python scripts/download_models.py
    python scripts/download_models.py --model buffalo_l
    python scripts/download_models.py --model buffalo_sc --dest models

The script writes all ONNX weights under:
    <dest>/<model_name>/

After a successful run the API can start fully offline
(ALLOW_MODEL_DOWNLOAD=false).
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Download InsightFace ONNX model weights.",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    parser.add_argument(
        "--model",
        default="buffalo_sc",
        help="InsightFace model pack name (e.g. buffalo_sc, buffalo_l).",
    )
    parser.add_argument(
        "--dest",
        default="models",
        help="Destination directory for downloaded weights.",
    )
    return parser.parse_args()


def download(model_name: str, dest: str) -> None:
    dest_path = Path(dest).resolve()
    dest_path.mkdir(parents=True, exist_ok=True)

    print(f"[download_models] Model  : {model_name}")
    print(f"[download_models] Dest   : {dest_path}")
    print(f"[download_models] Downloading…  (requires internet access)")

    try:
        from insightface.app import FaceAnalysis  # type: ignore
    except ImportError:
        print(
            "[ERROR] insightface is not installed.\n"
            "        Run:  pip install insightface",
            file=sys.stderr,
        )
        sys.exit(1)

    try:
        fa = FaceAnalysis(name=model_name, root=str(dest_path))
        fa.prepare(ctx_id=-1)  # ctx_id=-1 → CPU
    except Exception as exc:
        print(f"[ERROR] Download failed: {exc}", file=sys.stderr)
        sys.exit(1)

    model_dir = dest_path / model_name
    onnx_files = list(model_dir.glob("*.onnx"))

    if not onnx_files:
        print(
            f"[ERROR] No .onnx files found in {model_dir}.\n"
            "        The download may have failed silently.",
            file=sys.stderr,
        )
        sys.exit(1)

    print(f"\n[download_models] Success! {len(onnx_files)} model file(s) saved:")
    for f in sorted(onnx_files):
        size_mb = f.stat().st_size / (1024 * 1024)
        print(f"  {f.relative_to(dest_path)}  ({size_mb:.1f} MB)")

    print(
        f"\n[download_models] The API is now ready for offline use.\n"
        f"                  Set ALLOW_MODEL_DOWNLOAD=false in your .env."
    )


def main() -> None:
    args = parse_args()
    download(model_name=args.model, dest=args.dest)


if __name__ == "__main__":
    main()
