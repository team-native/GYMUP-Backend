"""Durable PostgreSQL photo queue with per-photo serialization and crash recovery."""
import asyncio
import logging
from datetime import datetime, timedelta, timezone
from uuid import uuid4
from sqlalchemy import and_, or_, select
from sqlalchemy.orm import aliased
from app.api.v1.photo_worker import process_photo_job
from app.db.models import PhotoJob, ProgressPhoto
from app.db.session import SessionFactory

logger = logging.getLogger("gymup.photo_worker")
LEASE_SECONDS = 300
MAX_ATTEMPTS = 3

async def recover_jobs(session) -> None:
    cutoff = datetime.now(timezone.utc) - timedelta(seconds=LEASE_SECONDS)
    rows = await session.scalars(select(PhotoJob).where(
        PhotoJob.status == "PROCESSING", PhotoJob.updated_at < cutoff,
    ).limit(50).with_for_update(skip_locked=True))
    for job in rows:
        options = dict(job.options or {})
        if options.get("attempts", 0) >= MAX_ATTEMPTS:
            job.status = "FAILED"
            options.update(error="WORKER_RETRY_EXHAUSTED", failedAt=datetime.now(timezone.utc).isoformat())
        else:
            job.status = "QUEUED"
        job.options = options
        job.updated_at = datetime.now(timezone.utc)

async def claim_job() -> tuple[str, str, str] | None:
    async with SessionFactory() as session:
        async with session.begin():
            await recover_jobs(session)
            active = aliased(PhotoJob)
            busy = select(active.id).where(
                active.owner_id == PhotoJob.owner_id, active.photo_id == PhotoJob.photo_id,
                active.status == "PROCESSING",
            ).exists()
            older = aliased(PhotoJob)
            earlier_queued = select(older.id).where(
                older.owner_id == PhotoJob.owner_id, older.photo_id == PhotoJob.photo_id,
                older.status == "QUEUED",
                or_(older.created_at < PhotoJob.created_at, and_(
                    older.created_at == PhotoJob.created_at, older.id < PhotoJob.id,
                )),
            ).exists()
            job = await session.scalar(select(PhotoJob).where(
                PhotoJob.status == "QUEUED", ~busy, ~earlier_queued,
            ).order_by(PhotoJob.created_at, PhotoJob.id).limit(1).with_for_update(skip_locked=True))
            if job is None:
                return None
            # Serialize claims from multiple worker instances using the shared photo row.
            photo = await session.scalar(select(ProgressPhoto).where(
                ProgressPhoto.owner_id == job.owner_id, ProgressPhoto.id == job.photo_id,
            ).with_for_update(skip_locked=True))
            if photo is None:
                return None
            processing = await session.scalar(select(PhotoJob.id).where(
                PhotoJob.owner_id == job.owner_id, PhotoJob.photo_id == job.photo_id,
                PhotoJob.status == "PROCESSING",
            ).limit(1))
            if processing:
                return None
            lease_id = str(uuid4())
            job.status = "PROCESSING"
            job.options = dict(job.options or {}) | {"attempts": int((job.options or {}).get("attempts", 0)) + 1, "leaseId": lease_id}
            job.updated_at = datetime.now(timezone.utc)
            await session.flush()
            return job.owner_id, job.id, lease_id

async def fail_job(owner_id: str, job_id: str, lease_id: str) -> None:
    async with SessionFactory() as session, session.begin():
        job = await session.scalar(select(PhotoJob).where(
            PhotoJob.owner_id == owner_id, PhotoJob.id == job_id,
        ).with_for_update())
        if job and job.status == "PROCESSING" and (job.options or {}).get("leaseId") == lease_id:
            job.status = "FAILED"
            job.options = dict(job.options or {}) | {"error": "IMAGE_PROCESSING_FAILED", "failedAt": datetime.now(timezone.utc).isoformat()}
            job.updated_at = datetime.now(timezone.utc)

async def run_worker() -> None:
    logger.info("GymUp photo worker started")
    while True:
        try:
            claimed = await claim_job()
            if claimed is None:
                await asyncio.sleep(1)
                continue
            owner_id, job_id, lease_id = claimed
            try:
                await process_photo_job(owner_id, job_id, lease_id)
                logger.info("Photo job finished: %s", job_id)
            except Exception:
                logger.exception("Photo job failed: %s", job_id)
                await fail_job(owner_id, job_id, lease_id)
        except Exception:
            logger.exception("Queue unavailable; retrying")
            await asyncio.sleep(3)

def main() -> None:
    logging.basicConfig(level=logging.INFO)
    try:
        asyncio.run(run_worker())
    except KeyboardInterrupt:
        logger.info("GymUp photo worker stopped")

if __name__ == "__main__":
    main()
