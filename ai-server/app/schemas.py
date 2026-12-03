"""앱 ↔ AI 서버, AI 서버 ↔ Claude 사이에서 주고받는 데이터 모양 (Pydantic)."""
from datetime import date, time
from enum import Enum

from pydantic import BaseModel, ConfigDict, Field


class Strict(BaseModel):
    # Structured Output 스키마는 정의하지 않은 키를 허용하지 않아야 한다
    model_config = ConfigDict(extra="forbid")


# ---------------- 앱 → 서버 요청 ----------------

class NotificationPrefs(BaseModel):
    exam_days_before: int = 7
    assignment_days_before: int = 7
    appointment_days_before: int = 1


class UserContext(BaseModel):
    """앱이 매 요청에 같이 보내는 사용자 정보 (보고서 4.3-1)"""
    name: str
    planning_type: str = "early"  # early / three_day / cramming / planner
    notification_prefs: NotificationPrefs = NotificationPrefs()
    today: date  # 앱 기준 오늘 날짜 (한국 시간)


class ChatTurn(BaseModel):
    role: str  # "user" | "bot"
    content: str


class MySchedule(BaseModel):
    """앱이 같이 보내는 사용자 본인의 일정. 조회는 앞 2주치만, 수정·삭제는 전부에서 대상을 찾는다"""
    id: str | None = None  # 수정·삭제 대상을 앱에 알려 줄 때 쓴다 (모델에게는 번호만 보여 준다)
    title: str
    type: str = "etc"  # exam / assignment / appointment / meetup / class / etc
    date: date
    start_time: str | None = None  # HH:MM, 종일이면 null
    end_time: str | None = None
    all_day: bool = False
    is_deadline: bool = False
    location: str | None = None


class ChatRequest(BaseModel):
    message: str = Field(min_length=1, max_length=1000)
    user: UserContext
    history: list[ChatTurn] = Field(default_factory=list, max_length=20)  # 최근 대화 몇 개
    schedules: list[MySchedule] = Field(default_factory=list, max_length=200)  # 내 일정 (오늘부터 60일)


# ---------------- 의도 분류 (Haiku) ----------------

class Intent(str, Enum):
    REGISTER = "register"  # 일정 등록
    QUERY = "query"        # 일정 조회
    UPDATE = "update"      # 일정 수정
    DELETE = "delete"      # 일정 삭제
    REMIND = "remind"      # 이미 있는 일정에 알림 걸기
    FREE_TIME = "free_time"  # 빈 시간 찾기
    STUDY_PLAN = "study_plan"  # 시험·과제까지 공부(준비) 계획 짜기
    CHAT = "chat"          # 일반 대화


class IntentResult(Strict):
    intent: Intent


# ---------------- 일정 추출 (Sonnet) ----------------

class ScheduleType(str, Enum):
    """DB schedule_type enum, 앱 ScheduleType.dbValue와 같은 6가지 (하나라도 빠지면 앱이 다른 유형으로 받는다)"""
    EXAM = "exam"
    ASSIGNMENT = "assignment"
    APPOINTMENT = "appointment"
    MEETUP = "meetup"  # 팀플·회의·스터디·모임
    CLASS = "class"
    ETC = "etc"


class DateSpec(Strict):
    """
    AI가 문장에서 알아들은 날짜를 칸으로 나눈 것. 실제 날짜 계산은 코드(dates.from_spec)가 한다.
    예) "다다음 주 일요일" → week_offset=2, weekday=6 / "12월 22일" → month=12, day=22 / "모레" → days_from_today=2
    """
    month: int | None = Field(description="'12월 22일', '12/22'처럼 월을 말했으면 그 달(1~12). 아니면 null")
    day: int | None = Field(description="그 날(1~31). 아니면 null")
    days_from_today: int | None = Field(description="오늘=0, 내일=1, 모레=2, 글피=3, '5일 뒤'=5. 아니면 null")
    week_offset: int | None = Field(description="이번 주=0, 다음 주=1, 다다음 주=2, '3주 뒤'=3. 주를 말하지 않았으면 null")
    weekday: int | None = Field(description="월=0 화=1 수=2 목=3 금=4 토=5 일=6. 요일을 말하지 않았으면 null")


