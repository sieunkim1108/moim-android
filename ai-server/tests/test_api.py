import json
import os

os.environ["DEV_SKIP_AUTH"] = "1"

from fastapi.testclient import TestClient  # noqa: E402

from app.main import app, get_llm  # noqa: E402
from app.schemas import Extraction, ExtractedSchedule, Intent, ScheduleType  # noqa: E402
from tests.fakes import FakeLLM  # noqa: E402

USER = {"name": "김눈송", "planning_type": "early", "today": "2026-11-05",
        "notification_prefs": {"exam_days_before": 7, "assignment_days_before": 7, "appointment_days_before": 1}}


def sse(text: str) -> list[tuple[str, dict]]:
    out, name = [], None
    for line in text.splitlines():
        if line.startswith("event:"):
            name = line.split(":", 1)[1].strip()
        elif line.startswith("data:"):
            out.append((name, json.loads(line.split(":", 1)[1])))
    return out


def client_with(llm) -> TestClient:
    app.dependency_overrides[get_llm] = lambda: llm
    return TestClient(app)


def test_register_returns_card_not_saved():
    extraction = Extraction(empathy="시험 준비 화이팅!", schedules=[ExtractedSchedule(
        title="데이터 분석 시험", type=ScheduleType.EXAM, date_expression="다음 주 월요일", date="2026-11-09",
        start_time="10:00", end_time=None, time_expression="10시", all_day=False, is_deadline=False, location=None)])
    c = client_with(FakeLLM(Intent.REGISTER, extraction))
    events = sse(c.post("/chat", json={"message": "다음 주 월요일 10시 시험", "user": USER}).text)
    names = [n for n, _ in events]
    assert names == ["intent", "reply", "card", "done"]
    card = events[2][1]
    assert card["card_type"] == "schedule_confirm"
    assert card["schedules"][0]["date"] == "2026-11-09"
    assert card["schedules"][0]["reminder_days_before"] == [7]


def test_register_without_time_asks_back():
    extraction = Extraction(empathy="", schedules=[ExtractedSchedule(
        title="친구 약속", type=ScheduleType.APPOINTMENT, date_expression="내일", date="2026-11-06",
        start_time=None, end_time=None, time_expression=None, all_day=False, is_deadline=False, location=None)])
    c = client_with(FakeLLM(Intent.REGISTER, extraction))
    events = sse(c.post("/chat", json={"message": "내일 친구 약속", "user": USER}).text)
    assert [n for n, _ in events] == ["intent", "clarify", "done"]


def test_register_with_no_schedule_falls_back_to_chat():
    c = client_with(FakeLLM(Intent.REGISTER))
    events = sse(c.post("/chat", json={"message": "그냥 피곤해", "user": USER}).text)
    assert events[0] == ("intent", {"intent": "chat"})
    assert "".join(d["text"] for n, d in events if n == "delta") == "안녕! 오늘도 화이팅 💙"


def test_meetup_explain_filters_unknown_ids():
    c = client_with(FakeLLM())
    body = {"title": "팀플 회의", "candidates": [
        {"id": "a", "start_at": "2026-11-09T15:00:00+09:00", "end_at": "2026-11-09T17:00:00+09:00",
         "score": 0.9, "available_count": 4, "member_count": 4}]}
    r = c.post("/meetup/explain", json=body).json()
    assert r == {"reasons": [{"id": "a", "reason": "4명 가능"}]}


def test_timetable_and_meetup_intent():
    c = client_with(FakeLLM())
    r = c.post("/timetable", json={"image_base64": "aGk=", "media_type": "image/png"}).json()
    assert r["classes"][0]["title"] == "자료구조"
    assert c.post("/meetup/intent", json={"message": "언제 만나?", "today": "2026-11-05"}).json()["is_meetup"]


def test_requires_login_when_auth_on(monkeypatch):
    monkeypatch.setenv("DEV_SKIP_AUTH", "0")
    c = client_with(FakeLLM())
    assert c.post("/meetup/intent", json={"message": "언제 만나?", "today": "2026-11-05"}).status_code == 401


MINE = [{"id": "s1", "title": "리눅스 시험", "type": "exam", "date": "2026-11-10", "start_time": "10:00", "end_time": "11:00"}]


def test_remind_returns_reminder_card():
    from app.schemas import RemindPlan
    plan = RemindPlan(reply="시험 화이팅!", ref=1, daily=True, start_expression="내일부터", days_before=[])
    c = client_with(FakeLLM(Intent.REMIND, remind=plan))
    events = sse(c.post("/chat", json={"message": "리눅스 시험 내일부터 매일 알려줘", "user": USER, "schedules": MINE}).text)
    assert [n for n, _ in events] == ["intent", "reply", "card", "done"]
    card = events[2][1]
    assert card == {"card_type": "reminder", "schedule_id": "s1", "daily_from": "2026-11-06", "days_before": []}


def test_remind_unknown_schedule_asks_back():
    from app.schemas import RemindPlan
    plan = RemindPlan(reply="", ref=None, daily=False, start_expression=None, days_before=[1])
    c = client_with(FakeLLM(Intent.REMIND, remind=plan))
    events = sse(c.post("/chat", json={"message": "알림 줘", "user": USER, "schedules": MINE}).text)
    assert [n for n, _ in events] == ["intent", "clarify", "done"]


def test_free_time_reply_is_computed_by_code():
    from app.schemas import FreeTimeQuery, TimeOfDay
    q = FreeTimeQuery(reply="찾아봤어!", from_date="2026-11-10", to_date="2026-11-10", time_of_day=TimeOfDay.ANY, min_minutes=None)
    c = client_with(FakeLLM(Intent.FREE_TIME, free=q))
    events = sse(c.post("/chat", json={"message": "10일 언제 비어?", "user": USER, "schedules": MINE}).text)
    assert [n for n, _ in events] == ["intent", "reply", "done"]
    assert events[1][1]["text"] == "찾아봤어!\n• 11/10(화) 오전 9:00~10:00, 오전 11:00~오후 10:00"


