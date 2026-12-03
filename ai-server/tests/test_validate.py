from datetime import date, time

from app.schemas import ExtractedSchedule, NotificationPrefs, ScheduleType
from app.validate import validate

TODAY = date(2026, 11, 5)
PREFS = NotificationPrefs(exam_days_before=3, assignment_days_before=1, appointment_days_before=0)


def sched(**kw) -> ExtractedSchedule:
    base = dict(title="데이터 분석 시험", type=ScheduleType.EXAM, date_expression="다음 주 월요일", date="2026-11-09",
                start_time="10:00", end_time=None, time_expression="10시", all_day=False, is_deadline=False, location=None)
    base.update(kw)
    return ExtractedSchedule(**base)


def test_llm_date_is_not_overwritten_by_text():
    # 날짜 칸(date_spec)이 없으면 AI 날짜를 그대로 쓴다. 원문("다음 주 월요일")을 다시 읽어 덮어쓰지 않는다
    r = validate([sched(date="2026-11-16")], TODAY, PREFS)
    assert r.clarify_question is None
    assert r.candidates[0].date == date(2026, 11, 16)
    assert not r.candidates[0].date_corrected
    assert r.candidates[0].reminder_days_before == [3]


def test_llm_date_kept_when_expression_not_parseable():
    r = validate([sched(date_expression="중간고사 첫날", date="2026-11-20")], TODAY, PREFS)
    assert r.candidates[0].date == date(2026, 11, 20)
    assert not r.candidates[0].date_corrected


def test_missing_time_for_exam_asks_back():
    r = validate([sched(start_time=None, time_expression=None)], TODAY, PREFS)
    assert r.candidates == []
    assert "몇 시" in r.clarify_question


def test_deadline_without_time_is_ok():
    r = validate([sched(title="과제 제출", type=ScheduleType.ASSIGNMENT, date_expression="금요일까지", date="2026-11-06",
                        start_time=None, time_expression=None, is_deadline=True)], TODAY, PREFS)
    assert r.clarify_question is None
    assert r.candidates[0].date == date(2026, 11, 6)
    assert r.candidates[0].reminder_days_before == [1]


def test_llm_time_is_used_and_text_only_when_empty():
    # AI 시간이 우선 (원문으로 덮어쓰지 않는다). AI가 시간을 비웠을 때만 원문 "3시"를 읽는다
    assert validate([sched(start_time="15:00", time_expression="3시쯤")], TODAY, PREFS).candidates[0].start_time == time(15, 0)
    assert validate([sched(start_time=None, time_expression="3시")], TODAY, PREFS).candidates[0].start_time == time(15, 0)


def test_far_future_date_asks_back():
    r = validate([sched(date_expression="언젠가", date="2030-01-01")], TODAY, PREFS)
    assert "며칠" in r.clarify_question


def test_end_before_start_dropped():
    r = validate([sched(end_time="09:00")], TODAY, PREFS)
    assert r.candidates[0].end_time is None


def test_meetup_type_kept_with_appointment_reminder():
    # "내일 3시에 팀플 회의" → 앱과 같은 meetup 유형으로 카드에 간다
    r = validate([sched(title="팀플 회의", type=ScheduleType.MEETUP, date_expression="내일", date="2026-11-06",
                        start_time="15:00", time_expression="3시")], TODAY, PREFS)
    assert r.clarify_question is None
    c = r.candidates[0]
    assert c.type == ScheduleType.MEETUP
    assert c.model_dump(mode="json")["type"] == "meetup"
    assert c.reminder_days_before == [PREFS.appointment_days_before]


def test_meetup_without_time_asks_back():
    r = validate([sched(title="스터디 모임", type=ScheduleType.MEETUP, date_expression="내일", date="2026-11-06",
                        start_time=None, time_expression=None)], TODAY, PREFS)
    assert r.candidates == []
    assert "몇 시" in r.clarify_question


def test_schedule_types_match_db_enum():
    # supabase schedule_type enum: exam, assignment, appointment, meetup, class, etc
    assert {t.value for t in ScheduleType} == {"exam", "assignment", "appointment", "meetup", "class", "etc"}


def _weekly(**kw):
    from app.schemas import ExtractedSchedule, ScheduleType
    base = dict(title="알바", type=ScheduleType.APPOINTMENT, date_expression="화요일", date="2026-11-10",
                start_time="19:00", end_time="22:00", time_expression="7시", all_day=False, is_deadline=False,
                location=None, repeat_weekly=True)
    return ExtractedSchedule(**{**base, **kw})


def test_weekly_repeat_default_8_weeks():
    from datetime import date
    from app.schemas import NotificationPrefs
    from app.validate import validate
    result = validate([_weekly()], date(2026, 11, 5), NotificationPrefs())
    days = [c.date for c in result.candidates]
    assert len(days) == 8 and days[0] == date(2026, 11, 10) and days[1] == date(2026, 11, 17)


def test_weekly_repeat_until_and_count():
    from datetime import date
    from app.schemas import NotificationPrefs
    from app.validate import validate
    until = validate([_weekly(repeat_until_expression="12월 1일까지")], date(2026, 11, 5), NotificationPrefs())
    assert [c.date.day for c in until.candidates] == [10, 17, 24, 1]
    count = validate([_weekly(repeat_count=3)], date(2026, 11, 5), NotificationPrefs())
    assert len(count.candidates) == 3


