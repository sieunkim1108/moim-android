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


def test_bare_weekday_stays_in_original_week_and_code_beats_llm():
    c = run(target(date_expression="화요일", new_date="2026-11-17", time_expression="11시")).changes[0]
    assert (c.id, c.date, c.start_time) == ("a", date(2026, 11, 10), time(11, 0))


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
    plan = EditPlan(reply="이렇게 바꿀까?", ambiguous=False, targets=[target(time_expression="오후 2시")])
    ev = events(Intent.UPDATE, plan)
    assert [n for n, _ in ev] == ["intent", "reply", "card", "done"]
    assert ev[2][1]["card_type"] == "schedule_update" and ev[2][1]["changes"][0]["start_time"] == "14:00:00"
    ev = events(Intent.DELETE, EditPlan(reply="지울까?", ambiguous=False, targets=[target(2)]))
    assert ev[2][1] == {"card_type": "schedule_delete", "schedule_ids": ["b"]}


def test_api_old_app_without_ids_is_safe():
    assert [n for n, _ in events(Intent.DELETE, None, with_id=False)] == ["intent", "clarify", "done"]
