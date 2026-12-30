-- Per-account chat organization. These preferences never alter shared chat metadata.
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
create policy chat_user_settings_select_self_member
on public.chat_user_settings for select to authenticated
using (
    user_id = auth.uid()
    and exists (
        select 1 from public.chat_members cm
        where cm.chat_id = chat_user_settings.chat_id and cm.user_id = auth.uid()
    )
);

drop policy if exists chat_user_settings_insert_self_member on public.chat_user_settings;
create policy chat_user_settings_insert_self_member
on public.chat_user_settings for insert to authenticated
with check (
    user_id = auth.uid()
    and exists (
        select 1 from public.chat_members cm
        where cm.chat_id = chat_user_settings.chat_id and cm.user_id = auth.uid()
    )
);

drop policy if exists chat_user_settings_update_self_member on public.chat_user_settings;
create policy chat_user_settings_update_self_member
on public.chat_user_settings for update to authenticated
using (
    user_id = auth.uid()
    and exists (
        select 1 from public.chat_members cm
        where cm.chat_id = chat_user_settings.chat_id and cm.user_id = auth.uid()
    )
)
with check (
    user_id = auth.uid()
    and exists (
        select 1 from public.chat_members cm
        where cm.chat_id = chat_user_settings.chat_id and cm.user_id = auth.uid()
    )
);

grant select, insert, update on public.chat_user_settings to authenticated;
revoke all on public.chat_user_settings from anon;
