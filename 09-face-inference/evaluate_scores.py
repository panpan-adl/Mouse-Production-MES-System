"""Evaluate a frozen calibration CSV without changing service configuration.
Columns: split,label,identity,session,date,score
split: calibration or test; label: genuine or impostor.
Scores must be produced by one frozen pipeline and a fixed enrollment gallery.
"""
import argparse
import csv
import datetime
import json
from pathlib import Path

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("scores", type=Path)
parser.add_argument("--output", type=Path, required=True)
args = parser.parse_args()
with args.scores.open(encoding="utf-8-sig", newline="") as source:
    rows = list(csv.DictReader(source))
if not rows:
    raise ValueError("No evaluation scores")
sessions = {}
for row in rows:
    if row["split"] not in ("calibration", "test") or row["label"] not in ("genuine", "impostor"):
        raise ValueError("Invalid split or label")
    score = float(row["score"])
    if not -1 <= score <= 1:
        raise ValueError("Invalid cosine score")
    datetime.date.fromisoformat(row["date"])
    session = row["identity"], row["session"]
    if session in sessions and sessions[session] != row["split"]:
        raise ValueError("A capture session cannot occur in both splits")
    sessions[session] = row["split"]
    row["score"] = score
for split in ("calibration", "test"):
    group = [row for row in rows if row["split"] == split]
    genuine = [row for row in group if row["label"] == "genuine"]
    impostors = [row for row in group if row["label"] == "impostor"]
    if not genuine or not impostors:
        raise ValueError("Both labels are required in each split")
if len([r for r in rows if r["label"] == "genuine"]) < 15:
    raise ValueError("At least 15 genuine samples are required")
if len({r["date"] for r in rows if r["label"] == "genuine"}) < 2:
    raise ValueError("Genuine samples must span at least two dates")
if len({r["identity"] for r in rows if r["label"] == "impostor"}) < 10:
    raise ValueError("At least 10 impostor identities are required")
results = []
for split in ("calibration", "test"):
    genuine = [r["score"] for r in rows if r["split"] == split and r["label"] == "genuine"]
    impostors = [r["score"] for r in rows if r["split"] == split and r["label"] == "impostor"]
    for step in range(101):
        threshold = step / 100
        results.append(dict(split=split, threshold=threshold,
                            genuine_count=len(genuine), impostor_count=len(impostors),
                            false_reject_rate=sum(s < threshold for s in genuine) / len(genuine),
                            false_accept_rate=sum(s >= threshold for s in impostors) / len(impostors)))
args.output.mkdir(parents=True, exist_ok=False)
with (args.output / "threshold_curve.csv").open("w", newline="", encoding="utf-8") as target:
    writer = csv.DictWriter(target, fieldnames=list(results[0]))
    writer.writeheader()
    writer.writerows(results)
summary = {split: {label: sorted(r["score"] for r in rows
                                 if r["split"] == split and r["label"] == label)
                   for label in ("genuine", "impostor")} for split in ("calibration", "test")}
(args.output / "distributions.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
print("Evaluation written. Select policy on calibration data and validate on held-out test data.")
