"""Run against an explicitly selected development URL; creates isolated routines."""
import sys
import uuid
import requests

API = sys.argv[1].rstrip("/") + "/api/v1"

def request(method, path, expected=200, token=None, **kwargs):
    headers = {"Authorization": "Bearer " + token} if token else {}
    r = requests.request(method, API + path, headers=headers, timeout=25, **kwargs)
    assert r.status_code == expected, (path, r.status_code, r.text[:300])
    return r.json() if r.content else None

failure = request("POST", "/auth/login", 401, json={"email": "missing-" + uuid.uuid4().hex + "@example.test", "password": "incorrect-password"})
assert failure["detail"]["code"] == "INVALID_CREDENTIALS"
assert 0 <= failure["detail"]["remainingAttempts"] <= 29
print("PASS external login 401 remainingAttempts", flush=True)

for label, extra, expected in [
    ("legacy", {}, "벤치프레스"),
    ("explicit", {"name": "커스텀 벤치"}, "커스텀 벤치"),
    ("alias", {"name": " ", "exerciseName": "인클라인 벤치프레스"}, "인클라인 벤치프레스"),
]:
    token = request("POST", "/auth/dev-token", json={"userId": "fix24-" + uuid.uuid4().hex})["accessToken"]
    routine = request("POST", "/routines", 201, token=token, json={"name": "Name check", "exercises": [{"exerciseId": "bench-press", "sets": 2, "reps": 10, "weight": 20, "restSeconds": 30, **extra}]})
    workout = request("POST", "/workouts", 201, token=token, json={"routineId": routine["routineId"]})
    next_set = request("GET", "/workouts/" + workout["workoutId"] + "/next-set", token=token)
    assert next_set["exerciseName"] == expected, next_set
    record = request("POST", "/workouts/" + workout["workoutId"] + "/sets", 201, token=token, json={"exerciseId": "bench-press", "setIndex": 1, "weight": 20, "reps": 10})
    assert record["exerciseName"] == expected, record
    next_set = request("GET", "/workouts/" + workout["workoutId"] + "/next-set", token=token)
    assert next_set["exerciseName"] == expected and next_set["setIndex"] == 2, next_set
    print("PASS persisted routine and next-set name: " + label, flush=True)
