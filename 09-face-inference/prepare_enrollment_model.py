"""Fetch Google's versioned Face Landmarker model; verify before use."""
from pathlib import Path
from urllib.request import urlopen
import hashlib

URL = 'https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task'
SHA256 = '64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff'
target = Path(__file__).with_name('models') / 'face_landmarker.task'
if not target.is_file() or hashlib.sha256(target.read_bytes()).hexdigest() != SHA256:
    with urlopen(URL, timeout=60) as response:
        data = response.read()
    if hashlib.sha256(data).hexdigest() != SHA256:
        raise RuntimeError('Enrollment model checksum mismatch')
    target.parent.mkdir(parents=True, exist_ok=True)
    temp = target.with_suffix('.download')
    temp.write_bytes(data)
    temp.replace(target)
print('Enrollment landmark model ready')
