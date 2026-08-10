"""Convert MiniVision's official MiniFASNetV2 checkpoint to ONNX.

The upstream repository is intentionally not vendored. Clone
https://github.com/minivision-ai/Silent-Face-Anti-Spoofing and pass its path
with --upstream-dir. The checkpoint hash is verified before conversion.
"""

from __future__ import annotations

import argparse
import hashlib
import importlib.util
from pathlib import Path

import onnx
import torch


MODEL_NAME = "2.7_80x80_MiniFASNetV2.pth"
MODEL_SHA256 = "a5eb02e1843f19b5386b953cc4c9f011c3f985d0ee2bb9819eea9a142099bec0"


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def load_architecture(source: Path):
    spec = importlib.util.spec_from_file_location("official_minifasnet", source)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"Could not import architecture from {source}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.MiniFASNetV2


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--upstream-dir", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    checkpoint = args.upstream_dir / "resources" / "anti_spoof_models" / MODEL_NAME
    architecture = args.upstream_dir / "src" / "model_lib" / "MiniFASNet.py"
    if sha256(checkpoint) != MODEL_SHA256:
        raise RuntimeError("Official MiniFASNetV2 checkpoint SHA-256 mismatch")

    model_factory = load_architecture(architecture)
    model = model_factory(conv6_kernel=(5, 5))
    state_dict = torch.load(checkpoint, map_location="cpu", weights_only=True)
    if next(iter(state_dict)).startswith("module."):
        state_dict = {key.removeprefix("module."): value for key, value in state_dict.items()}
    model.load_state_dict(state_dict)
    model.eval()

    args.output.parent.mkdir(parents=True, exist_ok=True)
    sample = torch.zeros(1, 3, 80, 80, dtype=torch.float32)
    torch.onnx.export(
        model,
        sample,
        args.output,
        input_names=["input"],
        output_names=["logits"],
        opset_version=13,
        do_constant_folding=True,
        dynamo=False,
    )

    exported = onnx.load(args.output)
    onnx.checker.check_model(exported)
    exported.producer_name = "FaceMatchApp MiniFASNetV2 converter"
    exported.doc_string = (
        "MiniVision 2.7_80x80_MiniFASNetV2; raw BGR float32 input; "
        "logits classes [spoof, real, spoof]"
    )
    onnx.save(exported, args.output)
    print(f"Wrote {args.output} ({sha256(args.output)})")


if __name__ == "__main__":
    main()
