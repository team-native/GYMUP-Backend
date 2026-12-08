# iOS Release 연동 계약 (0.2.0)

개발 서버: `https://gymup-dev.https.gsmsv.site`
API prefix: `/api/v1` (앱 네트워크 계층이 이미 prefix를 붙이면 host만 설정)
OpenAPI: `/openapi.json`

## 이메일 인증

- POST `/api/v1/auth/register`: `{email,password}`, 201 TokenPair
- POST `/api/v1/auth/login`: `{email,password}`, 200 TokenPair
- 이메일은 trim/lowercase로 정규화한다. 비밀번호는 12~128자이며 PBKDF2 SHA-256(600,000회, 개별 salt)로 저장한다.
- TokenPair: `{userId,accessToken,refreshToken,tokenType:"Bearer",expiresAt,refreshExpiresAt}`. 시간은 UTC ISO 8601.
- access token 15분, refresh session 30일 고정 만료. POST `/api/v1/auth/refresh`에 `{refreshToken}`을 보내 새 TokenPair를 받는다.
- 갱신마다 refresh token을 교체한다. 이전 토큰 재사용 시 해당 세션 전체를 폐기하므로 앱에서 갱신을 한 번씩 직렬화하고 새 쌍을 원자적으로 저장한다.
- POST `/api/v1/auth/logout`에 `{refreshToken}`: 204. 해당 세션의 access/refresh를 즉시 무효화한다. 다른 기기 세션은 유지한다.
- 실패: 400 VALIDATION_ERROR, 401 INVALID_CREDENTIALS/INVALID_REFRESH_TOKEN/UNAUTHORIZED, 409 EMAIL_ALREADY_REGISTERED, 429 RATE_LIMITED.
- 오류 envelope: `{ "detail": { "code": "UNAUTHORIZED", "message": "Bearer token is invalid or expired" } }`.
- 인증 시도는 서버가 보는 원격 주소 기준 15분에 30회 제한한다. 프록시 배포에서는 신뢰 프록시 설정 전 주소가 공유될 수 있다.
- 이메일 소유 확인·비밀번호 재설정은 이번 API에 포함되지 않는다. 로그인은 이메일·비밀번호만 사용하며, 기존 개발 계정 데이터와 자동 연결하지 않는다.
- production에서는 `/auth/dev-token`이 404이며 세션 없는 개발 JWT도 거부한다. 검증 서버는 development로 유지한다.

## iOS 서비스 생성

1. Release의 `GYMUP_API_BASE_URL`을 위 개발 host로 설정한다. 실제 운영 배포 주소는 별도 확정한다.
2. `DebugOnboardingNetworking.swift`의 local-user 발급은 DEBUG 전용으로 유지한다. Release는 로그인/회원가입 UI에서 TokenPair를 받는다.
3. 토큰을 Keychain에 저장하고 공통 인증 provider가 `Authorization: Bearer <accessToken>`을 제공한다. 인증 실패 시 refresh 한 번 후 원래 요청을 재시도한다. refresh 실패 시 로그인 화면으로 이동한다.
4. `GYMUPApp.swift`, `MainTabView.swift` 및 같은 패턴의 서비스 생성 코드에서 Release를 이유로 nil을 넣는 분기를 제거하고 인증 provider를 주입한다. 로그아웃 상태는 로그인 화면으로 처리한다.

## 추가 계약

- GET `/api/v1/photos/jobs/{jobId}`: status PROCESSING/COMPLETED/FAILED. 완료 시 `result:{photoId,downloadUrl,expiresAt}`. 실패 시 error 코드. 처리 중 result=null. 완료/실패까지 간격을 두고 조회하고 타임아웃·백오프를 적용한다.
- GET `/api/v1/routines/{routineId}/playlist`: `{routineId,playlist,updatedAt}`. 미저장 playlist=null. 다른 계정 루틴은 404.
- POST `/api/v1/workouts/{workoutId}/sets`: 시간 운동은 `durationSeconds`(1~86400 정수). weight/reps는 생략 가능하고 0 저장. 기존 weight/reps 요청은 그대로 지원. 응답·저장된 세트에 durationSeconds 포함(기존 세트는 null).
- GET `/api/v1/avatar/items`: `{items:[{itemId,name,type,unlocked,equipped,assetKey,description}],nextCursor}`. 저장된 아이템이 없으면 빈 배열이며 예시 카탈로그를 실제 아이템처럼 제공하지 않는다. type/assetKey/description은 미등록 시 null. 필터 all/unlocked/locked/equipped와 size 1~100 지원.

이번 변경은 서버 저장소 대상이며 Swift 소스 변경은 포함하지 않는다.

## 로그인 잠금 및 운동명 보완 (2026-12-06)

