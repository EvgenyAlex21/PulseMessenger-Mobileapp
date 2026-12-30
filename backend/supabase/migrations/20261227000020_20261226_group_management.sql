-- Pulse Messenger 3.5.0: group chat administration.
-- Apply after backend/supabase_schema.sql and messaging migrations.

-- Normalize creator membership to owner for existing group conversations.
update public.chat_members cm
set role='owner'
from public.chats c
where c.id=cm.chat_id and c.type='group' and c.created_by=cm.user_id
  and cm.role <> 'owner';

create index if not exists chat_members_group_lookup_idx
  on public.chat_members(chat_id,role,joined_at);

create or replace function public.list_group_members(p_chat_id uuid)
returns table(user_id uuid,display_name text,username text,role text,joined_at timestamptz)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists(
    select 1 from public.chat_members where chat_id=p_chat_id and chat_members.user_id=auth.uid()
  ) then raise exception 'Нет доступа к этой группе'; end if;
  if not exists(select 1 from public.chats where id=p_chat_id and type='group') then
    raise exception 'Группа не найдена';
  end if;
  return query
    select cm.user_id,coalesce(nullif(p.display_name,''),p.username,'Пользователь'),
      p.username,cm.role,cm.joined_at
    from public.chat_members cm
    left join public.profiles p on p.id=cm.user_id
    where cm.chat_id=p_chat_id
    order by case cm.role when 'owner' then 0 when 'admin' then 1 else 2 end,cm.joined_at;
end; $$;

create or replace function public.add_group_member(p_chat_id uuid,p_username text)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare target_id uuid; member_count integer;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if not exists(select 1 from public.chats where id=p_chat_id and type='group') then raise exception 'Группа не найдена'; end if;
  if not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Добавлять участников может только владелец или администратор';
  end if;
  select id into target_id from public.profiles where lower(username)=lower(trim(leading '@' from p_username)) limit 1;
  if target_id is null then raise exception 'Пользователь с таким именем не найден'; end if;
  if exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=target_id) then
    raise exception 'Пользователь уже состоит в группе';
  end if;
  select count(*) into member_count from public.chat_members where chat_id=p_chat_id;
  if member_count >= 200 then raise exception 'В группе может быть не более 200 участников'; end if;
  insert into public.chat_members(chat_id,user_id,role) values(p_chat_id,target_id,'member');
  return target_id;
end; $$;

create or replace function public.set_group_member_role(p_chat_id uuid,p_user_id uuid,p_role text)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare actor_role text;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_role not in ('admin','member') then raise exception 'Недопустимая роль'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
  if actor_role <> 'owner' then raise exception 'Изменять роли может только владелец группы'; end if;
  if not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=p_user_id) then
    raise exception 'Участник не найден';
  end if;
  if p_user_id=auth.uid() then raise exception 'Нельзя изменить собственную роль владельца'; end if;
  update public.chat_members set role=p_role where chat_id=p_chat_id and user_id=p_user_id and role <> 'owner';
  return true;
end; $$;

create or replace function public.remove_group_member(p_chat_id uuid,p_user_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare actor_role text; target_role text;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
  select role into target_role from public.chat_members where chat_id=p_chat_id and user_id=p_user_id;
  if target_role is null then raise exception 'Участник не найден'; end if;
  if target_role='owner' then raise exception 'Нельзя удалить владельца группы'; end if;
  if actor_role='owner' or (actor_role='admin' and target_role='member') then
    delete from public.chat_members where chat_id=p_chat_id and user_id=p_user_id;
    return true;
  end if;
  raise exception 'Недостаточно прав для удаления участника';
end; $$;

create or replace function public.rename_group(p_chat_id uuid,p_title text)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare clean_title text:=trim(coalesce(p_title,''));
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if char_length(clean_title) not between 1 and 80 then raise exception 'Название должно содержать от 1 до 80 символов'; end if;
  if not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Переименовывать группу может только владелец или администратор';
  end if;
  update public.chats set title=clean_title where id=p_chat_id and type='group';
  if not found then raise exception 'Группа не найдена'; end if;
  return true;
end; $$;

create or replace function public.leave_group(p_chat_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare actor_role text; successor uuid;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
  if actor_role is null then raise exception 'Вы не состоите в этой группе'; end if;
  if actor_role='owner' then
    select user_id into successor from public.chat_members
    where chat_id=p_chat_id and user_id<>auth.uid()
    order by case role when 'admin' then 0 else 1 end,joined_at limit 1;
    if successor is null then
      delete from public.chats where id=p_chat_id and type='group';
      return true;
    end if;
    update public.chat_members set role='owner' where chat_id=p_chat_id and user_id=successor;
  end if;
  delete from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
  return true;
end; $$;

revoke all on function public.list_group_members(uuid) from public;
revoke all on function public.add_group_member(uuid,text) from public;
revoke all on function public.set_group_member_role(uuid,uuid,text) from public;
revoke all on function public.remove_group_member(uuid,uuid) from public;
revoke all on function public.rename_group(uuid,text) from public;
revoke all on function public.leave_group(uuid) from public;
grant execute on function public.list_group_members(uuid) to authenticated;
grant execute on function public.add_group_member(uuid,text) to authenticated;
grant execute on function public.set_group_member_role(uuid,uuid,text) to authenticated;
grant execute on function public.remove_group_member(uuid,uuid) to authenticated;
grant execute on function public.rename_group(uuid,text) to authenticated;
grant execute on function public.leave_group(uuid) to authenticated;
