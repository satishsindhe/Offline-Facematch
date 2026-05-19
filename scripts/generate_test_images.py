"""
scripts/generate_test_images.py
───────────────────────────────
Generate synthetic face-like test images for CI and local testing.

These images are NOT real photographs — they are procedurally generated
patterns that satisfy the pipeline's image-decoding requirements.  They are
useful for smoke-testing the API without needing real face photos.

For genuine face-match accuracy testing, supply real photographs.

Usage
-----
    python scripts/generate_test_images.py
    python scripts/generate_test_images.py --out test_images --count 4
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Generate synthetic test images for the Face Match API.",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    parser.add_argument(
        "--out",
        default="test_images",
        help="Output directory for generated images.",
    )
    parser.add_argument(
        "--count",
        type=int,
        default=2,
        help="Number of image pairs to generate.",
    )
    parser.add_argument(
        "--size",
        type=int,
        default=256,
        help="Image size in pixels (square).",
    )
    return parser.parse_args()


def _make_image(size: int, seed: int):
    """Return a synthetic face-like BGR image as a numpy array."""
    try:
        import cv2
        import numpy as np
    except ImportError:
        print("[ERROR] opencv-python-headless and numpy are required.", file=sys.stderr)
        sys.exit(1)

    rng = np.random.default_rng(seed)
    img = np.full((size, size, 3), 200, dtype=np.uint8)

    cx, cy = size // 2, size // 2
    face_rx, face_ry = int(size * 0.38), int(size * 0.46)
    skin = (rng.integers(160, 220), rng.integers(120, 180), rng.integers(80, 140))
    cv2.ellipse(img, (cx, cy), (face_rx, face_ry), 0, 0, 360, skin, -1)

    # Eyes
    eye_y = cy - size // 8
    eye_dx = size // 6
    eye_color = (rng.integers(20, 80), rng.integers(20, 80), rng.integers(20, 80))
    cv2.circle(img, (cx - eye_dx, eye_y), size // 16, eye_color, -1)
    cv2.circle(img, (cx + eye_dx, eye_y), size // 16, eye_color, -1)

    # Nose
    nose_pts = np.array([
        [cx, cy - size // 20],
        [cx - size // 20, cy + size // 12],
        [cx + size // 20, cy + size // 12],
    ], dtype=np.int32)
    cv2.polylines(img, [nose_pts], isClosed=True, color=(100, 100, 150), thickness=1)

    # Mouth
    mouth_y = cy + size // 5
    cv2.ellipse(img, (cx, mouth_y), (size // 8, size // 16), 0, 0, 180, (80, 80, 180), 2)

    return img


def main() -> None:
    args = parse_args()
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    try:
        import cv2
    except ImportError:
        print("[ERROR] opencv-python-headless is required.", file=sys.stderr)
        sys.exit(1)

    generated = []
    seed = 0
    for pair_idx in range(1, args.count + 1):
        for variant in ("a", "b"):
            img = _make_image(args.size, seed)
            filename = out_dir / f"test_face_{pair_idx}{variant}.jpg"
            cv2.imwrite(str(filename), img)
            generated.append(filename)
            seed += 1

    print(f"[generate_test_images] Generated {len(generated)} image(s) in {out_dir.resolve()}:")
    for f in generated:
        print(f"  {f.name}")


if __name__ == "__main__":
    main()
