"""
Claude가 뽑은 일정 후보를 코드로 검증한다 (보고서 4.3-4).
원칙: 이해는 AI, 계산·검증은 코드. 코드는 원문 글자를 다시 읽어 AI 답을 덮어쓰지 않는다.
- 날짜: AI가 채운 칸(date_spec)으로 코드가 계산한다. 칸이 없으면 AI 날짜, 그것도 없을 때만 원문을 읽는다.
- 시간: 시험·약속인데 시간이 비어 있으면 되묻는다 (과제 마감·종일 일정은 시간 없어도 됨).
- 알림: 사용자 성향의 알림 시점(notification_prefs)을 붙인다.
"""
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta

from . import dates
from .schemas import ExtractedSchedule, NotificationPrefs, ScheduleCandidate, ScheduleType

MAX_DAYS_AHEAD = 400  # 1년 넘게 뒤 날짜는 잘못 계산한 것으로 본다
DEFAULT_REPEAT = 8   # 매주 반복인데 끝을 말하지 않으면 8주
MAX_REPEAT = 16      # 한 번에 너무 많이 만들지 않게 (한 학기 정도)


@dataclass
class ValidationResult:
    candidates: list[ScheduleCandidate]
    clarify_question: str | None  # 되물을 말 (있으면 카드 대신 질문)


def _parse_hhmm(value: str | None) -> time | None:
    if not value:
        return None
    try:
        return datetime.strptime(value, "%H:%M").time()
    except ValueError:
        return None


def _reminders(kind: ScheduleType, prefs: NotificationPrefs) -> list[int]:
    if kind == ScheduleType.EXAM:
        return [prefs.exam_days_before]
    if kind == ScheduleType.ASSIGNMENT:
        return [prefs.assignment_days_before]
    if kind in (ScheduleType.APPOINTMENT, ScheduleType.MEETUP):
        # 모임도 약속과 같은 알림 설정을 쓴다 (앱 FakeChatBotRepository와 같은 규칙)
        return [prefs.appointment_days_before]
    return []


def _needs_time(s: ExtractedSchedule) -> bool:
    """종일·마감이 아닌데 시간이 없으면 유형과 상관없이 되묻는다 (앱은 시간 없는 일정을 저장하지 않는다)"""
    return not s.all_day and not s.is_deadline


def validate(extracted: list[ExtractedSchedule], today: date, prefs: NotificationPrefs) -> ValidationResult:
    candidates: list[ScheduleCandidate] = []
    for s in extracted:
        llm_date: date | None
        try:
            llm_date = date.fromisoformat(s.date)
        except ValueError:
            llm_date = None

        # AI가 채운 날짜 칸이 있으면 코드가 그걸로 계산한다 (AI는 이해, 계산은 코드). 칸이 없을 때만 글자를 다시 읽는다
        code_date = _spec_date(s, llm_date, today)
        # 원문(date_expression)은 AI가 날짜를 아예 못 줬을 때만 읽는다 (AI 답을 덮어쓰지 않는다)
        final_date = code_date or llm_date or dates.find_date(s.date_expression, today)
        if final_date is None or not (today - timedelta(days=1) <= final_date <= today + timedelta(days=MAX_DAYS_AHEAD)):
            return ValidationResult([], f"'{s.title}'은(는) 며칠이야? 날짜를 한 번만 더 알려줘!")

        # 시간도 AI 값이 우선. 원문(time_expression)은 AI가 시간을 비웠을 때만 읽는다
        start = _parse_hhmm(s.start_time) or (dates.find_time(s.time_expression) if s.time_expression else None)
        if start is None and _needs_time(s):
            return ValidationResult([], f"'{s.title}'은(는) 몇 시야? 시간을 알려주면 바로 넣어 둘게!")

        end = _parse_hhmm(s.end_time)
        if start and end and end <= start:
            end = None  # 끝 시간이 시작보다 빠르면 버리고 앱 기본 길이를 쓴다

        first = ScheduleCandidate(
            title=s.title.strip(),
            type=s.type,
            date=final_date,
            start_time=start,
            end_time=end,
            all_day=s.all_day,
            is_deadline=s.is_deadline,
            location=s.location,
            reminder_days_before=_reminders(s.type, prefs),
            date_corrected=llm_date is not None and code_date is not None and code_date != llm_date,
        )
        candidates += [first.model_copy(update={"date": d}) for d in _repeat_dates(s, final_date, today)]
    return ValidationResult(candidates, None)


def _spec_date(s: ExtractedSchedule, llm_date: date | None, today: date) -> date | None:
    d = dates.from_spec(s.date_spec, today, align_weekday=s.repeat_weekly)
    spec = s.date_spec
    if d is not None and s.repeat_weekly and spec.weekday is None and llm_date is not None:
        # "다다음 주부터 매주"처럼 요일 칸이 비었으면 AI가 고른 날짜의 요일로 맞춘다
        d += timedelta(days=(llm_date.weekday() - d.weekday()) % 7)
    return d


def _repeat_dates(s: ExtractedSchedule, first: date, today: date) -> list[date]:
    """매주 반복이면 같은 요일로 여러 주, 아니면 첫날 하나. 끝나는 날 > 횟수 > 기본 8주 순으로 정한다"""
    if not s.repeat_weekly:
        return [first]
    until = dates.from_spec(s.repeat_until_spec, today) or (
        dates.find_date(s.repeat_until_expression, today) if s.repeat_until_expression else None
    )
    spec = s.date_spec
    if until is None and s.repeat_count is None and spec is not None and spec.month and not spec.day:
        # "1월 한 달 동안"처럼 달만 말했으면 그 달 마지막 날까지
        next_month = date(first.year + first.month // 12, first.month % 12 + 1, 1)
        until = next_month - timedelta(days=1)
    if until is not None and until >= first:
        count = (until - first).days // 7 + 1
    else:
        count = s.repeat_count or DEFAULT_REPEAT
    return [first + timedelta(weeks=i) for i in range(max(1, min(count, MAX_REPEAT)))]
