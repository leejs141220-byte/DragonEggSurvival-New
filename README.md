# DragonEggSurvival

이 저장소는 DragonEggSurvival Paper 플러그인의 시작 프로젝트입니다.

## 현재 상태

**중요:** 이 파일은 아직 완성된 플러그인이 아닙니다. 현재는 GitHub Actions에서 Java/Gradle/Paper API 빌드 환경을 확인하기 위한 기본 골격입니다. 드래곤 알 소유권, 사망/드롭, 포털 제한, 네더 시드 검증, 발자국, 100일 경기 등의 실제 규칙은 아직 구현되지 않았습니다.

## 빌드

1. 이 폴더의 파일을 GitHub 저장소에 업로드합니다.
2. 저장소의 **Actions** 탭을 엽니다.
3. **Build DragonEggSurvival** 워크플로를 선택합니다.
4. **Run workflow**를 누릅니다.
5. 빌드가 성공하면 실행 결과의 **Artifacts**에서 `DragonEggSurvival-JAR`를 내려받습니다.

## Dawn 서버 설치

완성된 플러그인 JAR이 준비된 뒤에만 Dawn 서버의 `plugins` 폴더에 넣고 서버를 재시작하세요. 현재 기본 골격 JAR은 게임 규칙을 제공하지 않으므로 실제 경기 서버에 설치하지 마세요.

## 요구 환경

- Minecraft Java / Paper 26.3
- Java 25
- Gradle 9.1.0
