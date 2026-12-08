"""Verify every official exercise ID on an explicitly selected host.
Production requires GYMUP_TEST_ACCESS_TOKEN, development may use a temporary dev token.
"""
import concurrent.futures
import json
import os
from pathlib import Path
import sys
import uuid
import requests

base = sys.argv[1].rstrip("/")
api = base + "/api/v1"
token = os.environ.get("GYMUP_TEST_ACCESS_TOKEN")
if not token:
    response = requests.post(api + "/auth/dev-token", json={"userId": "catalog-" + uuid.uuid4().hex}, timeout=20)
    response.raise_for_status()
    token = response.json()["accessToken"]
headers = {"Authorization": "Bearer " + token}
rows = json.loads(Path("spec/exercise-catalog.json").read_text(encoding="utf-8"))
assert len(rows) == len({r["exerciseId"] for r in rows}) == 93

def check(row):
    id = row["exerciseId"]
    response = requests.get(api + "/exercises/" + id + "/guide", headers=headers, timeout=25)
    assert response.status_code == 200, (id, response.status_code)
    guide = response.json()
    assert guide["exerciseId"] == id and guide["name"] == row["name"], (id, guide)
    for key in ["targetMuscles", "keyPoints", "commonMistakes"]:
        assert guide[key] and all(isinstance(v, str) and v.strip() for v in guide[key]), (id, key)
    assert guide["safetyNotice"].strip()
    assert guide["mediaUrl"] is None and guide["mediaAttribution"] is None
    response = requests.get(api + "/exercises/" + id + "/first-time-status", headers=headers, timeout=25)
    assert response.status_code == 200 and response.json()["guideAvailable"] is True, id
    return id

with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
    checked = list(pool.map(check, rows))
assert len(checked) == 93
print("PASS 93 exact IDs/names, required content, media null and first-time consistency")
response = requests.get(api + "/exercises/bench-press/guide", headers=headers, timeout=20)
assert response.status_code == 200 and response.json()["name"] == "벤치프레스"
response = requests.get(api + "/exercises/unregistered-test/guide", headers=headers, timeout=20)
assert response.status_code == 404
print("PASS legacy alias and unknown ID")
