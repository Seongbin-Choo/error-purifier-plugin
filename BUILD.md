# 소스 빌드와 ZIP 설치

일반 설치는 [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/33969-ai-error-log-purifier)를 이용하세요. 소스에서 빌드할 때는 JDK 25가 필요합니다.

```bash
./gradlew test buildPlugin
```

생성된 `build/distributions/*.zip`을 압축 해제하지 않고 IntelliJ의 `Settings → Plugins → 톱니바퀴 → Install Plugin from Disk...`에서 선택하세요. 안내에 따라 IDE를 재시작하고 [백엔드와 API 키를 설정](README.md#설치)하세요.

## 호환성 검사

GitHub Actions에서 푸시와 PR마다 다음 명령으로 테스트, 프로젝트 설정과 패키지 구조, IDE 호환성, ZIP 빌드를 확인합니다.

```bash
./gradlew test verifyPluginProjectConfiguration verifyPluginStructure verifyPlugin buildPlugin
```

IntelliJ Platform 2026.2.1의 검색 옵션 생성기가 일부 비영어 로케일에서 `Locale must be default`로 종료될 수 있습니다. 이 경우 로컬에서만 위 명령 끝에 `-x buildSearchableOptions`를 추가하세요.

## 배포 자료

- [배포 버전별 ZIP](https://github.com/Seongbin-Choo/error-purifier-plugin/releases)
- [Marketplace 소개 및 미디어](MARKETPLACE_LISTING.md)
- [심사 가이드](MARKETPLACE_REVIEW.md)
- [개인정보 처리방침](PRIVACY.md)
