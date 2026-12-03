# Sprint 2 구현과 정책 결정

기준: main `0538e5b94daa249e37b427abbe5d5b1d056dbca0`, Product_Backlog_Final.pdf v1.0 (2026-10-22), System_Architecture_Final.pdf v1.0 (2026-11-05).
원문은 docs/references에 보존합니다. US06 설명이 US04와 중복된 원문 문제 등은 새 요구사항으로 확대하지 않았습니다.

## AC 대응

| US | AC에 대한 구현 | 주요 파일 / 검증 |
|---|---|---|
| 05 | 캐시 없이 일괄 조회와 기존 시간대 인덱스 사용. 좌석마다 별도 조회하지 않는 EntityGraph. 100건 각각 500ms, 중간 체크인·취소·퇴실 이후 최신 상태 확인 | SeatQueryService, SeatPerformanceTest, reports/sprint2-performance.csv |
| 08 | 활성 예약의 좌석·시간·상태, 완료/취소/자동취소 이력, 내역 없음 안내. API에서 소유권 확인 | ReservationService.mine/detail, app.js renderMine, Sprint2IntegrationTest |
| 09 | CHECKED_IN인 본인 예약만 연장. 제한 중/만료/비활성 거부. 30분 배수, 현재 정책 최대 시간, 자정과 충돌 확인. 실패하면 기존 종료 시각 유지 | ReservationService.extend, TimeRules, ReservationRepository, Sprint2ConcurrencyTest |
| 11 | CHECKED_IN이고 현재 >= endAt이면 COMPLETED. completedAt은 원래 endAt. 후속 예약과 노쇼 횟수 보존, 재실행 무효 | ReservationLifecycleWorker, Sprint2SchedulerTest |
| 13 | RESERVED이고 현재 > 입실 기한, 또는 종료 시각에 도달하면 AUTO_CANCELLED. 사용자→좌석→예약 잠금, 한 예약당 UNIQUE 감사 이력 | ReservationLifecycleWorker, NoShowEvent, V3, 경계·동시성·실제 스케줄 테스트 |
| 14 | 노쇼 확정 1회당 횟수 +1. 기준 이상이면 확정 시각+제한 일수. 제한 중 예약·연장 차단, 사유/종료 시점 노출. 종료 시각 도달 시 자동 허용 | AppUser.recordNoShow/isRestricted, ReservationService, app.js restriction notice |
| 15 | 모드와 평상시·시험기간 최대 시간을 숫자로 수정. 새 불변 정책 버전 생성, DB 재시작 후 보존. 오래된 versionNo 거부 | PolicyService.update, AdminPolicyController, 정책 편집 화면 |
| 16 | 유예·제재 기준·기간 검증 및 저장. 권한 검사. 기존 예약의 기한은 보존하고 노쇼 확정 당시 정책으로 제재 | PolicyVersion, PolicyService, ReservationLifecycleWorker, CheckInService |

## 시간과 정책

- 한국 시각에서 시작/종료는 30분 경계, 종료 > 시작, 시작 날짜의 24:00까지. 예약 시간 구간은 [시작, 종료)입니다.
- 체크인: 시작 <= 현재 <= 체크인 기한, 현재 < 종료. 노쇼: 현재 > 체크인 기한. 둘의 경계를 같게 잡아 기한 정각 체크인을 허용합니다.
- 유예시간이 예약 길이보다 길더라도 종료 시각 이후에는 입실할 수 없으므로 종료 시각에 미입실 예약을 노쇼로 처리합니다.
- 새 예약과 연장은 **현재 정책**의 최대 시간을 적용합니다. 기존 예약의 checkInDeadlineAt 및 생성 정책 참조는 변경하지 않습니다.
- 노쇼 사건의 policy_version_id는 **확정 당시 정책**입니다. 예약에 연결된 policy_version_id와 다를 수 있습니다.
- 누적 횟수는 기간 종료 시 0으로 초기화하지 않습니다. 제한이 끝나도 횟수는 보존되며 새 노쇼가 기준 이상이면 다시 제재합니다. 이는 최종 설계서 D-01의 재제재 제안과 일치합니다.
- 제한 종료는 now >= restrictedUntil부터입니다. 별도 해제 작업이나 필드 삭제 없이 시간 비교로 즉시 허용합니다.
- 이미 진행 중인 이용을 제재로 강제 퇴실시키지는 않지만, 제한 중 새 예약·연장은 거부합니다.

