# AI Error Log Purifier

IntelliJ IDEA 콘솔에서 오류 로그를 선택하고 AI로 원인을 분석하세요.
플러그인이 반복되는 로그를 줄여 보내고, 분석 결과와 실제로 보낸 로그를 함께 보여 줍니다.

[JetBrains Marketplace](https://plugins.jetbrains.com/plugin/33969-ai-error-log-purifier) · [백엔드 실행 방법](https://github.com/Seongbin-Choo/errorPurifier#self-hosted-quick-start) · [개인정보 처리방침](PRIVACY.md)

## 설치

**백엔드는 직접 실행해야 합니다.** IntelliJ IDEA 2026.2 이상과 OpenAI, Google Gemini, Anthropic 중 한 곳의 API 키가 필요합니다. AI 사용료는 선택한 제공자의 요금제에 따라 부과됩니다.

1. `Settings → Plugins → Marketplace`에서 **AI Error Log Purifier**를 검색해 설치하세요.
2. [Docker Compose로 백엔드와 DB를 실행](https://github.com/Seongbin-Choo/errorPurifier#self-hosted-quick-start)하세요.
3. `Settings → Tools → AI Error Purifier`에서 백엔드 주소(기본값 `http://localhost:8080`), AI 제공자, 모델, API 키를 설정하고 데이터 전송 안내를 확인하세요.

## 사용법

Run/Debug 콘솔에서 오류가 난 부분을 선택하고 우클릭한 뒤 **에러 로그 AI 분석 (비용 최적화)**을 누르세요.
영문 메뉴는 **Analyze Error Log with AI (Cost Optimized)**입니다.

선택 영역이 없으면 콘솔 전체를 사용합니다. 최대 100만 자까지 분석할 수 있습니다.

> **1.0.2 사용 시 주의** 이 버전은 마스킹 전 로그를 백엔드에 보냅니다. 공백만 선택하면 전체 로그가 전송될 수 있으니 선택 범위를 확인하세요. [1.0.2 개인정보 처리방침](https://github.com/Seongbin-Choo/error-purifier-plugin/blob/v1.0.2/PRIVACY.md)

- **AI 답변**에서 오류 원인과 해결 방법을 읽습니다.
- **정제 로그**에서 AI에 전달한 내용을 확인합니다.
- **내 사용량**에서 토큰 수와 응답 시간을 확인합니다.

## 로그 전송과 API 키

플러그인은 사용자가 지정한 백엔드로 콘솔 로그와 프로젝트 정보를 보냅니다. 백엔드가 로그를 최대 12,000자로 추리면 IntelliJ에서 선택한 AI 제공자에게 프롬프트를 직접 보냅니다.
API 키는 IntelliJ PasswordSafe에 보관하며 백엔드에는 보내지 않습니다.

마스킹으로 모든 민감정보를 가릴 수는 없습니다. 외부에 공유할 수 없는 내용은 미리 제거하세요.
전송 동의는 플러그인 설정에서 철회할 수 있습니다.

### 1.0.3에서 달라지는 점

IDE에서 먼저 민감정보를 가리고 공백만 선택한 경우 전송을 멈춥니다. 업데이트 후에는 데이터 전송에 다시 동의해야 합니다.
설정의 **백엔드 연결 테스트**로 로그를 보내지 않고 서버와 DB 상태를 확인할 수 있습니다.

OpenAI에서 `gpt-5-mini`를 사용했다면 [지원 종료 안내](https://developers.openai.com/api/docs/deprecations)와 [요금](https://developers.openai.com/api/docs/pricing)을 확인하고 설정에서 다른 모델을 선택하세요. 1.0.3의 신규 설치 기본값은 `gpt-6.1-terra`입니다.

[소스 빌드와 ZIP 설치](BUILD.md) · [MIT 라이선스](LICENSE)
