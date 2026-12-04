"""
등록하려는 일정이 이미 내 일정에 있는지 코드로 확인한다.
의도 분류(Haiku)는 내 일정 목록을 보지 않아서, "23일 출장 4시쯤 끝나"처럼 이미 있는 일정 얘기를 새 등록으로 분류할 수 있다.
- 같은 날 + 제목이 같거나 한쪽이 다른 쪽을 포함 → 같은 일정으로 본다
- 시간·장소가 다르면 새 등록 대신 수정 카드, 완전히 같으면 이미 있다고 알려 준다
"""
import re
from dataclasses import dataclass, field
from datetime import datetime, time

from .schemas import MySchedule, ScheduleCandidate, ScheduleChange


@dataclass
class DedupeResult:
    new: list[ScheduleCandidate] = field(default_factory=list)
    changes: list[ScheduleChange] = field(default_factory=list)
    duplicates: list[MySchedule] = field(default_factory=list)


def _norm(title: str) -> str:
    return re.sub(r"\s+", "", title).lower()


def same_title(a: str, b: str) -> bool:
    x, y = _norm(a), _norm(b)
    if len(x) < 2 or len(y) < 2:
        return x == y
    return x == y or x in y or y in x


def _hhmm(value: str | None) -> time | None:
    try:
        return datetime.strptime(value[:5], "%H:%M").time() if value else None
    except ValueError:
        return None


def find_existing(c: ScheduleCandidate, schedules: list[MySchedule]) -> MySchedule | None:
    return next((s for s in schedules if s.id and s.date == c.date and same_title(s.title, c.title)), None)


def to_change(c: ScheduleCandidate, old: MySchedule) -> ScheduleChange | None:
    """새로 말한 값으로 기존 일정을 고치는 카드. 바뀌는 게 없으면 None (이미 그대로 있음)"""
    old_start = None if old.all_day else _hhmm(old.start_time)
    start = c.start_time or old_start
    end = c.end_time if (c.end_time and start and c.end_time > start) else None
    location = c.location or old.location
    if c.date == old.date and start == old_start and (end is None or end == _hhmm(old.end_time)) and location == old.location:
        return None
    # 제목은 원래 것을 지킨다 ("출장" → "교육연구단 출장"으로 바뀌지 않게). 끝이 없으면 앱이 원래 길이를 지킨다
    return ScheduleChange(id=old.id, title=old.title, date=c.date, start_time=start, end_time=end, location=location)


def referenced(ref: int | None, c: ScheduleCandidate, schedules: list[MySchedule]) -> MySchedule | None:
    """AI가 적은 번호를 코드가 검증한다: 목록에 있는 번호이고, 날짜가 같거나 제목이 비슷할 때만 믿는다"""
    if ref is None or not 1 <= ref <= len(schedules):
        return None
    old = schedules[ref - 1]
    return old if old.id and (old.date == c.date or same_title(old.title, c.title)) else None


def dedupe(candidates: list[ScheduleCandidate], schedules: list[MySchedule], ref: int | None = None) -> DedupeResult:
    """[ref]: AI가 고른 기존 일정 번호 (AI 판단 우선). 없으면 같은 날 + 비슷한 제목으로 한 번 더 찾는다 (예비용)"""
    result = DedupeResult()
    single = len(candidates) == 1  # 반복 일정(여러 개)은 번호 하나로 묶지 않는다
    for c in candidates:
        old = (referenced(ref, c, schedules) if single else None) or find_existing(c, schedules)
        if old is None:
            result.new.append(c)
        elif (change := to_change(c, old)) is None:
            result.duplicates.append(old)
        else:
            result.changes.append(change)
    return result
