-- Group-call moderation and explicit removal state.
alter table public.group_call_participants
  add column if not exists is_banned boolean not null default false;

create index if not exists idx_group_call_participants_active
  on public.group_call_participants(room_id, joined_at)
  where left_at is null and is_banned = false;

-- Only Edge Functions using the service role may change conference roles or bans.
revoke insert, update, delete on public.group_call_participants from anon, authenticated;
