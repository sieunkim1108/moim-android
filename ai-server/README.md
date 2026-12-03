# moim AI 서버 (FastAPI + LangGraph)

보고서 4.1·4.3 기준. 눈송이 대화, 일정 추출, 시간표 이미지 인식, 모임 추천 이유를 담당합니다.

| 역할 | 모델 |
|---|---|
| 대화, 일정 추출, 시간표 인식, 모임 추천 이유 | Claude Sonnet 5.5 (`claude-sonnet-5-5`) |
| 의도 분류, 단톡방 모임 의도 감지 | Claude Haiku 5.5 (`claude-haiku-5-5`) |

## 흐름 (POST /chat)
1. 앱이 메시지 + 사용자 정보(이름, 성향, 알림 설정, 오늘 날짜)를 보냄
2. Haiku가 의도 분류 (등록 / 조회 / 수정 / 삭제 / 대화)
3. 등록이면 Sonnet이 JSON 스키마(Structured Output)로 일정 후보 + 공감 문장 생성
4. **서버 코드(`app/dates.py`, `app/validate.py`)가 날짜·시간을 다시 계산**하고, 시간이 비면 되묻기
5. SSE 이벤트로 응답: `intent` → `reply` + `card`(확인 카드) 또는 `clarify` 또는 `delta`(대화 스트리밍) → `done`
6. **저장은 앱이 사용자의 [등록하기] 후에만** 합니다. 서버는 일정을 저장하지 않아요

그 밖의 API
- `POST /timetable` 에브리타임 **캡처 이미지**만 받아 수업 후보를 돌려줌 (계정·크롤링 없음)
- `POST /meetup/intent` 단톡방 메시지가 모임 얘기인지 (Haiku). 날짜·시간은 앱이 코드로 다시 계산해서
  "만나자" → 추천 시간 카드, "내일 7시 모이자" → 그 시간 확인 카드 + [이 시간으로 모임 만들기]
- `POST /meetup/explain` 알고리즘이 고른 후보에 이유 한 문장씩 (점수·순서는 안 바꿈)

모든 API는 앱의 Supabase 로그인 토큰(`Authorization: Bearer ...`)이 있어야 합니다.

## 실행
Python 3.10 이상. 아래는 Windows **Git Bash** 기준이에요 (macOS/Linux는 `.venv/Scripts/activate` 대신 `.venv/bin/activate`).

### 처음 한 번
```bash
cd ai-server
python -m venv .venv
source .venv/Scripts/activate
pip install -r requirements.txt
cp .env.example .env   # 아래 표대로 값 채우기 (.env는 깃에 안 올라감)
```

| `.env` 항목 | 넣을 값 |
|---|---|
| `ANTHROPIC_API_KEY` | 각자 발급받은 키. 학교 BAZE 키(`baze_...`) 또는 Anthropic 콘솔 키(`sk-ant-...`) |
| `ANTHROPIC_BASE_URL` | BAZE 키를 쓰면 앞의 `#`을 지워서 켬. 콘솔 키면 주석 그대로 |
| `SUPABASE_URL`, `SUPABASE_ANON_KEY` | `android/local.properties`의 supabase 값과 같게 |
| `DEV_SKIP_AUTH` | `0` (앱 로그인 토큰 확인). 앱 없이 curl로만 시험할 때만 `1` |

### 매번 서버 켜기
```bash
cd ai-server
source .venv/Scripts/activate
uvicorn app.main:app --env-file .env --host 0.0.0.0 --port 8000
```
- `Uvicorn running on http://0.0.0.0:8000`이 보이면 켜진 것. 브라우저에서 http://localhost:8000/health → `{"ok":true}`
- 끄기: `Ctrl+C`. 같은 창에서 다시 켤 때는 키보드 ↑로 uvicorn 줄을 불러오면 돼요

### 앱 연결
1. `android/local.properties`에 `ai.serverUrl=http://10.0.2.2:8000` (에뮬레이터에서 내 컴퓨터를 가리키는 주소)
2. Gradle Sync → 다시 빌드 → 앱에서 **로그인**
3. 서버 창에 `POST /chat 200`(눈송이), `POST /meetup/intent 200`(단체방)이 찍히면 연결된 것
   - 서버가 꺼져 있거나 실패하면 앱은 규칙 기반 눈송이·키워드 감지로 대신 동작해요 (서버 로그에 아무것도 안 찍힘)

## 테스트
```bash
pytest -q
```
Claude를 부르지 않는 가짜 LLM(`tests/fakes.py`)으로 날짜 계산·검증·API 흐름을 확인합니다.
`tests/test_llm_request.py`는 실제로 보내는 요청 모양(모델, 스키마, 캐시, fallback)을 가짜 HTTP로 확인합니다.

## 참고
- Sonnet 요청에는 서버 측 fallback(`fallbacks: "default"`)을 켜 두었습니다. 안전 분류기가 거절하면 같은 요청을 다른 모델로 한 번 더 시도해요. 필요 없으면 `app/llm.py`에서 빼면 됩니다.
- 시스템 프롬프트는 고정하고 `cache_control`을 붙였습니다. 오늘 날짜처럼 바뀌는 값은 user 메시지에 넣어 캐시가 깨지지 않게 했어요.
