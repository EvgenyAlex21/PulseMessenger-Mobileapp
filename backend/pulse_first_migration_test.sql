BEGIN;

-- Pulse Messenger backend schema for Supabase Postgres.
-- Run in Supabase SQL Editor as project owner. Never ship service_role keys in the Android app.

create extension if not exists pgcrypto;

create table if not exists public.profiles (
    id uuid primary key references auth.users(id) on delete cascade,
    username text unique,
    display_name text not null default 'Пользователь',
    avatar_url text,
    bio text,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table if not exists public.chats (
    id uuid primary key default gen_random_uuid(),
    type text not null check (type in ('personal', 'group', 'channel')),
    title text,
    photo_url text,
    created_by uuid not null references auth.users(id),
    created_at timestamptz not null default now()
);

create table if not exists public.chat_members (
    chat_id uuid not null references public.chats(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    role text not null default 'member' check (role in ('owner', 'admin', 'member')),
    joined_at timestamptz not null default now(),
    last_read_at timestamptz,
    primary key (chat_id, user_id)
);

create table if not exists public.messages (
    id uuid primary key default gen_random_uuid(),
    chat_id uuid not null references public.chats(id) on delete cascade,
    sender_id uuid not null references auth.users(id),
    body text,
    message_type text not null default 'text'
        check (message_type in ('text', 'image', 'video', 'audio', 'file', 'voice', 'system')),
    reply_to uuid references public.messages(id) on delete set null,
    edited_at timestamptz,
    deleted_at timestamptz,
    created_at timestamptz not null default now(),
    constraint messages_body_or_system check (body is not null or message_type in ('image', 'video', 'audio', 'file', 'voice', 'system'))
);

-- Keep this migration idempotent for projects that already ran an earlier schema version.
alter table public.messages drop constraint if exists messages_message_type_check;
alter table public.messages add constraint messages_message_type_check
    check (message_type in ('text', 'image', 'video', 'audio', 'file', 'voice', 'system'));
alter table public.messages drop constraint if exists messages_body_or_system;
alter table public.messages add constraint messages_body_or_system
    check (body is not null or message_type in ('image', 'video', 'audio', 'file', 'voice', 'system'));

create table if not exists public.message_attachments (
    id uuid primary key default gen_random_uuid(),
    message_id uuid not null references public.messages(id) on delete cascade,
    storage_path text not null,
    file_name text not null,
    mime_type text,
    size_bytes bigint,
    created_at timestamptz not null default now()
);

create table if not exists public.message_reactions (
    message_id uuid not null references public.messages(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    reaction text not null,
    created_at timestamptz not null default now(),
    primary key (message_id, user_id, reaction)
);

-- Message pinning, per-chat. A chat member can read pins; only the member who
-- pinned an item (or a chat owner/admin) can remove it.
create table if not exists public.pinned_messages (
    id uuid primary key default gen_random_uuid(),
    chat_id uuid not null references public.chats(id) on delete cascade,
    message_id uuid not null unique references public.messages(id) on delete cascade,
    pinned_by uuid not null references auth.users(id) on delete cascade,
    created_at timestamptz not null default now()
);

-- Lightweight online/last-seen state. Typing events use Supabase Realtime
-- Broadcast and are ephemeral; no message history is stored for them.
create table if not exists public.user_presence (
    user_id uuid primary key references auth.users(id) on delete cascade,
    is_online boolean not null default false,
    last_seen_at timestamptz not null default now(),
    show_online_status boolean not null default true,
    show_last_seen boolean not null default true,
    updated_at timestamptz not null default now()
);

-- Pulse Messenger 1.6.0: authenticated 1:1 WebRTC call signaling.
-- Run in Supabase SQL Editor. Signaling rows contain SDP/ICE only; media stays peer-to-peer.

create table if not exists public.call_sessions (
    id uuid primary key default gen_random_uuid(),
    caller_id uuid not null references auth.users(id) on delete cascade,
    callee_id uuid not null references auth.users(id) on delete cascade,
    call_type text not null check (call_type in ('audio', 'video')),
    status text not null default 'ringing'
        check (status in ('ringing', 'accepted', 'rejected', 'ended', 'missed')),
    offer_sdp text,
    answer_sdp text,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    ended_at timestamptz,
    constraint call_sessions_not_self check (caller_id <> callee_id)
);

create table if not exists public.call_ice_candidates (
    id bigint generated always as identity primary key,
    call_id uuid not null references public.call_sessions(id) on delete cascade,
    sender_id uuid not null references auth.users(id) on delete cascade,
    target_id uuid not null references auth.users(id) on delete cascade,
    candidate text not null,
    sdp_mid text,
    sdp_mline_index integer not null default 0,
    created_at timestamptz not null default now(),
    constraint call_ice_not_self check (sender_id <> target_id)
);

create index if not exists idx_call_sessions_callee_status
    on public.call_sessions(callee_id, status, created_at desc);
create index if not exists idx_call_sessions_caller_status
    on public.call_sessions(caller_id, status, created_at desc);
create index if not exists idx_call_ice_target_call_id
    on public.call_ice_candidates(target_id, call_id, id);

alter table public.call_sessions enable row level security;
alter table public.call_ice_candidates enable row level security;

-- A call may only be initiated between members of an existing personal chat.
drop policy if exists call_sessions_insert_chat_members on public.call_sessions;
create policy call_sessions_insert_chat_members on public.call_sessions
for insert to authenticated
with check (
    caller_id = auth.uid()
    and status = 'ringing'
    and offer_sdp is null
    and answer_sdp is null
    and ended_at is null
    and exists (
        select 1
          from public.chats c
         where c.type = 'personal'
           and exists (select 1 from public.chat_members a where a.chat_id = c.id and a.user_id = auth.uid())
           and exists (select 1 from public.chat_members b where b.chat_id = c.id and b.user_id = callee_id)
    )
);

drop policy if exists call_sessions_read_participants on public.call_sessions;
create policy call_sessions_read_participants on public.call_sessions
for select to authenticated
using (caller_id = auth.uid() or callee_id = auth.uid());

drop policy if exists call_sessions_update_participants on public.call_sessions;
create policy call_sessions_update_participants on public.call_sessions
for update to authenticated
using (caller_id = auth.uid() or callee_id = auth.uid())
with check (caller_id = auth.uid() or callee_id = auth.uid());

-- Each ICE candidate can only be sent by one participant to the other participant.
drop policy if exists call_ice_read_participants on public.call_ice_candidates;
create policy call_ice_read_participants on public.call_ice_candidates
for select to authenticated
using (
    exists (
        select 1 from public.call_sessions s
        where s.id = call_id and (s.caller_id = auth.uid() or s.callee_id = auth.uid())
    )
);

drop policy if exists call_ice_insert_sender on public.call_ice_candidates;
create policy call_ice_insert_sender on public.call_ice_candidates
for insert to authenticated
with check (
    sender_id = auth.uid()
    and exists (
        select 1 from public.call_sessions s
        where s.id = call_id
          and ((s.caller_id = auth.uid() and s.callee_id = target_id)
            or (s.callee_id = auth.uid() and s.caller_id = target_id))
          and s.status in ('ringing', 'accepted')
    )
);

-- Do not allow the Android client to rewrite participant identity or call type.
revoke all on public.call_sessions from authenticated;
grant select on public.call_sessions to authenticated;
grant insert (caller_id, callee_id, call_type, status) on public.call_sessions to authenticated;
grant update (status, offer_sdp, answer_sdp) on public.call_sessions to authenticated;
revoke all on public.call_ice_candidates from authenticated;
grant select on public.call_ice_candidates to authenticated;
grant insert (call_id, sender_id, target_id, candidate, sdp_mid, sdp_mline_index)
    on public.call_ice_candidates to authenticated;


create index if not exists idx_pinned_messages_chat on public.pinned_messages(chat_id, created_at desc);
create index if not exists idx_user_presence_last_seen on public.user_presence(last_seen_at desc);

-- Per-user delivery/read receipts for each message. The sender receives an
-- immediate sender receipt; recipients are updated by the mark_* RPCs.
create table if not exists public.message_receipts (
    message_id uuid not null references public.messages(id) on delete cascade,
    chat_id uuid not null references public.chats(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    delivered_at timestamptz,
    read_at timestamptz,
    primary key (message_id, user_id)
);

-- Keep existing installs compatible and make Realtime receipt events filterable per chat.
alter table public.message_receipts
    add column if not exists chat_id uuid references public.chats(id) on delete cascade;
update public.message_receipts r
   set chat_id = m.chat_id
  from public.messages m
 where r.message_id = m.id
   and r.chat_id is null;
alter table public.message_receipts alter column chat_id set not null;

-- FCM device tokens are private to the owning account and never exposed to
-- other chat members. The Edge Function uses the service role to fan out.
create table if not exists public.push_tokens (
    token text primary key,
    user_id uuid not null references auth.users(id) on delete cascade,
    platform text not null default 'android' check (platform in ('android', 'ios', 'web')),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create index if not exists idx_chat_members_user on public.chat_members(user_id, chat_id);
create index if not exists idx_messages_chat_created on public.messages(chat_id, created_at desc);
create index if not exists idx_messages_sender on public.messages(sender_id);
create index if not exists idx_attachments_message on public.message_attachments(message_id);
create index if not exists idx_message_receipts_user on public.message_receipts(user_id, message_id);
create index if not exists idx_message_receipts_chat on public.message_receipts(chat_id, message_id);
create index if not exists idx_push_tokens_user on public.push_tokens(user_id);

-- Backfill receipt rows for messages created before this migration was applied.
insert into public.message_receipts(message_id, chat_id, user_id, delivered_at, read_at)
select m.id, m.chat_id, cm.user_id,
       case when cm.user_id = m.sender_id then m.created_at else null end,
       case when cm.user_id = m.sender_id then m.created_at else null end
from public.messages m
join public.chat_members cm on cm.chat_id = m.chat_id
on conflict (message_id, user_id) do nothing;
create index if not exists idx_profiles_display_name on public.profiles using gin (to_tsvector('simple', display_name));

-- Automatically create a public profile when an Auth user is registered.
create or replace function public.handle_new_auth_user()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    base_username text;
    profile_display_name text;
begin
    base_username := lower(regexp_replace(
        coalesce(nullif(split_part(coalesce(new.email, ''), '@', 1), ''), 'user'),
        '[^a-z0-9_]+', '_', 'g'
    ));
    base_username := left(trim(both '_' from base_username), 15);
    if base_username = '' then
        base_username := 'user';
    end if;
    profile_display_name := left(btrim(coalesce(
        nullif(btrim(new.raw_user_meta_data ->> 'display_name'), ''),
        nullif(split_part(coalesce(new.email, ''), '@', 1), ''),
        'Пользователь'
    )), 50);
    if profile_display_name = '' then
        profile_display_name := 'Пользователь';
    end if;

    insert into public.profiles (id, username, display_name)
    values (
        new.id,
        base_username || '_' || left(new.id::text, 8),
        profile_display_name
    )
    on conflict (id) do nothing;
    return new;
end;
$$;
drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
after insert on auth.users
for each row execute procedure public.handle_new_auth_user();

create or replace function public.set_updated_at()
returns trigger
language plpgsql
set search_path = public, pg_temp
as $$
begin
    new.updated_at = now();
    return new;
end;
$$;

drop trigger if exists profiles_set_updated_at on public.profiles;
create trigger profiles_set_updated_at
before update on public.profiles
for each row execute procedure public.set_updated_at();

-- SECURITY DEFINER and a fixed search_path prevent recursive RLS evaluation
-- when policies need to check chat membership.
create or replace function public.is_chat_member(target_chat_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public, pg_temp
set row_security = off
as $$
    select exists (
        select 1
        from public.chat_members cm
        where cm.chat_id = target_chat_id
          and cm.user_id = auth.uid()
    );
$$;

revoke all on function public.is_chat_member(uuid) from public;
grant execute on function public.is_chat_member(uuid) to authenticated;

-- Seed receipt rows immediately after a message is created.
create or replace function public.seed_message_receipts()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
set row_security = off
as $$
begin
    insert into public.message_receipts(message_id, chat_id, user_id, delivered_at, read_at)
    select new.id, new.chat_id, cm.user_id,
           case when cm.user_id = new.sender_id then now() else null end,
           case when cm.user_id = new.sender_id then now() else null end
    from public.chat_members cm
    where cm.chat_id = new.chat_id
    on conflict (message_id, user_id) do nothing;
    return new;
end;
$$;

drop trigger if exists messages_seed_receipts on public.messages;
create trigger messages_seed_receipts
after insert on public.messages
for each row execute procedure public.seed_message_receipts();

create or replace function public.mark_chat_delivered(p_chat_id uuid)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
set row_security = off
as $$
begin
    if auth.uid() is null or not public.is_chat_member(p_chat_id) then
        raise exception 'Chat membership required' using errcode = '42501';
    end if;
    update public.message_receipts r
       set delivered_at = coalesce(r.delivered_at, now())
      from public.messages m
     where r.message_id = m.id
       and r.chat_id = p_chat_id
       and m.chat_id = p_chat_id
       and m.sender_id <> auth.uid()
       and r.user_id = auth.uid();
end;
$$;

create or replace function public.mark_chat_read(p_chat_id uuid)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
set row_security = off
as $$
begin
    if auth.uid() is null or not public.is_chat_member(p_chat_id) then
        raise exception 'Chat membership required' using errcode = '42501';
    end if;
    update public.message_receipts r
       set delivered_at = coalesce(r.delivered_at, now()),
           read_at = coalesce(r.read_at, now())
      from public.messages m
     where r.message_id = m.id
       and r.chat_id = p_chat_id
       and m.chat_id = p_chat_id
       and m.sender_id <> auth.uid()
       and r.user_id = auth.uid();
end;
$$;

revoke all on function public.mark_chat_delivered(uuid) from public;
revoke all on function public.mark_chat_read(uuid) from public;
grant execute on function public.mark_chat_delivered(uuid) to authenticated;
grant execute on function public.mark_chat_read(uuid) to authenticated;

create or replace function public.mark_all_chats_delivered()
returns void
language plpgsql
security definer
set search_path = public, pg_temp
set row_security = off
as $$
begin
    if auth.uid() is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;
    update public.message_receipts r
       set delivered_at = coalesce(r.delivered_at, now())
      from public.messages m
     where r.message_id = m.id
       and r.chat_id = m.chat_id
       and r.user_id = auth.uid()
       and m.sender_id <> auth.uid()
       and public.is_chat_member(m.chat_id);
end;
$$;
revoke all on function public.mark_all_chats_delivered() from public;
grant execute on function public.mark_all_chats_delivered() to authenticated;

-- All membership creation goes through this function, so a client cannot
-- add arbitrary users to chats by inserting rows directly.
create or replace function public.create_chat(
    p_type text,
    p_title text default null,
    p_member_ids uuid[] default '{}'::uuid[]
)
returns uuid
language plpgsql
security definer
set search_path = public, pg_temp
set row_security = off
as $$
declare
    actor uuid := auth.uid();
    normalized_members uuid[];
    valid_members integer;
    created_chat_id uuid;
begin
    if actor is null then
        raise exception 'Authentication required' using errcode = '28000';
    end if;
    if p_type is null or p_type not in ('personal', 'group', 'channel') then
        raise exception 'Unsupported chat type' using errcode = '22023';
    end if;
    if p_type in ('group', 'channel') and nullif(trim(p_title), '') is null then
        raise exception 'A group or channel must have a title' using errcode = '22023';
    end if;

    select array_agg(distinct member_id order by member_id)
    into normalized_members
    from unnest(coalesce(p_member_ids, '{}'::uuid[]) || array[actor]) as input(member_id);

    if normalized_members is null or cardinality(normalized_members) < 2 then
        raise exception 'A chat must have at least two members' using errcode = '22023';
    end if;
    if cardinality(normalized_members) > 250 then
        raise exception 'A chat cannot have more than 250 members in this version' using errcode = '22023';
    end if;
    if p_type = 'personal' and cardinality(normalized_members) <> 2 then
        raise exception 'A personal chat must have exactly two members' using errcode = '22023';
    end if;

    select count(*) into valid_members
    from auth.users u
    where u.id = any(normalized_members);
    if valid_members <> cardinality(normalized_members) then
        raise exception 'One or more users do not exist' using errcode = '22023';
    end if;

    if p_type = 'personal' then
        select c.id into created_chat_id
        from public.chats c
        where c.type = 'personal'
          and (select count(*) from public.chat_members cm where cm.chat_id = c.id) = 2
          and (select count(*) from public.chat_members cm where cm.chat_id = c.id and cm.user_id = any(normalized_members)) = 2
        limit 1;
        if created_chat_id is not null then
            return created_chat_id;
        end if;
    end if;

    insert into public.chats(type, title, created_by)
    values (p_type, nullif(trim(p_title), ''), actor)
    returning id into created_chat_id;

    insert into public.chat_members(chat_id, user_id, role)
    select created_chat_id, member_id,
           case when member_id = actor then 'owner' else 'member' end
    from unnest(normalized_members) as members(member_id);

    return created_chat_id;
end;
$$;

revoke all on function public.create_chat(text, text, uuid[]) from public;
grant execute on function public.create_chat(text, text, uuid[]) to authenticated;

-- Row level security.
alter table public.profiles enable row level security;
alter table public.chats enable row level security;
alter table public.chat_members enable row level security;
alter table public.messages enable row level security;
alter table public.message_attachments enable row level security;
alter table public.message_reactions enable row level security;
alter table public.message_receipts enable row level security;
alter table public.push_tokens enable row level security;
alter table public.pinned_messages enable row level security;
alter table public.user_presence enable row level security;

-- Profiles: searchable within the signed-in user base; users update only themselves.
drop policy if exists profiles_read_authenticated on public.profiles;
create policy profiles_read_authenticated on public.profiles
    for select to authenticated using (true);
drop policy if exists profiles_insert_self on public.profiles;
create policy profiles_insert_self on public.profiles
    for insert to authenticated with check (id = auth.uid());
drop policy if exists profiles_update_self on public.profiles;
create policy profiles_update_self on public.profiles
    for update to authenticated using (id = auth.uid()) with check (id = auth.uid());

-- Chats are visible only to members. Creation/membership is done by create_chat().
drop policy if exists chats_read_members on public.chats;
create policy chats_read_members on public.chats
    for select to authenticated using (public.is_chat_member(id));
drop policy if exists chats_update_owner on public.chats;
create policy chats_update_owner on public.chats
    for update to authenticated using (
        exists (select 1 from public.chat_members cm where cm.chat_id = id and cm.user_id = auth.uid() and cm.role in ('owner', 'admin'))
    ) with check (
        exists (select 1 from public.chat_members cm where cm.chat_id = id and cm.user_id = auth.uid() and cm.role in ('owner', 'admin'))
    );

-- Membership is readable only by members. A user can update only their own read cursor
-- or leave a chat; there is no direct client-side INSERT policy.
drop policy if exists chat_members_read_members on public.chat_members;
create policy chat_members_read_members on public.chat_members
    for select to authenticated using (public.is_chat_member(chat_id));
drop policy if exists chat_members_update_read_cursor on public.chat_members;
create policy chat_members_update_read_cursor on public.chat_members
    for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());
drop policy if exists chat_members_leave_self on public.chat_members;
create policy chat_members_leave_self on public.chat_members
    for delete to authenticated using (user_id = auth.uid());
revoke update on public.chat_members from authenticated;
grant update (last_read_at) on public.chat_members to authenticated;

-- Messages: members can read; authenticated users can send only as themselves.
drop policy if exists messages_read_members on public.messages;
create policy messages_read_members on public.messages
    for select to authenticated using (public.is_chat_member(chat_id));
drop policy if exists messages_send_members on public.messages;
create policy messages_send_members on public.messages
    for insert to authenticated with check (
        sender_id = auth.uid()
        and public.is_chat_member(chat_id)
        and exists (
            select 1
            from public.chats c
            join public.chat_members cm on cm.chat_id = c.id
            where c.id = public.messages.chat_id
              and cm.user_id = auth.uid()
              and (c.type <> 'channel' or cm.role in ('owner', 'admin'))
        )
    );
drop policy if exists messages_edit_own on public.messages;
create policy messages_edit_own on public.messages
    for update to authenticated using (sender_id = auth.uid() and public.is_chat_member(chat_id))
    with check (sender_id = auth.uid() and public.is_chat_member(chat_id));
revoke update on public.messages from authenticated;
grant update (body, edited_at, deleted_at) on public.messages to authenticated;

-- Attachment metadata and reactions follow access to their parent message.
drop policy if exists attachments_read_chat_members on public.message_attachments;
create policy attachments_read_chat_members on public.message_attachments
    for select to authenticated using (
        exists (select 1 from public.messages m where m.id = message_id and public.is_chat_member(m.chat_id))
    );
drop policy if exists attachments_add_chat_members on public.message_attachments;
create policy attachments_add_chat_members on public.message_attachments
    for insert to authenticated with check (
        exists (select 1 from public.messages m where m.id = message_id and m.sender_id = auth.uid() and public.is_chat_member(m.chat_id))
    );

drop policy if exists reactions_read_chat_members on public.message_reactions;
create policy reactions_read_chat_members on public.message_reactions
    for select to authenticated using (
        exists (select 1 from public.messages m where m.id = message_id and public.is_chat_member(m.chat_id))
    );
drop policy if exists reactions_add_self on public.message_reactions;
create policy reactions_add_self on public.message_reactions
    for insert to authenticated with check (
        user_id = auth.uid() and exists (
            select 1 from public.messages m where m.id = message_id and public.is_chat_member(m.chat_id)
        )
    );
drop policy if exists reactions_remove_self on public.message_reactions;
create policy reactions_remove_self on public.message_reactions
    for delete to authenticated using (user_id = auth.uid());


-- Pins are scoped to a chat and cannot be forged as another user.
drop policy if exists pinned_messages_read_members on public.pinned_messages;
create policy pinned_messages_read_members on public.pinned_messages
    for select to authenticated using (public.is_chat_member(chat_id));
drop policy if exists pinned_messages_add_members on public.pinned_messages;
create policy pinned_messages_add_members on public.pinned_messages
    for insert to authenticated with check (
        pinned_by = auth.uid()
        and public.is_chat_member(chat_id)
        and exists (select 1 from public.messages m where m.id = pinned_messages.message_id and m.chat_id = pinned_messages.chat_id)
    );
drop policy if exists pinned_messages_remove_self_or_admin on public.pinned_messages;
create policy pinned_messages_remove_self_or_admin on public.pinned_messages
    for delete to authenticated using (
        pinned_by = auth.uid() or exists (
            select 1 from public.chat_members cm
             where cm.chat_id = pinned_messages.chat_id
               and cm.user_id = auth.uid()
               and cm.role in ('owner', 'admin')
        )
    );

-- A user's presence can be read by themselves and members of a shared chat.
drop policy if exists user_presence_read_shared_chats on public.user_presence;
create policy user_presence_read_shared_chats on public.user_presence
    for select to authenticated using (
        user_id = auth.uid() or exists (
            select 1 from public.chat_members mine
            join public.chat_members theirs on theirs.chat_id = mine.chat_id
            where mine.user_id = auth.uid() and theirs.user_id = user_presence.user_id
        )
    );
drop policy if exists user_presence_insert_self on public.user_presence;
create policy user_presence_insert_self on public.user_presence
    for insert to authenticated with check (user_id = auth.uid());
drop policy if exists user_presence_update_self on public.user_presence;
create policy user_presence_update_self on public.user_presence
    for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());

-- Receipts can be read by chat members; only the recipient can mutate their
-- own delivery/read timestamps through explicit column grants.
drop policy if exists receipts_read_chat_members on public.message_receipts;
create policy receipts_read_chat_members on public.message_receipts
    for select to authenticated using (
        exists (select 1 from public.messages m where m.id = message_id and public.is_chat_member(m.chat_id))
    );
drop policy if exists receipts_update_self on public.message_receipts;
create policy receipts_update_self on public.message_receipts
    for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());

-- Device tokens are visible and writable only by their owner.
drop policy if exists push_tokens_read_self on public.push_tokens;
create policy push_tokens_read_self on public.push_tokens
    for select to authenticated using (user_id = auth.uid());
drop policy if exists push_tokens_insert_self on public.push_tokens;
create policy push_tokens_insert_self on public.push_tokens
    for insert to authenticated with check (user_id = auth.uid());
drop policy if exists push_tokens_update_self on public.push_tokens;
create policy push_tokens_update_self on public.push_tokens
    for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());
drop policy if exists push_tokens_delete_self on public.push_tokens;
create policy push_tokens_delete_self on public.push_tokens
    for delete to authenticated using (user_id = auth.uid());

-- Private Storage bucket for chat uploads. Object names must start with the chat UUID:
-- <chat-uuid>/<generated-file-name>. Do not make this bucket public.
insert into storage.buckets(id, name, public, file_size_limit)
values ('pulse-media', 'pulse-media', false, 31457280)
on conflict (id) do update set
    public = false,
    file_size_limit = 31457280;

drop policy if exists pulse_media_read_members on storage.objects;
create policy pulse_media_read_members on storage.objects
    for select to authenticated using (
        bucket_id = 'pulse-media'
        and public.is_chat_member((storage.foldername(name))[1]::uuid)
    );
drop policy if exists pulse_media_upload_members on storage.objects;
create policy pulse_media_upload_members on storage.objects
    for insert to authenticated with check (
        bucket_id = 'pulse-media'
        and public.is_chat_member((storage.foldername(name))[1]::uuid)
    );
drop policy if exists pulse_media_delete_own on storage.objects;
create policy pulse_media_delete_own on storage.objects
    for delete to authenticated using (
        bucket_id = 'pulse-media'
        and owner_id = auth.uid()::text
    );

-- Public profile avatars live in a separate bucket from private chat attachments.
insert into storage.buckets(id, name, public, file_size_limit, allowed_mime_types)
values ('pulse-avatars', 'pulse-avatars', true, 5242880,
        array['image/jpeg', 'image/png', 'image/webp', 'image/gif', 'image/heic', 'image/heif', 'image/bmp'])
on conflict (id) do update set
    public = true,
    file_size_limit = 5242880,
    allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists pulse_avatars_read_public on storage.objects;
create policy pulse_avatars_read_public on storage.objects
    for select to public using (bucket_id = 'pulse-avatars');
drop policy if exists pulse_avatars_insert_self on storage.objects;
create policy pulse_avatars_insert_self on storage.objects
    for insert to authenticated with check (
        bucket_id = 'pulse-avatars' and (storage.foldername(name))[1] = auth.uid()::text
    );
drop policy if exists pulse_avatars_delete_self on storage.objects;
create policy pulse_avatars_delete_self on storage.objects
    for delete to authenticated using (
        bucket_id = 'pulse-avatars' and (storage.foldername(name))[1] = auth.uid()::text
    );

-- Profile input constraints are also repeated in the versioned upgrade migration.
do $$ begin
    alter table public.profiles add constraint profiles_username_format
        check (username is null or username ~ '^[a-z0-9_]{3,24}$');
exception when duplicate_object then null; end; $$;
do $$ begin
    alter table public.profiles add constraint profiles_display_name_length
        check (char_length(btrim(display_name)) between 1 and 50);
exception when duplicate_object then null; end; $$;
do $$ begin
    alter table public.profiles add constraint profiles_bio_length
        check (bio is null or char_length(bio) <= 160);
exception when duplicate_object then null; end; $$;
create unique index if not exists idx_profiles_username_lower
    on public.profiles (lower(username)) where username is not null;

-- Set ended_at and updated_at consistently when call status changes.
create or replace function public.touch_call_session()
returns trigger language plpgsql as $$
begin
    if new.caller_id <> old.caller_id or new.callee_id <> old.callee_id or new.call_type <> old.call_type then
        raise exception 'Call participants and call type are immutable';
    end if;
    if new.offer_sdp is distinct from old.offer_sdp
       and (auth.uid() <> old.caller_id or old.status <> 'ringing' or old.offer_sdp is not null) then
        raise exception 'Only the caller may set the initial offer';
    end if;
    if new.answer_sdp is distinct from old.answer_sdp
       and (auth.uid() <> old.callee_id or old.status <> 'accepted' or old.answer_sdp is not null) then
        raise exception 'Only the callee may set the initial answer';
    end if;
    if new.status is distinct from old.status then
        if old.status = 'ringing' then
            if not ((auth.uid() = old.callee_id and new.status in ('accepted', 'rejected'))
                 or (auth.uid() = old.caller_id and new.status in ('ended', 'missed'))) then
                raise exception 'Invalid ringing call transition';
            end if;
        elsif old.status = 'accepted' then
            if new.status <> 'ended' or auth.uid() not in (old.caller_id, old.callee_id) then
                raise exception 'Invalid active call transition';
            end if;
        else
            raise exception 'A completed call cannot be changed';
        end if;
    end if;
    new.updated_at := now();
    if new.status in ('rejected', 'ended', 'missed') and old.status not in ('rejected', 'ended', 'missed') then
        new.ended_at := now();
    end if;
    return new;
end;
$$;
drop trigger if exists call_sessions_touch on public.call_sessions;
create trigger call_sessions_touch before update on public.call_sessions
for each row execute procedure public.touch_call_session();

-- Explicit SQL privileges; RLS policies above still decide which rows are visible.
grant select, insert, update on public.profiles to authenticated;
grant select on public.chats to authenticated;
revoke update on public.chats from authenticated;
grant update (title, photo_url) on public.chats to authenticated;
grant select, delete on public.chat_members to authenticated;
grant update (last_read_at) on public.chat_members to authenticated;
grant select, insert on public.messages to authenticated;
grant update (body, edited_at, deleted_at) on public.messages to authenticated;
grant select, insert on public.message_attachments to authenticated;
grant select, insert, delete on public.message_reactions to authenticated;
grant select, update on public.message_receipts to authenticated;
revoke update on public.message_receipts from authenticated;
grant update (delivered_at, read_at) on public.message_receipts to authenticated;
grant select, insert, update, delete on public.push_tokens to authenticated;
grant select, insert, delete on public.pinned_messages to authenticated;
grant select, insert, update on public.user_presence to authenticated;
grant select on public.call_sessions to authenticated;
grant insert (caller_id, callee_id, call_type, status) on public.call_sessions to authenticated;
grant update (status, offer_sdp, answer_sdp) on public.call_sessions to authenticated;
grant select on public.call_ice_candidates to authenticated;
grant insert (call_id, sender_id, target_id, candidate, sdp_mid, sdp_mline_index) on public.call_ice_candidates to authenticated;

-- Enable Postgres Changes for the messages table. This is required for the
-- first Realtime implementation in the Android client.
do $$
begin
    begin
        alter publication supabase_realtime add table public.messages;
    exception
        when duplicate_object then null;
        when undefined_object then raise notice 'supabase_realtime publication not found; enable it from the Supabase Dashboard';
    end;
    begin
        alter publication supabase_realtime add table public.message_receipts;
    exception
        when duplicate_object then null;
        when undefined_object then raise notice 'supabase_realtime publication not found; enable it from the Supabase Dashboard';
    end;
    begin
        alter publication supabase_realtime add table public.message_reactions;
    exception when duplicate_object then null;
    end;
    begin
        alter publication supabase_realtime add table public.pinned_messages;
    exception when duplicate_object then null;
    end;
end;
$$;


-- Personal inbox organization (4.29.0): archive, favorites, pinning and folders.
create table if not exists public.chat_user_settings (
    user_id uuid not null references auth.users(id) on delete cascade,
    chat_id uuid not null references public.chats(id) on delete cascade,
    is_archived boolean not null default false,
    is_favorite boolean not null default false,
    is_pinned boolean not null default false,
    folder_name text null,
    updated_at timestamptz not null default now(),
    primary key (user_id, chat_id),
    constraint chat_user_settings_folder_length check (folder_name is null or char_length(folder_name) between 1 and 32)
);
create index if not exists idx_chat_user_settings_user_archived
    on public.chat_user_settings(user_id, is_archived, is_pinned desc, updated_at desc);
create index if not exists idx_chat_user_settings_user_favorite
    on public.chat_user_settings(user_id, is_favorite) where is_favorite = true;
alter table public.chat_user_settings enable row level security;
drop policy if exists chat_user_settings_select_self_member on public.chat_user_settings;
create policy chat_user_settings_select_self_member on public.chat_user_settings for select to authenticated
using (user_id = auth.uid() and exists (select 1 from public.chat_members cm where cm.chat_id = chat_user_settings.chat_id and cm.user_id = auth.uid()));
drop policy if exists chat_user_settings_insert_self_member on public.chat_user_settings;
create policy chat_user_settings_insert_self_member on public.chat_user_settings for insert to authenticated
with check (user_id = auth.uid() and exists (select 1 from public.chat_members cm where cm.chat_id = chat_user_settings.chat_id and cm.user_id = auth.uid()));
drop policy if exists chat_user_settings_update_self_member on public.chat_user_settings;
create policy chat_user_settings_update_self_member on public.chat_user_settings for update to authenticated
using (user_id = auth.uid() and exists (select 1 from public.chat_members cm where cm.chat_id = chat_user_settings.chat_id and cm.user_id = auth.uid()))
with check (user_id = auth.uid() and exists (select 1 from public.chat_members cm where cm.chat_id = chat_user_settings.chat_id and cm.user_id = auth.uid()));
grant select, insert, update on public.chat_user_settings to authenticated;
revoke all on public.chat_user_settings from anon;


INSERT INTO supabase_migrations.schema_migrations (version)
VALUES ('20261227000000')
ON CONFLICT (version) DO NOTHING;

COMMIT;