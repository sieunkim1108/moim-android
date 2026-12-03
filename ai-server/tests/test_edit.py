from datetime import date, time

from app.edit import resolve_edit
from app.schemas import EditPlan, EditTarget, Intent, MySchedule
from tests.fakes import FakeLLM
from tests.test_api import USER, client_with, sse

TODAY = date(2026, 11, 5)  # 목요일
MINE = [
    MySchedule(id="a", title="데이터 분석 시험", type="exam", date=date(2026, 11, 9), start_time="10:00", end_time="11:00"),
    MySchedule(id="b", title="팀플 회의", type="meetup", date=date(2026, 11, 10), start_time="23:30", end_time="23:50"),
]


def target(ref=1, **kw) -> EditTarget:
    base = dict.fromkeys(EditTarget.model_fields)
    return EditTarget(**{**base, "ref": ref, **kw})


def run(*targets, delete=False, ambiguous=False):
    return resolve_edit(EditPlan(reply="확인해 줘", ambiguous=ambiguous, targets=list(targets)), MINE, TODAY, delete)


def test_ai_values_win_and_text_is_read_only_when_ai_left_it_empty():
    # 원칙: 코드는 원문으로 AI 답을 덮어쓰지 않는다 → AI가 준 new_date·new_start_time 그대로
    c = run(target(date_expression="화요일", new_date="2026-11-10", new_start_time="11:00", time_expression="11시")).changes[0]
    assert (c.id, c.date, c.start_time) == ("a", date(2026, 11, 10), time(11, 0))
    # AI가 날짜를 비웠을 때만 원문을 읽는다: 요일만 말하면 원래 일정이 있던 주의 그 요일
    assert run(target(date_expression="화요일")).changes[0].date == date(2026, 11, 10)
    # 시간 원문만 있고 new_start_time이 없으면 시작은 그대로 (원문을 시작 시각으로 읽지 않는다)
    assert run(target(new_date="2026-11-10", time_expression="11시")).changes[0].start_time == time(10, 0)


def test_shift_days_and_minutes():
    assert run(target(shift_days=2)).changes[0].date == date(2026, 11, 11)
    c = run(target(2, shift_minutes=60)).changes[0]  # 자정을 넘긴다
    assert (c.date, c.start_time) == (date(2026, 11, 11), time(0, 30))


def test_unknown_ref_never_touches_anything():
    r = run(target(99), delete=True)
    assert r.delete_ids == [] and "어떤 일정" in r.clarify


def test_ambiguous_asks_with_options():
    r = run(target(1), target(2), delete=True, ambiguous=True)
    assert r.delete_ids == [] and r.options == ["11/9(월) 10:00 데이터 분석 시험", "11/10(화) 23:30 팀플 회의"]


def test_past_date_and_no_change_ask_back():
    assert "며칠" in run(target(new_date="2026-10-01")).clarify
    assert "어떻게" in run(target()).clarify


def body(with_id=True):
    s = [m.model_dump(mode="json", exclude=None if with_id else {"id"}) for m in MINE]
    return {"message": "바꿔줘", "user": USER, "schedules": s}


def events(intent, plan, **kw):
    return sse(client_with(FakeLLM(intent, plan=plan)).post("/chat", json=body(**kw)).text)


def test_api_update_and_delete_cards():
    plan = EditPlan(reply="이렇게 바꿀까?", ambiguous=False, targets=[target(time_expression="오후 2시", new_start_time="14:00")])
    ev = events(Intent.UPDATE, plan)
    assert [n for n, _ in ev] == ["intent", "reply", "card", "done"]
    assert ev[2][1]["card_type"] == "schedule_update" and ev[2][1]["changes"][0]["start_time"] == "14:00:00"
    ev = events(Intent.DELETE, EditPlan(reply="지울까?", ambiguous=False, targets=[target(2)]))
    assert ev[2][1] == {"card_type": "schedule_delete", "schedule_ids": ["b"]}


def test_api_old_app_without_ids_is_safe():
    assert [n for n, _ in events(Intent.DELETE, None, with_id=False)] == ["intent", "clarify", "done"]


def test_arrival_time_changes_only_the_end():
    """'12월 23일 출장 오후 4시쯤 도착할 것 같아' → 7:30 시작은 그대로, 끝만 16:00 (4~5시로 통째로 옮기던 문제)"""
    from datetime import date, time
    from app.edit import resolve_edit
    from app.schemas import EditPlan, EditTarget, MySchedule
    trip = MySchedule(id="t1", title="교육연구단 출장", date=date(2026, 12, 23), start_time="07:30", end_time="08:30")
    # AI가 time_expression에 원문을 같이 적어 버려도 new_start_time이 없으면 시작을 바꾸지 않는다
    target = EditTarget(ref=1, new_title=None, date_expression=None, new_date=None, shift_days=None,
                        time_expression="오후 4시쯤 도착", new_start_time=None, shift_minutes=None,
                        new_end_time="16:00", new_location=None)
    result = resolve_edit(EditPlan(reply="", ambiguous=False, targets=[target]), [trip], date(2026, 12, 4), delete=False)
    c = result.changes[0]
    assert (c.start_time, c.end_time) == (time(7, 30), time(16, 0))
