# moim

눈송이가 관리해주는 숙명 AI 캘린더. 숙명여대 학생을 위한 Android 일정 관리 앱입니다.
(눈송이 AI 챗봇 일정 등록 · 친구 캘린더 · 단체 DM 모임 조율 · 에브리타임 시간표 등록)

| 폴더 | 내용 |
|---|---|
| `android/` | Android 앱 (Kotlin, Jetpack Compose, MVVM + Clean Architecture, Hilt) |
| `supabase/` | DB 마이그레이션(테이블·RLS·DB 함수), 학교 메일 인증 Edge Functions |
| `ai-server/` | AI 서버 (FastAPI + LangGraph, Claude Sonnet 5.5 / Haiku 5.5) |

## 필요 환경
- Android Studio (JDK 17), Android 8.0(API 26) 이상 기기 또는 에뮬레이터
- 전체 기능을 쓸 때만: Supabase 프로젝트, Python 3.10 이상, Claude API 키

## 1. 바로 실행하기 (설정 없이, 목업 모드)
`local.properties`에 아무 키도 넣지 않으면 서버 없이 예시 데이터로 모든 화면을 볼 수 있습니다.

1. Android Studio → **File > Open** → 이 저장소의 `android` 폴더 선택
2. Gradle Sync가 끝나면 ▶ Run
3. 테스트 계정으로 로그인: 학번 `1234567` / 비밀번호 `moim1234`
   - 회원가입 시 학교 메일 인증번호는 아무 메일이든 `123456`
   - 목업 모드에서는 앱을 끄면 새로 가입한 계정과 데이터가 사라집니다
4. 눈송이에게 말해 보기: `다음 주 월요일 10시에 데이터 분석 시험이야ㅠㅠ 과제도 금요일까지고`

## 2. 전체 기능으로 실행하기 (Supabase + AI 서버)

### ① Supabase
1. `supabase/migrations`의 SQL을 **파일 이름 순서대로** 실행 (대시보드 SQL Editor 또는 `supabase db push`)
2. `supabase/functions`의 Edge Function 2개 배포, Secrets에 `GMAIL_USER`, `GMAIL_APP_PASSWORD`, `EMAIL_CODE_PEPPER` 등록
3. Authentication 설정에서 **Confirm email 끄기** (학번@moim.app 가상 메일로 가입하기 때문)

자세한 내용은 [`supabase/README.md`](supabase/README.md)

### ② AI 서버
```bash
cd ai-server
python -m venv .venv
source .venv/bin/activate        # Windows Git Bash: source .venv/Scripts/activate
pip install -r requirements.txt
cp .env.example .env             # ANTHROPIC_API_KEY, SUPABASE_URL, SUPABASE_ANON_KEY 채우기
uvicorn app.main:app --env-file .env --host 0.0.0.0 --port 8000
```
http://localhost:8000/health 에서 `{"ok":true}`가 나오면 켜진 것입니다. 자세한 내용은 [`ai-server/README.md`](ai-server/README.md)

### ③ 앱 연결
`android/local.properties`에 아래 세 줄을 넣고 Gradle Sync 후 다시 실행합니다.
```
supabase.url=https://<프로젝트 ref>.supabase.co
supabase.anonKey=<anon public key>
ai.serverUrl=http://10.0.2.2:8000
```
- `10.0.2.2`는 에뮬레이터에서 내 컴퓨터를 가리키는 주소입니다. 실제 기기는 컴퓨터의 IP를 넣으세요.
- AI 서버가 꺼져 있거나 응답하지 않으면 앱 안의 규칙 기반 눈송이가 대신 대답합니다.

## 비밀값 관리
- 앱에는 Supabase **anon key만** 넣습니다. `local.properties`와 `.env`는 GitHub에 올라가지 않습니다.
- Claude API 키는 AI 서버의 `.env`에만, Supabase service_role 키와 메일 비밀번호는 Edge Function Secrets에만 둡니다.
- 알림은 기기 안에서 예약(WorkManager)하므로 `google-services.json`은 필요 없습니다.

