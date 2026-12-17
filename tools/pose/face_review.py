"""Offline companion experiment. Not used by Android or the production counter."""
import csv
import math
import cv2 as cv
import numpy as np
import mediapipe as mp
from pathlib import Path
import argparse
ROOT = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser(description='Compare joint flexion and relative face yaw in the four single-person test clips, offline.')
parser.add_argument('--face-model', type=Path, required=True)
parser.add_argument('--clips', type=Path, default=ROOT / 'build/pose-experiment/clips')
parser.add_argument('--out', type=Path, default=ROOT / 'build/pose-experiment/joint.csv')
args = parser.parse_args()
if not args.face_model.is_file():
    parser.error('Specify a local face_landmarker.task file')
args.out.parent.mkdir(parents=True, exist_ok=True)
cv.setNumThreads(3)
net = cv.dnn.readNetFromONNX(str(ROOT / 'app/src/main/assets/pose/yolo26n-pose.onnx'))
v = mp.tasks.vision
options = v.FaceLandmarkerOptions(base_options=mp.tasks.BaseOptions(model_asset_buffer=args.face_model.read_bytes()), num_faces=1, output_facial_transformation_matrixes=True)
with v.FaceLandmarker.create_from_options(options) as model, open(args.out, 'w', newline='') as f:
    out = csv.writer(f)
    out.writerow(['clip', 'msec', 'angle', 'yaw', 'delta', 'valid'])
    for name in ('oblique.mp4', 'side.mp4', 'pullup.webm', 'pushup.mp4'):
        vid = cv.VideoCapture(str(args.clips / name))
        if not vid.isOpened():
            raise FileNotFoundError(args.clips / name)
        step = vid.get(cv.CAP_PROP_FPS) / 5
        count = idx = cnt = both = stable = 0
        base = []
        while True:
            ok = vid.grab()
            if not ok:
                break
            idx += 1
            if idx - 1 != round(step * count):
                continue
            im = vid.retrieve()[1]
            ms = count * 200
            count += 1
            h, w = im.shape[:2]
            s = 384 / max(h, w)
            sm = cv.resize(im, (round(w * s), round(h * s)))
            y, x = ((384 - sm.shape[0]) // 2, (384 - sm.shape[1]) // 2)
            # Match the ONNX input geometry and padding of the Android detector.
            mat = np.full((384, 384, 3), 114, np.uint8)
            mat[y:y + sm.shape[0], x:x + sm.shape[1]] = sm
            net.setInput(cv.dnn.blobFromImage(mat, 1 / 255.0, swapRB=True))
            rows = net.forward()[0].T
            r = rows[rows[:, 4].argmax()]
            a = yaw = delta = valid = None
            if r[4] >= 0.45:
                k = r[5:].reshape(17, 3).copy()
                k[:, :2] = (k[:, :2] - [x, y]) / s
                indices = [11, 13, 15] if name in ['side.mp4', 'oblique.mp4'] else [5, 7, 9]
                pts = max([k[np.array(indices) + i] for i in [0, 1]], key=lambda p: min(p[:, 2]))
                if min(pts[:, 2]) >= 0.45:
                    u, b, c = pts[:, :2]
                    p = u - b
                    q = c - b
                    a = round(math.degrees(math.acos(np.clip(p @ q / (np.linalg.norm(p) * np.linalg.norm(q)), -1, 1))), 2)
                    cnt += 1
                    cx, cy = k[0, :2]
                    half = max(32, int(0.19 * r[3] / s), int(0.9 * np.linalg.norm(k[5, :2] - k[6, :2])))
                    roi = im[max(0, int(cy) - half):int(cy) + half, max(0, int(cx) - half):int(cx) + half]
                    if roi.size and k[0, 2] >= 0.35:
                        face = model.detect(mp.Image(image_format=mp.ImageFormat.SRGB, data=cv.cvtColor(roi, cv.COLOR_BGR2RGB)))
                        if face.facial_transformation_matrixes:
                            R = face.facial_transformation_matrixes[0]
                            yaw = round(math.degrees(math.atan2(R[0, 2], math.hypot(R[0, 0], R[0, 1]))), 2)
                            both += 1
                            # First three usable yaw samples define a per-video reference.
                            if len(base) < 3:
                                base.append(yaw)
                            elif a <= 100:
                                delta = round(abs(yaw - np.median(base)), 2)
                                valid = int(delta <= 15)
                                stable += valid
            out.writerow([name, ms, a, yaw, delta, valid])
        vid.release()
        print(name, 'samples:', count, 'angles:', cnt, 'faces:', both, 'within_15deg:', stable, 'reference:', base, flush=True)
        f.flush()
