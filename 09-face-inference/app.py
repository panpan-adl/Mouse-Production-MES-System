import json
import time
from logging.handlers import RotatingFileHandler
import hashlib
import inspect
import base64
import binascii
import hmac
import logging
import os
from pathlib import Path
from threading import Lock
from uuid import UUID

import cv2
import numpy as np
from deepface import DeepFace
from deepface.modules import modeling
from flask import Flask, abort, request, g, has_request_context

app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = 3 * 1024 * 1024
SECRET = os.environ["MES_FACE_SECRET"]
MODEL_VERSION = os.environ.get("MES_FACE_MODEL", "yunet-sface-fivepoint-v2")
if len(SECRET) < 32:
    raise ValueError("MES_FACE_SECRET must be at least 32 characters")
inference_lock = Lock()
MIN_FACE_WIDTH_RATIO = float(os.environ.get("MES_FACE_MIN_WIDTH_RATIO", "0.15"))
MIN_SHARPNESS = float(os.environ.get("MES_FACE_MIN_SHARPNESS", "40"))
MIN_BRIGHTNESS = float(os.environ.get("MES_FACE_MIN_BRIGHTNESS", "45"))
MAX_BRIGHTNESS = float(os.environ.get("MES_FACE_MAX_BRIGHTNESS", "220"))
MIN_CONSISTENCY = float(os.environ.get("MES_FACE_MIN_CONSISTENCY", "0.80"))
if not (0 < MIN_FACE_WIDTH_RATIO < 1 and MIN_SHARPNESS >= 0
        and 0 <= MIN_BRIGHTNESS < MAX_BRIGHTNESS <= 255
        and 0 < MIN_CONSISTENCY <= 1):
    raise ValueError("Invalid face quality configuration")


class CaptureRejected(ValueError):
    pass


class LivenessRejected(CaptureRejected):
    pass


class FaceNotDetected(CaptureRejected):
    pass


def load_detector():
    # Pin detector and alignment semantics as part of the template version.
    detector = modeling.build_model(task="face_detector", model_name="yunet").model
    detector.setScoreThreshold(0.9)
    detector.setNMSThreshold(0.3)
    return detector


detector = load_detector()
recognizer = modeling.build_model(task="facial_recognition", model_name="SFace").model.model
pad_model = modeling.build_model(task="spoofing", model_name="Fasnet")


def pipeline_manifest():
    weights = Path.home() / ".deepface" / "weights"
    names = ("face_detection_yunet_2023mar.onnx", "face_recognition_sface_2021dec.onnx",
             "2.7_80x80_MiniFASNetV2.pth", "4_0_0_80x80_MiniFASNetV1SE.pth")
    hashes = {name: hashlib.sha256((weights / name).read_bytes()).hexdigest()
              for name in names if (weights / name).is_file()}
    return {"modelVersion": MODEL_VERSION, "opencv": cv2.__version__, "weights": hashes,
            "code": hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
            "padCode": hashlib.sha256(inspect.getsource(type(pad_model)).encode()).hexdigest(),
            "scoreThreshold": 0.9, "nmsThreshold": 0.3,
            "minimumWidthRatio": MIN_FACE_WIDTH_RATIO, "sharpness": MIN_SHARPNESS,
            "brightness": [MIN_BRIGHTNESS, MAX_BRIGHTNESS], "consistency": MIN_CONSISTENCY}


MANIFEST = pipeline_manifest()
PIPELINE_ID = hashlib.sha256(__import__("json").dumps(MANIFEST, sort_keys=True).encode()).hexdigest()


@app.get("/health")
def health():
    return {"status": "ready", "modelVersion": MODEL_VERSION,
            "policy": "fas_only", "pipelineId": PIPELINE_ID, "manifest": MANIFEST, "minimumFaceWidthRatio": MIN_FACE_WIDTH_RATIO,
            "minimumSharpness": MIN_SHARPNESS, "minimumConsistency": MIN_CONSISTENCY}


diagnostic_dir = Path(__file__).resolve().parents[1] / ".runtime" / "face-local"
diagnostic_dir.mkdir(parents=True, exist_ok=True)
diagnostic_logger = logging.getLogger("face_diagnostics")
diagnostic_logger.setLevel(logging.INFO)
diagnostic_logger.propagate = False
if not diagnostic_logger.handlers:
    handler = RotatingFileHandler(diagnostic_dir / "diagnostics.jsonl",
                                  maxBytes=5 * 1024 * 1024, backupCount=4, encoding="utf-8")
    handler.setFormatter(logging.Formatter("%(message)s"))
    diagnostic_logger.addHandler(handler)


