"""
Claude가 고른 수정·삭제 대상을 코드로 검증한다.
원칙: 이해는 AI, 계산·검증은 코드. 코드는 원문 글자를 다시 읽어 AI 답을 덮어쓰지 않는다.
- 번호(ref)가 실제 목록에 있는지 확인한다 (없는 일정은 절대 건드리지 않는다).
- 옮기는 양(shift_days·shift_minutes)은 코드가 더한다. 새 날짜·시간은 AI 값을 쓰고, 원문은 AI가 비웠을 때만 읽는다.
- 대상이 애매하거나 바꿀 값이 없으면 카드 대신 되묻는다.
"""
import re
from dataclasses import dataclass, field
from datetime import date, datetime, time, timedelta

from . import dates
from .llm import schedule_line
from .schemas import EditPlan, EditTarget, MySchedule, ScheduleChange
from .validate import MAX_DAYS_AHEAD

MAX_TARGETS = 10
_BARE_WEEKDAY = re.compile(r"^\s*([월화수목금토일])(?:요일|욜)")


@dataclass
class EditResult:
    changes: list[ScheduleChange] = field(default_factory=list)
    delete_ids: list[str] = field(default_factory=list)
    clarify: str | None = None
    options: list[str] = field(default_factory=list)


def _hhmm(value: str | None) -> time | None:
    try:
        return datetime.strptime(value[:5], "%H:%M").time() if value else None
    except ValueError:
        return None


def _new_date(t: EditTarget, original: date, today: date) -> date | None:
    """바뀐 날짜. 안 바꾸면 원래 날짜, 계산할 수 없으면 None"""
    if t.shift_days is not None:
        return original + timedelta(days=t.shift_days)
    if t.new_date:
        try:
            return date.fromisoformat(t.new_date)
        except ValueError:
            pass
    if t.date_expression:  # AI가 날짜를 못 줬을 때만 원문을 읽는다
        # "화요일로 바꿔줘"처럼 주를 말하지 않으면 원래 일정이 있던 주의 화요일로 본다 (지난 날이면 다가오는 화요일)
        if m := _BARE_WEEKDAY.match(t.date_expression):
            monday = original - timedelta(days=original.weekday())
            same_week = monday + timedelta(days=dates.WEEKDAYS[m[1]])
            if same_week >= today:
                return same_week
        if d := dates.find_date(t.date_expression, today):
            return d
    return None if (t.date_expression or t.new_date) else original


def _change(t: EditTarget, s: MySchedule, today: date) -> ScheduleChange | None:
    day = _new_date(t, s.date, today)
    if day is None:
        return None
    old_start = None if s.all_day else _hhmm(s.start_time)
    # 시작을 바꾸는 건 AI가 new_start_time을 적었을 때만. 원문은 읽지 않는다
    # ("4시쯤 도착할 것 같아"처럼 끝 시각만 말했는데 원문을 시작으로 읽어 일정을 통째로 옮기던 문제)
    start = _hhmm(t.new_start_time) or old_start
    if t.shift_minutes is not None and old_start is not None:
        moved = datetime.combine(day, old_start) + timedelta(minutes=t.shift_minutes)
        day, start = moved.date(), moved.time()
    end = _hhmm(t.new_end_time)
    if start is None or (end is not None and end <= start):
        end = None
    return ScheduleChange(
        id=s.id, title=(t.new_title or "").strip() or s.title, date=day, start_time=start, end_time=end,
        location=(t.new_location or "").strip() or s.location,
    )


def _is_same(c: ScheduleChange, s: MySchedule) -> bool:
    old_start = None if s.all_day else _hhmm(s.start_time)
    same_end = c.end_time is None or c.end_time == _hhmm(s.end_time)
    return (c.title, c.date, c.start_time, c.location) == (s.title, s.date, old_start, s.location) and same_end


def resolve_edit(plan: EditPlan, schedules: list[MySchedule], today: date, delete: bool) -> EditResult:
    word = "지울까" if delete else "바꿀까"
    picked: dict[int, EditTarget] = {t.ref: t for t in plan.targets if 1 <= t.ref <= len(schedules)}
    if not picked:
        return EditResult(clarify=f"어떤 일정을 {word}? 일정 이름이랑 날짜를 알려줘!")
    if len(picked) > MAX_TARGETS:
        return EditResult(clarify=f"한 번에 {MAX_TARGETS}개까지만 할 수 있어. 조금 나눠서 말해 줄래?")
    if plan.ambiguous and len(picked) > 1:
        return EditResult(
            clarify=f"비슷한 일정이 여러 개야. 어떤 걸 {word}?",
            options=[schedule_line(schedules[r - 1]) for r in sorted(picked)][:5],
        )
    if delete:
        return EditResult(delete_ids=[schedules[r - 1].id for r in picked])

    changes: list[ScheduleChange] = []
    for ref, t in picked.items():
        s = schedules[ref - 1]
        c = _change(t, s, today)
        if c is None or not (today <= c.date <= today + timedelta(days=MAX_DAYS_AHEAD)):
            return EditResult(clarify=f"'{s.title}'을(를) 며칠로 바꿀까? 날짜를 한 번만 더 알려줘!")
        if not _is_same(c, s):
            changes.append(c)
    if not changes:
        s = schedules[next(iter(picked)) - 1]
        return EditResult(clarify=f"'{s.title}'을(를) 어떻게 바꿀까? 새 날짜나 시간을 알려줘!")
    return EditResult(changes=changes)
