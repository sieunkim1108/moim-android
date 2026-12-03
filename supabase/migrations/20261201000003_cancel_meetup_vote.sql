-- =====================================================================
-- 모임 투표 취소
-- 한 방에 진행 중인 투표는 하나뿐이라, 잘못 올렸으면 만든 사람이 취소하고 새로 올릴 수 있게 한다.
-- 1) meetup_status에 'cancelled' 추가 (지우지 않고 상태만 바꿔서 기록이 남는다)
-- 2) cancel_meetup_vote(p_meetup): 만든 사람만, 진행 중(voting)인 투표만 → cancelled + 방에 눈송이 안내
-- 3) 취소된 투표는 확정할 수 없게 막는다 (confirm_meetup은 그대로 두고 트리거로 검사)
-- Supabase 대시보드 → SQL Editor에서 이 파일 전체를 한 번 실행한다.
-- =====================================================================

alter type meetup_status add value if not exists 'cancelled';

create or replace function cancel_meetup_vote(p_meetup uuid)
returns void
language plpgsql security definer set search_path = public as $$
declare
    m meetups;
begin
    select * into m from meetups where id = p_meetup for update;
    if not found or not is_room_member(m.room_id, auth.uid()) then
        raise exception '이 투표를 취소할 수 없어요';
    end if;
    if m.created_by <> auth.uid() then
        raise exception '투표를 만든 사람만 취소할 수 있어요';
    end if;
    if m.status::text <> 'voting' then
        raise exception '진행 중인 투표만 취소할 수 있어요';
    end if;

    update meetups set status = 'cancelled'::text::meetup_status where id = p_meetup;

    insert into messages (room_id, sender_id, content)
    values (m.room_id, null, '모임 투표가 취소됐어요. 필요하면 새로 투표를 열어 줘 🙂');
end;
$$;
revoke execute on function cancel_meetup_vote(uuid) from public, anon;
grant execute on function cancel_meetup_vote(uuid) to authenticated;

-- 취소된 투표는 다시 진행 중으로 돌리거나 확정할 수 없다
create or replace function meetups_block_cancelled() returns trigger
language plpgsql as $$
begin
    if old.status::text = 'cancelled' and new.status::text <> 'cancelled' then
        raise exception '취소된 투표예요';
    end if;
    return new;
end;
$$;
drop trigger if exists meetups_block_cancelled on meetups;
create trigger meetups_block_cancelled before update on meetups
    for each row execute function meetups_block_cancelled();