## 정책 입력 범위

최대 이용 시간: 30~1440분, 30분 배수. 유예시간: 1~1440분, 정수 1분 단위. 노쇼 기준: 1~100회. 제한 기간: 1~365일.
예약 단위 30분은 고정이며 관리자 편집 대상이 아닙니다. 숫자 소수 입력은 서버 JSON 역직렬화에서 거부합니다.
전체 정책 편집에는 다섯 숫자가 모두 필요합니다. 기존 Sprint 1의 `{mode, versionNo}` 전환 API는 호환 목적으로 유지하며 기존 숫자를 그대로 복사합니다. 일부 숫자만 보낸 요청은 거부합니다.

## 트랜잭션 / 동시성

- 생성·체크인·퇴실·취소·연장·자동처리는 공통적으로 사용자→좌석→예약 순서로 잠급니다.
- 스케줄러의 대상 ID 조회는 후보 탐색일 뿐입니다. Worker의 별도 트랜잭션에서 잠금을 얻은 다음 최신 상태와 시각을 다시 판정합니다.
- 상태 변경, NoShowEvent INSERT, 누적 횟수 및 restrictedUntil 갱신은 하나의 트랜잭션입니다. 이력의 reservation_id UNIQUE가 추가 방어선입니다.
- 스케줄러는 기본 1초 간격, 최초 3초 후 실행. 한 번에 200건씩 처리하며 개별 예약 오류는 로그를 남기고 다음 주기에 재시도합니다. 대량 적체 시 여러 주기가 걸릴 수 있습니다.
- 정책 갱신은 변하지 않는 최초 정책 행을 잠근 뒤 최신 버전을 조회합니다. 서로 다른 관리자도 같은 versionNo를 중복 저장할 수 없습니다.
- scheduler는 local/demo에서 실행되고 회귀 테스트에서는 기본 비활성화합니다. 실제 스케줄 실행 테스트만 별도 DB에서 활성화합니다.

## 주요 API

기존 API를 유지합니다.

- PATCH /api/reservations/{id}/extension : {additionalMinutes:30}
- PUT /api/admin/policies : {mode, versionNo, normalMaxMinutes, examMaxMinutes, graceMinutes, noShowThreshold, restrictionDays}
- GET /api/me : noShowCount, restrictedUntil 포함
- GET /api/me/reservations : 모든 본인 이력. 화면은 활성 예약과 과거 이력으로 구분
- POST /api/admin/demo/clock : {additionalMinutes:16}. demo 프로파일+app.demo=true에서만 생성되는 관리자 전용 엔드포인트. local에서는 경로가 없습니다.

## 데모 시각 이동

기본 시각은 기존과 같은 2026-11-14 10:00 KST입니다. DemoClock은 자동으로 흐르지 않고 관리자가 앞으로 이동할 때만 바뀝니다. 이동 즉시 만료 예약 처리를 한 차례 수행합니다.
관리자 창은 시간 이동 후 데모 계정으로 JWT를 재발급합니다. 다른 학생 창에서 1시간 이상 이동으로 토큰이 만료되면 다시 로그인하세요. 다른 창의 화면 시각은 다음 조회 때 갱신됩니다.
데모 시각은 서버 재시작 시 설정된 고정 시각으로 돌아가며, 데모 DB의 예약 이력은 유지됩니다.
이 기능과 기본 데모 계정은 시연 전용입니다. start-local은 실제 시각을 사용하며 시각 변경 API가 없습니다.

## 데이터 마이그레이션

V1/V2 원문과 체크섬 유지. V3는 NoShowEvent 테이블과 만료 후보 검색 인덱스만 추가합니다. 데이터 초기화 없이 기존 회원·예약을 유지합니다.
기존 Sprint 1 DB에 남은 기한 초과 RESERVED 예약은 업그레이드 후 스케줄러의 처리 대상이 됩니다. 이는 구현된 노쇼 정책의 정상 적용입니다.
