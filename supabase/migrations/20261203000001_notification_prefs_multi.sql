-- =====================================================================
-- 알림 설정: 유형마다 알림 시점을 여러 개 고를 수 있게 (당일/1일/3일/7일 전)
-- 1) exam_days / assignment_days / appointment_days (int[]) 추가
--    null이면 예전 칸(exam_days_before 등) 하나만 쓴 것으로 본다 → 회원가입 트리거는 그대로 둬도 된다
-- 2) 예전 칸의 선택지 제한을 0/1/3/7로 넓힌다 (시험도 당일, 약속도 7일 전 가능)
-- Supabase 대시보드 → SQL Editor에서 이 파일 전체를 한 번 실행한다.
-- =====================================================================

alter table notification_prefs
    add column if not exists exam_days        int[],
    add column if not exists assignment_days  int[],
    add column if not exists appointment_days int[];

alter table notification_prefs
    drop constraint if exists notification_prefs_exam_days_before_check,
    drop constraint if exists notification_prefs_assignment_days_before_check,
    drop constraint if exists notification_prefs_appointment_days_before_check,
    drop constraint if exists notification_prefs_days_arrays_check;

alter table notification_prefs
    add constraint notification_prefs_exam_days_before_check check (exam_days_before in (0, 1, 3, 7)),
    add constraint notification_prefs_assignment_days_before_check check (assignment_days_before in (0, 1, 3, 7)),
    add constraint notification_prefs_appointment_days_before_check check (appointment_days_before in (0, 1, 3, 7)),
    add constraint notification_prefs_days_arrays_check check (
        (exam_days is null or exam_days <@ array[0, 1, 3, 7])
        and (assignment_days is null or assignment_days <@ array[0, 1, 3, 7])
        and (appointment_days is null or appointment_days <@ array[0, 1, 3, 7])
    );
