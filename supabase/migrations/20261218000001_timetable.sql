-- =====================================================================
-- 에브리타임 시간표(수업)
-- 수업은 schedules(약속·일정)와 따로 저장한다.
--   → 내 캘린더, 친구 캘린더, 알림, 챗봇은 schedules만 읽으므로 수업이 뜨지 않는다.
-- 단체방 [모임 일정 잡기]에서만 room_busy_blocks가 '[수업]'으로 합쳐서 내보낸다.
-- 종강일(ends_on)이 지나면 계산에서 저절로 빠진다 (삭제 작업 필요 없음).
-- Supabase 대시보드 → SQL Editor에서 이 파일 전체를 한 번 실행한다.
-- =====================================================================

create table timetable_classes (
    id          uuid primary key default gen_random_uuid(),
    owner_id    uuid not null default auth.uid() references profiles (id) on delete cascade,
    semester    text not null,                                        -- 예: 2026-2
    title       text not null check (length(trim(title)) > 0),
    day_of_week int  not null check (day_of_week between 1 and 7),    -- 월=1 ... 일=7 (AI 서버와 같게)
    start_time  time not null,
    end_time    time not null,
    location    text,
    starts_on   date not null,                                        -- 학기 시작일 (앱이 자동으로 채움)
    ends_on     date not null,                                        -- 종강일 (사용자가 입력)
    created_at  timestamptz not null default now(),
    check (end_time > start_time),
    check (ends_on >= starts_on)
);
create index timetable_classes_owner on timetable_classes (owner_id, semester);

alter table timetable_classes enable row level security;
create policy "timetable: 본인" on timetable_classes for all to authenticated
    using (owner_id = auth.uid()) with check (owner_id = auth.uid());
grant select, insert, update, delete on timetable_classes to authenticated;

-- 시간표 등록: 같은 학기 시간표를 통째로 바꾼다 (중간에 실패하면 예전 시간표가 그대로 남는다)
-- p_classes: AI 서버 /timetable 응답의 classes 배열 그대로
create function replace_timetable(p_semester text, p_starts_on date, p_ends_on date, p_classes jsonb)
returns int
language plpgsql security invoker set search_path = public as $$
declare
    n int;
begin
    if auth.uid() is null then
        raise exception '로그인이 필요해요';
    end if;
    delete from timetable_classes where owner_id = auth.uid() and semester = p_semester;
    insert into timetable_classes (owner_id, semester, title, day_of_week, start_time, end_time, location, starts_on, ends_on)
    select auth.uid(), p_semester, c->>'title', (c->>'day_of_week')::int,
           (c->>'start_time')::time, (c->>'end_time')::time, nullif(c->>'location', ''),
           p_starts_on, p_ends_on
      from jsonb_array_elements(p_classes) c;
    get diagnostics n = row_count;
    return n;
end $$;
revoke execute on function replace_timetable(text, date, date, jsonb) from public, anon;
grant execute on function replace_timetable(text, date, date, jsonb) to authenticated;

-- 모임 조율: 원래 있던 함수에 수업만 더한다 (이름·인자·결과가 같아서 앱 코드는 그대로 쓴다)
create or replace function room_busy_blocks(p_room uuid, p_from timestamptz, p_to timestamptz)
returns table (user_id uuid, start_at timestamptz, end_at timestamptz, label text)
language sql stable security definer set search_path = public as $$
    select s.owner_id, s.start_at, s.end_at,
           case when s.owner_id = auth.uid() or can_see_schedule_detail(s, auth.uid()) then s.title end
    from schedules s
    join room_members m on m.user_id = s.owner_id and m.room_id = p_room
    where is_room_member(p_room, auth.uid())
      and not s.is_deadline and not s.all_day
      and s.start_at < p_to and s.end_at > p_from
    union all
    select c.owner_id,
           (d::date + c.start_time) at time zone 'Asia/Seoul',
           (d::date + c.end_time) at time zone 'Asia/Seoul',
           '[수업]'
    from timetable_classes c
    join room_members m on m.user_id = c.owner_id and m.room_id = p_room
    cross join lateral generate_series(
        greatest(c.starts_on, (p_from at time zone 'Asia/Seoul')::date)::timestamp,
        least(c.ends_on, (p_to at time zone 'Asia/Seoul')::date)::timestamp,
        interval '1 day') d
    where is_room_member(p_room, auth.uid())
      and extract(isodow from d) = c.day_of_week
      and (d::date + c.start_time) at time zone 'Asia/Seoul' < p_to
      and (d::date + c.end_time) at time zone 'Asia/Seoul' > p_from
$$;
