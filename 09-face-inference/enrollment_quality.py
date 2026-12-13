"""Registration-only guidance; does not alter SFace or login embeddings."""
import os
from pathlib import Path
import cv2
import numpy as np


class EnrollmentRejected(ValueError):
    pass


_landmarker = None


def evaluate_metrics(yaw, pitch, roll, jaw_open, eye_squint_left, eye_squint_right):
    values = [yaw, pitch, roll, jaw_open, eye_squint_left, eye_squint_right]
    if not np.isfinite(values).all():
        raise EnrollmentRejected('无法确认面部姿态，请正对镜头重新采集。')
    # Conservative registration guidance limits, not identity/PAD thresholds.
    if abs(yaw) > 20 or abs(pitch) > 20 or abs(roll) > 15:
        raise EnrollmentRejected('请正对镜头，保持头部端正，避免侧头、抬头或低头。')
    if jaw_open > 0.35:
        raise EnrollmentRejected('请放松面部、自然闭嘴，避免夸张张嘴后重新采集。')
    if min(eye_squint_left, eye_squint_right) > 0.80:
        raise EnrollmentRejected('请放松眼部，避免用力挤眼后重新采集。')


def check_enrollment(image, face_row, photo_bounds=None):
    global _landmarker
    model = Path(__file__).with_name('models') / 'face_landmarker.task'
    if _landmarker is None:
        if not model.is_file():
            raise EnrollmentRejected('录入质量检查尚未准备就绪，请管理员运行人脸环境配置脚本。')
        try:
            import mediapipe as mp
            from mediapipe.tasks import python
            from mediapipe.tasks.python import vision
            _landmarker = vision.FaceLandmarker.create_from_options(vision.FaceLandmarkerOptions(
                base_options=python.BaseOptions(model_asset_buffer=model.read_bytes()), num_faces=2,
                output_face_blendshapes=True, output_facial_transformation_matrixes=True))
        except (ImportError, RuntimeError, ValueError) as error:
            raise EnrollmentRejected('录入质量检查暂不可用，请联系管理员检查人脸环境。') from error
    import mediapipe as mp
    result = _landmarker.detect(mp.Image(image_format=mp.ImageFormat.SRGB,
                                         data=cv2.cvtColor(image, cv2.COLOR_BGR2RGB)))
    if len(result.face_landmarks) != 1 or not result.face_blendshapes or not result.facial_transformation_matrixes:
        raise EnrollmentRejected('请将完整面部放在扫描区域中央，保持自然表情。')
    if photo_bounds is not None:
        from photo_completeness import check_bounds
        # Predicted geometry only: never claim these points establish visibility.
        mesh = result.face_landmarks[0]
        important = np.array([(mesh[i].x*image.shape[1], mesh[i].y*image.shape[0])
                              for i in (10,152,234,454,61,291,13,14)])
        reason = check_bounds(face_row[:4], important, photo_bounds)
        if reason:
            raise EnrollmentRejected(reason)
    # Require dense landmarks to belong to the same YuNet detection.
    nose = result.face_landmarks[0][1]
    x, y, w, h = face_row[:4]
    if not (x <= nose.x * image.shape[1] <= x+w and y <= nose.y * image.shape[0] <= y+h):
        raise EnrollmentRejected('面部定位不稳定，请正对镜头重新采集。')
    matrix = np.asarray(result.facial_transformation_matrixes[0])[:3, :3]
    # Remove numerical scale before extracting Euler angles.
    u, _, vt = np.linalg.svd(matrix)
    rotation = u @ vt
    pitch, yaw, roll = map(float, cv2.RQDecomp3x3(rotation)[0])
    scores = {s.category_name: float(s.score) for s in result.face_blendshapes[0]}
    if not {'jawOpen', 'eyeSquintLeft', 'eyeSquintRight'} <= scores.keys():
        raise EnrollmentRejected('面部表情检查未完成，请重新采集。')
    evaluate_metrics(yaw, pitch, roll, scores['jawOpen'], scores['eyeSquintLeft'], scores['eyeSquintRight'])
    return {'yaw': yaw, 'pitch': pitch, 'roll': roll, 'jawOpen': scores['jawOpen'],
            'eyeSquintLeft': scores['eyeSquintLeft'], 'eyeSquintRight': scores['eyeSquintRight']}
