-- Pulse Messenger 1.0.0: persistent group-call rooms for an SFU (LiveKit).
create table if not exists public.group_call_rooms (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats(id) on delete cascade,
  livekit_room text not null unique,
  status text not null default 'created' check (status in ('created','active','ended')),
  created_by uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  started_at timestamptz,
  ended_at timestamptz
);

create table if not exists public.group_call_participants (
  room_id uuid not null references public.group_call_rooms(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null default 'participant' check (role in ('host','moderator','participant')),
  joined_at timestamptz,
  left_at timestamptz,
  primary key (room_id, user_id)
);

create index if not exists idx_group_call_rooms_chat_status
  on public.group_call_rooms(chat_id, status, created_at desc);
create index if not exists idx_group_call_participants_user
  on public.group_call_participants(user_id, room_id);

alter table public.group_call_rooms enable row level security;
alter table public.group_call_participants enable row level security;

-- A user may view rooms only when they are a member of the associated chat.
drop policy if exists group_call_rooms_member_select on public.group_call_rooms;
create policy group_call_rooms_member_select on public.group_call_rooms
for select to authenticated using (
  exists (select 1 from public.chat_members cm
          where cm.chat_id = group_call_rooms.chat_id and cm.user_id = auth.uid())
);

drop policy if exists group_call_participants_member_select on public.group_call_participants;
create policy group_call_participants_member_select on public.group_call_participants
for select to authenticated using (
  exists (select 1 from public.group_call_rooms r
          join public.chat_members cm on cm.chat_id = r.chat_id
          where r.id = group_call_participants.room_id and cm.user_id = auth.uid())
);

-- Writes are intentionally server-only. Clients request tokens from the Edge Function;
-- service-role operations create/update rooms and participant presence after membership checks.
revoke insert, update, delete on public.group_call_rooms from anon, authenticated;
revoke insert, update, delete on public.group_call_participants from anon, authenticated;
grant select on public.group_call_rooms, public.group_call_participants to authenticated;
