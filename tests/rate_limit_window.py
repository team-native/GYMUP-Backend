"""Run inside a disposable Compose Python service on the private network.
Touches only that container IP's bucket and restores any prior row afterward.
"""
import asyncio
import hashlib
import json
import os
import socket
import urllib.error
import urllib.request
import uuid
import asyncpg

async def main():
    connection = await asyncpg.connect(os.environ["GYMUP_DATABASE_URL"].replace("postgresql+asyncpg://", "postgresql://"))
    address = socket.gethostbyname(socket.gethostname())
    key = hashlib.sha256(address.encode()).hexdigest()
    previous = await connection.fetchrow("SELECT * FROM auth_rate_limits WHERE bucket=$1", key)
    def login():
        payload = json.dumps({"email": "lock-" + uuid.uuid4().hex + "@example.test", "password": "incorrect-password"}).encode()
        request = urllib.request.Request("http://kotlin-api:8001/api/v1/auth/login", data=payload, headers={"Content-Type": "application/json"})
        try:
            response = urllib.request.urlopen(request, timeout=15)
        except urllib.error.HTTPError as error:
            response = error
        return response.code, json.load(response), response.headers
    try:
        await connection.execute("INSERT INTO auth_rate_limits(bucket,attempts,started_at) VALUES($1,28,now()-interval '60 seconds') ON CONFLICT(bucket) DO UPDATE SET attempts=28,started_at=now()-interval '60 seconds'", key)
        for remaining in [1, 0]:
            status, body, _ = login()
            assert status == 401 and body["detail"]["remainingAttempts"] == remaining, (status, body)
        status, body, headers = login()
        assert status == 429 and body["detail"]["remainingAttempts"] == 0, (status, body)
        retry = body["detail"]["retryAfterSeconds"]
        assert 1 <= retry <= 840 and headers["Retry-After"] == str(retry), (retry, dict(headers))
        _, next_body, _ = login()
        assert next_body["detail"]["retryAfterSeconds"] <= retry, next_body
        await connection.execute("UPDATE auth_rate_limits SET started_at=now()-interval '16 minutes' WHERE bucket=$1", key)
        status, body, _ = login()
        assert status == 401 and body["detail"]["remainingAttempts"] == 29, (status, body)
        print("PASS 401 countdown, 429 Retry-After equality, nonextending lock and window reset")
    finally:
        if previous:
            await connection.execute("UPDATE auth_rate_limits SET attempts=$2, started_at=$3 WHERE bucket=$1", key, previous["attempts"], previous["started_at"])
        else:
            await connection.execute("DELETE FROM auth_rate_limits WHERE bucket=$1", key)
        await connection.close()

asyncio.run(main())
