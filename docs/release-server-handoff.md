# 출시 서버 전달 사항

## 주소와 환경

운영 예정 HTTPS: https://native-gymup.https.gsmsv.site (GSMSV 등록과 검증 완료 후 사용)
개발 HTTPS: https://gymup-dev.https.gsmsv.site
운영 내부 포트: 8080 / 개발 내부 포트: 8000
운영은 별도 Compose 프로젝트 gymup-production으로 DB·미디어 볼륨·JWT 비밀값·계정을 분리한다. 동일 VM이므로 물리 장애 격리는 아니다.

## 이전 기록 선택 규칙

GET /api/v1/exercises/{exerciseId}/previous-record:
- 해당 운동 세트가 있는 가장 최근 완료 세션을 endedAt 기준으로 선택한다.
- sets는 선택 세션의 해당 운동 전체 기록을 setIndex 오름차순(1부터)으로 제공한다.
- 기존 weight/reps/setIndex/performedAt 필드는 선택 세션 내 weight*reps가 최대인 세트, 동점이면 큰 setIndex 기준이다. 가장 무거운 중량 기준과는 다르다.
- 기존 구현은 전체 과거 기록 중 weight*reps 최대를 사용했으나 이번 수정으로 최근 완료 세션이라는 명세에 맞췄다.
- 기록 없음: hasPreviousRecord=false, sets=[]. 시간 운동은 durationSeconds도 제공.

## 전용 영상 업로드 준비

MIT 영상 링크는 제거하고 전용 영상이 검증될 때까지 mediaUrl/mediaAttribution=null로 제공한다.
93개 정확한 ID 목록은 아직 전달되지 않아 ID를 임의 생성하지 않는다.
S3 계정/버킷이 아직 제공되지 않아 현재 사용할 수 있는 방법은 VM SFTP 업로드다.
접속: ubuntu@ssh.gsmsv.site, SSH 포트 24132. 비밀번호는 별도 전달받은 기존 값 사용.
파일명: <exerciseId>.mp4. 권장 5~8초, 16:9, H.264/AAC MP4. 원본 권리와 재배포 허용을 확인한 GYMUP 전용 영상만 전달한다.
업로드 목적지는 `/home/ubuntu/gymup-video-incoming`이며 공개 연결은 파일 검증 후 확정하고, 파일 업로드 후 실제 MIME/길이/가로세로/ID 대응 검증과 mediaUrl 업데이트가 필요하다. 업로드 자체가 자동 공개를 의미하지 않는다.

## 개인정보처리방침 작성을 위한 저장 항목

- 이메일, 비밀번호 PBKDF2 해시·salt, 계정 식별자·생성 시각
- 인증 세션 식별자/만료/폐기 상태 및 refresh token SHA-256 해시/사용 상태
- 인증 제한용 원격 주소 해시·구간 시작·요청 횟수
- 사용자 운동 수준·목표·주간 횟수·휴식 설정
- 루틴과 플레이리스트, 운동 세션·중량·횟수·시간·보상·목표·통계·아바타 상태
- 사진 원본·편집 결과 파일, 사진 및 작업 메타데이터

현재 자동 개인정보 삭제/보관 기한 정책은 확정되지 않았다. JWT/세션의 만료는 DB 행 삭제를 의미하지 않는다. 사진 원본과 작업별 결과는 자동 만료 삭제하지 않는다. 탈퇴 API 및 파일/백업 삭제 검토는 사용자 요청으로 후속 범위이며 즉시 전체 삭제를 보장한다고 방침에 적으면 안 된다.
개인정보처리방침 공개 URL과 사업자·연락처·정확한 보관 기간·탈퇴/백업 삭제 정책은 운영 담당자가 확정해야 한다. 이 문서는 기술 목록이며 공개 방침이 아니다.

## 확인된 배포 상태 (2026-12-08)

