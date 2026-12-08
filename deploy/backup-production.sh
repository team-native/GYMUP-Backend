#!/bin/sh
set -eu
umask 077
cd /home/ubuntu/gymup-production
backup_root=/home/ubuntu/gymup-backups
mkdir -p "$backup_root"
chmod 700 "$backup_root"
stamp=$(date -u +%Y%m%dT%H%M%SZ)
mkdir "$backup_root/$stamp"
docker compose -p gymup-production exec -T postgres pg_dump -U gymup -d gymup -Fc > "$backup_root/$stamp/database.dump"
docker compose -p gymup-production exec -T photo-worker tar -czf - -C /srv/gymup/data/media . > "$backup_root/$stamp/media.tar.gz"
cp .env "$backup_root/$stamp/environment.env"
chmod 600 "$backup_root/$stamp/"*
docker compose -p gymup-production exec -T postgres pg_restore -l < "$backup_root/$stamp/database.dump" > /dev/null
tar -tzf "$backup_root/$stamp/media.tar.gz" > /dev/null
printf '%s\n' "$stamp" > "$backup_root/last-success"
