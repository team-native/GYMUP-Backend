# iOS Release 서버 계약 검증 (2026-12-04)

검증 서버: https://gymup-dev.https.gsmsv.site
검증 데이터: 무작위 example.test 계정과 별도 루틴·운동·사진. 기존 계정 데이터는 사용하지 않음.

## 외부 HTTPS 통합 검증

`python tests/release_contracts.py https://gymup-dev.https.gsmsv.site` 통과.

- 회원가입, 중복 이메일 409, 잘못된 비밀번호 401, 이메일 대소문자 정규화 로그인
- refresh 교체 및 이전 토큰 재사용 시 전체 세션 폐기, 다른 기기 세션 유지
- 플레이리스트 미저장 null, 저장 후 조회 일치, 타 계정 조회 404
- 시간 세트 45초 저장 후 별도 상세 조회에서 보존 확인, 범위/정수 검증
- 기존 weight/reps 세트 요청 호환, 운동 완료
- PNG 업로드 후 필터·스탬프 각각 polling COMPLETED 및 실제 결과 다운로드
- 타 계정 사진 작업 조회 404
- 아바타 목록 계약, 잘못된 필터 400
- 로그아웃 직후 access/refresh 모두 401, 로그아웃 반복 204
- OpenAPI 외부 게시 응답 200

## 운영 모드 및 추가 검증

같은 이미지의 production 컨테이너를 VM loopback의 임시 포트로 실행해 확인 후 제거했다.

- production dev-token 404, development JWT로 보호 경로 401
- production 이메일 로그인 200, 세션 JWT로 보호 경로 200
- DB 세션 만료 후 access 및 refresh 모두 401
- 독립 테스트 계정에만 fixture 아이템 저장 후 name/type/equipped/assetKey 및 equippedItems 일치 확인

개발 서버는 development로 유지한다. 실제 iOS Release 실행·Keychain·Swift 서비스 생성 검증은 iOS 소스가 이 저장소에 없어 수행하지 않았다.

## 최종 빌드 및 배포

- Docker 이미지의 `gradle --no-daemon test bootJar` 실행 성공(compileTestKotlin 및 test 포함).
- 최종 이미지 재기동 후 외부 health 200, database=ok.
- 외부 `/openapi.json` 내용과 저장소 OpenAPI JSON이 정확히 일치함을 확인.
- 인증 없는 보호 API 요청은 401.

## 로그인 잠금 및 다음 세트 보완 검증 (2026-12-06)

- Docker 이미지에서 `gradle --no-daemon test bootJar` 통과. 로그인 오류 메타데이터/Retry-After 및 기존 스냅샷 운동명 회귀 테스트 포함.
- 외부 HTTPS `tests/login_next_set_contracts.py` 통과: 로그인 401 remainingAttempts, 이름 없는 bench-press, 명시 name, blank name + exerciseName 별칭 모두 저장 후 next-set 및 set 기록에서 실제 이름 유지.
- 독립 임시 Compose Python 컨테이너에서 `tests/rate_limit_window.py` 통과: 남은 횟수 1→0, 다음 요청 429, detail.retryAfterSeconds와 Retry-After 일치, 차단 요청이 잠금을 연장하지 않음, 15분 경과 후 remainingAttempts=29 초기화. 해당 테스트 IP의 rate-limit 행만 조정하고 원래 상태를 복구함.
- 최종 배포의 OpenAPI와 저장소 JSON 일치 및 health/DB 정상.

## 운동 중 세트 변경 검증 (2026-12-07)

- Docker `gradle --no-daemon test bootJar` 통과. 추가 세트·계획 변경·조기 진행·원본 snapshot 불변·버전/완료 상태 검증 포함.
- 외부 HTTPS `tests/session_set_plan_contracts.py` 통과.
- 계획 2세트에서 3번째 세트 저장, active 복구 시 계획 자동 확장과 originalSets 보존, next-set 번호/계획 확인, 중복 기록 409.
- 세션 계획 증가/감소와 미래 운동 계획 0/증가 지원. 기록 최대 번호 미만 축소·stale version 409, 잘못된 값/버전 누락 400, 다른 사용자 404.
- 현재 운동의 남은 2세트 건너뛰기 및 다음 운동 0기록 상태의 3세트 건너뛰기 성공. active에는 실제 3세트만 유지.
- 완료 결과는 실제 3세트·볼륨 150·XP 80으로 집계됨. 완료 후 계획 변경/진행/기록은 409.
- 동일 원본 루틴으로 다시 시작하면 원래 계획 [2,3] 유지.
- 외부 게시 OpenAPI와 저장소 JSON 일치. 기동 준비 완료 후 health/DB 정상.

