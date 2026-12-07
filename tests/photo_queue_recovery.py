"""Run only against an isolated migrated test database, never the deployment database."""
import asyncio
from datetime import datetime, timedelta, timezone
from pathlib import Path
import os
from PIL import Image, ImageDraw
from sqlalchemy import select
from app.core.config import settings
from app.db.session import SessionFactory
from app.db.documents import save_doc
from app.db.models import PhotoJob
from app.photo_worker import claim_job
from app.api.v1.photo_worker import process_photo_job

async def main():
    assert "gymup_queue_test_" in settings.database_url, "An isolated test database is required"
    now = datetime.now(timezone.utc).isoformat()
    root = Path("/tmp/gymup-queue-test")
    root.mkdir(exist_ok=True)
    Path(settings.media_root).mkdir(parents=True, exist_ok=True)
    source = root / "source.png"
    image = Image.new("RGB", (320, 320), "navy")
    ImageDraw.Draw(image).rectangle((0, 0, 140, 320), fill="orange")
    image.save(source)
    owner = "queue-test"
    async with SessionFactory() as session, session.begin():
        await save_doc(session, owner, "routine", {"name": "Test", "exercises": []}, "r")
        await save_doc(session, owner, "workout", {"routineId": "r", "status": "COMPLETED", "startedAt": now}, "w")
        for id in ["p", "other"]:
            await save_doc(session, owner, "photo", {"workoutId": "w", "fileName": "source.png", "contentType": "image/png", "size": source.stat().st_size, "status": "READY", "capturedAt": now, "expiresAt": now, "storagePath": str(source)}, id)
        for id, photo, kind in [("a", "p", "FILTER"), ("b", "p", "STAMP"), ("c", "other", "FILTER")]:
            await save_doc(session, owner, "photo_job", {"photoId": photo, "kind": kind, "status": "QUEUED", "preset": "Mirror", "layoutId": "default"}, id)
    claimed = await asyncio.gather(claim_job(), claim_job())
    assert {job[1] for job in claimed if job} == {"a", "c"}, claimed
    first = next(job for job in claimed if job[1] == "a")
    second = next(job for job in claimed if job[1] == "c")
    assert await claim_job() is None
    await process_photo_job(*first)
    next_job = await claim_job()
    assert next_job[:2] == (owner, "b"), next_job
    await process_photo_job(*next_job)
    await process_photo_job(*second)
    async with SessionFactory() as session:
        rows = (await session.scalars(select(PhotoJob).order_by(PhotoJob.id))).all()
        assert all(row.status == "COMPLETED" for row in rows), [(row.id, row.status, row.options) for row in rows]
        output_a = Path(rows[0].options["outputPath"])
        output_b = Path(rows[1].options["outputPath"])
        assert output_a != output_b and output_a.exists() and output_b.exists()
        assert output_a.read_bytes() != output_b.read_bytes()
    print("PASS per-photo order, other-photo progress, immutable composed outputs", flush=True)
    async with SessionFactory() as session, session.begin():
        for id, attempts in [("d", 1), ("e", 3)]:
            await save_doc(session, owner, "photo_job", {"photoId": "p", "kind": "FILTER", "status": "PROCESSING", "preset": "Natural", "attempts": attempts}, id)
            row = await session.scalar(select(PhotoJob).where(PhotoJob.id == id))
            row.updated_at = datetime.now(timezone.utc) - timedelta(minutes=6)
    recovered = await claim_job()
    assert recovered[:2] == (owner, "d"), recovered
    await process_photo_job(owner, "d", "stale-lease")
    async with SessionFactory() as session:
        row = await session.scalar(select(PhotoJob).where(PhotoJob.id == "d"))
        assert row.status == "PROCESSING"
    await process_photo_job(*recovered)
    async with SessionFactory() as session:
        exhausted = await session.scalar(select(PhotoJob).where(PhotoJob.id == "e"))
        assert exhausted.status == "FAILED" and exhausted.options["error"] == "WORKER_RETRY_EXHAUSTED"
    print("PASS crashed processing recovery and bounded retries", flush=True)
    async with SessionFactory() as session, session.begin():
        for id, preset in [("f", "invalid"), ("g", "Natural")]:
            await save_doc(session, owner, "photo_job", {"photoId": "p", "kind": "FILTER", "status": "QUEUED", "preset": preset}, id)
    await process_photo_job(*(await claim_job()))
    await process_photo_job(*(await claim_job()))
    async with SessionFactory() as session:
        statuses = {r.id: r.status for r in (await session.scalars(select(PhotoJob))).all()}
        assert statuses["f"] == "FAILED" and statuses["g"] == "COMPLETED", statuses
    print("PASS failed image job terminates without blocking the next job", flush=True)

asyncio.run(main())
