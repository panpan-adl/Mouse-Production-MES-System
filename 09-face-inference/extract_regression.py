"""Extract authorized local regression images through the frozen pipeline.
Input CSV columns: path,identity,session,date,split,kind
kind is enrollment, genuine, impostor, print, or screen.
Keep images and outputs under local-data (ignored by Git).
"""
import argparse
import base64
import csv
import json
import os
import time
from pathlib import Path
import numpy as np

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("manifest", type=Path)
parser.add_argument("--output", type=Path, required=True)
args = parser.parse_args()
os.environ.setdefault("MES_FACE_SECRET", "offline-regression-extraction-only-secret")
import app
with args.manifest.open(encoding="utf-8-sig", newline="") as source:
    rows = list(csv.DictReader(source))
args.output.mkdir(parents=True, exist_ok=False)
vectors = {}
records = []
for index, row in enumerate(rows):
    if row["kind"] not in ("enrollment", "genuine", "impostor", "print", "screen"):
        raise ValueError("Invalid sample kind")
    image_path = (args.manifest.parent / row["path"]).resolve()
    image = app.cv2.imdecode(np.frombuffer(image_path.read_bytes(), np.uint8), app.cv2.IMREAD_COLOR)
    if image is None or image.shape[:2] != (480, 640):
        raise ValueError("Samples must be original 640x480 images: " + row["path"])
    frame = base64.b64encode(app.cv2.imencode(".png", image)[1]).decode()
    started = time.perf_counter()
    result = {**row, "index": index, "pipeline_id": app.PIPELINE_ID}
    try:
        vector = app.extract(frame)
        vectors[str(index)] = vector
        result.update(stage="passed", reason="")
    except app.LivenessRejected as error:
        result.update(stage="liveness_rejected", reason=str(error))
    except app.FaceNotDetected as error:
        result.update(stage="quality_rejected", reason=str(error))
    except app.CaptureRejected as error:
        result.update(stage="capture_rejected", reason=str(error))
    result["milliseconds"] = round((time.perf_counter() - started) * 1000, 3)
    records.append(result)
np.savez_compressed(args.output / "embeddings.npz", **vectors)
(args.output / "manifest.json").write_text(json.dumps(app.MANIFEST, indent=2), encoding="utf-8")
with (args.output / "samples.csv").open("w", encoding="utf-8", newline="") as target:
    writer = csv.DictWriter(target, fieldnames=list(records[0]))
    writer.writeheader()
    writer.writerows(records)
gallery = {}
for row in records:
    if row["kind"] == "enrollment" and row["stage"] == "passed":
        gallery.setdefault(row["identity"], []).append(vectors[str(row["index"])])
gallery = {identity: np.mean(features, axis=0) for identity, features in gallery.items()}
gallery = {identity: feature / np.linalg.norm(feature) for identity, feature in gallery.items()}
if not gallery:
    raise ValueError("No valid enrollment samples; diagnostics retained")
searches = []
for row in records:
    if row["stage"] != "passed" or row["kind"] == "enrollment":
        continue
    scores = sorted(((float(vectors[str(row["index"])] @ feature), identity)
                     for identity, feature in gallery.items()), reverse=True)
    searches.append({**row, "best_identity": scores[0][1], "best_score": scores[0][0],
                     "runner_up": scores[1][0] if len(scores) > 1 else None,
                     "gallery_size": len(gallery)})
(args.output / "searches.json").write_text(json.dumps(searches, indent=2), encoding="utf-8")
print("Extraction complete. Outputs contain biometric data; retain locally with restricted access.")