운영 Compose 프로젝트와 별도 DB·미디어·JWT 비밀값 기동 완료. 내부 포트 8080 health/DB 정상, dev-token 404, 운영 계정 0개 확인. 개발 서버는 기존 8000 유지.
운영 HTTPS는 현재 Subdomain not registered이며 소유자가 gymup → VMID132 내부 8080 등록해야 외부 검증 가능.
첫 DB/미디어/환경 백업 생성 및 별도 임시 DB 복원 검증 완료. 매일 KST 03:00 systemd timer 등록. 저장 위치 /home/ubuntu/gymup-backups, root 전용. 같은 VM의 로컬 백업이므로 외부 재해 복구 백업은 아님. 자동 삭제 기한은 아직 설정하지 않았으며 정책 확정이 필요함.
전용 영상은 SFTP /home/ubuntu/gymup-video-incoming 에 <exerciseId>.mp4로 업로드할 수 있도록 비공개 준비 경로를 사용한다. 업로드 후 공개 전 검증이 필요하다.
이전 기록 API 전체 세트와 최근 세션 선택·기존 대표 필드 및 기록 없음 응답을 외부 개발 HTTPS에서 검증했다. Kotlin test bootJar 통과. 개발/운영 이미지에서 MIT 영상 링크를 제거했다.
93개 ID 미전달로 나머지 가이드 확장과 전용 영상 연결은 대기 중. 개인정보처리방침 공개문서도 보관 기간/탈퇴 검토와 운영 주체 정보 확정 전이므로 발행하지 않음.

## 최종 운영 주소와 93개 ID 수신 (2026-12-08)

실제 GSMSV 설정에 맞춰 운영 주소는 https://native-gymup.https.gsmsv.site, 내부 8080으로 수정했다. 외부 health 200/database ok를 확인했다. 이전 gymup 서브도메인/8004 안내는 폐기한다.
앱에서 전달받은 93개 ID를 spec/exercise-catalog.json에 저장하고 모두 텍스트 가이드를 제공한다. bench-press는 이전 클라이언트 호환용 별칭으로만 추가되어 서버는 94개 ID를 지원한다. deadlift=루마니안 데드리프트, conventional-deadlift=컨벤셔널 데드리프트, incline=인클라인 덤벨 프레스, fly=케이블 플라이로 분리했다.

### 전용 영상 전달/게시

1. SFTP `ubuntu@ssh.gsmsv.site`, 포트 24132에 기존 VM 접속 정보로 연결한다.
2. `/home/ubuntu/gymup-video-incoming/<exerciseId>.mp4`로 GYMUP 소유 영상을 업로드한다. 로그인 정보는 저장소/문서에 기록하지 않는다.
3. VM에서 `python3 /home/ubuntu/gymup/deploy/publish-guide-video.py <exerciseId>` 실행. ffprobe로 5~8초, 16:9, H.264/yuv420p 및 선택 AAC를 검사한다. 최대 50MiB, 등록된 ID만 허용한다.
4. 검사 통과 시 `/home/ubuntu/gymup-guide-media/<exerciseId>.mp4`로 원자적으로 게시된다. 공개 경로는 `/media/guides/<exerciseId>.mp4`이며 운영/개발 host에서 제공된다.
5. 가이드 응답은 실제 파일이 있을 때만 해당 host의 mediaUrl과 mediaAttribution=GYMUP을 반환한다. 영상 없으면 null. bench-press 별칭은 bench.mp4를 사용한다. 공개 시범 영상이므로 인증 없는 읽기를 지원하며 개인 오운완 사진 저장소와 분리한다.
6. 업로드 전 파일 재배포 권한은 GYMUP 팀에서 확인한다. S3 자격증명이 없는 현재는 VM 저장소를 사용하며 CDN/외부 오브젝트 스토리지 이전은 후속 작업이다.

개인정보처리방침과 탈퇴 정책은 여전히 미확정이며 이 작업으로 개인정보 보관 기한이나 삭제 보장을 임의 확정하지 않는다.
