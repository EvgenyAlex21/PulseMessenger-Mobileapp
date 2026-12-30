-- Pulse Messenger 2.9.0: channel member directory, admin roles and member removal.
-- Apply after 20261226_channel_moderation.sql.

create or replace function public.list_channel_members(p_channel_id uuid)
returns table(member_id uuid, display_name text, username text, role text, joined_at timestamptz)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists (select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then
    raise exception 'Только участники канала могут просматривать список';
  end if;
  return query
    select m.user_id, coalesce(p.display_name,'Пользователь'), p.username, m.role, m.joined_at
    from public.pulse_channel_members m
    left join public.profiles p on p.id=m.user_id
    where m.channel_id=p_channel_id
    order by case m.role when 'owner' then 0 when 'admin' then 1 else 2 end, m.joined_at asc;
end; $$;

create or replace function public.set_channel_member_role(p_channel_id uuid,p_user_id uuid,p_role text)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if p_role not in ('admin','member') then raise exception 'Недопустимая роль'; end if;
  if not exists (select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role='owner') then
    raise exception 'Назначать администраторов может только владелец канала';
  end if;
  if p_user_id=auth.uid() then raise exception 'Нельзя изменить собственную роль владельца'; end if;
  update public.pulse_channel_members set role=p_role
    where channel_id=p_channel_id and user_id=p_user_id and role <> 'owner';
  if not found then raise exception 'Участник не найден'; end if;
  return true;
end; $$;

create or replace function public.remove_channel_member(p_channel_id uuid,p_user_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare actor_role text; target_role text;
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  select role into actor_role from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid();
  select role into target_role from public.pulse_channel_members where channel_id=p_channel_id and user_id=p_user_id;
  if actor_role is null then raise exception 'Вы не состоите в канале'; end if;
  if target_role is null then raise exception 'Участник не найден'; end if;
  if p_user_id=auth.uid() then raise exception 'Для выхода используйте отдельную команду'; end if;
  if target_role='owner' then raise exception 'Нельзя удалить владельца канала'; end if;
  if actor_role='admin' and target_role <> 'member' then raise exception 'Администратор может удалять только обычных участников'; end if;
  if actor_role not in ('owner','admin') then raise exception 'Недостаточно прав'; end if;
  delete from public.pulse_channel_members where channel_id=p_channel_id and user_id=p_user_id;
  return true;
end; $$;

create or replace function public.leave_channel(p_channel_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then
    raise exception 'Вы не состоите в этом канале';
  end if;
  if exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role='owner') then
    raise exception 'Владелец не может покинуть канал. Сначала передайте владение или удалите канал.';
  end if;
  delete from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid();
  return true;
end; $$;

revoke all on function public.list_channel_members(uuid) from public;
revoke all on function public.set_channel_member_role(uuid,uuid,text) from public;
revoke all on function public.remove_channel_member(uuid,uuid) from public;
revoke all on function public.leave_channel(uuid) from public;
grant execute on function public.list_channel_members(uuid) to authenticated;
grant execute on function public.set_channel_member_role(uuid,uuid,text) to authenticated;
grant execute on function public.remove_channel_member(uuid,uuid) to authenticated;
grant execute on function public.leave_channel(uuid) to authenticated;
