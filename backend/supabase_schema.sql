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

create index if not exists idx_chat_members_user on public.chat_members(user_id, chat_id);
create index if not exists idx_messages_chat_created on public.messages(chat_id, created_at desc);
create index if not exists idx_messages_sender on public.messages(sender_id);
create index if not exists idx_attachments_message on public.message_attachments(message_id);
create index if not exists idx_profiles_display_name on public.profiles using gin (to_tsvector('simple', display_name));

-- Automatically create a public profile when an Auth user is registered.
create or replace function public.handle_new_auth_user()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
    insert into public.profiles (id, username, display_name)
    values (
        new.id,
        lower(regexp_replace(coalesce(nullif(split_part(coalesce(new.email, ''), '@', 1), ''), 'user'), '[^a-z0-9_]+', '_', 'g')) || '_' || left(new.id::text, 8),
        coalesce(nullif(new.raw_user_meta_data ->> 'display_name', ''), nullif(split_part(coalesce(new.email, ''), '@', 1), ''), 'Пользователь')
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

-- Enable Postgres Changes for the messages table. This is required for the
-- first Realtime implementation in the Android client.
do $$
begin
    alter publication supabase_realtime add table public.messages;
exception
    when duplicate_object then null;
    when undefined_object then
        raise notice 'supabase_realtime publication not found; enable it from the Supabase Dashboard';
end;
$$;
