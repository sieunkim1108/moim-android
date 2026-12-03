"""
Claude 호출을 한곳에 모은다.
- Sonnet 5.5: 일정 추출, 대화, 시간표 인식, 모임 추천 이유
- Haiku 5.5: 의도 분류, 단톡방 모임 의도 감지 (가볍고 빠른 일)
- Structured Outputs(Pydantic)로 JSON 모양을 보장하고, 시스템 프롬프트는 캐시한다.
- Sonnet 요청에는 서버 측 fallback을 켠다: 안전 분류기가 거절하면 같은 요청을 다른 모델로 다시 시도.
테스트에서는 이 클래스 대신 FakeLLM을 넣는다 (tests/fakes.py).
"""
import json
import os
from collections.abc import AsyncIterator
from datetime import date
from typing import Protocol, TypeVar

import anthropic
from pydantic import BaseModel

from . import prompts
from .config import MODEL_LIGHT, MODEL_MAIN
from .schemas import (
    ChatTurn,
    EditPlan,
    Extraction,
    FreeTimeQuery,
    RemindPlan,
    StudyPlanQuery,
    Intent,
    IntentResult,
    MeetupExplainRequest,
    MeetupExplanation,
    MeetupIntent,
    MySchedule,
    TimetableResult,
    UserContext,
)

T = TypeVar("T", bound=BaseModel)

FALLBACK_BETA = "server-side-fallback-2026-07-01"
WEEKDAY_KO = "월화수목금토일"
# 학교 게이트웨이(BAZE 등, ANTHROPIC_BASE_URL 설정)를 쓸 때는 Anthropic 전용 베타 기능인 server-side fallback을 끈다
_FALLBACK = {} if os.getenv("ANTHROPIC_BASE_URL") else {"betas": [FALLBACK_BETA], "fallbacks": "default"}


class LLMRefused(Exception):
    """모델이 안전 문제로 답하지 않았을 때"""


class LLM(Protocol):
    async def classify_intent(self, message: str, history: list[ChatTurn]) -> Intent: ...
    async def extract(
        self, message: str, user: UserContext, history: list[ChatTurn], schedules: list[MySchedule] | None = None
    ) -> Extraction: ...
    def stream_chat(
        self, message: str, user: UserContext, history: list[ChatTurn], schedules: list[MySchedule] | None = None
    ) -> AsyncIterator[str]: ...
    async def plan_edit(
        self, message: str, user: UserContext, history: list[ChatTurn], schedules: list[MySchedule], delete: bool
    ) -> EditPlan: ...
    async def plan_remind(
        self, message: str, user: UserContext, history: list[ChatTurn], schedules: list[MySchedule]
    ) -> RemindPlan: ...
    async def parse_free_time(self, message: str, user: UserContext, history: list[ChatTurn]) -> FreeTimeQuery: ...
    async def plan_study(
        self, message: str, user: UserContext, history: list[ChatTurn], schedules: list[MySchedule]
    ) -> StudyPlanQuery: ...
    async def read_timetable(self, image_base64: str, media_type: str) -> TimetableResult: ...
    async def meetup_intent(self, message: str, today: date) -> MeetupIntent: ...
    async def explain_meetup(self, req: MeetupExplainRequest) -> MeetupExplanation: ...


def _system(text: str) -> list[dict]:
    # 고정된 시스템 프롬프트에 캐시 지점을 둔다
    return [{"type": "text", "text": text, "cache_control": {"type": "ephemeral"}}]


def _context_line(user: UserContext) -> str:
    """매번 바뀌는 정보는 user 메시지 앞에 붙인다 (캐시를 깨지 않게)"""
    p = user.notification_prefs
    return (
        f"[오늘] {user.today.isoformat()} ({WEEKDAY_KO[user.today.weekday()]}요일), 시간대 Asia/Seoul\n"
        f"[사용자] 이름 {user.name}, 일정 성향 {user.planning_type}, "
        f"알림: 시험 {p.exam_days_before}일 전 / 과제 {p.assignment_days_before}일 전 / 약속 {p.appointment_days_before}일 전"
    )


