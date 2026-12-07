"""End-to-end immediate photo edits and seeded guide contracts on development."""
import io
import sys
import time
import uuid
import requests
from PIL import Image, ImageDraw

API = sys.argv[1].rstrip("/") + "/api/v1"
def call(method, path, expected=200, token=None, **kwargs):
    response = requests.request(method, API + path, headers={"Authorization": "Bearer " + token} if token else {}, timeout=25, **kwargs)
    assert response.status_code == expected, (path, response.status_code, response.text[:300])
    return response.json() if response.content else None

token = call("POST", "/auth/dev-token", json={"userId": "photo-" + uuid.uuid4().hex})["accessToken"]
other = call("POST", "/auth/dev-token", json={"userId": "photo-other-" + uuid.uuid4().hex})["accessToken"]
routine = call("POST", "/routines", 201, token=token, json={"name": "Photo contract", "exercises": [{"exerciseId": "bench", "sets": 1, "weight": 10, "reps": 1, "restSeconds": 30}]})
workout = call("POST", "/workouts", 201, token=token, json={"routineId": routine["routineId"]})
call("POST", "/workouts/" + workout["workoutId"] + "/complete", token=token, json={"expectedVersion": workout["version"]})
def upload(content):
    photo = call("POST", "/workouts/" + workout["workoutId"] + "/photos", 201, token=token, json={"fileName": "pattern.png", "contentType": "image/png", "size": len(content)})
    response = requests.put(photo["uploadUrl"], data=content, headers={"Authorization": "Bearer " + token, "Content-Type": "image/png"}, timeout=25)
    assert response.status_code == 204, response.text
    return photo["photoId"]
def poll(job, expected="COMPLETED"):
    for _ in range(60):
        result = call("GET", "/photos/jobs/" + job["jobId"], token=token)
        if result["status"] != "PROCESSING":
            break
        time.sleep(1)
    assert result["status"] == expected, result
    return result

def download(result):
    response = requests.get(result["result"]["downloadUrl"], timeout=25)
    assert response.status_code == 200, response.text[:200]
    return response.content

image = Image.new("RGB", (320, 320), (20, 30, 230))
ImageDraw.Draw(image).rectangle((0, 0, 150, 320), fill=(230, 30, 30))
buffer = io.BytesIO(); image.save(buffer, "PNG")
photo = upload(buffer.getvalue())
a = call("POST", "/photos/" + photo + "/filters", 202, token=token, json={"preset": "Mirror"})
b = call("POST", "/photos/" + photo + "/stamps", 202, token=token, json={"layoutId": "default", "fields": ["routine"]})
result_a = poll(a); result_b = poll(b)
a_bytes, b_bytes = download(result_a), download(result_b)
assert a_bytes != b_bytes
r, _, blue = Image.open(io.BytesIO(b_bytes)).getpixel((20, 20))
assert blue > r, "Stamp discarded the preceding mirror filter"
assert download(result_a) == a_bytes, "A later job changed the previous result"
url = result_b["result"]["downloadUrl"].replace(b["jobId"], a["jobId"])
assert requests.get(url, timeout=25).status_code == 403
call("GET", "/photos/jobs/" + b["jobId"], 404, token=other)
print("PASS immediate filter/stamp queue, composed pixels, immutable results and signed ownership", flush=True)
combined = call("POST", "/photos/" + photo + "/edits", 202, token=token, json={"filter": {"preset": "Mirror"}, "stamp": {"layoutId": "default", "fields": ["routine"]}})
combined_bytes = download(poll(combined))
r, _, blue = Image.open(io.BytesIO(combined_bytes)).getpixel((20, 20)); assert blue > r
call("POST", "/photos/" + photo + "/edits", 400, token=token, json={"filter": {"preset": "invalid"}, "stamp": {"layoutId": "default"}})
bad = upload(b"not-a-valid-png")
failed = poll(call("POST", "/photos/" + bad + "/filters", 202, token=token, json={"preset": "Natural"}), "FAILED")
assert failed["error"] == "IMAGE_PROCESSING_FAILED" and failed["result"] is None
print("PASS combined edit and terminal failure for invalid image", flush=True)
for id in ["bench", "bench-press", "squat", "deadlift", "leg-press", "leg-curl", "plank", "pushdown", "fly", "incline", "shoulder"]:
    guide = call("GET", "/exercises/" + id + "/guide", token=token)
    assert guide["exerciseId"] == id and guide["targetMuscles"] and guide["keyPoints"] and guide["commonMistakes"]
    assert call("GET", "/exercises/" + id + "/first-time-status", token=token)["guideAvailable"] is True
call("GET", "/exercises/unregistered/guide", 404, token=token)
assert call("GET", "/exercises/unregistered/first-time-status", token=token)["guideAvailable"] is False
print("PASS 11 guides, availability consistency and unregistered 404", flush=True)