def test_study_plan_returns_confirm_card():
    from app.schemas import StudyPlanQuery, TimeOfDay
    q = StudyPlanQuery(reply="같이 해보자!", ref=1, sessions=2, minutes=90, time_of_day=TimeOfDay.EVENING, start_expression=None)
    c = client_with(FakeLLM(Intent.STUDY_PLAN, study=q))
    events = sse(c.post("/chat", json={"message": "리눅스 시험 공부 계획 짜줘", "user": USER, "schedules": MINE}).text)
    card = events[2][1]
    assert card["card_type"] == "schedule_confirm"
    assert [(s["date"], s["start_time"], s["end_time"]) for s in card["schedules"]] == [
        ("2026-11-06", "18:00:00", "19:30:00"), ("2026-11-09", "18:00:00", "19:30:00"),
    ]
    assert card["schedules"][0]["title"] == "리눅스 시험 공부"


TRIP = [{"id": "t1", "title": "교육연구단 출장", "type": "etc", "date": "2026-11-23", "start_time": "07:30", "end_time": "08:30"}]


def _trip_extraction(start="07:30", end="16:00", title="교육연구단 출장"):
    return Extraction(empathy="피곤하겠다ㅠㅠ", schedules=[ExtractedSchedule(
        title=title, type=ScheduleType.ETC, date_expression="23일", date="2026-11-23",
        start_time=start, end_time=end, time_expression=None, all_day=False, is_deadline=False, location=None)])


def test_register_existing_schedule_becomes_update_card():
    """이미 있는 '교육연구단 출장'을 다시 말하면 새 등록이 아니라 끝 시간 수정 카드"""
    c = client_with(FakeLLM(Intent.REGISTER, _trip_extraction(title="출장")))
    events = sse(c.post("/chat", json={"message": "23일 출장 7시 반부터 4시쯤까지", "user": USER, "schedules": TRIP}).text)
    assert [n for n, _ in events] == ["intent", "reply", "card", "done"]
    card = events[2][1]
    assert card["card_type"] == "schedule_update"
    assert card["changes"][0]["id"] == "t1" and card["changes"][0]["title"] == "교육연구단 출장"
    assert card["changes"][0]["end_time"] == "16:00:00"


def test_register_exact_duplicate_says_already_there():
    c = client_with(FakeLLM(Intent.REGISTER, _trip_extraction(end="08:30")))
    events = sse(c.post("/chat", json={"message": "23일 7시 반 교육연구단 출장", "user": USER, "schedules": TRIP}).text)
    assert [n for n, _ in events] == ["intent", "clarify", "done"]
    assert "이미" in events[1][1]["question"]


def test_ai_existing_ref_matches_even_with_different_title():
    """제목이 전혀 달라도 AI가 '그 일정'이라고 번호를 주면 수정 카드 (코드가 번호·날짜를 검증)"""
    TEAM = [{"id": "m1", "title": "모바일 SW 프로젝트 회의", "type": "meetup", "date": "2026-11-23", "start_time": "15:00", "end_time": "16:00"}]
    extraction = Extraction(empathy="", schedules=[ExtractedSchedule(
        title="팀플", type=ScheduleType.MEETUP, date_expression="23일", date="2026-11-23", start_time="15:00",
        end_time="18:00", time_expression=None, all_day=False, is_deadline=False, location=None, existing_ref=1)])
    c = client_with(FakeLLM(Intent.REGISTER, extraction))
    events = sse(c.post("/chat", json={"message": "23일 팀플 6시까지 할 듯", "user": USER, "schedules": TEAM}).text)
    card = events[2][1]
    assert card["card_type"] == "schedule_update" and card["changes"][0]["id"] == "m1"
    assert card["changes"][0]["title"] == "모바일 SW 프로젝트 회의"


def test_ai_existing_ref_is_ignored_when_it_does_not_fit():
    """AI가 엉뚱한 번호를 주면(날짜도 제목도 다름) 믿지 않고 새 일정으로 등록"""
    extraction = Extraction(empathy="", schedules=[ExtractedSchedule(
        title="리눅스 과제", type=ScheduleType.ASSIGNMENT, date_expression="25일", date="2026-11-25", start_time=None,
        end_time=None, time_expression=None, all_day=False, is_deadline=True, location=None, existing_ref=1)])
    c = client_with(FakeLLM(Intent.REGISTER, extraction))
    events = sse(c.post("/chat", json={"message": "25일까지 리눅스 과제", "user": USER, "schedules": TRIP}).text)
    assert events[2][1]["card_type"] == "schedule_confirm"


def test_mentioning_existing_schedule_without_time_does_not_ask_time():
    """'12월 23일에 출장 있지?'가 등록으로 분류돼도, AI가 기존 일정 번호를 주면 시간을 묻지 않고 '이미 있어'"""
    extraction = Extraction(empathy="", schedules=[ExtractedSchedule(
        title="출장", type=ScheduleType.ETC, date_expression="23일", date="2026-11-23", start_time=None,
        end_time=None, time_expression=None, all_day=False, is_deadline=False, location=None, existing_ref=1)])
    c = client_with(FakeLLM(Intent.REGISTER, extraction))
    events = sse(c.post("/chat", json={"message": "23일에 출장 있지?", "user": USER, "schedules": TRIP}).text)
    assert [n for n, _ in events] == ["intent", "clarify", "done"]
    assert "이미" in events[1][1]["question"] and "교육연구단 출장" in events[1][1]["question"]
