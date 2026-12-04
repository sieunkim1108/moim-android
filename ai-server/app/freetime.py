"""
빈 시간 · 공부 계획 · 알림 계산 (코드).
AI는 "언제, 몇 번, 어느 시간대"만 알아듣고, 실제 시간은 여기서 내 일정으로 계산한다.
(앱 모임 추천과 같은 원칙: 계산은 코드, AI는 해석과 말투)
"""
from datetime import date, datetime, time, timedelta

from . import dates
from .schemas import (
    FreeTimeQuery,
    MySchedule,
    RemindPlan,
    ReminderProposal,
    ScheduleCandidate,
    ScheduleType,
    StudyPlanQuery,
    TimeOfDay,
)

WEEKDAY_KO = "월화수목금토일"
WINDOWS = {
    TimeOfDay.ANY: (time(9), time(22)),
    TimeOfDay.MORNING: (time(9), time(12)),
    TimeOfDay.AFTERNOON: (time(12), time(18)),
    TimeOfDay.EVENING: (time(18), time(22)),
}
STUDY_WINDOW_ANY = (time(13), time(22))  # 공부 계획은 시간대를 안 말하면 오후~저녁에서 찾는다
MAX_DAYS = 14  # 빈 시간은 최대 2주까지만 찾는다 (앱이 보내는 일정도 60일치)
DEFAULT_MIN_MINUTES = 60
DEFAULT_STUDY_MINUTES = 120
MAX_SESSIONS = 10
MAX_DAILY_DAYS = 30

Slot = tuple[datetime, datetime]


def _hhmm(value: str | None) -> time | None:
    try:
        return datetime.strptime(value[:5], "%H:%M").time() if value else None
    except ValueError:
        return None


def _busy(schedules: list[MySchedule], day: date) -> list[Slot]:
    """그날 시간을 차지하는 일정들. 종일·마감·시간 없는 일정은 빼고, 끝이 없으면 1시간으로 본다"""
    out: list[Slot] = []
    for s in schedules:
        start_t = _hhmm(s.start_time)
        if s.all_day or s.is_deadline or start_t is None:
            continue
        start = datetime.combine(s.date, start_t)
        end_t = _hhmm(s.end_time)
        end = datetime.combine(s.date, end_t) if end_t else start + timedelta(hours=1)
        if end <= start:
            end += timedelta(days=1)  # 자정을 넘기는 일정
        day_start, day_end = datetime.combine(day, time.min), datetime.combine(day + timedelta(days=1), time.min)
        if start < day_end and day_start < end:
            out.append((max(start, day_start), min(end, day_end)))
    return sorted(out)


def free_slots(schedules: list[MySchedule], day: date, window: tuple[time, time], min_minutes: int) -> list[Slot]:
    """[window] 안에서 일정 사이의 빈 구간 중 min_minutes 이상인 것"""
    w_start, w_end = datetime.combine(day, window[0]), datetime.combine(day, window[1])
    need = timedelta(minutes=min_minutes)
    slots, cursor = [], w_start
    for b_start, b_end in _busy(schedules, day):
        if b_end <= cursor or b_start >= w_end:
            continue
        if b_start - cursor >= need:
            slots.append((cursor, b_start))
        cursor = max(cursor, b_end)
    if w_end - cursor >= need:
        slots.append((cursor, w_end))
    return slots


def _iso(value: str | None) -> date | None:
    try:
        return date.fromisoformat(value) if value else None
    except ValueError:
        return None


def free_time(schedules: list[MySchedule], today: date, q: FreeTimeQuery) -> dict[date, list[Slot]]:
    """기간 안 날짜별 빈 시간. 기간을 안 말했으면 오늘부터 7일, 지난 날·2주 넘는 기간은 잘라낸다"""
    start = max(_iso(q.from_date) or today, today)
    end = _iso(q.to_date) or start + timedelta(days=6)
    end = min(max(end, start), start + timedelta(days=MAX_DAYS - 1))
    minutes = max(30, min(q.min_minutes or DEFAULT_MIN_MINUTES, 12 * 60))
    window = WINDOWS[q.time_of_day]
    days = [start + timedelta(days=i) for i in range((end - start).days + 1)]
    return {d: free_slots(schedules, d, window, minutes) for d in days}