## 사진 처리와 운동 가이드 보완 검증 (2026-12-07)

- 배포 전 상태 확인: 기존 워커 실행 중, QUEUED/PROCESSING 누적 없음. 기존 API의 active-job 차단과 가이드 고정 404를 코드에서 확인함.
- Docker 이미지의 `gradle --no-daemon test bootJar` 통과. 기존 API/인증 회귀 테스트와 사진 연속 접수·합성 요청·가이드 일치 테스트 포함.
- 별도 생성·마이그레이션한 임시 DB에서 `tests/photo_queue_recovery.py` 통과: 병렬 claim 시 사진별 순서/다른 사진 진행, 고정 결과 파일, 중단 작업 복구, 이전 lease 실행 무시, 최대 시도 초과 FAILED, 실패 작업 뒤 다음 작업 정상 처리. 검증 DB는 종료 후 삭제.
- 격리 검증에서 발견한 기존 workout.duration=null 스탬프 오류 수정. null-safe 요약 값으로 처리함.
- 외부 HTTPS `tests/photo_guide_contracts.py` 통과: 필터 직후 스탬프 모두 202, Mirror의 파란색 픽셀이 스탬프 결과에도 유지, 결과 파일 차이와 이전 다운로드 바이트 보존, jobId 서명 변조 403 및 다른 사용자 404.
- 단일 필터+스탬프 합성 작업 완료 및 결과 다운로드 성공. 잘못된 PNG는 FAILED/IMAGE_PROCESSING_FAILED로 종료.
- 11개 등록 운동 ID 모두 guide 200·텍스트 필드 비어 있지 않음·guideAvailable=true 일치. 미등록 ID만 404/false.
- 7개 고유 시범 영상 URL 모두 HTTPS Range 요청 206/video/mp4 확인. bench 별칭 포함 8개 ID에 영상 제공, 나머지 3개 ID는 텍스트 가이드만 제공(mediaUrl=null).
- 배포 워커 두 Python 소스의 SHA-256이 로컬 코드와 일치. 외부 OpenAPI와 저장소 JSON 일치. 최종 작업 상태는 COMPLETED/FAILED로 종료됐고 QUEUED/PROCESSING 누적 없음.

## 공식 93개 ID 및 운영 HTTPS 수정 (2026-12-08)

- 사용자 제공 93개 고유 ID를 카탈로그로 저장. 별도 bench-press 호환 별칭 포함 서버 가이드는 94개.
- 이름 없는 운동 기록 표시명도 동일한 목록으로 통일. deadlift/incline/fly의 잘못된 기존 해석 수정.
- 93개 목록/필수 내용/표시명/알 수 없는 ID, 파일 없을 때 mediaUrl=null 및 전용 파일 존재 시 GYMUP URL/attribution 회귀 테스트 추가. Docker test bootJar 통과.
- 영상 게시 도구는 VM의 격리 임시 경로에서 2초 영상 거부/6초 16:9 H.264 영상 허용·원자적 게시 검증. 합성 테스트 영상은 실제 공개 경로에 게시하지 않음.
- 실제 운영 HTTPS native-gymup → 내부 8080으로 수정 후 외부 health 200, database ok 확인. 개발 주소는 그대로 유지.

- tests/exercise_catalog_contracts.py를 외부 개발 및 운영 HTTPS에서 각각 실행해 공식 93개 전부의 ID/정확한 이름/필수 가이드 내용/guideAvailable=true와 영상 미등록 null을 확인. bench-press 별칭과 미등록 404도 검증함.
- 운영 검증용 무작위 계정은 테스트 후 로그아웃하고 해당 계정의 refresh/session/account 행만 제거함.
- 최종 문서 포함 이미지 test bootJar 통과 및 운영/개발 재기동. 두 host의 OpenAPI JSON이 최종 소스와 정확히 일치하며 health/DB 정상, 운영 dev-token 404 확인.
- 최종 운영 로컬 백업 추가 생성 확인. 전용 실제 영상은 아직 미수신이며 테스트 영상은 공개하지 않음.
