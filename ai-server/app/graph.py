"""
LangGraph로 만든 눈송이 대화 흐름 (보고서 4.3).

  classify(Haiku) ─┬─ register ─→ extract(Sonnet) ─→ validate(코드) ─→ 끝
                   ├─ update/delete ─→ edit(Sonnet + 코드 검증) ─→ 끝
                   ├─ remind ─→ remind(Sonnet: 어떤 일정·매일/며칠 전) ─→ 코드가 날짜 계산 ─→ 끝
                   ├─ free_time ─→ free_time(Sonnet: 기간·시간대) ─→ 코드가 빈 시간 계산 ─→ 끝
                   ├─ study_plan ─→ study_plan(Sonnet: 목표·횟수) ─→ 코드가 빈 시간에 배치 ─→ 끝 (등록 카드)
                   └─ query/chat ─→ 끝 (대화는 API에서 스트리밍)

결과(state)는 API가 앱으로 보낼 이벤트로 바꾼다:
- 확인 카드(candidates / changes / delete_ids) 또는 되묻기(clarify)
- 일정이 아니면 intent만 정하고, 답장은 스트리밍으로 따로 보낸다
"""
from typing import TypedDict

from langgraph.graph import END, START, StateGraph

from . import freetime
from .dedupe import DedupeResult, dedupe, same_title
from .edit import resolve_edit
from .llm import LLM, schedule_line
from .schemas import (
    ChatTurn,
    ExtractedSchedule,
    Intent,
    MySchedule,
    ReminderProposal,
    ScheduleCandidate,
    ScheduleChange,
    UserContext,
)
from .validate import validate


class ChatState(TypedDict, total=False):
    message: str
    user: UserContext
    history: list[ChatTurn]
    intent: Intent
    empathy: str
    extracted: list[ExtractedSchedule]  # extract → check 사이 중간값
    candidates: list[ScheduleCandidate]
    clarify: str | None
    options: list[str]  # 되물을 때 앱에 보여 줄 빠른 답장 (수정·삭제 후보)
    schedules: list[MySchedule]
    changes: list[ScheduleChange]
    delete_ids: list[str]
    reminder: ReminderProposal  # 알림 제안 (remind)
    text: str  # 코드가 만든 답장 (free_time)


NO_SCHEDULE = "앞으로 두 달 안에는 일정이 안 보여. 캘린더에서 한번 확인해 줄래?"


