-- =====================================================================
-- 채팅방 사진 보내기
-- 1) messages.image_path: 사진 파일의 Storage 경로 (없으면 일반 글)
-- 2) Storage 'chat-photos' 버킷 (비공개): 경로는 chat-photos/<방 id>/<보낸 사람 uid>/<시각>.jpg
--    → 같은 방 멤버만 볼 수 있고, 올리기는 "내가 속한 방 / 내 uid 폴더"에만
--    → 앱은 볼 때마다 유효 시간이 있는 서명 주소(signed URL)를 받아서 보여 준다
-- 3) 메시지 작성 규칙: 사진 경로는 반드시 "<이 방 id>/<내 uid>/..." 여야 한다
-- 4) 채팅 목록(my_rooms)의 마지막 글이 사진이면 '사진'으로 보여 준다
-- Supabase 대시보드 → SQL Editor에서 이 파일 전체를 한 번 실행한다.
-- =====================================================================

alter table messages add column if not exists image_path text;

-- 비공개 버킷: 주소를 알아도 로그인한 같은 방 멤버가 아니면 못 본다. 5MB, 이미지 파일만.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('chat-photos', 'chat-photos', false, 5242880, array['image/jpeg', 'image/png', 'image/webp'])
on conflict (id) do nothing;

-- 폴더 이름(방 id)이 uuid 모양이 아니면 false (형 변환 오류로 정책이 터지지 않게)
create or replace function is_room_member_path(p_folder text, p_user uuid) returns boolean
language plpgsql stable security definer set search_path = public as $$
begin
    return is_room_member(p_folder::uuid, p_user);
exception when invalid_text_representation then
    return false;
end;
$$;
revoke execute on function is_room_member_path(text, uuid) from public, anon;
grant execute on function is_room_member_path(text, uuid) to authenticated;

-- 보기: 같은 방 멤버만
create policy "chat-photos: 같은 방 멤버만 보기" on storage.objects for select to authenticated
    using (bucket_id = 'chat-photos' and is_room_member_path((storage.foldername(name))[1], auth.uid()));
-- 올리기: 내가 속한 방의 내 uid 폴더에만
create policy "chat-photos: 내 폴더에 올리기" on storage.objects for insert to authenticated
    with check (
        bucket_id = 'chat-photos'
        and (storage.foldername(name))[2] = auth.uid()::text
        and is_room_member_path((storage.foldername(name))[1], auth.uid())
    );
-- 지우기: 내가 올린 사진만 (올리고 나서 메시지 저장이 실패했을 때 정리용)
create policy "chat-photos: 내 사진 지우기" on storage.objects for delete to authenticated
    using (bucket_id = 'chat-photos' and (storage.foldername(name))[2] = auth.uid()::text);

-- 메시지 작성 규칙에 사진 경로 검사 추가 (같은 이름의 정책을 지우고 다시 만든다)
drop policy if exists "messages: 멤버만 작성" on messages;
create policy "messages: 멤버만 작성" on messages for insert
    with check (
        sender_id = auth.uid()
        and is_room_member(room_id, auth.uid())
        and card_type is null
        and (image_path is null or image_path like room_id::text || '/' || auth.uid()::text || '/%')
    );

-- 채팅 목록: 마지막 글이 사진이면 '사진'
create or replace function my_rooms()
returns table (
    id uuid,
    name text,
    is_group boolean,
    members jsonb,            -- [{id, name, major, avatar_url}] (나 포함)
    last_sender_name text,    -- 눈송이 메시지는 '눈송이'
    last_content text,        -- 사진이면 '사진'
    last_at timestamptz,
    unread_count int,
    has_active_vote boolean
)
language sql stable security definer set search_path = public as $$
    select r.id,
           r.name,
           r.is_group,
           (select coalesce(jsonb_agg(jsonb_build_object(
                        'id', p.id, 'name', p.name, 'major', p.major, 'avatar_url', p.avatar_url
                    ) order by p.name), '[]'::jsonb)
              from room_members rm join profiles p on p.id = rm.user_id
             where rm.room_id = r.id),
           case when lm.id is null then null when lm.sender_id is null then '눈송이' else sp.name end,
           case when lm.image_path is not null and coalesce(lm.content, '') = '' then '사진'
                else coalesce(lm.content, '') end,
           coalesce(lm.created_at, r.created_at),
           (select count(*)::int from messages x
             where x.room_id = r.id and x.created_at > me.last_read_at
               and (x.sender_id is null or x.sender_id <> auth.uid())),
           exists (select 1 from meetups mt where mt.room_id = r.id and mt.status = 'voting')
    from chat_rooms r
    join room_members me on me.room_id = r.id and me.user_id = auth.uid()
    left join lateral (
        select * from messages m where m.room_id = r.id order by m.created_at desc limit 1
    ) lm on true
    left join profiles sp on sp.id = lm.sender_id
    order by coalesce(lm.created_at, r.created_at) desc
$$;
revoke execute on function my_rooms() from public, anon;
grant execute on function my_rooms() to authenticated;