- 로그인 401 INVALID_CREDENTIALS의 `detail.remainingAttempts`로 남은 시도 표시.
- 429 RATE_LIMITED의 `detail.retryAfterSeconds`와 `Retry-After`(초)는 동일하다. 이 값에서 카운트다운하고 만료 후 다시 요청한다.
- 현재 제한은 15분에 인증 요청 30회이며 회원가입/로그인/갱신이 원격 주소 기준으로 공유한다. 실패 횟수만 세는 계정 잠금 정책은 아니다. 성공도 소비하고 구간이 끝나면 초기화된다. 기존 보호 정책은 유지한다.
- 마지막 허용 실패의 remainingAttempts는 0이며 다음 요청부터 429. 차단 요청을 반복해도 잠금 만료가 연장되지 않는다.
- 다음 세트의 exerciseName은 명시적 name/exerciseName을 우선한다. 기존 이름 없는 iOS ID는 레거시 표시명 매핑을 사용한다. 새/커스텀 운동은 루틴 생성·수정 시 name 또는 exerciseName을 함께 전송한다.
- 이름을 알 수 없는 ID는 ID 자체로 표시하며 임의의 Exercise로 바꾸지 않는다. 기존 snapshot과 현재 루틴 모두 이 규칙을 사용한다.

## 운동 중 세트 추가·제거 (2026-12-07)

1. 기존 POST `/workouts/{workoutId}/sets`는 계획 초과 setIndex(1~1000)를 허용한다. 해당 세션 계획이 자동 확장되며 `plannedSets`와 새 `version`을 응답한다. 중복 번호는 409. setIndex가 건너뛰어져도 미수행 세트를 만들어내지 않는다.
2. 기존 PATCH `/workouts/{workoutId}/current-exercise`는 계획 미달·0세트에서도 진행 가능하다. `{completedExerciseId,expectedVersion?}`. 응답 skippedSets는 수행하지 않은 계획 세트 수. 마지막 운동 이후 READY_TO_COMPLETE이며 기존 complete API로 완료한다.
3. 새 PATCH `/workouts/{workoutId}/exercises/{exerciseId}/sets`: `{sets:2,expectedVersion:7}` → `{workoutId,exerciseId,plannedSets:2,recordedSets,version}`. sets 0~1000, 원본 루틴은 불변. 이미 기록된 최대 번호보다 적게 줄이면 409 SETS_ALREADY_RECORDED. 완료 세션은 409 INVALID_STATE.
4. GET active의 routineSnapshot에 바뀐 sets와 최초 originalSets가 보존된다. GET next-set은 기록 최대 번호+1, plannedSets, version을 반환한다. 세트 수 변경 자체는 운동을 자동으로 넘기지 않는다.
5. 새 수정 API에는 expectedVersion 필수. 기존 record/current-exercise도 선택적으로 지원한다. 409 WORKOUT_VERSION_CONFLICT면 active를 다시 조회해 UI를 동기화한다. 기록 삭제 없이 계획만 바꾸므로 세트·볼륨·보상은 실제 기록 기준을 유지한다.

## 사진 편집 큐와 운동 가이드 (2026-12-07)

- 기존 filters/stamps를 바로 연속 호출할 수 있다. 사진별 접수 순서로 실행되며 앞선 작업 때문에 409 PROCESSING으로 막지 않는다. 대기 중에도 접수 응답은 기존과 같이 202 PROCESSING이다.
- 스탬프는 직전에 완료된 편집 결과에 합성한다. 새 필터는 원본에서 시작하므로 기존 스탬프를 유지하며 필터만 바꾸려면 최종 요청에서 필터+스탬프를 함께 전송한다.
- POST `/photos/{photoId}/edits`: `{filter:{preset:"Mirror",adjustments:{}},stamp:{layoutId:"default",fields:["routine","xp"]}}` → `{jobId,photoId,status:"PROCESSING"}`. 한 작업에서 필터 후 스탬프 순서로 적용한다.
- 작업 조회 result.downloadUrl은 해당 작업별 고정 결과다. 나중 작업이 끝나도 이전 결과를 바꾸지 않는다. photo download-url은 최신 완료 결과를 가리킨다. 서명 URL에 포함된 jobId를 변경하지 않는다.
- 중단된 PROCESSING은 5분 후 복구 대상으로 삼고 최대 3회 시도 후 실패 종료한다. 잠금 중인 정상 처리 작업은 복구 대상에서 제외한다. 실패는 FAILED/error로 표시하며 polling을 종료한다.
- 가이드 지원 ID: bench-press, bench, squat, deadlift, leg-press, leg-curl, plank, pushdown, fly, incline, shoulder.
- guideAvailable은 가이드 존재 여부이며 영상 존재 여부가 아니다. mediaUrl=null이면 keyPoints/commonMistakes/targetMuscles 텍스트를 표시한다. 실제 공개 영상은 MIT OpenCourseWare의 출처/attribution을 함께 제공한다. 미등록 커스텀 운동은 404 및 guideAvailable=false.

## 운영 주소와 전체 운동 가이드 (2026-12-08)

Release host는 `https://native-gymup.https.gsmsv.site`, API prefix는 `/api/v1`이다. 개발 host는 변경하지 않는다. 운영은 독립 DB/사진/인증 비밀값을 사용하므로 개발 계정·기록·JWT를 옮겨 사용하지 않는다. 운영 회원가입/로그인을 새로 진행한다.
운영 가이드는 앱 공식 93개 ID 전부를 지원하고 bench-press 과거 별칭도 유지한다. 영상 미등록 시 mediaUrl=null, 텍스트 필드는 항상 제공. 전용 영상 게시 시 mediaAttribution=GYMUP으로 변경된다. 정확한 ID와 이름은 spec/exercise-catalog.json 참고.
