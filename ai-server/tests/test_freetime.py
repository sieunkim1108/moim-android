from datetime import date, time

from app import freetime
from app.schemas import FreeTimeQuery, MySchedule, RemindPlan, StudyPlanQuery, TimeOfDay

TODAY = date(2026, 12, 4)  # 금요일


def sched(day, start, end=None, title="일정", **kw):
    return MySchedule(id=title, title=title, date=day, start_time=start, end_time=end, **kw)


def free_q(**kw):
    base = dict(reply="찾아봤어!", from_date=None, to_date=None, time_of_day=TimeOfDay.ANY, min_minutes=None)
    return FreeTimeQuery(**{**base, **kw})


def test_free_slots_between_schedules():
    day = date(2026, 12, 5)
    mine = [sched(day, "10:00", "12:00", "알바"), sched(day, "14:00", "15:00", "팀플")]
    slots = freetime.free_slots(mine, day, (time(9), time(22)), 60)
    assert [(a.time(), b.time()) for a, b in slots] == [(time(9), time(10)), (time(12), time(14)), (time(15), time(22))]
    # 2시간 이상만 찾으면 9~10시(1시간)는 빠진다
    two_hours = freetime.free_slots(mine, day, (time(9), time(22)), 120)
    assert [(a.time(), b.time()) for a, b in two_hours] == [(time(12), time(14)), (time(15), time(22))]


def test_deadlines_and_all_day_do_not_block():
    day = date(2026, 12, 5)
    mine = [sched(day, "13:00", None, "과제", is_deadline=True), sched(day, None, None, "축제", all_day=True)]
    assert len(freetime.free_slots(mine, day, (time(9), time(22)), 60)) == 1


def test_free_time_clamps_period_and_formats():
    day = date(2026, 12, 5)
    mine = [sched(day, "09:00", "13:00", "알바")]
    result = freetime.free_time(mine, TODAY, free_q(from_date="2026-12-01", to_date="2027-01-30", time_of_day=TimeOfDay.AFTERNOON))
    assert min(result) == TODAY and len(result) == freetime.MAX_DAYS  # 지난 날 제외, 2주까지만
    text = freetime.format_free_time(result)
    assert "• 12/5(토) 오후 1:00~6:00" in text


def test_free_time_none_left():
    day = date(2026, 12, 5)
    mine = [sched(day, "09:00", "22:00", "축제 부스")]
    result = freetime.free_time(mine, TODAY, free_q(from_date="2026-12-05", to_date="2026-12-05"))
    assert "없어" in freetime.format_free_time(result)


def study_q(**kw):
    base = dict(reply="화이팅!", ref=1, sessions=None, minutes=None, time_of_day=TimeOfDay.ANY, start_expression=None)
    return StudyPlanQuery(**{**base, **kw})


def test_study_plan_spreads_until_day_before_exam():
    exam = sched(date(2026, 12, 10), "10:00", "11:00", "리눅스 시험", type="exam")
    busy = sched(date(2026, 12, 7), "13:00", "18:00", "알바")
    plan = freetime.plan_study([exam, busy], exam, TODAY, study_q(sessions=3))
    assert [c.date for c in plan] == [date(2026, 12, 5), date(2026, 12, 7), date(2026, 12, 9)]
    assert plan[0].title == "리눅스 시험 공부" and plan[0].start_time == time(13) and plan[0].end_time == time(15)
    assert plan[1].start_time == time(18)  # 알바 끝난 뒤
    assert all(c.date < exam.date for c in plan)


def test_study_plan_no_days_left():
    exam = sched(date(2026, 12, 5), "10:00", None, "퀴즈", type="exam")
    assert freetime.plan_study([exam], exam, TODAY, study_q()) == []


def remind(**kw):
    base = dict(reply="", ref=1, daily=False, start_expression=None, days_before=[])
    return RemindPlan(**{**base, **kw})


def test_daily_reminder_from_tomorrow():
    exam = sched(date(2026, 12, 7), "10:00", None, "리눅스 시험")
    p = freetime.plan_reminder(remind(daily=True, start_expression="내일부터"), exam, TODAY)
    assert p.daily_from == date(2026, 12, 5) and p.days_before == []


def test_days_before_drops_past_days():
    exam = sched(date(2026, 12, 7), "10:00", None, "리눅스 시험")
    p = freetime.plan_reminder(remind(days_before=[7, 3, 1]), exam, TODAY)
    assert p.daily_from is None and p.days_before == [3, 1]  # 7일 전은 이미 지남


def test_daily_without_room_falls_back_to_same_day():
    exam = sched(TODAY, "18:00", None, "약속")
    p = freetime.plan_reminder(remind(daily=True), exam, TODAY)
    assert p.daily_from is None and p.days_before == [0]
