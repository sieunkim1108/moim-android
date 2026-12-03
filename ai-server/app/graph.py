"""
LangGraph로 만든 눈송이 대화 흐름 (보고서 4.3).

  classify(Haiku) ─┬─ register ─→ extract(Sonnet) ─→ validate(코드) ─→ 끝
                   ├─ update/delete ─→ edit(Sonnet + 코드 검증) ─→ 끝
                   └─ query/chat ─→ 끝 (대화는 API에서 스트리밍)

결과(state)는 API가 앱으로 보낼 이벤트로 바꾼다:
- 확인 카드(candidates / changes / delete_ids) 또는 되묻기(clarify)
- 일정이 아니면 intent만 정하고, 답장은 스트리밍으로 따로 보낸다
"""
from typing import TypedDict

from langgraph.graph import END, START, StateGraph

from .edit import resolve_edit
from .llm import LLM
from .schemas import ChatTurn, ExtractedSchedule, Intent, MySchedule, ScheduleCandidate, ScheduleChange, UserContext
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


def build_graph(llm: LLM):
    async def classify(state: ChatState) -> ChatState:
        return {"intent": await llm.classify_intent(state["message"], state.get("history", []))}

    async def extract(state: ChatState) -> ChatState:
        result = await llm.extract(state["message"], state["user"], state.get("history", []))
        return {"empathy": result.empathy, "extracted": result.schedules}

    async def check(state: ChatState) -> ChatState:
        extracted = state.get("extracted", [])
        if not extracted:
            # 일정 등록인 줄 알았는데 일정이 안 나오면 일반 대화로 돌린다
            return {"intent": Intent.CHAT}
        user = state["user"]
        result = validate(extracted, user.today, user.notification_prefs)
        return {"candidates": result.candidates, "clarify": result.clarify_question}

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

    def route(state: ChatState) -> str:
        if state["intent"] == Intent.REGISTER:
            return "extract"
        return "edit" if state["intent"] in (Intent.UPDATE, Intent.DELETE) else END

    graph = StateGraph(ChatState)
    graph.add_node("classify", classify)
    graph.add_node("extract", extract)
    graph.add_node("check", check)
    graph.add_node("edit", edit)
    graph.add_edge("edit", END)
    graph.add_edge(START, "classify")
    graph.add_conditional_edges("classify", route, {"extract": "extract", "edit": "edit", END: END})
    graph.add_edge("extract", "check")
    graph.add_edge("check", END)
    return graph.compile()
