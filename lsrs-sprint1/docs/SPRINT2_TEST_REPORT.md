# Sprint 2 최종 검증 결과

검증일: 2026-12-02 (KST). 기준 main: `0538e5b94daa249e37b427abbe5d5b1d056dbca0`.
환경: Linux x86_64, Eclipse Temurin JDK 21.0.13.1, Gradle 8.14.3, 프로젝트 기존 Spring Boot 4.1.2, Chrome Headless Shell 141 + Playwright 1.62.1.
Windows/macOS 네이티브 실행을 이 환경에서 직접 수행하지는 않았습니다. Windows BAT와 macOS/Linux SH 실행 파일을 포함하고, Linux에서 Java JAR 및 SH 실행을 검증합니다.

## 빌드와 자동 테스트

`gradlew clean test performanceTest bootJar` — BUILD SUCCESSFUL.

| 검증 | 결과 |
|---|---|
| JUnit 회귀·기능·동시성·스케줄러 | 132건 통과 / 실패0 / 오류0 / 스킵0 |
| 별도 성능 테스트 | 1건 통과 (내부 100회 측정) |
| 기존 Sprint 1 브라우저 회귀 | 12개 시나리오 통과 |
| Sprint 2 실제 브라우저 | 11개 시나리오 통과 / 페이지 JavaScript 오류0 |
| 실제 파일 DB 마이그레이션·재시작 | 6개 검증 통과 |
| V1/V2 보존 | 원본 main의 파일 바이트와 완전 일치 |
| 배포 JAR | build/libs와 dist의 SHA-256 일치 |
| JaCoCo 회귀 테스트 라인 커버리지 | 84.2% (527/626) |

자동 테스트 133건에는 기존 회귀 90건, Sprint 2 기능·동시성·실제 스케줄러 42건, 성능 테스트1건이 포함됩니다.
반복 동시성 검사는 실행 횟수를 포함한 JUnit 실제 집계입니다. 브라우저/마이그레이션 검사는 JUnit 수에 더하지 않습니다.

## 성능 (US05)

1. 실제 MockMvc 보안 필터/JWT/JPA/H2 메모리 DB: 48석, 사용자48명, 예약336건, 예열20회 후100회.
   - 측정 환경·p50·p95·최댓값: `reports/sprint2-performance-environment.txt`.
   - 100회 각각 <=500ms. 중간 체크인·취소·퇴실 후 최신 가용 상태 검증.
2. 실제 실행 JAR, 파일 H2, 루프백 HTTP: 48석 데모 데이터, 예열10회 후100회.
   - p50 **5.613ms**, p95 **7.103ms**, 최댓값 **8.791ms**.
   - 100회 각각 <=500ms. 중간 취소·재예약 후 AVAILABLE/MINE 상태 변경 검증.

결과는 지정한 단일 머신·순차 요청 환경의 측정입니다. 인터넷 지연이나 운영 규모의 동시 부하를 보장하는 값으로 해석하지 않습니다.

## 주요 경계 / 실패 검증

- 기한 정각에는 체크인 허용, 1나노초 초과에는 노쇼 확정. 중복 작업10개가 실행돼도 사건/횟수는1회.
- 체크인과 노쇼 동시 요청, 연장과 다음 예약 동시 요청, 만료와 연장 동시 요청에서 충돌 없는 최종 상태.
- 노쇼3회 누적, 제한 종료 직전 거부/정각 허용, 재노쇼 재제재. 수동 취소/퇴실에는 노쇼 증가 없음.
- 연장 성공/다음 예약 충돌/본인의 다른 예약 충돌/최대 시간/타인/취소/미입실/만료/제재/자정 경계.
- 정책의 비정상 시간 단위/부분 누락/0/소수/학생·비로그인/오래된 버전 거부. 동시 관리자 저장 시1건만 반영.
- Scheduled 작업 자체를 켠 별도 DB 테스트에서 수동 호출 없이 AUTO_CANCELLED 및 COMPLETED 전환 확인.
- 실제 브라우저 QR 이미지 판독, 카메라 거부·재시도, 취소 후 재예약, 정책 저장, 노쇼/제재/3일 후 해제, 390px 화면 확인.

## 기존 DB 업그레이드와 재시작

실제 V1/V2 Flyway 파일 DB에 기존 회원/비밀번호 해시/좌석QR/예약/누적횟수를 넣고 신규 JAR를 실행했습니다.
V3가 자동 적용되었고 기존 ID/상태/로그인/QR이 유지되었습니다. 전체 정책 수정 후 서버를 종료·재시작하여 값 보존을 확인했습니다.
기존 예약의 policyVersion=1과 체크인 기한은 보존되고, 현재 정책만 version=2로 유지되었습니다.
local 프로파일에서는 관리자 인증을 해도 데모 시각 변경 주소가404임을 확인했습니다.

재현: JDK21과 Python3에서 `python scripts/verify-upgrade.py` (임시 데이터만 사용).
보고서: `reports/sprint2-upgrade.json`, 원시 로그는 같은 폴더의 `sprint2-upgrade-*`.

## 결과 파일

- `reports/sprint2-tests/test/index.html`, `reports/sprint2-tests/performanceTest/index.html`
- `reports/sprint2-junit/` : JUnit XML
- `reports/coverage/index.html` : 최신 JaCoCo 보고서
- `reports/sprint2-e2e.json`, `reports/e2e-results.json` : 브라우저 검사 목록
- `reports/sprint2-screenshots/` : 정책·연장·노쇼·모바일 실화면
- `reports/sprint2-validation.json` : 기준 커밋/검사 집계/SQL·JAR 해시

## 압축 전달본 단독 실행

압축을 한글과 공백이 포함된 별도 임시 경로에 풀고, 개발 프로젝트 밖의 작업 디렉터리에서 실제 start-demo.sh/start-local.sh를 실행했습니다. 별도 Gradle 빌드나 Node 설치 없이 포함된 dist JAR만 사용했습니다.
ZIP CRC·캐시/개인데이터 제외·JAR 해시·데모 로그인/좌석48석·local 실제시각/빈DB·가입/메일함/인증/로그인·정책수정·재시작보존 등 8개 점검이 통과했습니다.
기록: `reports/sprint2-package-smoke.json`. 최종 ZIP에서도 동일한 JAR 해시를 확인합니다.
