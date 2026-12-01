-- =====================================================================
-- 모임 시간 투표 만들기
-- 단톡방의 눈송이 추천 카드에서 [투표 생성하기]를 누르면 부른다.
-- 모임(meetups) + 후보 시간(meetup_candidates) + 방에 올라갈 투표 카드 메시지를 한 번에(트랜잭션) 넣는다.
--
-- 왜 함수로? 투표 카드는 눈송이 메시지(sender_id null, card_type 'meetup_vote')인데
-- "messages: 멤버만 작성" 정책상 사람은 카드 메시지를 직접 쓸 수 없다. 그래서 서버 함수가 대신 쓴다.
-- 투표하기(meetup_votes)와 확정(confirm_meetup)은 이미 있는 정책·함수를 그대로 쓴다.
-- Supabase 대시보드 → SQL Editor에서 이 파일 전체를 한 번 실행한다.
-- =====================================================================

create function create_meetup_vote(p_room uuid, p_title text, p_candidates jsonb)
returns uuid
language plpgsql security definer set search_path = public as $$
declare
    new_id   uuid;
    n        int := coalesce(jsonb_array_length(p_candidates), 0);
    minutes  int;
begin
    if auth.uid() is null or not is_room_member(p_room, auth.uid()) then
        raise exception '이 방에서 투표를 만들 수 없어요';
    end if;
    if n < 2 or n > 5 then
        raise exception '후보 시간은 2~5개여야 해요';
    end if;
    -- 한 방에 진행 중인 투표는 하나만 (채팅 목록의 "모임 투표중" 배지와 맞춘다)
    if exists (select 1 from meetups where room_id = p_room and status = 'voting') then
        raise exception '이미 진행 중인 투표가 있어요';
    end if;

    select greatest(30, least(240,
               extract(epoch from ((c->>'end_at')::timestamptz - (c->>'start_at')::timestamptz))::int / 60))
      into minutes
      from jsonb_array_elements(p_candidates) c
     limit 1;

    insert into meetups (room_id, title, period_start, period_end, duration_min, created_by)
    select p_room,
           coalesce(nullif(trim(p_title), ''), '모임'),
           min(((c->>'start_at')::timestamptz at time zone 'Asia/Seoul')::date),
           max(((c->>'start_at')::timestamptz at time zone 'Asia/Seoul')::date),
           minutes,
           auth.uid()
      from jsonb_array_elements(p_candidates) c
    returning id into new_id;

    insert into meetup_candidates (meetup_id, start_at, end_at, score, available_count, reason)
    select new_id,
           (c->>'start_at')::timestamptz,
           (c->>'end_at')::timestamptz,
           coalesce((c->>'score')::numeric, 0),
           coalesce((c->>'available_count')::int, 0),
           nullif(c->>'reason', '')
      from jsonb_array_elements(p_candidates) c;

    insert into messages (room_id, sender_id, content, card_type, card_payload)
    values (p_room, null, '모임 시간 투표를 열었어! 가능한 시간을 모두 골라 줘 🗳️', 'meetup_vote',
            jsonb_build_object('meetup_id', new_id));

    return new_id;
end $$;

revoke execute on function create_meetup_vote(uuid, text, jsonb) from public, anon;
grant execute on function create_meetup_vote(uuid, text, jsonb) to authenticated;