def _schedule_lines(schedules: list[MySchedule]) -> str:
    """조회 질문용 [내 일정] 블록. 매번 바뀌므로 user 메시지에 넣는다"""
    if not schedules:
        return "[내 일정] 오늘부터 2주 동안 없음"
    lines = []
    for s in sorted(schedules, key=lambda x: (x.date, x.start_time or "")):
        when = "종일" if s.all_day or not s.start_time else s.start_time + (f"~{s.end_time}" if s.end_time else "")
        extra = " (마감)" if s.is_deadline else ""
        place = f" @{s.location}" if s.location else ""
        lines.append(f"- {s.date.isoformat()}({WEEKDAY_KO[s.date.weekday()]}) {when} {s.title} [{s.type}]{extra}{place}")
    return "[내 일정] 오늘부터 2주\n" + "\n".join(lines)


def schedule_line(s: MySchedule) -> str:
    """일정 한 줄. 예: 12/7(월) 10:00 데이터분석 시험"""
    when = "종일" if s.all_day or not s.start_time else s.start_time
    return f"{s.date.month}/{s.date.day}({WEEKDAY_KO[s.date.weekday()]}) {when} {s.title}"


def _numbered_lines(schedules: list[MySchedule]) -> str:
    """수정·삭제용 [내 일정]. 긴 id 대신 1부터 시작하는 번호를 준다 (모델이 id를 잘못 옮겨 적지 않게)"""
    lines = []
    for i, s in enumerate(schedules, 1):
        end = f"~{s.end_time}" if s.end_time else ""
        place = f" @{s.location}" if s.location else ""
        lines.append(f"{i}. {s.date.isoformat()} {schedule_line(s)} (끝 {end or '없음'}) [{s.type}]{place}")
    return "[내 일정]\n" + "\n".join(lines)


def _messages(history: list[ChatTurn], last_user: str) -> list[dict]:
    msgs = [{"role": "assistant" if t.role == "bot" else "user", "content": t.content} for t in history[-10:]]
    # 대화는 user로 시작하고 user/assistant가 번갈아야 한다
    while msgs and msgs[0]["role"] != "user":
        msgs.pop(0)
    merged: list[dict] = []
    for m in msgs:
        if merged and merged[-1]["role"] == m["role"]:
            merged[-1]["content"] += "\n" + m["content"]
        else:
            merged.append(dict(m))
    if merged and merged[-1]["role"] == "user":
        merged[-1]["content"] += "\n" + last_user
    else:
        merged.append({"role": "user", "content": last_user})
    return merged


