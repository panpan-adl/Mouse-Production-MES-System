"""Offline CC BY 4.0 London identity regression; does not alter live thresholds."""
import csv
import json
import os
from pathlib import Path
import cv2
import numpy as np
os.environ.setdefault("MES_FACE_SECRET", "offline-public-regression-only-secret")
import app

root = Path(__file__).parent / "local-data/london"
output = root / "regression"
output.mkdir(exist_ok=True)
def extract(path):
    original = cv2.imdecode(np.frombuffer(path.read_bytes(), np.uint8), cv2.IMREAD_COLOR)
    if original is None:
        raise ValueError(str(path))
    scale = min(640 / original.shape[1], 480 / original.shape[0])
    small = cv2.resize(original, (round(original.shape[1]*scale), round(original.shape[0]*scale)))
    frame = np.zeros((480,640,3),np.uint8)
    y = (480-small.shape[0])//2
    x = (640-small.shape[1])//2
    frame[y:y+small.shape[0],x:x+small.shape[1]]=small
    app.detector.setInputSize((640,480))
    _, faces = app.detector.detect(frame)
    if faces is None or len(faces)!=1:
        return None
    face=faces[0]
    aligned=app.recognizer.alignCrop(frame,face)
    v=app.recognizer.feature(aligned).reshape(-1)
    return v/np.linalg.norm(v)

features={}
rejected=[]
for group in ("neutral_front","smiling_front"):
    for path in sorted((root/group).glob("*.jpg")):
        if path.name.startswith("."):continue
        identity=path.stem.split("_")[0]
        v=extract(path)
        if v is None:rejected.append(str(path.name))
        else:features[(group,identity)]=v
ids=sorted({i for g,i in features if ("neutral_front",i) in features and ("smiling_front",i) in features})
if len(ids)<20:raise ValueError("Too few matched identities")
rows=[]
for split, people in (("calibration",ids[::2]),("test",ids[1::2])):
    for identity in people:
        probe=features[("smiling_front",identity)]
        scores=sorted([(float(probe@features[("neutral_front",j)]),j) for j in people],reverse=True)
        rows.append(dict(split=split,identity=identity,genuine=float(probe@features[("neutral_front",identity)]),
                         best=scores[0][0],predicted=scores[0][1],runner_up=scores[1][0],
                         max_impostor=max(s for s,j in scores if j!=identity),gallery_size=len(people)))
with (output/"searches.csv").open("w",newline="",encoding="utf-8") as f:
    w=csv.DictWriter(f,fieldnames=list(rows[0]));w.writeheader();w.writerows(rows)
curves=[]
for step in range(101):
 threshold=step/100
 for split in ("calibration","test"):
    group=[r for r in rows if r["split"]==split]
    curves.append(dict(split=split,threshold=round(float(threshold),2),
        false_reject_rate=sum(r["genuine"]<threshold for r in group)/len(group),
        impostor_search_accept_rate=sum(r["max_impostor"]>=threshold for r in group)/len(group),
        wrong_identity_count=sum(r["best"]>=threshold and r["predicted"]!=r["identity"] for r in group)))
(output/"curves.json").write_text(json.dumps(curves,indent=2))
(output/"pipeline.json").write_text(json.dumps(app.MANIFEST,indent=2))
summary=dict(identities=len(ids),rejected=rejected,
             baseline=[r for r in curves if r["threshold"]==.8],
             limitation="Neutral vs smiling stills; identity stage only; no cross-day or liveness conclusion.")
(output/"summary.json").write_text(json.dumps(summary,indent=2))
print(json.dumps(summary))
