"""Export the course YOLO26n-Pose checkpoint without changing the source file."""
import argparse
import hashlib
from pathlib import Path
import shutil
import tempfile

import onnx
from ultralytics import YOLO

ROOT = Path(__file__).resolve().parents[2]
SOURCE_SHA256 = "eb3bb8268828aeaf515cec23a4bfafd793944a86fe9af94ba7823609c14522a9"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("checkpoint", type=Path)
    args = parser.parse_args()
    if hashlib.sha256(args.checkpoint.read_bytes()).hexdigest() != SOURCE_SHA256:
        raise ValueError("Expected the official Ultralytics YOLO26n-Pose checkpoint.")
    target = ROOT / "app/src/main/assets/pose/yolo26n-pose.onnx"
    target.parent.mkdir(parents=True, exist_ok=True)
    build = ROOT / "build/pose-experiment"
    build.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=build) as temporary:
        source = Path(temporary) / "yolo26n-pose.pt"
        shutil.copyfile(args.checkpoint, source)
        exported = YOLO(str(source)).export(format="onnx", imgsz=384, opset=17,
            batch=1, dynamic=False, simplify=False, end2end=False, device="cpu")
        graph = onnx.load(exported)
        onnx.checker.check_model(graph)
        def shape(value):
            return [dim.dim_value for dim in value.type.tensor_type.shape.dim]
        if shape(graph.graph.input[0]) != [1, 3, 384, 384] or shape(graph.graph.output[0]) != [1, 56, 3024]:
            raise ValueError("Unexpected input or output shape for the Android decoder.")
        Path(exported).replace(target)
    print(target, hashlib.sha256(target.read_bytes()).hexdigest())


if __name__ == "__main__":
    main()
