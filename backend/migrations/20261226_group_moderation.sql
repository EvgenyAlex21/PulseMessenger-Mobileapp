-- Pulse Messenger 3.7.0: temporary member restrictions and moderation audit.
-- Apply after 20261226_group_management.sql and 20261226_group_permissions.sql.

create table if not exists public.group_member_restrictions (
    chat_id uuid not null references public.chats(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    restricted_until timestamptz not null,
    restricted_by uuid not null references auth.users(id),
    updated_at timestamptz not null default now(),
    primary key (chat_id, user_id)
);

create table if not exists public.group_admin_actions (
    id uuid primary key default gen_random_uuid(),
    chat_id uuid not null references public.chats(id) on delete cascade,
    actor_id uuid not null references auth.users(id),
    target_id uuid references auth.users(id) on delete set null,
    action text not null,
    details text,
    created_at timestamptz not null default now()
);
create index if not exists group_admin_actions_chat_created_idx
    on public.group_admin_actions(chat_id, created_at desc);
create index if not exists group_restrictions_active_idx
    on public.group_member_restrictions(chat_id, restricted_until);

alter table public.group_member_restrictions enable row level security;
alter table public.group_admin_actions enable row level security;
revoke all on public.group_member_restrictions from anon, authenticated;
revoke all on public.group_admin_actions from anon, authenticated;

-- Rebuild the member listing RPC with restriction state.
drop function if exists public.list_group_members(uuid);
create function public.list_group_members(p_chat_id uuid)
returns table(user_id uuid,display_name text,username text,role text,joined_at timestamptz,muted_until timestamptz)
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
      p.username,cm.role,cm.joined_at,
      case when r.restricted_until > now() then r.restricted_until else null end
    from public.chat_members cm
    left join public.profiles p on p.id=cm.user_id
    left join public.group_member_restrictions r on r.chat_id=cm.chat_id and r.user_id=cm.user_id
    where cm.chat_id=p_chat_id
    order by case cm.role when 'owner' then 0 when 'admin' then 1 else 2 end,cm.joined_at;
end; $$;

-- Extend the send check: owners/admins bypass a temporary member restriction.
create or replace function public.group_member_can_send(p_chat_id uuid)
returns boolean language sql stable security definer set search_path=public,auth as $$
  select exists (
    select 1 from public.chats c
    join public.chat_members cm on cm.chat_id=c.id and cm.user_id=auth.uid()
    left join public.chat_group_settings gs on gs.chat_id=c.id
    left join public.group_member_restrictions r on r.chat_id=c.id and r.user_id=auth.uid()
    where c.id=p_chat_id
      and (
        cm.role in ('owner','admin')
        or (
          (c.type <> 'group' or coalesce(gs.members_can_send,true))
          and (r.restricted_until is null or r.restricted_until <= now())
        )
      )
  );
$$;

create or replace function public.set_group_member_restriction(
    p_chat_id uuid, p_user_id uuid, p_duration_minutes integer
) returns boolean language plpgsql security definer set search_path=public,auth as $$
declare actor_role text; target_role text; until_at timestamptz;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  select role into actor_role from public.chat_members
    where chat_id=p_chat_id and user_id=auth.uid();
  select role into target_role from public.chat_members
    where chat_id=p_chat_id and user_id=p_user_id;
  if actor_role not in ('owner','admin') then raise exception 'Недостаточно прав'; end if;
  if target_role is null then raise exception 'Участник не найден'; end if;
  if target_role='owner' or p_user_id=auth.uid() then raise exception 'Нельзя ограничить владельца или самого себя'; end if;
  if actor_role='admin' and target_role<>'member' then raise exception 'Администратор может ограничивать только участников'; end if;

  if p_duration_minutes is null then
    delete from public.group_member_restrictions where chat_id=p_chat_id and user_id=p_user_id;
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
    values(p_chat_id,auth.uid(),p_user_id,'restriction_removed','Временное ограничение снято');
  else
    if p_duration_minutes not between 1 and 10080 then raise exception 'Срок должен быть от 1 минуты до 7 дней'; end if;
    until_at := now() + make_interval(mins => p_duration_minutes);
    insert into public.group_member_restrictions(chat_id,user_id,restricted_until,restricted_by,updated_at)
    values(p_chat_id,p_user_id,until_at,auth.uid(),now())
    on conflict(chat_id,user_id) do update set
      restricted_until=excluded.restricted_until,restricted_by=excluded.restricted_by,updated_at=now();
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
    values(p_chat_id,auth.uid(),p_user_id,'member_restricted','Отправка сообщений ограничена до ' || to_char(until_at at time zone 'UTC','YYYY-MM-DD HH24:MI') || ' UTC');
  end if;
  return true;
end; $$;

create or replace function public.list_group_admin_actions(p_chat_id uuid,p_limit integer default 20)
returns table(actor_name text,target_name text,action text,created_at timestamptz,details text)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists(
    select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')
  ) then raise exception 'Журнал доступен только владельцу и администраторам'; end if;
  return query
    select coalesce(nullif(ap.display_name,''),ap.username,'Администратор'),
      coalesce(nullif(tp.display_name,''),tp.username,'Участник'),
      a.action,a.created_at,a.details
    from public.group_admin_actions a
    left join public.profiles ap on ap.id=a.actor_id
    left join public.profiles tp on tp.id=a.target_id
    where a.chat_id=p_chat_id
    order by a.created_at desc
    limit greatest(1,least(coalesce(p_limit,20),50));
end; $$;

revoke all on function public.list_group_members(uuid) from public;
revoke all on function public.group_member_can_send(uuid) from public;
revoke all on function public.set_group_member_restriction(uuid,uuid,integer) from public;
revoke all on function public.list_group_admin_actions(uuid,integer) from public;
grant execute on function public.list_group_members(uuid) to authenticated;
grant execute on function public.group_member_can_send(uuid) to authenticated;
grant execute on function public.set_group_member_restriction(uuid,uuid,integer) to authenticated;
grant execute on function public.list_group_admin_actions(uuid,integer) to authenticated;
