#!/usr/bin/env python3
"""
Export CodeFormer to FP16 MNN format for Android GPU (OpenCL / Vulkan) inference.

Usage:
  1. Install dependencies:
       pip install torch torchvision onnx MNN
  2. Clone or point to CodeFormer repository & weights (codeformer.pth), OR pass an existing ONNX file:
       python tools/export_codeformer_mnn.py --onnx codeformer.onnx --out app/src/main/assets/codeformer_fp16.mnn
     Or export directly from CodeFormer repo:
       python tools/export_codeformer_mnn.py --codeformer-repo /path/to/CodeFormer --weights codeformer.pth --out app/src/main/assets/codeformer_fp16.mnn
"""

import argparse
import os
import subprocess
import sys
from pathlib import Path


def export_pth_to_onnx(repo_dir: Path, weights_path: Path, onnx_path: Path, fidelity_w: float) -> None:
    import torch

    sys.path.insert(0, str(repo_dir))
    from basicsr.archs.codeformer_arch import CodeFormer  # type: ignore

    class CodeFormerExportWrapper(torch.nn.Module):
        def __init__(self, net: torch.nn.Module, default_w: float):
            super().__init__()
            self.net = net
            self.default_w = default_w

        def forward(self, x: torch.Tensor) -> torch.Tensor:
            out, _, _ = self.net(x, w=self.default_w, adain=True)
            return out

    model = CodeFormer(
        dim_embd=512,
        codebook_size=1024,
        n_head=8,
        n_layers=9,
        connect_list=["32", "64", "128", "256"],
    )
    ckpt = torch.load(str(weights_path), map_location="cpu")
    state = ckpt.get("params_ema", ckpt.get("params", ckpt))
    model.load_state_dict(state, strict=True)
    model.eval()

    wrapper = CodeFormerExportWrapper(model, fidelity_w).eval()
    dummy = torch.randn(1, 3, 512, 512, dtype=torch.float32)

    print(f"[1/2] Exporting ONNX to {onnx_path} ...")
    torch.onnx.export(
        wrapper,
        dummy,
        str(onnx_path),
        input_names=["input"],
        output_names=["output"],
        opset_version=17,
        do_constant_folding=True,
    )


def convert_onnx_to_mnn(onnx_path: Path, mnn_path: Path, fp16: bool) -> None:
    mnn_path.parent.mkdir(parents=True, exist_ok=True)
    cmd = [
        sys.executable,
        "-m",
        "MNN.tools.mnnconvert",
        "-f",
        "ONNX",
        "--modelFile",
        str(onnx_path),
        "--MNNModel",
        str(mnn_path),
        "--bizCode",
        "CodeFormer",
    ]
    if fp16:
        cmd.append("--fp16")

    print(f"[2/2] Converting ONNX -> MNN ({'FP16' if fp16 else 'FP32'}) ...")
    subprocess.run(cmd, check=True)
    size_mb = mnn_path.stat().st_size / (1024 * 1024)
    print(f"Done! Saved {mnn_path} ({size_mb:.1f} MB)")


def main() -> None:
    parser = argparse.ArgumentParser(description="Export CodeFormer to MNN for Android GPU")
    parser.add_argument("--codeformer-repo", type=Path, help="Path to cloned sczhou/CodeFormer repo")
    parser.add_argument("--weights", type=Path, help="Path to codeformer.pth")
    parser.add_argument("--onnx", type=Path, help="Existing ONNX file path (skips PyTorch export)")
    parser.add_argument("--out", type=Path, default=Path("app/src/main/assets/codeformer_fp16.mnn"))
    parser.add_argument("--w", type=float, default=0.7, help="Default fidelity weight (0.0 - 1.0)")
    parser.add_argument("--fp32", action="store_true", help="Export FP32 instead of FP16")
    args = parser.parse_args()

    onnx_path = args.onnx
    if onnx_path is None:
        if not args.codeformer_repo or not args.weights:
            parser.error("Provide either --onnx or both --codeformer-repo and --weights")
        onnx_path = args.out.with_suffix(".onnx")
        export_pth_to_onnx(args.codeformer_repo, args.weights, onnx_path, args.w)

    convert_onnx_to_mnn(onnx_path, args.out, fp16=not args.fp32)


if __name__ == "__main__":
    main()
