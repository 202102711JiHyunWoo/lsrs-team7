# Sprint 2 파일 적용과 Git 커밋

GitHub에는 이 작업의 수정/커밋/푸시를 하지 않았습니다. 기준 main은 0538e5b입니다.

1. 실행 중인 서버를 Ctrl+C로 종료합니다.
2. 기존 저장소에서 `git status`를 확인하고 본인/팀원의 미커밋 작업을 먼저 보관합니다. 최신 main을 가져올 때는 `git pull --ff-only`를 사용합니다. 제공 파일의 기준 커밋 이후 main이 바뀌었다면 덮어쓰기 전에 차이를 검토하세요.
3. 압축 안의 **lsrs-sprint1 폴더 내용**을 기존 저장소의 **lsrs-sprint1 폴더**에 복사합니다. 기존 `.git`, `data`, `data/jwt.key`를 삭제하거나 새 폴더로 교체하지 마세요. 압축에는 개인 DB와 키가 없습니다.
4. Java 21이 설치된 VSCode PowerShell에서 프로젝트 폴더로 이동해 아래를 실행합니다.

```powershell
cd "C:\Users\jhw12\Desktop\cnu_32\lsrs-team7\lsrs-sprint1"
.\gradlew.bat clean test performanceTest bootJar
if ($LASTEXITCODE -ne 0) { throw "빌드/테스트가 실패했습니다. 오류를 확인하세요." }
.\start-demo.bat
```

기존 파일명 호환을 위해 Sprint 2도 lsrs-sprint1 폴더와 lsrs-sprint1.jar를 사용합니다. bootJar가 dist까지 갱신합니다.

5. 시연하고 서버를 종료한 후 저장소 최상위에서 변경을 확인합니다.

```powershell
cd "C:\Users\jhw12\Desktop\cnu_32\lsrs-team7"
git status
git --no-pager diff --stat
git add -- lsrs-sprint1/src lsrs-sprint1/build.gradle lsrs-sprint1/package.json lsrs-sprint1/README.md lsrs-sprint1/docs lsrs-sprint1/scripts lsrs-sprint1/.gitignore lsrs-sprint1/gradlew lsrs-sprint1/start-local.sh lsrs-sprint1/start-demo.sh
git diff --cached --stat
git commit -m "feat: complete Sprint 2 policies, lifecycle and reservation extension"
git push origin main
```

보고서를 함께 올리려면 검토 후 `git add -- lsrs-sprint1/reports`를 추가하세요. dist 실행 파일, build, 개인 data, 개발 캐시는 .gitignore 대상입니다.
AI 지원 구현·검증 범위는 docs/SPRINT2_WORK_LOG.md에 적었습니다. 실제 조원별 기여 내용은 수행한 수정·리뷰·시연에 맞춰 본인들이 기록하세요.

## 덮어쓰기 없이 새 폴더에서 먼저 확인

압축을 새 폴더에 풀고 그 안의 lsrs-sprint1/start-demo.bat를 실행할 수 있습니다. 이 경우 별도 새 데모 DB가 생성되며 기존 프로젝트의 데이터에는 영향이 없습니다.