class ExtractedSchedule(Strict):
    title: str = Field(description="일정 이름. 예: 데이터 분석 시험")
    type: ScheduleType
    date_expression: str = Field(description="사용자가 날짜를 말한 원래 표현 그대로. 예: 다음 주 월요일")
    date: str = Field(description="계산한 날짜 YYYY-MM-DD")
    start_time: str | None = Field(description="HH:MM 24시간제. 말하지 않았으면 null")
    end_time: str | None = Field(description="HH:MM. 말하지 않았으면 null")
    time_expression: str | None = Field(description="시간을 말한 원래 표현. 예: 오후 3시 반. 없으면 null")
    all_day: bool
    is_deadline: bool = Field(description="과제 제출처럼 '~까지'인 일정이면 true")
    location: str | None
    # 반복 일정 ("매주 화요일 7시 알바"). 기본값이 있어 기존 응답과도 맞는다
    repeat_weekly: bool = Field(False, description="'매주', '매주 화요일'처럼 매주 반복하는 일정이면 true")
    repeat_until_expression: str | None = Field(None, description="반복이 끝나는 날을 말한 원문. 예: 12월 말까지, 12/19까지. 없으면 null")
    repeat_count: int | None = Field(None, description="'4번', '4주 동안'처럼 횟수를 말했으면 그 수. 없으면 null")
    # 날짜를 칸으로 (있으면 코드가 이걸로 계산하고, 없을 때만 date_expression 글자를 다시 읽는다)
    date_spec: DateSpec | None = Field(None, description="이 일정의 날짜를 칸으로 나눈 것. 반복이면 시작 기준과 요일")
    repeat_until_spec: DateSpec | None = Field(None, description="반복이 끝나는 날을 칸으로. 말하지 않았으면 null")
    existing_ref: int | None = Field(None, description="[내 일정]에 이미 있는 바로 그 일정 얘기면 그 번호. 새 일정이면 null")


class Extraction(Strict):
    empathy: str = Field(description="눈송이 말투의 짧은 공감 한두 문장")
    schedules: list[ExtractedSchedule]


# ---------------- 서버 → 앱 응답 ----------------

class ScheduleCandidate(BaseModel):
    """확인 카드에 보여 줄 일정. 사용자가 [등록하기]를 눌러야 앱이 저장한다."""
    title: str
    type: ScheduleType
    date: date
    start_time: time | None
    end_time: time | None
    all_day: bool
    is_deadline: bool
    location: str | None
    reminder_days_before: list[int]
    date_corrected: bool = False  # 서버가 날짜를 다시 계산해서 고쳤는지 (디버그용)


# ---------------- 일정 수정·삭제 (Sonnet) ----------------

class EditTarget(Strict):
    ref: int = Field(description="[내 일정] 목록의 번호")
    new_title: str | None = Field(description="바꿀 이름. 안 바꾸면 null")
    date_expression: str | None = Field(description="새 날짜를 말한 원래 표현. 안 바꾸면 null")
    new_date: str | None = Field(description="새 날짜 YYYY-MM-DD. 안 바꾸면 null")
    shift_days: int | None = Field(description="'하루 미뤄줘'=1, '이틀 당겨줘'=-2처럼 원래 날짜에서 옮기는 일수. 아니면 null")
    time_expression: str | None = Field(description="새 시작 시간을 말한 원래 표현. 안 바꾸면 null")
    new_start_time: str | None = Field(description="새 시작 시간 HH:MM. 안 바꾸면 null")
    shift_minutes: int | None = Field(description="'1시간 늦춰줘'=60처럼 원래 시간에서 옮기는 분. 아니면 null")
    new_end_time: str | None = Field(description="새 끝 시간 HH:MM. 말하지 않았으면 null")
    new_location: str | None = Field(description="새 장소. 안 바꾸면 null")


class EditPlan(Strict):
    reply: str = Field(description="눈송이 말투의 짧은 한 문장. 확인 카드를 봐 달라는 말")
    ambiguous: bool = Field(description="어느 일정인지 하나로 정할 수 없으면 true (targets에는 후보를 넣는다)")
    targets: list[EditTarget] = Field(description="대상 일정. 목록에 없으면 빈 배열")


class ScheduleChange(BaseModel):
    """수정 카드 한 줄: 바뀐 뒤의 값. 사용자가 [수정하기]를 눌러야 앱이 저장한다."""
    id: str
    title: str
    date: date
    start_time: time | None
    end_time: time | None  # null이면 앱이 원래 길이를 유지한다
    location: str | None


# ---------------- 알림 설정 (Sonnet) ----------------

class RemindPlan(Strict):
    reply: str = Field(description="눈송이 말투의 짧은 공감 한 문장. 알림을 '설정했다'고 말하지 마")
    ref: int | None = Field(description="[내 일정] 목록의 번호. 맞는 일정이 없으면 null")
    daily: bool = Field(description="'매일', '~부터 계속' 챙겨 달라는 말이면 true")
    start_expression: str | None = Field(description="매일 알림을 시작할 날을 말한 원문. 예: 내일부터. 없으면 null")
    start_spec: "DateSpec | None" = Field(None, description="매일 알림 시작일을 칸으로. 예: 내일부터 → days_from_today=1. 없으면 null")
    days_before: list[int] = Field(description="'3일 전', '하루 전', '당일'=0 처럼 특정 날을 말했으면 그 일수들. daily면 빈 배열")