def build_graph(llm: LLM):
    async def classify(state: ChatState) -> ChatState:
        return {"intent": await llm.classify_intent(state["message"], state.get("history", []))}

    async def extract(state: ChatState) -> ChatState:
        result = await llm.extract(state["message"], state["user"], state.get("history", []), _mine(state))
        return {"empathy": result.empathy, "extracted": result.schedules}

    async def check(state: ChatState) -> ChatState:
        extracted = state.get("extracted", [])
        if not extracted:
            # 일정 등록인 줄 알았는데 일정이 안 나오면 일반 대화로 돌린다
            return {"intent": Intent.CHAT}
        user = state["user"]
        mine = _mine(state)
        found = DedupeResult()
        for s in extracted:
            # AI가 "이미 있는 그 일정"이라고 번호를 줬고 새로 말한 시간·장소가 없으면 그냥 언급한 것 → 되묻지 않고 이미 있다고 알려 준다
            ref_old = mine[s.existing_ref - 1] if s.existing_ref and 1 <= s.existing_ref <= len(mine) else None
            if ref_old and not (ref_old.date.isoformat() == s.date or same_title(ref_old.title, s.title)):
                ref_old = None  # 코드 검증: 날짜도 제목도 안 맞으면 AI 번호를 믿지 않는다
            if ref_old and not (s.start_time or s.end_time or s.time_expression or s.location):
                found.duplicates.append(ref_old)
                continue
            result = validate([s], user.today, user.notification_prefs)
            if result.clarify_question:
                return {"candidates": [], "clarify": result.clarify_question}
            # 이미 있는 일정이면 새로 넣지 않고 고치는 카드로. AI가 고른 번호(existing_ref)를 코드가 검증해서 쓴다
            part = dedupe(result.candidates, mine, s.existing_ref)
            found.new += part.new
            found.changes += part.changes
            found.duplicates += part.duplicates
        if not found.new and not found.changes:
            s = found.duplicates[0]
            return {"clarify": f"'{s.title}'은(는) 이미 {schedule_line(s)}에 들어 있어! 바꿀 게 있으면 말해 줘 💙", "options": []}
        empathy = state.get("empathy", "")
        if found.changes:
            empathy = (empathy + " 이미 있는 일정은 고치는 카드로 보여 줄게!").strip()
        return {"candidates": found.new, "changes": found.changes, "empathy": empathy, "clarify": None}

    async def edit(state: ChatState) -> ChatState:
        # id가 있는 일정만 고치거나 지울 수 있다
        mine = [s for s in state.get("schedules", []) if s.id]
        delete = state["intent"] == Intent.DELETE
        if not mine:
            return {"clarify": "앞으로 두 달 안에는 바꿀 일정이 안 보여. 캘린더에서 한번 확인해 줄래?", "options": []}
        plan = await llm.plan_edit(state["message"], state["user"], state.get("history", []), mine, delete)
        result = resolve_edit(plan, mine, state["user"].today, delete)
        return {
            "empathy": plan.reply, "clarify": result.clarify, "options": result.options,
            "changes": result.changes, "delete_ids": result.delete_ids,
        }

    async def remind(state: ChatState) -> ChatState:
        mine = [s for s in state.get("schedules", []) if s.id]
        if not mine:
            return {"clarify": NO_SCHEDULE, "options": []}
        today = state["user"].today
        plan = await llm.plan_remind(state["message"], state["user"], state.get("history", []), mine)
        if plan.ref is None or not 1 <= plan.ref <= len(mine):
            return {"clarify": "어떤 일정에 알림을 걸까? 일정 이름을 알려줘!", "options": _options(mine, today)}
        target = mine[plan.ref - 1]
        proposal = freetime.plan_reminder(plan, target, today)
        if proposal is None:
            return {"clarify": f"'{target.title}'은(는) 벌써 지났거나 너무 가까워서 알림을 걸 날이 없어 😢", "options": []}
        return {"empathy": plan.reply, "reminder": proposal}

    async def free_time(state: ChatState) -> ChatState:
        user = state["user"]
        q = await llm.parse_free_time(state["message"], user, state.get("history", []))
        result = freetime.free_time(state.get("schedules", []), user.today, q)
        return {"text": f"{q.reply}\n{freetime.format_free_time(result)}".strip()}

    async def study_plan(state: ChatState) -> ChatState:
        user = state["user"]
        mine = [s for s in state.get("schedules", []) if s.id]
        goals = [s for s in mine if s.type in ("exam", "assignment") and s.date > user.today]
        q = await llm.plan_study(state["message"], user, state.get("history", []), mine)
        if q.ref is None or not 1 <= q.ref <= len(mine):
            return {"clarify": "어떤 시험(과제) 계획을 짜 줄까?", "options": [schedule_line(s) for s in goals][:5]}
        target = mine[q.ref - 1]
        plan = freetime.plan_study(state.get("schedules", []), target, user.today, q)
        if not plan:
            return {"clarify": f"'{target.title}' 전까지 공부할 빈 시간을 못 찾았어 😢 시간대나 횟수를 바꿔 볼까?", "options": []}
        return {"empathy": q.reply, "candidates": plan}

    def route(state: ChatState) -> str:
        intent = state["intent"]
        if intent == Intent.REGISTER:
            return "extract"
        if intent in (Intent.UPDATE, Intent.DELETE):
            return "edit"
        if intent == Intent.REMIND:
            return "remind"
        if intent == Intent.FREE_TIME:
            return "free_time"
        if intent == Intent.STUDY_PLAN:
            return "study_plan"
        return END

    graph = StateGraph(ChatState)
    graph.add_node("classify", classify)
    graph.add_node("extract", extract)
    graph.add_node("check", check)
    graph.add_node("edit", edit)
    graph.add_node("remind", remind)
    graph.add_node("free_time", free_time)
    graph.add_node("study_plan", study_plan)
    for node in ("edit", "remind", "free_time", "study_plan"):
        graph.add_edge(node, END)
    graph.add_edge(START, "classify")
    graph.add_conditional_edges("classify", route, {
        "extract": "extract", "edit": "edit", "remind": "remind",
        "free_time": "free_time", "study_plan": "study_plan", END: END,
    })
    graph.add_edge("extract", "check")
    graph.add_edge("check", END)
    return graph.compile()


def _options(schedules: list[MySchedule], today) -> list[str]:
    """되물을 때 보여 줄 가까운 일정 몇 개"""
    soon = sorted((s for s in schedules if s.date >= today), key=lambda s: (s.date, s.start_time or ""))
    return [schedule_line(s) for s in soon][:5]


def _mine(state: ChatState) -> list[MySchedule]:
    """번호를 붙일 내 일정 (id가 있는 것만). extract와 check가 같은 목록·같은 번호를 써야 한다"""
    return [s for s in state.get("schedules", []) if s.id]
