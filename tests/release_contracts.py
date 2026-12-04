"""Integration checks against an explicitly selected development deployment.
Run: python tests/release_contracts.py https://gymup-dev.https.gsmsv.site
Creates isolated accounts and workout/photo data; never uses existing user data.
"""
import io
import secrets
import sys
import time
import uuid
import requests
from PIL import Image

BASE = sys.argv[1].rstrip('/')
API = BASE + '/api/v1'
PASSWORD = secrets.token_urlsafe(24)
EMAIL = 'release-' + uuid.uuid4().hex + '@example.test'

def call(method, path, expected=200, token=None, **kwargs):
    headers = kwargs.pop('headers', {})
    if token:
        headers['Authorization'] = 'Bearer ' + token
    r = requests.request(method, API + path, headers=headers, timeout=25, **kwargs)
    assert r.status_code == expected, (method, path, r.status_code, r.text[:500])
    return r.json() if r.content else None

pair = call('POST', '/auth/register', 201, json={'email': EMAIL, 'password': PASSWORD})
call('POST', '/auth/register', 409, json={'email': EMAIL, 'password': PASSWORD})
call('POST', '/auth/login', 401, json={'email': EMAIL, 'password': PASSWORD + 'wrong'})
second = call('POST', '/auth/login', json={'email': EMAIL.upper(), 'password': PASSWORD})
rotated = call('POST', '/auth/refresh', json={'refreshToken': pair['refreshToken']})
call('GET', '/avatar/items', token=rotated['accessToken'])
call('POST', '/auth/refresh', 401, json={'refreshToken': pair['refreshToken']})
call('GET', '/avatar/items', 401, token=rotated['accessToken'])
call('POST', '/auth/refresh', 401, json={'refreshToken': rotated['refreshToken']})
call('GET', '/avatar/items', token=second['accessToken'])
print('PASS refresh rotation, replay revocation, device isolation')

TOKEN = second['accessToken']
exercise = {'exerciseId': 'timer-check', 'name': 'Timer', 'sets': 2, 'reps': 1, 'weight': 0, 'restSeconds': 30}
routine = call('POST', '/routines', 201, token=TOKEN, json={'name': 'Release integration', 'exercises': [exercise]})['routineId']
path = '/routines/' + routine + '/playlist'
assert call('GET', path, token=TOKEN)['playlist'] is None
playlist = {'provider': 'apple_music', 'playlistId': 'integration', 'playlistName': 'Integration', 'externalUrl': 'https://music.apple.com/'}
call('PUT', path, token=TOKEN, json=playlist)
assert call('GET', path, token=TOKEN)['playlist'] == playlist
other = call('POST', '/auth/register', 201, json={'email': 'other-' + EMAIL, 'password': PASSWORD})
call('GET', path, 404, token=other['accessToken'])
print('PASS playlist persistence and ownership')
workout = call('POST', '/workouts', 201, token=TOKEN, json={'routineId': routine})['workoutId']
sets_path = '/workouts/' + workout + '/sets'
for bad in [0, -1, 1.5, '30', 86401]:
    call('POST', sets_path, 400, token=TOKEN, json={'exerciseId': 'timer-check', 'setIndex': 1, 'durationSeconds': bad})
saved = call('POST', sets_path, 201, token=TOKEN, json={'exerciseId': 'timer-check', 'setIndex': 1, 'durationSeconds': 45})
assert saved['durationSeconds'] == 45
assert saved['pr'] is False
legacy = call('POST', sets_path, 201, token=TOKEN, json={'exerciseId': 'timer-check', 'setIndex': 2, 'weight': 10, 'reps': 5})
assert legacy['durationSeconds'] is None
call('POST', '/workouts/' + workout + '/complete', token=TOKEN, json={'expectedVersion': legacy['version']})
detail = call('GET', '/workouts/' + workout, token=TOKEN)
assert detail['exercises'][0]['sets'][0]['durationSeconds'] == 45, detail
print('PASS timed sets validation, persisted duration, legacy compatibility')

image = io.BytesIO()
Image.new('RGB', (64, 64), 'blue').save(image, format='PNG')
content = image.getvalue()
photo = call('POST', '/workouts/' + workout + '/photos', 201, token=TOKEN, json={'fileName': 'integration.png', 'contentType': 'image/png', 'size': len(content)})
r = requests.put(photo['uploadUrl'], data=content, headers={'Authorization': 'Bearer ' + TOKEN, 'Content-Type': 'image/png'}, timeout=25)
assert r.status_code in (200, 204), r.text
for suffix, options in [('filters', {'preset': 'Natural'}), ('stamps', {'layoutId': 'default'})]:
    job = call('POST', '/photos/' + photo['photoId'] + '/' + suffix, 202, token=TOKEN, json=options)
    for _ in range(30):
        result = call('GET', '/photos/jobs/' + job['jobId'], token=TOKEN)
        if result['status'] != 'PROCESSING':
            break
        time.sleep(1)
    assert result['status'] == 'COMPLETED', result
    download = requests.get(result['result']['downloadUrl'], timeout=25)
    assert download.status_code == 200 and download.content
    call('GET', '/photos/jobs/' + job['jobId'], 404, token=other['accessToken'])
print('PASS filter/stamp polling, result download, ownership')
items = call('GET', '/avatar/items', token=TOKEN)
assert isinstance(items['items'], list)
call('GET', '/avatar/items?status=invalid', 400, token=TOKEN)
call('POST', '/auth/logout', 204, json={'refreshToken': second['refreshToken']})
call('GET', '/avatar/items', 401, token=TOKEN)
call('POST', '/auth/refresh', 401, json={'refreshToken': second['refreshToken']})
call('POST', '/auth/logout', 204, json={'refreshToken': second['refreshToken']})
print('PASS avatar contract and immediate idempotent logout')
spec = requests.get(BASE + '/openapi.json', timeout=25)
assert spec.status_code == 200
assert '/api/v1/auth/login' in spec.json()['paths']
print('PASS published OpenAPI')