def diagnostic(stage, **metrics):
    diagnostic_logger.info(json.dumps({
        "time": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
        "challenge": getattr(g, "face_challenge", None) if has_request_context() else None,
        "frame": getattr(g, "face_frame", None) if has_request_context() else None,
        "pipelineId": PIPELINE_ID, "model": MODEL_VERSION, "stage": stage, **metrics
    }, ensure_ascii=False, allow_nan=False))


@app.post("/infer")
def infer():
    if not hmac.compare_digest(request.headers.get("Authorization", ""), f"Bearer {SECRET}"):
        abort(401)
    data = request.get_json()
    try:
        UUID(data["challenge"])
        frames = data["frames"]
        if not isinstance(frames, list) or not 3 <= len(frames) <= 8:
            abort(400)
        if any(not isinstance(frame, str) or not 0 < len(frame) <= 350_000 for frame in frames):
            abort(400)
        if len(set(frames)) != len(frames):
            abort(400)
    except (KeyError, TypeError, ValueError, AttributeError):
        abort(400)

    g.face_challenge = str(data["challenge"])
    started = time.monotonic()
    diagnostic("received", frames=len(frames), enrollment=data.get("enrollment") is True)
    # Allow brief overlap while keeping overload waits within the Java client timeout.
    if not inference_lock.acquire(timeout=1.0):
        diagnostic("busy")
        abort(503)
    try:
        version = data.get("modelVersion", MODEL_VERSION)
        if version != MODEL_VERSION:
            abort(400)
        vectors = []
        quality_reason = None
        liveness_failures = 0
        for index, frame in enumerate(frames):
            g.face_frame = index
            try:
                vectors.append(extract(frame, version, enrollment=data.get("enrollment") is True))
            except LivenessRejected:
                diagnostic("liveness_rejected")
                liveness_failures += 1
                continue
            except FaceNotDetected as error:
                diagnostic("quality_rejected", reason=str(error))
                quality_reason = str(error)
                continue
        if len(vectors) < max(3, len(frames) - 2):
            if quality_reason and len(vectors) + liveness_failures < max(3, len(frames) - 2):
                raise CaptureRejected(quality_reason)
            if liveness_failures:
                raise CaptureRejected("活体检测未通过，请本人正对镜头重新采集。")
            raise CaptureRejected(quality_reason or "请正对镜头重新采集。")
        mean = np.mean(vectors, axis=0)
        norm = np.linalg.norm(mean)
        if norm == 0 or not np.isfinite(norm):
            raise ValueError("Invalid embedding")
        mean /= norm
        if float(np.median([float(vector @ mean) for vector in vectors])) < MIN_CONSISTENCY:
            raise CaptureRejected("请保持面部朝向镜头，避免快速移动，再重新采集")
        diagnostic("inference_passed", validFrames=len(vectors), livenessRejected=liveness_failures, milliseconds=round((time.monotonic()-started)*1000, 2))
        return {"live": True, "modelVersion": version, "embedding": mean.tolist(), "enrollmentChecked": data.get("enrollment") is True}
    except CaptureRejected as error:
        diagnostic("capture_rejected", reason=str(error))
        return {"live": False, "modelVersion": MODEL_VERSION, "reason": str(error)}
    except (ValueError, binascii.Error, cv2.error):
        diagnostic("processing_error")
        logging.getLogger("waitress").exception("Face processing failed")
        return {"live": False, "modelVersion": MODEL_VERSION,
                "reason": "人脸图像处理失败，请重新采集；若持续出现请联系管理员。"}
    finally:
        inference_lock.release()


