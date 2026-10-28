"""ONNX export (dynamic H/W), optional fp16 / int8 conversion."""
import os

import onnx
import torch


def export(model: torch.nn.Module, output_path: str, opset: int = 17) -> None:
    os.makedirs(os.path.dirname(os.path.abspath(output_path)), exist_ok=True)
    dummy = torch.rand(1, 3, 64, 64)
    torch.onnx.export(
        model, dummy, output_path,
        export_params=True, opset_version=opset, do_constant_folding=True, dynamo=False,
        input_names=["input"], output_names=["output"],
        dynamic_axes={"input": {0: "batch", 2: "height", 3: "width"},
                      "output": {0: "batch", 2: "out_height", 3: "out_width"}},
    )
    m = onnx.load(output_path)
    m.ir_version = 9  
    onnx.save(m, output_path)  


def to_fp16(src: str, dst: str) -> None:
    from onnxconverter_common import float16  # optional dependency
    m = float16.convert_float_to_float16(onnx.load(src), keep_io_types=True)
    m.ir_version = 9
    onnx.save(m, dst)


def to_int8(src: str, dst: str) -> None:
    from onnxruntime.quantization import QuantType, quantize_dynamic
    quantize_dynamic(src, dst, weight_type=QuantType.QInt8)