def md(d: date) -> str:
    return f"{d.month}/{d.day}({WEEKDAY_KO[d.weekday()]})"


def clock(t: datetime | time) -> str:
    """오후 1:00 / 오전 9:30"""
    h, m = t.hour, t.minute
    return f"{'오전' if h < 12 else '오후'} {h % 12 or 12}:{m:02d}"


def time_range(a: datetime, b: datetime) -> str:
    """오후 1:00~6:00 (오전/오후가 같으면 뒤쪽은 생략)"""
    same_half = (a.hour < 12) == (b.hour < 12)
    return f"{clock(a)}~{clock(b).split(' ')[1] if same_half else clock(b)}"


def format_free_time(result: dict[date, list[Slot]]) -> str:
    lines = [f"• {md(d)} " + ", ".join(time_range(a, b) for a, b in slots[:3]) for d, slots in result.items() if slots]
    if not lines:
        return "그 기간엔 넉넉하게 비는 시간이 없어 😢 다른 날로 찾아볼까?"
    return "\n".join(lines)


def _start_date(spec, expression: str | None, today: date) -> date | None:
    """AI가 채운 칸으로 계산. 칸이 없을 때만 원문을 읽는다"""
    return dates.from_spec(spec, today) or (dates.find_date(expression, today) if expression else None)


def plan_study(
    schedules: list[MySchedule], target: MySchedule, today: date, q: StudyPlanQuery
) -> list[ScheduleCandidate]:
    """목표 일정 전날까지 빈 시간에 공부 블록을 고르게 나눠 넣는다. 하루에 한 번만."""
    start = max(_start_date(q.start_spec, q.start_expression, today) or today + timedelta(days=1), today)
    last = target.date - timedelta(days=1)
    if last < start:
        return []
    days = [start + timedelta(days=i) for i in range((last - start).days + 1)]
    n = max(1, min(q.sessions or min(len(days), 5), len(days), MAX_SESSIONS))
    minutes = max(30, min(q.minutes or DEFAULT_STUDY_MINUTES, 240))
    window = STUDY_WINDOW_ANY if q.time_of_day == TimeOfDay.ANY else WINDOWS[q.time_of_day]

    # 고르게 퍼진 날부터 먼저 보고, 빈 시간이 없으면 시험에 가까운 다른 날로 채운다
    even = [days[round(i * (len(days) - 1) / (n - 1))] for i in range(n)] if n > 1 else [days[-1]]
    order = list(dict.fromkeys(even + sorted(days, key=lambda d: (last - d).days)))
    word = "공부" if target.type == ScheduleType.EXAM.value else "준비"
    picked: list[ScheduleCandidate] = []
    for d in order:
        if len(picked) == n:
            break
        slots = free_slots(schedules, d, window, minutes)
        if not slots:
            continue
        begin = slots[0][0]
        picked.append(ScheduleCandidate(
            title=f"{target.title} {word}", type=ScheduleType.ETC, date=d,
            start_time=begin.time(), end_time=(begin + timedelta(minutes=minutes)).time(),
            all_day=False, is_deadline=False, location=None, reminder_days_before=[],
        ))
    return sorted(picked, key=lambda c: c.date)


def plan_reminder(plan: RemindPlan, target: MySchedule, today: date) -> ReminderProposal | None:
    """알림 제안. 매일이면 시작일~전날, 아니면 며칠 전. 이미 지난 날짜뿐이면 None"""
    days_left = (target.date - today).days
    if plan.daily:
        start = _start_date(plan.start_spec, plan.start_expression, today) or today + timedelta(days=1)
        start = max(start, today, target.date - timedelta(days=MAX_DAILY_DAYS))
        if start < target.date:
            return ReminderProposal(schedule_id=target.id, daily_from=start, days_before=[])
        plan_days = [0]  # 매일 챙길 날이 안 남았으면 당일 알림으로
    else:
        plan_days = plan.days_before or [1]
    valid = sorted({d for d in plan_days if 0 <= d <= min(days_left, 30)}, reverse=True)
    if not valid:
        return None
    return ReminderProposal(schedule_id=target.id, daily_from=None, days_before=valid)