def test_weekly_repeat_several_weekdays_after_start_date():
    """'12월 22일 이후 매주 화목토 10~5시, 1월 16일까지' → 요일마다 첫날이 달라야 한다 (전부 12/22가 되던 버그)"""
    from datetime import date
    from app.schemas import NotificationPrefs
    from app.validate import validate
    items = [
        _weekly(title="프로젝트", date_expression="12월 22일 이후 화요일", date="2026-12-22", repeat_until_expression="1월 16일까지"),
        _weekly(title="프로젝트", date_expression="12월 22일 이후 목요일", date="2026-12-24", repeat_until_expression="1월 16일까지"),
        # 요일을 안 적었어도 AI가 고른 날짜의 요일(토)을 쓴다
        _weekly(title="프로젝트", date_expression="12월 22일 이후", date="2026-12-26", repeat_until_expression="1월 16일까지"),
    ]
    result = validate(items, date(2026, 12, 4), NotificationPrefs())
    days = sorted(c.date for c in result.candidates)
    assert days[:3] == [date(2026, 12, 22), date(2026, 12, 24), date(2026, 12, 26)]
    assert days[-1] == date(2027, 1, 16)  # 마지막 토요일
    assert len(days) == 12  # 화 4번 + 목 4번 + 토 4번


def test_weekly_repeat_from_week_after_next():
    """'다다음주부터 일요일마다 2시 알바' → 이번 주(12/6)가 아니라 다다음 주 일요일(12/20)부터"""
    from datetime import date
    from app.schemas import NotificationPrefs
    from app.validate import validate
    today = date(2026, 12, 4)  # 금요일
    # AI가 칸에 "다다음 주, 일요일"을 채우면 코드가 계산 (AI가 date를 12/6으로 틀려도)
    with_day = validate([_weekly(date="2026-12-06", date_spec=_spec(week_offset=2, weekday=6))], today, NotificationPrefs())
    assert with_day.candidates[0].date == date(2026, 12, 20)
    # 요일 칸이 비었으면 AI 날짜의 요일(일)을 다다음 주에 맞춘다
    week_only = validate([_weekly(date="2026-12-06", date_spec=_spec(week_offset=2))], today, NotificationPrefs())
    assert week_only.candidates[0].date == date(2026, 12, 20)


def _spec(month=None, day=None, days_from_today=None, week_offset=None, weekday=None):
    from app.schemas import DateSpec
    return DateSpec(month=month, day=day, days_from_today=days_from_today, week_offset=week_offset, weekday=weekday)


def test_date_spec_is_computed_by_code_even_if_ai_date_is_wrong():
    """AI는 칸만 채우고 날짜 계산은 코드. AI가 date를 틀리게 적어도(12/6) 칸(다다음 주 일요일)으로 12/20"""
    from datetime import date
    from app.schemas import ExtractedSchedule, NotificationPrefs, ScheduleType
    from app.validate import validate
    today = date(2026, 12, 4)  # 금요일
    s = ExtractedSchedule(
        title="친구 생일", type=ScheduleType.APPOINTMENT, date_expression="다다음주 일요일 쯤", date="2026-12-06",
        start_time="14:00", end_time=None, time_expression=None, all_day=False, is_deadline=False, location=None,
        date_spec=_spec(week_offset=2, weekday=6),
    )
    c = validate([s], today, NotificationPrefs()).candidates[0]
    assert c.date == date(2026, 12, 20) and c.date_corrected


def test_date_spec_weekly_until():
    from datetime import date
    from app.schemas import NotificationPrefs
    from app.validate import validate
    today = date(2026, 12, 4)
    items = [
        _weekly(date_expression="(아무 글자)", date="2026-12-22", date_spec=_spec(month=12, day=22, weekday=d),
                repeat_until_spec=_spec(month=1, day=16))
        for d in (1, 3, 5)  # 화 목 토
    ]
    days = sorted(c.date for c in validate(items, today, NotificationPrefs()).candidates)
    assert days[:3] == [date(2026, 12, 22), date(2026, 12, 24), date(2026, 12, 26)] and days[-1] == date(2027, 1, 16)
    # 요일 칸 없이 "다다음 주부터 매주" → AI 날짜의 요일(일)로
    week_only = validate([_weekly(date="2026-12-06", date_spec=_spec(week_offset=2))], today, NotificationPrefs())
    assert week_only.candidates[0].date == date(2026, 12, 20)


def test_etc_without_time_asks_back():
    """'1월 한 달 동안 매주 화요일 편의점 알바'(기타, 시간 없음) → 카드 대신 몇 시인지 되묻는다"""
    from datetime import date
    from app.schemas import NotificationPrefs, ScheduleType
    from app.validate import validate
    s = _weekly(title="편의점 알바", type=ScheduleType.ETC, date="2026-12-08", start_time=None, end_time=None, time_expression=None)
    result = validate([s], date(2026, 12, 4), NotificationPrefs())
    assert result.candidates == [] and "몇 시" in result.clarify_question


def test_weekly_repeat_for_one_month():
    """'1월 한 달 동안 매주 화요일 편의점 알바' → 1/5~1/26 화요일 4번 (12/8부터 8주가 되던 버그)"""
    from datetime import date
    from app.schemas import NotificationPrefs
    from app.validate import validate
    s = _weekly(title="편의점 알바", date="2026-12-08", date_spec=_spec(month=1, weekday=1))
    days = [c.date for c in validate([s], date(2026, 12, 4), NotificationPrefs()).candidates]
    assert days == [date(2027, 1, 5), date(2027, 1, 12), date(2027, 1, 19), date(2027, 1, 26)]
    # 이번 달(12월)이면 지난 날은 빼고 오늘부터 그 달 끝까지
    dec = _weekly(date="2026-12-08", date_spec=_spec(month=12, weekday=1))
    assert [c.date.day for c in validate([dec], date(2026, 12, 4), NotificationPrefs()).candidates] == [8, 15, 22, 29]
