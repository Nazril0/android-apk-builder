#!/usr/bin/env python3
"""
Exports the official CPJKU/beat_this PyTorch checkpoint to ONNX and applies INT8 dynamic
quantization for compact offline Android deployment (~25-35 MB target budget).

Usage:
    pip install torch torchaudio onnx onnxruntime beat-this
    python scripts/export_beat_this_onnx.py --checkpoint small0 --out app/src/main/assets/beat_this.onnx --quantize-int8

Verified preprocessing contract (matching LogMelSpectrogram.kt):
    sample_rate = 22050, n_fft = 1024, hop_length = 441 (50 fps), n_mels = 128,
    f_min = 30.0, f_max = 11000.0, mel_scale = "slaney", power = 1, log1p(1000 * mel)
"""

import argparse
from pathlib import Path
import torch


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--checkpoint", default="final0", help="CPJKU/beat_this checkpoint name or path")
    parser.add_argument("--out", default="app/src/main/assets/beat_this.onnx", help="Output ONNX path")
    parser.add_argument("--quantize-int8", action="store_true", help="Apply dynamic INT8 quantization")
    args = parser.parse_args()

    from beat_this.inference import load_model

    model = load_model(args.checkpoint, device="cpu")
    model.eval()

    class OnnxWrapper(torch.nn.Module):
        def __init__(self, inner):
            super().__init__()
            self.inner = inner

        def forward(self, input_spectrogram):
            out = self.inner(input_spectrogram)
            return out["beat"], out["downbeat"]

    wrapped = OnnxWrapper(model)
    dummy = torch.randn(1, 1500, 128, dtype=torch.float32)

    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    fp32_path = out_path if not args.quantize_int8 else out_path.with_suffix(".fp32.onnx")

    torch.onnx.export(
        wrapped,
        dummy,
        str(fp32_path),
        input_names=["input_spectrogram"],
        output_names=["beat", "downbeat"],
        dynamic_axes={
            "input_spectrogram": {1: "time_frames"},
            "beat": {1: "time_frames"},
            "downbeat": {1: "time_frames"},
        },
        opset_version=14,
    )
    print(f"Exported FP32 ONNX model to {fp32_path} ({fp32_path.stat().st_size / 1e6:.1f} MB)")

    if args.quantize_int8:
        from onnxruntime.quantization import quantize_dynamic, QuantType

        quantize_dynamic(
            model_input=str(fp32_path),
            model_output=str(out_path),
            weight_type=QuantType.QInt8,
        )
        print(f"Quantized INT8 ONNX model saved to {out_path} ({out_path.stat().st_size / 1e6:.1f} MB)")
        fp32_path.unlink(missing_ok=True)


if __name__ == "__main__":
    main()