def select_face(detected, width, height):
    def area(face):
        box = face["facial_area"]
        return box["w"] * box["h"]

    primary = max(detected, key=area)
    if len(detected) == 1:
        return primary

    def in_scan_area(face):
        box = face["facial_area"]
        x = (box["x"] + box["w"] / 2) / width
        y = (box["y"] + box["h"] / 2) / height
        return ((x - 0.5) / 0.24) ** 2 + ((y - 0.5) / 0.40) ** 2 <= 1

    def likely_background(face):
        box = face["facial_area"]
        return (
            not in_scan_area(face)
            and area(face) <= min(area(primary) * 0.16, 64 * 64)
            and (box.get("left_eye") is None or box.get("right_eye") is None)
        )

    def overlaps_primary(face):
        a = primary["facial_area"]
        b = face["facial_area"]
        overlap_width = max(0, min(a["x"] + a["w"], b["x"] + b["w"]) - max(a["x"], b["x"]))
        overlap_height = max(0, min(a["y"] + a["h"], b["y"] + b["h"]) - max(a["y"], b["y"]))
        intersection = overlap_width * overlap_height
        return intersection >= 0.65 * (area(primary) + area(face) - intersection)

    secondary = [face for face in detected if face is not primary and not overlaps_primary(face)]
    if not secondary:
        return primary

    if not in_scan_area(primary) or any(
        not likely_background(face) for face in secondary
    ):
        raise CaptureRejected("检测到多张人脸，请确保只有本人入镜")
    return primary