class ClaudeLLM:
    def __init__(self, client: anthropic.AsyncAnthropic | None = None):
        self.client = client or anthropic.AsyncAnthropic()

    async def _parse_main(self, system: str, messages: list[dict], schema: type[T], max_tokens: int = 4000) -> T:
        response = await self.client.beta.messages.parse(
            model=MODEL_MAIN,
            max_tokens=max_tokens,
            system=_system(system),
            messages=messages,
            output_format=schema,
            output_config={"effort": "low"},  # 추출은 빨라야 해서 낮은 effort
            **_FALLBACK,
        )
        return self._parsed(response, schema)

    async def _parse_light(self, system: str, messages: list[dict], schema: type[T]) -> T:
        response = await self.client.messages.parse(
            model=MODEL_LIGHT,
            max_tokens=1000,
            system=_system(system),
            messages=messages,
            output_format=schema,
            output_config={"effort": "low"},
        )
        return self._parsed(response, schema)

    @staticmethod
    def _parsed(response, schema: type[T]) -> T:
        if response.stop_reason == "refusal":
            raise LLMRefused()
        if response.parsed_output is not None:
            return response.parsed_output
        text = next(b.text for b in response.content if b.type == "text")
        return schema.model_validate(json.loads(text))

    async def classify_intent(self, message: str, history: list[ChatTurn]) -> Intent:
        recent = "\n".join(f"{t.role}: {t.content}" for t in history[-4:])
        content = (f"[최근 대화]\n{recent}\n\n" if recent else "") + f"[분류할 말]\n{message}"
        result = await self._parse_light(prompts.INTENT_SYSTEM, [{"role": "user", "content": content}], IntentResult)
        return result.intent

    async def extract(
        self, message: str, user: UserContext, history: list[ChatTurn], schedules: list[MySchedule] | None = None
    ) -> Extraction:
        # 내 일정을 번호와 함께 준다: 이미 있는 일정 얘기면 AI가 existing_ref에 번호를 적는다
        mine = f"\n{_numbered_lines(schedules)}" if schedules else ""
        last = f"{_context_line(user)}{mine}\n\n[사용자 말]\n{message}"
        return await self._parse_main(prompts.EXTRACT_SYSTEM, _messages(history, last), Extraction)

    async def stream_chat(
        self, message: str, user: UserContext, history: list[ChatTurn], schedules: list[MySchedule] | None = None
    ) -> AsyncIterator[str]:
        last = f"{_context_line(user)}\n{_schedule_lines(schedules or [])}\n\n{message}"
        async with self.client.beta.messages.stream(
            model=MODEL_MAIN,
            max_tokens=2000,
            system=_system(prompts.CHAT_SYSTEM),
            messages=_messages(history, last),
            output_config={"effort": "low"},
            **_FALLBACK,
        ) as stream:
            async for text in stream.text_stream:
                yield text

    async def plan_edit(
        self, message: str, user: UserContext, history: list[ChatTurn], schedules: list[MySchedule], delete: bool
    ) -> EditPlan:
        kind = "삭제" if delete else "수정"
        last = f"{_context_line(user)}\n{_numbered_lines(schedules)}\n[요청 종류] {kind}\n\n[사용자 말]\n{message}"
        return await self._parse_main(prompts.EDIT_SYSTEM, _messages(history, last), EditPlan)

    async def plan_remind(
        self, message: str, user: UserContext, history: list[ChatTurn], schedules: list[MySchedule]
    ) -> RemindPlan:
        last = f"{_context_line(user)}\n{_numbered_lines(schedules)}\n\n[사용자 말]\n{message}"
        return await self._parse_main(prompts.REMIND_SYSTEM, _messages(history, last), RemindPlan)

    async def parse_free_time(self, message: str, user: UserContext, history: list[ChatTurn]) -> FreeTimeQuery:
        last = f"{_context_line(user)}\n\n[사용자 말]\n{message}"
        return await self._parse_main(prompts.FREE_TIME_SYSTEM, _messages(history, last), FreeTimeQuery)

    async def plan_study(
        self, message: str, user: UserContext, history: list[ChatTurn], schedules: list[MySchedule]
    ) -> StudyPlanQuery:
        last = f"{_context_line(user)}\n{_numbered_lines(schedules)}\n\n[사용자 말]\n{message}"
        return await self._parse_main(prompts.STUDY_PLAN_SYSTEM, _messages(history, last), StudyPlanQuery)

    async def read_timetable(self, image_base64: str, media_type: str) -> TimetableResult:
        messages = [{
            "role": "user",
            "content": [
                {"type": "image", "source": {"type": "base64", "media_type": media_type, "data": image_base64}},
                {"type": "text", "text": "이 시간표의 수업을 모두 읽어 줘."},
            ],
        }]
        return await self._parse_main(prompts.TIMETABLE_SYSTEM, messages, TimetableResult, max_tokens=8000)

    async def meetup_intent(self, message: str, today: date) -> MeetupIntent:
        content = f"[오늘] {today.isoformat()} ({WEEKDAY_KO[today.weekday()]}요일)\n[메시지]\n{message}"
        return await self._parse_light(prompts.MEETUP_INTENT_SYSTEM, [{"role": "user", "content": content}], MeetupIntent)

    async def explain_meetup(self, req: MeetupExplainRequest) -> MeetupExplanation:
        content = f"[모임] {req.title}\n[후보]\n" + req.model_dump_json(include={"candidates"})
        return await self._parse_main(prompts.MEETUP_EXPLAIN_SYSTEM, [{"role": "user", "content": content}], MeetupExplanation)