class ReminderProposal(BaseModel):
    """알림 제안. 사용자가 [좋아]를 눌러야 앱이 알림을 건다 (매일 알림 또는 며칠 전 알림 중 하나)"""
    schedule_id: str
    daily_from: date | None  # 이 날부터 일정 전날까지 매일
    days_before: list[int]   # daily_from이 없을 때: 일정 며칠 전에 알릴지


# ---------------- 빈 시간 찾기 · 공부 계획 (Sonnet + 코드 계산) ----------------

class TimeOfDay(str, Enum):
    ANY = "any"
    MORNING = "morning"      # 9~12시
    AFTERNOON = "afternoon"  # 12~18시
    EVENING = "evening"      # 18~22시


class FreeTimeQuery(Strict):
    reply: str = Field(description="눈송이 말투의 짧은 한 문장. 빈 시간을 직접 말하지 마 (코드가 계산해서 붙인다)")
    from_date: str | None = Field(description="찾을 기간 시작 YYYY-MM-DD. 말하지 않았으면 null")
    to_date: str | None = Field(description="찾을 기간 끝 YYYY-MM-DD. 하루만 말했으면 시작과 같게. 말하지 않았으면 null")
    time_of_day: TimeOfDay = Field(description="오전/오후/저녁을 말했으면 그 값, 아니면 any")
    min_minutes: int | None = Field(description="'2시간 비는 때'처럼 필요한 길이(분). 없으면 null")


class StudyPlanQuery(Strict):
    reply: str = Field(description="눈송이 말투의 짧은 응원 한두 문장. 계획 시간을 직접 말하지 마 (코드가 계산한다)")
    ref: int | None = Field(description="[내 일정] 목록에서 목표 시험·과제의 번호. 없으면 null")
    sessions: int | None = Field(description="'3번', '3일'처럼 횟수를 말했으면 그 수. 없으면 null")
    minutes: int | None = Field(description="'2시간씩'처럼 한 번 길이(분). 없으면 null")
    time_of_day: TimeOfDay = Field(description="오전/오후/저녁을 말했으면 그 값, 아니면 any")
    start_expression: str | None = Field(description="시작할 날을 말한 원문. 예: 내일부터. 없으면 null")
    start_spec: "DateSpec | None" = Field(None, description="시작일을 칸으로. 예: 다음 주 월요일부터 → week_offset=1, weekday=0. 없으면 null")


# ---------------- 시간표 이미지 (Sonnet 비전) ----------------

class TimetableClass(Strict):
    title: str
    day_of_week: int = Field(description="월=1 ... 일=7")
    start_time: str = Field(description="HH:MM")
    end_time: str = Field(description="HH:MM")
    location: str | None


class TimetableResult(Strict):
    classes: list[TimetableClass]
    unreadable: bool = Field(description="시간표 이미지가 아니거나 읽을 수 없으면 true")


class TimetableRequest(BaseModel):
    image_base64: str = Field(max_length=8_000_000)
    media_type: str = Field(pattern=r"^image/(png|jpeg|webp)$")


# ---------------- 모임 (단톡방) ----------------

class MeetupIntentRequest(BaseModel):
    message: str = Field(min_length=1, max_length=500)
    today: date


class MeetupIntent(Strict):
    is_meetup: bool = Field(
        description="같이 모일 시간을 정하자는 말이거나, 날짜·시간을 정해 모이자고 하거나 모임 일정을 알리는 말이면 true"
    )
    title: str | None = Field(description="모임 이름 추측. 예: 팀플 회의. 없으면 null")
    period_start: str | None = Field(description="원하는 기간 시작 YYYY-MM-DD. 말 안 했으면 null")
    period_end: str | None


class MeetupCandidateIn(BaseModel):
    """점수는 앱/서버의 알고리즘(MeetupScheduler)이 이미 계산해서 보낸다. LLM은 점수를 바꾸지 않는다."""
    id: str
    start_at: str
    end_at: str
    score: float
    available_count: int
    member_count: int
    notes: list[str] = Field(default_factory=list, max_length=10)  # 예: "모두 수업 끝난 직후"


class MeetupExplainRequest(BaseModel):
    title: str
    candidates: list[MeetupCandidateIn] = Field(min_length=1, max_length=5)


class CandidateReason(Strict):
    id: str
    reason: str = Field(description="한 문장, 40자 안팎")


class MeetupExplanation(Strict):
    reasons: list[CandidateReason]


RemindPlan.model_rebuild()
StudyPlanQuery.model_rebuild()
