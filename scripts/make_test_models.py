"""Generates tiny deterministic ONNX models used by the inference-worker unit tests.

box-x2-r1.onnx   : expects 0..1 input  -> Clip(0,1)   -> nearest x2 -> 3x3 box blur
box-x2-r255.onnx : expects 0..255 input-> Clip(0,255) -> nearest x2 -> 3x3 box blur
box-x2-mult8.onnx: like box-x2-r1 but, like Swin transformers, FAILS unless height and width are multiples of 8
                   (SpaceToDepth(8)); tensors are named pixel_values / reconstruction (as in the imported Swin2SR models)
Receptive field is < 1 input pixel, so tiling with padding >= 1 must be exactly equal to a single pass.

Usage: python scripts/make_test_models.py   (output: inference-worker/src/test/resources/models)
"""
import os
import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper


def build(name: str, hi: float, path: str, multiple_of_8: bool = False):
    in_name, out_name = ("pixel_values", "reconstruction") if multiple_of_8 else ("input", "output")
    inp = helper.make_tensor_value_info(in_name, TensorProto.FLOAT, [1, 3, "h", "w"])
    out = helper.make_tensor_value_info(out_name, TensorProto.FLOAT, [1, 3, "oh", "ow"])
    inits = [
        numpy_helper.from_array(np.array(0.0, dtype=np.float32), "lo"),
        numpy_helper.from_array(np.array(hi, dtype=np.float32), "hi"),
        numpy_helper.from_array(np.array([1, 1, 2, 2], dtype=np.float32), "scales"),
        numpy_helper.from_array(np.full((3, 1, 3, 3), 1 / 9, dtype=np.float32), "kernel"),
    ]
    nodes = [helper.make_node("Clip", [in_name, "lo", "hi"], ["clipped"])]
    if multiple_of_8:
        nodes += [helper.make_node("SpaceToDepth", ["clipped"], ["s2d"], blocksize=8),
                  helper.make_node("DepthToSpace", ["s2d"], ["d2s"], blocksize=8, mode="DCR")]
        resize_in = "d2s"
    else:
        resize_in = "clipped"
    nodes += [
        helper.make_node("Resize", [resize_in, "", "scales"], ["up"], mode="nearest"),
        helper.make_node("Conv", ["up", "kernel"], [out_name], group=3, pads=[1, 1, 1, 1]),
    ]
    graph = helper.make_graph(nodes, name, [inp], [out], inits)
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 17)])
    model.ir_version = 9
    onnx.checker.check_model(model)
    onnx.save(model, path)


if __name__ == "__main__":
    out_dir = os.path.join(os.path.dirname(__file__), "..", "inference-worker", "src", "test", "resources", "models")
    os.makedirs(out_dir, exist_ok=True)
    build("box_r1", 1.0, os.path.join(out_dir, "box-x2-r1.onnx"))
    build("box_r255", 255.0, os.path.join(out_dir, "box-x2-r255.onnx"))
    build("box_mult8", 1.0, os.path.join(out_dir, "box-x2-mult8.onnx"), multiple_of_8=True)
