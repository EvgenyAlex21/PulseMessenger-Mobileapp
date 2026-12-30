-- Pulse Messenger 3.6.0: server-enforced group permissions.
-- Apply after 20261226_group_management.sql.

create table if not exists public.chat_group_settings (
    chat_id uuid primary key references public.chats(id) on delete cascade,
    members_can_send boolean not null default true,
    admins_can_edit_info boolean not null default true,
    admins_can_pin boolean not null default true,
    updated_at timestamptz not null default now()
);

insert into public.chat_group_settings(chat_id)
select id from public.chats where type='group'
on conflict (chat_id) do nothing;

alter table public.chat_group_settings enable row level security;
revoke all on public.chat_group_settings from anon, authenticated;

-- SECURITY DEFINER helpers let RLS inspect private settings without granting table access.
create or replace function public.group_member_can_send(p_chat_id uuid)
returns boolean language sql stable security definer set search_path=public,auth as $$
  select exists (
    select 1 from public.chats c
    join public.chat_members cm on cm.chat_id=c.id and cm.user_id=auth.uid()
    left join public.chat_group_settings gs on gs.chat_id=c.id
    where c.id=p_chat_id
      and (c.type <> 'group' or coalesce(gs.members_can_send,true) or cm.role in ('owner','admin'))
  );
$$;

create or replace function public.chat_member_can_edit_info(p_chat_id uuid)
returns boolean language sql stable security definer set search_path=public,auth as $$
  select exists (
    select 1 from public.chats c
    join public.chat_members cm on cm.chat_id=c.id and cm.user_id=auth.uid()
    left join public.chat_group_settings gs on gs.chat_id=c.id
    where c.id=p_chat_id
      and (cm.role='owner' or (cm.role='admin' and (c.type <> 'group' or coalesce(gs.admins_can_edit_info,true))))
  );
$$;

create or replace function public.group_member_can_manage_pins(p_chat_id uuid)
returns boolean language sql stable security definer set search_path=public,auth as $$
  select exists (
    select 1 from public.chats c
    join public.chat_members cm on cm.chat_id=c.id and cm.user_id=auth.uid()
    left join public.chat_group_settings gs on gs.chat_id=c.id
    where c.id=p_chat_id
      and ((c.type <> 'group' and cm.role in ('owner','admin'))
        or (c.type='group' and (cm.role='owner' or (cm.role='admin' and coalesce(gs.admins_can_pin,true)))) )
  );
$$;

create or replace function public.get_group_permissions(p_chat_id uuid)
returns table(members_can_send boolean, admins_can_edit_info boolean, admins_can_pin boolean)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists (
    select 1 from public.chat_members cm join public.chats c on c.id=cm.chat_id
    where cm.chat_id=p_chat_id and cm.user_id=auth.uid() and c.type='group'
  ) then raise exception 'Нет доступа к этой группе'; end if;
  return query
    select s.members_can_send,s.admins_can_edit_info,s.admins_can_pin
    from public.chat_group_settings s where s.chat_id=p_chat_id;
  if not found then
    return query select true,true,true;
  end if;
end; $$;

create or replace function public.update_group_permissions(
  p_chat_id uuid,
  p_members_can_send boolean,
  p_admins_can_edit_info boolean,
  p_admins_can_pin boolean
) returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if not exists (
    select 1 from public.chat_members cm join public.chats c on c.id=cm.chat_id
    where cm.chat_id=p_chat_id and cm.user_id=auth.uid() and cm.role='owner' and c.type='group'
  ) then raise exception 'Настраивать права может только владелец группы'; end if;
  insert into public.chat_group_settings(chat_id,members_can_send,admins_can_edit_info,admins_can_pin,updated_at)
  values(p_chat_id,p_members_can_send,p_admins_can_edit_info,p_admins_can_pin,now())
  on conflict(chat_id) do update set
    members_can_send=excluded.members_can_send,
    admins_can_edit_info=excluded.admins_can_edit_info,
    admins_can_pin=excluded.admins_can_pin,
    updated_at=now();
  return true;
end; $$;

-- Keep personal chats unchanged. In groups, disabling member messages restricts INSERT to owner/admin.
drop policy if exists messages_send_members on public.messages;
create policy messages_send_members on public.messages
  for insert to authenticated with check (
    sender_id=auth.uid()
    and public.is_chat_member(chat_id)
    and exists (
      select 1 from public.chats c
      join public.chat_members cm on cm.chat_id=c.id and cm.user_id=auth.uid()
      where c.id=public.messages.chat_id
        and (c.type <> 'channel' or cm.role in ('owner','admin'))
    )
    and public.group_member_can_send(chat_id)
  );

-- Admin pinning is configurable. Group members without admin rights cannot pin messages.
drop policy if exists pinned_messages_add_members on public.pinned_messages;
create policy pinned_messages_add_members on public.pinned_messages
  for insert to authenticated with check (
    pinned_by=auth.uid()
    and public.is_chat_member(chat_id)
    and exists (select 1 from public.messages m where m.id=pinned_messages.message_id and m.chat_id=pinned_messages.chat_id)
    and public.group_member_can_manage_pins(chat_id)
  );

drop policy if exists pinned_messages_remove_self_or_admin on public.pinned_messages;
create policy pinned_messages_remove_self_or_admin on public.pinned_messages
  for delete to authenticated using (
    pinned_by=auth.uid() or public.group_member_can_manage_pins(chat_id)
  );

-- Prevent direct PostgREST updates from bypassing the admin-info permission toggle.
drop policy if exists chats_update_owner on public.chats;
create policy chats_update_owner on public.chats
  for update to authenticated
  using (public.chat_member_can_edit_info(id))
  with check (public.chat_member_can_edit_info(id));

create or replace function public.rename_group(p_chat_id uuid,p_title text)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare clean_title text:=trim(coalesce(p_title,'')); actor_role text; allow_admin_edit boolean;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if char_length(clean_title) not between 1 and 80 then raise exception 'Название должно содержать от 1 до 80 символов'; end if;
  select cm.role,coalesce(gs.admins_can_edit_info,true) into actor_role,allow_admin_edit
  from public.chat_members cm join public.chats c on c.id=cm.chat_id
  left join public.chat_group_settings gs on gs.chat_id=c.id
  where cm.chat_id=p_chat_id and cm.user_id=auth.uid() and c.type='group';
  if actor_role is null or not (actor_role='owner' or (actor_role='admin' and allow_admin_edit)) then
    raise exception 'Недостаточно прав для изменения названия группы';
  end if;
  update public.chats set title=clean_title where id=p_chat_id and type='group';
  if not found then raise exception 'Группа не найдена'; end if;
  return true;
end; $$;

revoke all on function public.group_member_can_send(uuid) from public;
revoke all on function public.chat_member_can_edit_info(uuid) from public;
revoke all on function public.group_member_can_manage_pins(uuid) from public;
revoke all on function public.get_group_permissions(uuid) from public;
revoke all on function public.update_group_permissions(uuid,boolean,boolean,boolean) from public;
revoke all on function public.rename_group(uuid,text) from public;
grant execute on function public.group_member_can_send(uuid) to authenticated;
grant execute on function public.chat_member_can_edit_info(uuid) to authenticated;
grant execute on function public.group_member_can_manage_pins(uuid) to authenticated;
grant execute on function public.get_group_permissions(uuid) to authenticated;
grant execute on function public.update_group_permissions(uuid,boolean,boolean,boolean) to authenticated;
grant execute on function public.rename_group(uuid,text) to authenticated;
