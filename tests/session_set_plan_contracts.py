"""Exercise session set-plan changes on an explicitly selected development deployment."""
import sys
import uuid
import requests

API = sys.argv[1].rstrip("/") + "/api/v1"
def call(method, path, expected=200, token=None, **kwargs):
    r = requests.request(method, API + path, headers={"Authorization": "Bearer " + token} if token else {}, timeout=25, **kwargs)
    assert r.status_code == expected, (method, path, r.status_code, r.text[:400])
    return r.json() if r.content else None

token = call("POST", "/auth/dev-token", json={"userId": "plan-" + uuid.uuid4().hex})["accessToken"]
other = call("POST", "/auth/dev-token", json={"userId": "plan-other-" + uuid.uuid4().hex})["accessToken"]
exercises = [{"exerciseId": id, "sets": count, "weight": 10, "reps": 5, "restSeconds": 30} for id, count in [("bench", 2), ("plank", 3)]]
routine = call("POST", "/routines", 201, token=token, json={"name": "Set plan integration", "exercises": exercises})
workout = call("POST", "/workouts", 201, token=token, json={"routineId": routine["routineId"]})
w = "/workouts/" + workout["workoutId"]
version = workout["version"]
for index in [1, 2, 3]:
    result = call("POST", w + "/sets", 201, token=token, json={"exerciseId": "bench", "setIndex": index, "weight": 10, "reps": 5, "expectedVersion": version})
    version = result["version"]
assert result["plannedSets"] == 3
active = call("GET", "/workouts/active", token=token)
assert active["routineSnapshot"]["exercises"][0]["sets"] == 3
assert active["routineSnapshot"]["exercises"][0]["originalSets"] == 2
next_set = call("GET", w + "/next-set", token=token)
assert next_set["setIndex"] == 4 and next_set["plannedSets"] == 3
call("POST", w + "/sets", 409, token=token, json={"exerciseId": "bench", "setIndex": 3, "weight": 10, "reps": 5})
print("PASS extra set persists, recovery plan expands, duplicates rejected", flush=True)
plan = w + "/exercises/bench/sets"
call("PATCH", plan, 404, token=other, json={"sets": 5, "expectedVersion": version})
for invalid in [-1, 1001, 1.5, "3"]:
    call("PATCH", plan, 400, token=token, json={"sets": invalid, "expectedVersion": version})
call("PATCH", plan, 400, token=token, json={"sets": 5})
result = call("PATCH", plan, token=token, json={"sets": 5, "expectedVersion": version})
old_version, version = version, result["version"]
assert result["recordedSets"] == 3
assert call("PATCH", plan, 409, token=token, json={"sets": 4, "expectedVersion": old_version})["detail"]["code"] == "WORKOUT_VERSION_CONFLICT"
assert call("PATCH", plan, 409, token=token, json={"sets": 2, "expectedVersion": version})["detail"]["code"] == "SETS_ALREADY_RECORDED"
result = call("PATCH", plan, token=token, json={"sets": 3, "expectedVersion": version})
version = result["version"]
result = call("PATCH", plan, token=token, json={"sets": 5, "expectedVersion": version})
version = result["version"]
for count in [0, 3]:
    result = call("PATCH", w + "/exercises/plank/sets", token=token, json={"sets": count, "expectedVersion": version})
    version = result["version"]
print("PASS version conflict, recorded floor, future plan zero/grow, validation and ownership", flush=True)
result = call("PATCH", w + "/current-exercise", token=token, json={"completedExerciseId": "bench", "expectedVersion": version})
version = result["version"]
assert result["skippedSets"] == 2
assert result["currentExercise"]["exerciseId"] == "plank"
result = call("PATCH", w + "/current-exercise", token=token, json={"completedExerciseId": "plank", "expectedVersion": version})
version = result["version"]
assert result["skippedSets"] == 3 and result["status"] == "READY_TO_COMPLETE"
active = call("GET", "/workouts/active", token=token)
assert len(active["sets"]) == 3
assert active["routineSnapshot"]["exercises"][0]["sets"] == 3
assert active["routineSnapshot"]["exercises"][1]["sets"] == 0
result = call("POST", w + "/complete", token=token, json={"expectedVersion": version})
assert result["totalSets"] == 3 and result["xp"] == 80 and result["volume"] == 150, result
for method, path, body in [("PATCH", plan, {"sets": 5, "expectedVersion": version}), ("PATCH", w + "/current-exercise", {"completedExerciseId": "plank"}), ("POST", w + "/sets", {"exerciseId": "bench", "setIndex": 4, "weight": 10, "reps": 5})]:
    assert call(method, path, 409, token=token, json=body)["detail"]["code"] == "INVALID_STATE"
new = call("POST", "/workouts", 201, token=token, json={"routineId": routine["routineId"]})
assert [e["sets"] for e in new["routineSnapshot"]["exercises"]] == [2, 3]
print("PASS early/zero-set advance, recovery persistence, actual-record rewards, completed guards, original routine unchanged", flush=True)
