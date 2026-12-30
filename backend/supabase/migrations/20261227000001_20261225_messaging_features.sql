-- Pulse Messenger 1.4.0 migration for existing Supabase projects.
-- Run as project owner after the original Pulse Messenger schema.

create table if not exists public.pinned_messages (
    id uuid primary key default gen_random_uuid(),
    chat_id uuid not null references public.chats(id) on delete cascade,
    message_id uuid not null unique references public.messages(id) on delete cascade,
    pinned_by uuid not null references auth.users(id) on delete cascade,
    created_at timestamptz not null default now()
);

create table if not exists public.user_presence (
    user_id uuid primary key references auth.users(id) on delete cascade,
    is_online boolean not null default false,
    last_seen_at timestamptz not null default now(),
    show_online_status boolean not null default true,
    show_last_seen boolean not null default true,
    updated_at timestamptz not null default now()
);

create index if not exists idx_pinned_messages_chat
    on public.pinned_messages(chat_id, created_at desc);
create index if not exists idx_user_presence_last_seen
    on public.user_presence(last_seen_at desc);

alter table public.pinned_messages enable row level security;
alter table public.user_presence enable row level security;

drop policy if exists pinned_messages_read_members on public.pinned_messages;
create policy pinned_messages_read_members on public.pinned_messages
    for select to authenticated using (public.is_chat_member(chat_id));

drop policy if exists pinned_messages_add_members on public.pinned_messages;
create policy pinned_messages_add_members on public.pinned_messages
    for insert to authenticated with check (
        pinned_by = auth.uid()
        and public.is_chat_member(chat_id)
        and exists (
            select 1 from public.messages m
            where m.id = pinned_messages.message_id
              and m.chat_id = pinned_messages.chat_id
        )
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

drop policy if exists user_presence_read_shared_chats on public.user_presence;
create policy user_presence_read_shared_chats on public.user_presence
    for select to authenticated using (
        user_id = auth.uid() or exists (
            select 1 from public.chat_members mine
            join public.chat_members theirs on theirs.chat_id = mine.chat_id
            where mine.user_id = auth.uid()
              and theirs.user_id = user_presence.user_id
        )
    );

drop policy if exists user_presence_insert_self on public.user_presence;
create policy user_presence_insert_self on public.user_presence
    for insert to authenticated with check (user_id = auth.uid());

drop policy if exists user_presence_update_self on public.user_presence;
create policy user_presence_update_self on public.user_presence
    for update to authenticated using (user_id = auth.uid())
    with check (user_id = auth.uid());

grant select, insert, delete on public.pinned_messages to authenticated;
grant select, insert, update on public.user_presence to authenticated;

do $$
begin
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