def extract(frame, version=MODEL_VERSION, enrollment=False, photo=False):
    image = cv2.imdecode(np.frombuffer(base64.b64decode(frame, validate=True), dtype=np.uint8),
                         cv2.IMREAD_COLOR)
    photo_bounds = None
    if photo and image is not None:
        ph, pw = image.shape[:2]
        if pw > 640 or ph > 480 or min(pw, ph) < 64:
            raise CaptureRejected("照片尺寸不合适，请上传清晰的面部特写照。")
        left, top = (640-pw)//2, (480-ph)//2
        photo_bounds = (left, top, left+pw, top+ph)
        image = cv2.copyMakeBorder(image, top, 480-ph-top, left, 640-pw-left, cv2.BORDER_CONSTANT, value=(255,255,255))
    if image is None or image.shape[:2] != (480, 640):
        raise ValueError("Unexpected frame")
    gray = cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)
    if float(gray.mean()) < 45:
        raise CaptureRejected("画面过暗，请补光并避免背光")
    detector.setInputSize((image.shape[1], image.shape[0]))
    _, rows = detector.detect(image)
    if rows is None or len(rows) == 0:
        raise FaceNotDetected("未检测到清晰人脸，请正对镜头重新采集。")
    # The UI conceals pixels outside the head guide. Count detections only
    # when their centers fall in that same visible ellipse.
    visible = []
    for candidate in rows:
        cx = (float(candidate[0]) + float(candidate[2]) / 2) / image.shape[1]
        cy = (float(candidate[1]) + float(candidate[3]) / 2) / image.shape[0]
        if ((cx - 0.5) / 0.30) ** 2 + ((cy - 0.5) / 0.40) ** 2 <= 1:
            visible.append(candidate)
    logging.getLogger("waitress").info(
        "YuNet detections: total=%d, visible=%d, boxes=%s",
        len(rows), len(visible),
        [[round(float(v), 2) for v in r[:4]] + [round(float(r[-1]), 3)] for r in rows]
    )
    if photo:
        visible = list(rows)
    if not visible:
        raise FaceNotDetected("请将面部移到扫描区域中央。")
    if photo:
        visible = list(rows)
    if len(visible) != 1:
        raise CaptureRejected("扫描区域内检测到多张人脸，请仅保留本人并重新采集。")
    row = visible[0]
    if photo_bounds is not None:
        from photo_completeness import check_bounds
        points = row[4:14].reshape(5,2)
        reason = check_bounds(row[:4], points, photo_bounds)
        diagnostic("photo_boundary_check", passed=reason is None, bounds=list(photo_bounds), checkType="geometry_not_occlusion")
        if reason:
            raise CaptureRejected(reason)
    from face_geometry import check_face_geometry
    geometry_reason = check_face_geometry(row, image.shape[1], image.shape[0])
    if geometry_reason and not photo:
        diagnostic('geometry_rejected', reason=geometry_reason)
        raise FaceNotDetected(geometry_reason)
    x, y, w, h = map(int, row[:4])
    x, y = max(0, x), max(0, y)
    crop = gray[y:min(y+h,480), x:min(x+w,640)]
    diagnostic("quality_metrics", width=w, height=h, detectionScore=float(row[-1]),
               brightness=float(crop.mean()) if crop.size else None,
               sharpness=float(cv2.Laplacian(crop, cv2.CV_64F).var()) if crop.size else None)
    if w < image.shape[1] * MIN_FACE_WIDTH_RATIO or h < 96:
        raise FaceNotDetected("面部距离较远，请靠近一些。")
    if crop.size == 0:
        raise FaceNotDetected("请将整个面部放在扫描区域内。")
    if crop.mean() < MIN_BRIGHTNESS or crop.mean() > MAX_BRIGHTNESS:
        raise FaceNotDetected("面部光线不合适，请调整补光并避免逆光。")
    if cv2.Laplacian(crop, cv2.CV_64F).var() < MIN_SHARPNESS:
        raise FaceNotDetected("面部画面模糊，请保持稳定并擦拭镜头。")
    landmarks = row[4:14].reshape(5, 2)
    if not np.isfinite(landmarks).all() or np.any(landmarks < 0) or np.any(landmarks[:, 0] >= 640) or np.any(landmarks[:, 1] >= 480):
        raise FaceNotDetected("面部关键点不完整，请将整个面部放入扫描区域。")
    eyes = row[4:8].reshape(2, 2)
    nose = row[8:10]
    eye_distance = float(np.linalg.norm(eyes[0] - eyes[1]))
    if eye_distance < 1 or abs(float(nose[0] - eyes[:, 0].mean())) > eye_distance * 0.45:
        raise FaceNotDetected("请正对镜头，避免侧脸。")
    if enrollment:
        from enrollment_quality import check_enrollment, EnrollmentRejected
        try:
            metrics = check_enrollment(image, row, photo_bounds=photo_bounds)
            diagnostic("enrollment_quality", **metrics)
        except EnrollmentRejected as error:
            diagnostic("enrollment_quality_rejected", reason=str(error))
            raise CaptureRejected(str(error)) from error
    face = {"facial_area": {"x": x, "y": y, "w": w, "h": h}}
    box = face["facial_area"]
    antispoof_model = modeling.build_model(task="spoofing", model_name="Fasnet")
    is_real, live_score = (True, 0.0) if photo else antispoof_model.analyze(
        img=image, facial_area=(box["x"], box["y"], box["w"], box["h"])
    )
    diagnostic("photo_quality_passed" if photo else "liveness_metrics", predictedReal=bool(is_real), predictedClassScore=float(live_score))
    if is_real is not True:
        logging.getLogger("waitress").warning(
            "Face liveness rejected: score=%.4f, face_width=%d, face_height=%d",
            live_score, box["w"], box["h"]
        )
        raise LivenessRejected("活体检测未通过，请本人正对镜头并改善光线后重试")
    aligned = recognizer.alignCrop(image, row)
    vector = np.asarray(recognizer.feature(aligned), dtype=np.float32).reshape(-1)
    norm = np.linalg.norm(vector)
    if vector.shape != (128,) or norm == 0 or not np.isfinite(norm):
        raise ValueError("Invalid embedding")
    return vector / norm


@app.post("/enroll-photo")
def enroll_photo():
    if not hmac.compare_digest(request.headers.get("Authorization", ""), f"Bearer {SECRET}"):
        abort(401)
    data = request.get_json()
    if not isinstance(data, dict) or not isinstance(data.get("photo"), str) or not 0 < len(data["photo"]) <= 350_000:
        abort(400)
    if data.get("modelVersion") != MODEL_VERSION:
        abort(400)
    g.face_challenge = str(data.get("challenge", "photo"))
    if not inference_lock.acquire(timeout=1):
        abort(503)
    try:
        vector = extract(data["photo"], enrollment=True, photo=True)
        return {"accepted": True, "enrollmentChecked": True, "modelVersion": MODEL_VERSION, "embedding": vector.tolist()}
    except CaptureRejected as error:
        diagnostic("photo_rejected", reason=str(error))
        return {"accepted": False, "reason": str(error)}
    except (ValueError, binascii.Error, cv2.error):
        return {"accepted": False, "reason": "照片无法处理，请选择清晰的正面单人照片。"}
    finally:
        inference_lock.release()


if __name__ == "__main__":
    from waitress import serve
    serve(app, host="127.0.0.1", port=8091, threads=4)
