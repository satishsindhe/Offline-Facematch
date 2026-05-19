"""
scripts/check_env.py
────────────────────
Validate that the local environment is correctly set up before starting
the Face Match API.

Checks performed
----------------
1. Python version (≥ 3.9)
2. Required packages are importable at the expected versions
3. Model files exist under MODEL_DIR / INSIGHTFACE_MODEL_NAME
4. ONNX Runtime can load both model files without errors
5. .env file is present (warning only)

Usage
-----
    python scripts/check_env.py
    python scripts/check_env.py --model-dir models --model-name buffalo_sc
"""

from __future__ import annotations

import argparse
import importlib
import importlib.metadata
import sys
from pathlib import Path

# ---------------------------------------------------------------------------
# Required packages: (import_name, dist_name, minimum_version)
# ---------------------------------------------------------------------------
REQUIRED_PACKAGES = [
    ("fastapi",       "fastapi",                  "0.115.0"),
    ("uvicorn",       "uvicorn",                  "0.30.6"),
    ("pydantic",      "pydantic",                 "2.7.4"),
    ("cv2",           "opencv-python-headless",   "4.10.0"),
    ("numpy",         "numpy",                    "1.26.0"),
    ("insightface",   "insightface",              "0.7.3"),
    ("onnxruntime",   "onnxruntime",              "1.18.1"),
]

# ONNX files expected inside MODEL_DIR/MODEL_NAME/
EXPECTED_ONNX = ["det_500m.onnx", "w600k_mbf.onnx"]


def _ver_tuple(v: str) -> tuple[int, ...]:
    return tuple(int(x) for x in v.split(".")[:3])


def check_python() -> bool:
    major, minor = sys.version_info[:2]
    ok = (major, minor) >= (3, 9)
    status = "OK" if ok else "FAIL"
    print(f"  [{status}] Python {major}.{minor}  (need ≥ 3.9)")
    return ok


def check_packages() -> bool:
    all_ok = True
    for import_name, dist_name, min_ver in REQUIRED_PACKAGES:
        # Try importlib.metadata first (faster)
        try:
            installed_ver = importlib.metadata.version(dist_name)
        except importlib.metadata.PackageNotFoundError:
            # Some packages use a different dist name
            try:
                importlib.import_module(import_name)
                installed_ver = "unknown"
            except ImportError:
                print(f"  [FAIL] {dist_name}  — NOT INSTALLED")
                all_ok = False
                continue

        ok = installed_ver == "unknown" or (
            _ver_tuple(installed_ver) >= _ver_tuple(min_ver)
        )
        status = "OK  " if ok else "WARN"
        print(f"  [{status}] {dist_name}=={installed_ver}  (need ≥ {min_ver})")
        if not ok:
            all_ok = False

    return all_ok


def check_models(model_dir: str, model_name: str) -> bool:
    base = Path(model_dir).resolve() / model_name
    all_ok = True
    for fname in EXPECTED_ONNX:
        fpath = base / fname
        if fpath.exists():
            size_mb = fpath.stat().st_size / (1024 * 1024)
            print(f"  [OK  ] {fpath.relative_to(Path(model_dir).resolve())}  ({size_mb:.1f} MB)")
        else:
            print(f"  [FAIL] {fpath.relative_to(Path(model_dir).resolve())}  — NOT FOUND")
            all_ok = False

    if not all_ok:
        print(
            "\n  Hint: run  python scripts/download_models.py  to download the weights."
        )
    return all_ok


def check_onnx_load(model_dir: str, model_name: str) -> bool:
    try:
        import onnxruntime as ort  # type: ignore
    except ImportError:
        print("  [SKIP] onnxruntime not importable — skipping model load test")
        return True

    base = Path(model_dir).resolve() / model_name
    all_ok = True
    for fname in EXPECTED_ONNX:
        fpath = base / fname
        if not fpath.exists():
            continue  # already reported above
        try:
            sess = ort.InferenceSession(str(fpath), providers=["CPUExecutionProvider"])
            inputs = [i.name for i in sess.get_inputs()]
            print(f"  [OK  ] ONNX load: {fname}  (inputs: {inputs})")
        except Exception as exc:
            print(f"  [FAIL] ONNX load: {fname}  — {exc}")
            all_ok = False

    return all_ok


def check_dotenv() -> bool:
    env_file = Path(".env")
    if env_file.exists():
        print("  [OK  ] .env file found")
        return True
    example = Path(".env.example")
    if example.exists():
        print("  [WARN] .env not found — copy .env.example to .env and review settings")
    else:
        print("  [WARN] .env not found — defaults will be used")
    return True  # Warning only, not a hard failure


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Check the Face Match API environment.",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    parser.add_argument("--model-dir",  default="models",     help="Model root directory.")
    parser.add_argument("--model-name", default="buffalo_sc", help="InsightFace model pack name.")
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    failures: list[str] = []

    print("\n=== Face Match API — Environment Check ===\n")

    print("Python version:")
    if not check_python():
        failures.append("python_version")

    print("\nPython packages:")
    if not check_packages():
        failures.append("packages")

    print("\nModel files:")
    if not check_models(args.model_dir, args.model_name):
        failures.append("model_files")

    print("\nONNX Runtime model load:")
    if not check_onnx_load(args.model_dir, args.model_name):
        failures.append("onnx_load")

    print("\nConfiguration:")
    check_dotenv()

    print("\n" + "=" * 42)
    if failures:
        print(f"Result: FAIL  ({len(failures)} issue(s): {', '.join(failures)})")
        sys.exit(1)
    else:
        print("Result: ALL CHECKS PASSED — ready to start the API.")


if __name__ == "__main__":
    main()
