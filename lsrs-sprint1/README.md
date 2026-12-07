# LSRS · 7조 Sprint 2

도서관 좌석 예약 시스템. GitHub `main` 커밋 `0538e5b94daa249e37b427abbe5d5b1d056dbca0`를 기준으로 Sprint 2의 8개 US / 36 SP를 구현했습니다.
Sprint 1의 가입·인증·예약·QR 체크인·퇴실과 팀원의 예약 취소 수정도 포함합니다.

## 실행 (Java 21 필요)

압축을 풀고 **이 README와 start-local.bat가 있는 lsrs-sprint1 폴더**를 VSCode에서 엽니다.

Windows PowerShell:

```powershell
.\start-local.bat
```

macOS / Linux:

```sh
bash ./start-local.sh
```

브라우저: http://localhost:8080

- `start-local`: 실제 현재 시각, 기존 회원·예약을 보존하는 파일 DB. 처음에는 회원가입 후 http://localhost:8080/dev/mailbox 에서 이메일 인증.
- 관리자 가입 이메일: 기본 `admin@example.test`, `jihyunwoo@example.test`. 가입할 때 지정한 비밀번호로 로그인합니다.
- `start-demo`: 고정된 시연 시각(기본 2026-11-14 10:00 KST), 별도 데모 DB, 체험 계정. 관리자 화면에서 시연 시각을 앞으로 이동할 수 있습니다.
- 데모 관리자 `admin@example.test` / `Demo1234!`, 학생 `student@example.test` / `Demo1234!`.
- `dist/lsrs-sprint1.jar`는 **Sprint 2 실행 파일**입니다. 기존 실행 스크립트와 호환되도록 파일명과 프로젝트 폴더명은 유지했습니다.
- 실행 중인 서버는 터미널에서 Ctrl+C로 종료합니다. 동일 포트에 두 개를 실행하지 마세요.

## 구현 범위

| US | 기능 |
|---|---|
| 05 | 실제 MVC·인증·DB를 포함한 좌석 조회 100건 성능 검증, 변경 후 상태 정확성 검사 |
| 08 | 내 활성 예약과 지난 이용·취소·노쇼 이력, 타인 예약 접근 차단 |
| 09 | 이용 중 예약의 30분 단위 연장, 현재 정책·시간·다음 예약·예약 제한 검사 |
| 11 | 종료 시각에 도달한 이용 자동 완료, 후속 예약 보존 |
| 13 | 스케줄러 기반 노쇼 자동 취소, 1회만 확정되는 감사 이력 |
| 14 | 누적 노쇼에 따른 예약·연장 제한, 정확한 제한 종료 시점부터 재예약 허용 |
| 15 | 평상시·시험기간 최대 이용 시간과 적용 모드 저장 |
| 16 | 유예시간·노쇼 기준·제재 기간 저장 및 실제 업무 처리 반영 |

## 소스 수정 후 빌드·테스트

```powershell
.\gradlew.bat clean test performanceTest bootJar
if ($LASTEXITCODE -ne 0) { throw "빌드 또는 테스트 실패" }
.\start-local.bat
```

macOS/Linux는 `bash ./gradlew clean test performanceTest bootJar`.
`bootJar`가 성공하면 `dist/lsrs-sprint1.jar`도 자동 갱신하므로 수동 Copy-Item이 필요 없습니다.
Gradle 8.14.3과 의존성 최초 다운로드에는 인터넷이 필요합니다. 실행 파일만 실행할 때는 Gradle/Node.js가 필요 없습니다.

테스트 보고서: `build/reports/tests/test/index.html`, 성능 보고서: `build/reports/tests/performanceTest/index.html`.
US-05는 다른 학생의 조회에서 예약됨 → 사용 중 → 예약 가능 → 재예약 상태와 예약 가능 여부를 검증합니다.
측정 CSV에는 요청별 예상·실제 상태, 응답 시간, 통과 여부와 실패 사유가 기록됩니다. 요약에는 실행 시각, 기준 커밋, 측정 건수와 실패 단계가 포함됩니다.
새 실행을 시작하면 이전 통과 결과를 무효화하며, 준비·상태 검사·응답 시간 검사 실패도 실패 보고서로 남깁니다. `PASSED`이고 측정 100건이 완료된 결과만 통과로 판단합니다.
검증 때 저장한 결과는 `reports/sprint2-*` 및 `reports/sprint2-tests/`를 확인하세요.
기존 `docs/SPRINT1_*`, 과거 보고서는 Sprint 1 기록입니다. Sprint 2 결과는 `docs/SPRINT2_TEST_REPORT.md`를 기준으로 봅니다.

## 브라우저 자동 테스트 (선택, 개발자용)

Node.js 22 이상에서:

```sh
npm ci
npx playwright install chromium
npm run test:e2e
npm run test:e2e:sprint2
npm run test:performance-report
```

기존 개인 DB를 열거나 삭제하지 않고 임시 DB로 실행합니다. 이미 설치한 Chrome을 쓰려면 환경변수 `LSRS_BROWSER_EXECUTABLE`에 실행 파일 경로를 지정할 수 있습니다.

## 기존 데이터 보존과 Git 반영

`V1`, `V2` SQL은 변경하지 않았습니다. 실행 시 Flyway가 `V3__sprint2_no_show_events.sql`을 추가 적용합니다.
**data 폴더와 jwt.key를 삭제하지 마세요.** 기존 계정·예약·QR 키를 계속 사용합니다. 중요한 기존 DB는 서버 종료 후 data 폴더를 먼저 복사해 두면 됩니다.
전달 파일 적용과 커밋 순서는 [SPRINT2_APPLY_GUIDE.md](docs/SPRINT2_APPLY_GUIDE.md), 시연 순서는 [SPRINT2_DEMO_GUIDE.md](docs/SPRINT2_DEMO_GUIDE.md), 정책 결정과 AC 대응은 [SPRINT2_IMPLEMENTATION.md](docs/SPRINT2_IMPLEMENTATION.md)를 참고하세요.
