-- Pulse Messenger 4.27.0 foundation hardening.
-- Apply AFTER all migrations shipped through 4.25.0.
-- Adds idempotent text delivery, forum topics/threads, granular group controls,
-- join requests, bounded group invite links, reports, anti-spam and bulk moderation.

begin;

-- 1) Idempotent client message IDs. The client can retry after a timeout without
-- creating a second copy if the original INSERT reached Postgres.
create extension if not exists pgcrypto;
alter table public.messages
  add column if not exists client_message_id uuid,
  add column if not exists topic_id uuid,
  add column if not exists thread_root_id uuid;

-- A non-partial unique index is required because the REST client uses
-- ON CONFLICT (chat_id, sender_id, client_message_id) without an index predicate.
-- PostgreSQL still permits multiple NULL client IDs in a normal unique index.
create unique index if not exists messages_client_message_id_uniq
  on public.messages(chat_id, sender_id, client_message_id);

-- A single message can hold several files, but a retried upload of the same
-- object must not create duplicate attachment metadata rows.
-- Repair legacy duplicate metadata rows before introducing the uniqueness rule.
delete from public.message_attachments duplicate
using (
  select ctid, row_number() over (partition by message_id, storage_path order by ctid) as rn
  from public.message_attachments
) ranked
where duplicate.ctid=ranked.ctid and ranked.rn>1;
create unique index if not exists message_attachments_message_storage_uniq
  on public.message_attachments(message_id, storage_path);

-- 2) Group topics (forum sections) and reply threads.
create table if not exists public.group_topics (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats(id) on delete cascade,
  title text not null check (char_length(btrim(title)) between 1 and 80),
  description text not null default '' check (char_length(description) <= 500),
  created_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  is_closed boolean not null default false
);
create unique index if not exists group_topics_chat_title_unique
  on public.group_topics(chat_id, lower(title));
create index if not exists group_topics_chat_created_idx
  on public.group_topics(chat_id, created_at);

alter table public.messages drop constraint if exists messages_topic_id_fkey;
alter table public.messages add constraint messages_topic_id_fkey foreign key (topic_id)
  references public.group_topics(id) on delete set null;
alter table public.messages drop constraint if exists messages_thread_root_id_fkey;
alter table public.messages add constraint messages_thread_root_id_fkey foreign key (thread_root_id)
  references public.messages(id) on delete set null;

alter table public.group_topics enable row level security;
revoke all on public.group_topics from anon, authenticated;

-- 3) Granular group defaults and per-member overrides.
alter table public.chat_group_settings
  add column if not exists members_can_send_media boolean not null default true,
  add column if not exists members_can_create_topics boolean not null default true,
  add column if not exists members_can_invite boolean not null default false,
  add column if not exists require_join_approval boolean not null default false,
  add column if not exists slow_mode_seconds integer not null default 0
    check (slow_mode_seconds between 0 and 3600),
  add column if not exists max_messages_per_10s integer not null default 8
    check (max_messages_per_10s between 2 and 50),
  add column if not exists anti_spam_enabled boolean not null default true;

create table if not exists public.group_member_permission_overrides (
  chat_id uuid not null references public.chats(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  can_send_messages boolean,
  can_send_media boolean,
  can_create_topics boolean,
  can_invite boolean,
  updated_by uuid not null references auth.users(id),
  updated_at timestamptz not null default now(),
  primary key(chat_id,user_id)
);
alter table public.group_member_permission_overrides enable row level security;
revoke all on public.group_member_permission_overrides from anon, authenticated;

create or replace function public.group_member_can_send(p_chat_id uuid)
returns boolean language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select exists (
    select 1
    from public.chats c
    join public.chat_members cm on cm.chat_id=c.id and cm.user_id=auth.uid()
    left join public.chat_group_settings gs on gs.chat_id=c.id
    left join public.group_member_restrictions r on r.chat_id=c.id and r.user_id=auth.uid()
    left join public.group_member_permission_overrides o on o.chat_id=c.id and o.user_id=auth.uid()
    where c.id=p_chat_id
      and (
        cm.role in ('owner','admin')
        or (
          coalesce(o.can_send_messages, coalesce(gs.members_can_send,true))
          and (r.restricted_until is null or r.restricted_until <= now())
        )
      )
  );
$$;

create or replace function public.group_member_can_send_media(p_chat_id uuid)
returns boolean language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select exists (
    select 1 from public.chats c
    join public.chat_members cm on cm.chat_id=c.id and cm.user_id=auth.uid()
    left join public.chat_group_settings gs on gs.chat_id=c.id
    left join public.group_member_permission_overrides o on o.chat_id=c.id and o.user_id=auth.uid()
    where c.id=p_chat_id and (cm.role in ('owner','admin') or coalesce(o.can_send_media,coalesce(gs.members_can_send_media,true)))
  );
$$;

create or replace function public.group_member_can_create_topics(p_chat_id uuid)
returns boolean language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select exists (
    select 1 from public.chats c
    join public.chat_members cm on cm.chat_id=c.id and cm.user_id=auth.uid()
    left join public.chat_group_settings gs on gs.chat_id=c.id
    left join public.group_member_permission_overrides o on o.chat_id=c.id and o.user_id=auth.uid()
    where c.id=p_chat_id and c.type='group'
      and (cm.role in ('owner','admin') or coalesce(o.can_create_topics,coalesce(gs.members_can_create_topics,true)))
  );
$$;

create or replace function public.group_member_can_invite(p_chat_id uuid)
returns boolean language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select exists (
    select 1 from public.chats c
    join public.chat_members cm on cm.chat_id=c.id and cm.user_id=auth.uid()
    left join public.chat_group_settings gs on gs.chat_id=c.id
    left join public.group_member_permission_overrides o on o.chat_id=c.id and o.user_id=auth.uid()
    where c.id=p_chat_id and c.type='group'
      and (cm.role in ('owner','admin') or coalesce(o.can_invite,coalesce(gs.members_can_invite,false)))
  );
$$;

drop function if exists public.get_group_permissions_v2(uuid);
create function public.get_group_permissions_v2(p_chat_id uuid)
returns table(
  members_can_send boolean,
  admins_can_edit_info boolean,
  admins_can_pin boolean,
  members_can_send_media boolean,
  members_can_create_topics boolean,
  members_can_invite boolean,
  require_join_approval boolean,
  slow_mode_seconds integer,
  max_messages_per_10s integer,
  anti_spam_enabled boolean
) language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not exists (
    select 1 from public.chat_members cm join public.chats c on c.id=cm.chat_id
    where cm.chat_id=p_chat_id and cm.user_id=auth.uid() and c.type='group'
  ) then raise exception 'Нет доступа к этой группе'; end if;
  return query
    select coalesce(s.members_can_send,true),coalesce(s.admins_can_edit_info,true),coalesce(s.admins_can_pin,true),
      coalesce(s.members_can_send_media,true),coalesce(s.members_can_create_topics,true),coalesce(s.members_can_invite,false),
      coalesce(s.require_join_approval,false),coalesce(s.slow_mode_seconds,0),coalesce(s.max_messages_per_10s,8),coalesce(s.anti_spam_enabled,true)
    from public.chat_group_settings s where s.chat_id=p_chat_id;
  if not found then return query select true,true,true,true,true,false,false,0,8,true; end if;
end; $$;

drop function if exists public.update_group_permissions_v2(uuid,boolean,boolean,boolean,boolean,boolean,boolean,boolean,integer,integer,boolean);
create function public.update_group_permissions_v2(
  p_chat_id uuid,
  p_members_can_send boolean,
  p_admins_can_edit_info boolean,
  p_admins_can_pin boolean,
  p_members_can_send_media boolean,
  p_members_can_create_topics boolean,
  p_members_can_invite boolean,
  p_require_join_approval boolean,
  p_slow_mode_seconds integer,
  p_max_messages_per_10s integer,
  p_anti_spam_enabled boolean
) returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_members_can_send is null or p_admins_can_edit_info is null or p_admins_can_pin is null
     or p_members_can_send_media is null or p_members_can_create_topics is null
     or p_members_can_invite is null or p_require_join_approval is null or p_anti_spam_enabled is null
     or p_slow_mode_seconds is null or p_slow_mode_seconds not between 0 and 3600
     or p_max_messages_per_10s is null or p_max_messages_per_10s not between 2 and 50 then
    raise exception 'Некорректные параметры антиспама';
  end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found or not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role='owner') then
    raise exception 'Настраивать права может только владелец группы';
  end if;
  insert into public.chat_group_settings(
    chat_id,members_can_send,admins_can_edit_info,admins_can_pin,members_can_send_media,
    members_can_create_topics,members_can_invite,require_join_approval,slow_mode_seconds,max_messages_per_10s,anti_spam_enabled,updated_at
  ) values (
    p_chat_id,p_members_can_send,p_admins_can_edit_info,p_admins_can_pin,p_members_can_send_media,
    p_members_can_create_topics,p_members_can_invite,p_require_join_approval,p_slow_mode_seconds,p_max_messages_per_10s,p_anti_spam_enabled,now()
  ) on conflict(chat_id) do update set
    members_can_send=excluded.members_can_send,
    admins_can_edit_info=excluded.admins_can_edit_info,
    admins_can_pin=excluded.admins_can_pin,
    members_can_send_media=excluded.members_can_send_media,
    members_can_create_topics=excluded.members_can_create_topics,
    members_can_invite=excluded.members_can_invite,
    require_join_approval=excluded.require_join_approval,
    slow_mode_seconds=excluded.slow_mode_seconds,
    max_messages_per_10s=excluded.max_messages_per_10s,
    anti_spam_enabled=excluded.anti_spam_enabled,
    updated_at=now();
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
  values(p_chat_id,auth.uid(),null,'group_permissions_updated','Обновлены общие права и параметры антиспама');
  return true;
end; $$;

create or replace function public.set_group_member_permissions(
  p_chat_id uuid,p_user_id uuid,
  p_can_send_messages boolean,p_can_send_media boolean,p_can_create_topics boolean,p_can_invite boolean
) returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare actor_role text;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() for update;
  if actor_role is distinct from 'owner' then raise exception 'Индивидуальные права может менять только владелец'; end if;
  perform 1 from public.chat_members where chat_id=p_chat_id and user_id=p_user_id and role='member' for update;
  if not found then raise exception 'Обычный участник не найден'; end if;
  insert into public.group_member_permission_overrides(
    chat_id,user_id,can_send_messages,can_send_media,can_create_topics,can_invite,updated_by,updated_at
  ) values(p_chat_id,p_user_id,p_can_send_messages,p_can_send_media,p_can_create_topics,p_can_invite,auth.uid(),now())
  on conflict(chat_id,user_id) do update set
    can_send_messages=excluded.can_send_messages,can_send_media=excluded.can_send_media,
    can_create_topics=excluded.can_create_topics,can_invite=excluded.can_invite,
    updated_by=auth.uid(),updated_at=now();
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
  values(p_chat_id,auth.uid(),p_user_id,'member_permissions_updated','Изменены индивидуальные разрешения');
  return true;
end; $$;

create or replace function public.get_group_member_permissions(p_chat_id uuid,p_user_id uuid)
returns table(can_send_messages boolean,can_send_media boolean,can_create_topics boolean,can_invite boolean)
language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
declare defaults public.chat_group_settings%rowtype; overrides public.group_member_permission_overrides%rowtype;
begin
  if auth.uid() is null or not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role='owner') then
    raise exception 'Просматривать индивидуальные права может только владелец';
  end if;
  if not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=p_user_id and role='member') then
    raise exception 'Обычный участник не найден';
  end if;
  select * into defaults from public.chat_group_settings where chat_id=p_chat_id;
  select * into overrides from public.group_member_permission_overrides where chat_id=p_chat_id and user_id=p_user_id;
  return query select coalesce(overrides.can_send_messages,coalesce(defaults.members_can_send,true)),
    coalesce(overrides.can_send_media,coalesce(defaults.members_can_send_media,true)),
    coalesce(overrides.can_create_topics,coalesce(defaults.members_can_create_topics,true)),
    coalesce(overrides.can_invite,coalesce(defaults.members_can_invite,false));
end; $$;

-- 4) Forum topics and their threaded replies.
create or replace function public.create_group_topic(p_chat_id uuid,p_title text,p_description text default '')
returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare new_id uuid; clean_title text:=btrim(coalesce(p_title,''));
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found or not public.group_member_can_create_topics(p_chat_id) then raise exception 'Недостаточно прав для создания темы'; end if;
  if char_length(clean_title) not between 1 and 80 or char_length(coalesce(p_description,''))>500 then raise exception 'Проверьте название и описание темы'; end if;
  if (select count(*) from public.group_topics where chat_id=p_chat_id) >= 100 then raise exception 'В группе не может быть больше 100 тем'; end if;
  insert into public.group_topics(chat_id,title,description,created_by)
  values(p_chat_id,clean_title,btrim(coalesce(p_description,'')),auth.uid()) returning id into new_id;
  return new_id;
end; $$;

create or replace function public.list_group_topics(p_chat_id uuid)
returns table(id uuid,title text,description text,created_by uuid,created_at timestamptz,is_closed boolean,message_count bigint,last_message_at timestamptz)
language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'Нет доступа к группе'; end if;
  return query select t.id,t.title,t.description,t.created_by,t.created_at,t.is_closed,
    (select count(*) from public.messages m where m.topic_id=t.id and m.thread_root_id is null),
    (select max(m.created_at) from public.messages m where m.topic_id=t.id)
  from public.group_topics t where t.chat_id=p_chat_id order by t.created_at;
end; $$;

create or replace function public.set_group_topic_closed(p_chat_id uuid,p_topic_id uuid,p_closed boolean)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_closed is null then raise exception 'Не указано состояние темы'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Закрывать и открывать темы могут только администраторы';
  end if;
  update public.group_topics set is_closed=p_closed,updated_at=now() where id=p_topic_id and chat_id=p_chat_id;
  if not found then raise exception 'Тема не найдена'; end if;
  return true;
end; $$;

create or replace function public.delete_group_topic(p_chat_id uuid,p_topic_id uuid)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare topic_title text;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role='owner') then
    raise exception 'Удалять темы может только владелец';
  end if;
  select title into topic_title from public.group_topics where id=p_topic_id and chat_id=p_chat_id for update;
  if topic_title is null then raise exception 'Тема не найдена'; end if;
  delete from public.group_topics where id=p_topic_id;
  return true;
end; $$;

-- Message INSERT policy now checks group permissions, restricted members,
-- thread/topic membership and media permissions.
drop policy if exists messages_send_members on public.messages;
create policy messages_send_members on public.messages
  for insert to authenticated with check (
    sender_id=auth.uid()
    and public.is_chat_member(chat_id)
    and exists (
      select 1 from public.chats c join public.chat_members cm on cm.chat_id=c.id and cm.user_id=auth.uid()
      where c.id=public.messages.chat_id
        and (c.type <> 'channel' or cm.role in ('owner','admin'))
        and (c.type <> 'group' or public.group_member_can_send(c.id))
        and (public.messages.message_type in ('text','system') or c.type <> 'group' or public.group_member_can_send_media(c.id))
        and (public.messages.topic_id is null or exists(select 1 from public.group_topics t where t.id=public.messages.topic_id and t.chat_id=c.id and not t.is_closed))
        and (public.messages.thread_root_id is null or exists(select 1 from public.messages root where root.id=public.messages.thread_root_id and root.chat_id=c.id and root.topic_id is not distinct from public.messages.topic_id))
    )
  );

-- 5) Join requests for private/approval-only groups.
create table if not exists public.group_join_requests (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  status text not null default 'pending' check(status in ('pending','approved','rejected','cancelled')),
  created_at timestamptz not null default now(),
  reviewed_at timestamptz,
  reviewed_by uuid references auth.users(id),
  unique(chat_id,user_id,id)
);
create unique index if not exists group_join_requests_pending_unique
  on public.group_join_requests(chat_id,user_id) where status='pending';
alter table public.group_join_requests enable row level security;
revoke all on public.group_join_requests from anon,authenticated;

create or replace function public.request_group_join(p_chat_id uuid)
returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare request_id uuid; req_count integer;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found then raise exception 'Группа не найдена'; end if;
  if public.is_chat_member(p_chat_id) then raise exception 'Вы уже состоите в группе'; end if;
  select count(*) into req_count from public.group_join_requests
   where user_id=auth.uid() and created_at > now()-interval '24 hours';
  if req_count >= 20 then raise exception 'Слишком много заявок. Попробуйте позже'; end if;
  select id into request_id from public.group_join_requests
    where chat_id=p_chat_id and user_id=auth.uid() and status='pending';
  if request_id is not null then return request_id; end if;
  insert into public.group_join_requests(chat_id,user_id) values(p_chat_id,auth.uid()) returning id into request_id;
  return request_id;
end; $$;

create or replace function public.list_group_join_requests(p_chat_id uuid,p_limit integer default 50)
returns table(id uuid,user_id uuid,display_name text,username text,created_at timestamptz)
language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Заявки доступны только администрации';
  end if;
  return query select r.id,r.user_id,coalesce(nullif(p.display_name,''),p.username,'Пользователь'),p.username,r.created_at
    from public.group_join_requests r left join public.profiles p on p.id=r.user_id
    where r.chat_id=p_chat_id and r.status='pending' order by r.created_at
    limit greatest(1,least(coalesce(p_limit,50),100));
end; $$;

create or replace function public.review_group_join_request(p_chat_id uuid,p_request_id uuid,p_approve boolean)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare actor_role text; target_user uuid; member_count integer;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_approve is null then raise exception 'Не выбрано решение по заявке'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found then raise exception 'Группа не найдена'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() for update;
  if actor_role is null or actor_role not in ('owner','admin') then raise exception 'Недостаточно прав'; end if;
  select user_id into target_user from public.group_join_requests
    where id=p_request_id and chat_id=p_chat_id and status='pending' for update;
  if target_user is null then raise exception 'Заявка уже обработана или не найдена'; end if;
  update public.group_join_requests set status=case when p_approve then 'approved' else 'rejected' end,
    reviewed_at=now(),reviewed_by=auth.uid() where id=p_request_id;
  if p_approve then
    if exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=target_user) then
      raise exception 'Пользователь уже состоит в группе';
    end if;
    select count(*) into member_count from public.chat_members where chat_id=p_chat_id;
    if member_count>=200 then raise exception 'В группе может быть не более 200 участников'; end if;
    insert into public.chat_members(chat_id,user_id,role) values(p_chat_id,target_user,'member');
  end if;
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
  values(p_chat_id,auth.uid(),target_user,case when p_approve then 'join_request_approved' else 'join_request_rejected' end,'Рассмотрена заявка на вступление');
  return true;
end; $$;

-- 6) Bounded invite links. Only the hash is stored; the raw code is shown once.
create table if not exists public.group_invite_links (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats(id) on delete cascade,
  code_hash text not null unique,
  created_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  max_uses integer not null check(max_uses between 1 and 100),
  uses_count integer not null default 0,
  revoked_at timestamptz
);
alter table public.group_invite_links enable row level security;
revoke all on public.group_invite_links from anon,authenticated;

create or replace function public.create_group_invite_link(p_chat_id uuid,p_expires_in_hours integer default 168,p_max_uses integer default 20)
returns text language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare raw_code text; actor_role text; created_count integer;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() for update;
  if actor_role is null or (actor_role not in ('owner','admin') and not public.group_member_can_invite(p_chat_id)) then raise exception 'Недостаточно прав для приглашений'; end if;
  if p_expires_in_hours is null or p_expires_in_hours not between 1 and 720
     or p_max_uses is null or p_max_uses not between 1 and 100 then
    raise exception 'Срок и число использований вне допустимого диапазона';
  end if;
  select count(*) into created_count from public.group_invite_links
    where created_by=auth.uid() and created_at > now()-interval '1 hour';
  if created_count >= 5 then raise exception 'Можно создавать не более пяти приглашений в час'; end if;
  raw_code := encode(gen_random_bytes(24),'hex');
  insert into public.group_invite_links(chat_id,code_hash,created_by,expires_at,max_uses)
  values(p_chat_id,encode(digest(raw_code,'sha256'),'hex'),auth.uid(),now()+make_interval(hours=>p_expires_in_hours),p_max_uses);
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
  values(p_chat_id,auth.uid(),null,'invite_link_created','Создано приглашение с лимитом '||p_max_uses||' вступлений');
  return raw_code;
end; $$;

create or replace function public.accept_group_invite(p_code text)
returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare invite_row public.group_invite_links%rowtype; member_count integer; approval_required boolean; pending_request uuid;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_code is null or length(p_code)<>48 or p_code !~ '^[A-Fa-f0-9]{48}$' then raise exception 'Недействительное приглашение'; end if;
  select * into invite_row from public.group_invite_links
    where code_hash=encode(digest(p_code,'sha256'),'hex') for update;
  if not found or invite_row.revoked_at is not null or invite_row.expires_at<=now() or invite_row.uses_count>=invite_row.max_uses then
    raise exception 'Приглашение истекло или больше не действует';
  end if;
  -- Every admission to a group is serialized on the parent chat row. This also
  -- prevents simultaneous accepts from exceeding the 200-member limit.
  perform 1 from public.chats where id=invite_row.chat_id and type='group' for update;
  if not found then raise exception 'Группа больше не существует'; end if;
  if exists(select 1 from public.chat_members where chat_id=invite_row.chat_id and user_id=auth.uid()) then
    raise exception 'Вы уже состоите в этой группе';
  end if;
  select id into pending_request from public.group_join_requests
    where chat_id=invite_row.chat_id and user_id=auth.uid() and status='pending';
  if pending_request is not null then return invite_row.chat_id; end if;
  select coalesce(require_join_approval,false) into approval_required
    from public.chat_group_settings where chat_id=invite_row.chat_id;
  if coalesce(approval_required,false) then
    if (select count(*) from public.group_join_requests where user_id=auth.uid() and created_at>now()-interval '24 hours') >= 20 then
      raise exception 'Слишком много заявок. Попробуйте позже';
    end if;
    insert into public.group_join_requests(chat_id,user_id,status)
      values(invite_row.chat_id,auth.uid(),'pending') on conflict do nothing;
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
      values(invite_row.chat_id,auth.uid(),auth.uid(),'join_request_from_invite','Создана заявка по приглашению');
  else
    select count(*) into member_count from public.chat_members where chat_id=invite_row.chat_id;
    if member_count>=200 then raise exception 'В группе может быть не более 200 участников'; end if;
    insert into public.chat_members(chat_id,user_id,role) values(invite_row.chat_id,auth.uid(),'member');
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
      values(invite_row.chat_id,auth.uid(),auth.uid(),'invite_link_used','Пользователь вступил по приглашению');
  end if;
  update public.group_invite_links set uses_count=uses_count+1 where id=invite_row.id;
  return invite_row.chat_id;
end; $$;

create or replace function public.list_group_invite_links(p_chat_id uuid,p_limit integer default 30)
returns table(id uuid,created_at timestamptz,expires_at timestamptz,max_uses integer,uses_count integer,revoked_at timestamptz)
language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
declare actor_role text;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
  if actor_role is null or (actor_role not in ('owner','admin') and not public.group_member_can_invite(p_chat_id)) then
    raise exception 'Недостаточно прав для просмотра приглашений';
  end if;
  return query select l.id,l.created_at,l.expires_at,l.max_uses,l.uses_count,l.revoked_at
    from public.group_invite_links l where l.chat_id=p_chat_id
    order by l.created_at desc limit greatest(1,least(coalesce(p_limit,30),100));
end; $$;

create or replace function public.revoke_group_invite_link(p_chat_id uuid,p_invite_id uuid)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Недостаточно прав';
  end if;
  update public.group_invite_links set revoked_at=now() where id=p_invite_id and chat_id=p_chat_id and revoked_at is null;
  if not found then raise exception 'Приглашение не найдено или уже отозвано'; end if;
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
  values(p_chat_id,auth.uid(),null,'invite_link_revoked','Приглашение отозвано');
  return true;
end; $$;

-- 7) User reports. Raw reports are not directly readable by ordinary members.
create table if not exists public.content_reports (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats(id) on delete cascade,
  message_id uuid references public.messages(id) on delete set null,
  reported_user_id uuid references auth.users(id) on delete set null,
  reporter_id uuid not null references auth.users(id) on delete cascade,
  reason text not null check(reason in ('spam','harassment','scam','violence','other')),
  details text not null default '' check(char_length(details)<=1000),
  status text not null default 'open' check(status in ('open','reviewing','resolved','dismissed')),
  created_at timestamptz not null default now(),
  reviewed_at timestamptz,
  reviewed_by uuid references auth.users(id),
  check(message_id is not null or reported_user_id is not null)
);
create index if not exists content_reports_open_idx on public.content_reports(chat_id,created_at desc) where status='open';
alter table public.content_reports enable row level security;
revoke all on public.content_reports from anon,authenticated;

create or replace function public.report_group_message(p_chat_id uuid,p_message_id uuid,p_reason text,p_details text default '')
returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare target_user uuid; report_id uuid; recent_count integer;
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'Нет доступа к группе'; end if;
  if p_reason is null or p_reason not in ('spam','harassment','scam','violence','other') then raise exception 'Некорректная причина жалобы'; end if;
  if p_message_id is null or p_chat_id is null then raise exception 'Не указано сообщение для жалобы'; end if;
  select sender_id into target_user from public.messages where id=p_message_id and chat_id=p_chat_id;
  if target_user is null then raise exception 'Сообщение не найдено'; end if;
  if target_user=auth.uid() then raise exception 'Нельзя пожаловаться на собственное сообщение'; end if;
  perform pg_advisory_xact_lock(hashtextextended('pulse-report:'||auth.uid()::text,0));
  select count(*) into recent_count from public.content_reports where reporter_id=auth.uid() and created_at>now()-interval '1 hour';
  if recent_count>=20 then raise exception 'Достигнут лимит жалоб. Повторите позже'; end if;
  insert into public.content_reports(chat_id,message_id,reported_user_id,reporter_id,reason,details)
  values(p_chat_id,p_message_id,target_user,auth.uid(),p_reason,left(coalesce(p_details,''),1000)) returning id into report_id;
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
  values(p_chat_id,auth.uid(),target_user,'content_report_submitted','Получена жалоба: '||p_reason);
  return report_id;
end; $$;

create or replace function public.report_group_member(p_chat_id uuid,p_user_id uuid,p_reason text,p_details text default '')
returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare report_id uuid; recent_count integer;
begin
  if auth.uid() is null or p_chat_id is null or not public.is_chat_member(p_chat_id) then
    raise exception 'Нет доступа к группе';
  end if;
  if p_reason is null or p_reason not in ('spam','harassment','scam','violence','other') then
    raise exception 'Некорректная причина жалобы';
  end if;
  if p_user_id is null or p_user_id=auth.uid() then raise exception 'Нельзя пожаловаться на себя'; end if;
  if not exists(select 1 from public.chats where id=p_chat_id and type='group') then raise exception 'Жалобы на участников доступны только в группах'; end if;
  if not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=p_user_id) then raise exception 'Участник больше не состоит в группе'; end if;
  perform pg_advisory_xact_lock(hashtextextended('pulse-report:'||auth.uid()::text,0));
  select count(*) into recent_count from public.content_reports where reporter_id=auth.uid() and created_at>now()-interval '1 hour';
  if recent_count>=20 then raise exception 'Достигнут лимит жалоб. Повторите позже'; end if;
  insert into public.content_reports(chat_id,message_id,reported_user_id,reporter_id,reason,details)
  values(p_chat_id,null,p_user_id,auth.uid(),p_reason,left(coalesce(p_details,''),1000)) returning id into report_id;
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
  values(p_chat_id,auth.uid(),p_user_id,'member_report_submitted','Получена жалоба на участника: '||p_reason);
  return report_id;
end; $$;

create or replace function public.list_group_reports(p_chat_id uuid,p_limit integer default 50)
returns table(id uuid,message_id uuid,reported_user_id uuid,reporter_name text,reported_user_name text,reason text,details text,status text,created_at timestamptz)
language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Жалобы доступны только администрации';
  end if;
  return query select r.id,r.message_id,r.reported_user_id,coalesce(reporter.display_name,reporter.username,'Пользователь'),
    coalesce(target.display_name,target.username,'Участник'),r.reason,r.details,r.status,r.created_at
  from public.content_reports r
  left join public.profiles reporter on reporter.id=r.reporter_id
  left join public.profiles target on target.id=r.reported_user_id
  where r.chat_id=p_chat_id order by r.created_at desc limit greatest(1,least(coalesce(p_limit,50),100));
end; $$;

create or replace function public.review_group_report(p_chat_id uuid,p_report_id uuid,p_status text)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Недостаточно прав для рассмотрения жалобы';
  end if;
  if p_status is null or p_status not in ('reviewing','resolved','dismissed') then raise exception 'Недопустимый статус жалобы'; end if;
  update public.content_reports set status=p_status,reviewed_at=now(),reviewed_by=auth.uid()
    where id=p_report_id and chat_id=p_chat_id and status in ('open','reviewing');
  if not found then raise exception 'Жалоба уже обработана или не найдена'; end if;
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
    select p_chat_id,auth.uid(),reported_user_id,'report_'||p_status,'Рассмотрена жалоба: '||reason
    from public.content_reports where id=p_report_id;
  return true;
end; $$;

-- Manual add-member operations are rate-limited and audited as well.
create or replace function public.add_group_member(p_chat_id uuid,p_username text)
returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare actor_role text; target_id uuid; member_count integer; adds_last_hour integer;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found then raise exception 'Группа не найдена'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() for update;
  if actor_role is null or actor_role not in ('owner','admin') then raise exception 'Добавлять участников может только администрация'; end if;
  select count(*) into adds_last_hour from public.group_admin_actions
   where chat_id=p_chat_id and actor_id=auth.uid() and action='member_added' and created_at>now()-interval '1 hour';
  if adds_last_hour>=10 then raise exception 'Лимит прямого добавления — 10 участников в час'; end if;
  select id into target_id from public.profiles where lower(username)=lower(trim(leading '@' from p_username)) limit 1;
  if target_id is null then raise exception 'Пользователь с таким именем не найден'; end if;
  if exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=target_id) then raise exception 'Пользователь уже состоит в группе'; end if;
  select count(*) into member_count from public.chat_members where chat_id=p_chat_id;
  if member_count>=200 then raise exception 'В группе может быть не более 200 участников'; end if;
  insert into public.chat_members(chat_id,user_id,role) values(p_chat_id,target_id,'member');
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
  values(p_chat_id,auth.uid(),target_id,'member_added','Участник добавлен администратором');
  return target_id;
end; $$;

-- 8) Bulk member operations. The chat row lock serializes moderation requests;
-- member rows are then locked and roles are re-validated inside the same transaction.
create or replace function public.bulk_moderate_group_members(
  p_chat_id uuid,p_user_ids uuid[],p_action text,p_duration_minutes integer default 60
) returns integer language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare actor_role text; target_id uuid; target_role text; changed_count integer:=0; until_at timestamptz;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_user_ids is null or cardinality(p_user_ids)=0 or cardinality(p_user_ids)>50 then raise exception 'Выберите от 1 до 50 участников'; end if;
  if p_action is null or p_action not in ('restrict','unrestrict','remove','promote_admin','demote_admin') then raise exception 'Недопустимое массовое действие'; end if;
  if p_action='restrict' and (p_duration_minutes is null or p_duration_minutes not between 1 and 10080) then raise exception 'Срок ограничения: 1 минута — 7 дней'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found then raise exception 'Группа не найдена'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() for update;
  if actor_role is null or actor_role not in ('owner','admin') then raise exception 'Недостаточно прав'; end if;
  until_at:=now()+make_interval(mins=>greatest(1,coalesce(p_duration_minutes,60)));
  for target_id in select distinct unnest(p_user_ids) loop
    if target_id=auth.uid() then raise exception 'Нельзя массово менять собственную запись'; end if;
    select role into target_role from public.chat_members where chat_id=p_chat_id and user_id=target_id for update;
    if target_role is null then continue; end if;
    if target_role='owner' or (actor_role='admin' and target_role<>'member') then
      raise exception 'Операция запрещена для выбранной роли';
    end if;
    if p_action='restrict' then
      insert into public.group_member_restrictions(chat_id,user_id,restricted_until,restricted_by,updated_at)
      values(p_chat_id,target_id,until_at,auth.uid(),now())
      on conflict(chat_id,user_id) do update set restricted_until=excluded.restricted_until,restricted_by=auth.uid(),updated_at=now();
    elsif p_action='unrestrict' then
      delete from public.group_member_restrictions where chat_id=p_chat_id and user_id=target_id;
    elsif p_action='remove' then
      delete from public.chat_members where chat_id=p_chat_id and user_id=target_id;
    elsif p_action='promote_admin' then
      if actor_role<>'owner' then raise exception 'Повышать до администратора может только владелец'; end if;
      update public.chat_members set role='admin' where chat_id=p_chat_id and user_id=target_id and role='member';
    elsif p_action='demote_admin' then
      if actor_role<>'owner' then raise exception 'Снимать администратора может только владелец'; end if;
      update public.chat_members set role='member' where chat_id=p_chat_id and user_id=target_id and role='admin';
    end if;
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
    values(p_chat_id,auth.uid(),target_id,'bulk_'||p_action,'Массовое действие: '||p_action);
    changed_count:=changed_count+1;
  end loop;
  return changed_count;
end; $$;

-- 9) Serialize single-role changes to prevent simultaneous admin/owner races.
create or replace function public.set_group_member_role(p_chat_id uuid,p_user_id uuid,p_role text)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare actor_role text; target_role text;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_chat_id is null or p_user_id is null then raise exception 'Не указан участник или группа'; end if;
  if p_role is null or p_role not in ('admin','member') then raise exception 'Недопустимая роль'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found then raise exception 'Группа не найдена'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() for update;
  if actor_role is distinct from 'owner' then raise exception 'Изменять роли может только владелец группы'; end if;
  if p_user_id=auth.uid() then raise exception 'Нельзя изменить собственную роль владельца'; end if;
  select role into target_role from public.chat_members where chat_id=p_chat_id and user_id=p_user_id for update;
  if target_role is null then raise exception 'Участник не найден'; end if;
  if target_role='owner' then raise exception 'Нельзя изменить роль владельца'; end if;
  update public.chat_members set role=p_role where chat_id=p_chat_id and user_id=p_user_id;
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
  values(p_chat_id,auth.uid(),p_user_id,case when p_role='admin' then 'member_promoted' else 'member_demoted' end,'Роль участника изменена на '||p_role);
  return true;
end; $$;

-- 9a) All other member-state mutations use the same parent-row lock as role
-- changes. This prevents a remove/restrict/leave operation racing with a promotion.
create or replace function public.remove_group_member(p_chat_id uuid,p_user_id uuid)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare actor_role text; target_role text;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_chat_id is null or p_user_id is null or p_user_id=auth.uid() then raise exception 'Недопустимый участник'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found then raise exception 'Группа не найдена'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() for update;
  select role into target_role from public.chat_members where chat_id=p_chat_id and user_id=p_user_id for update;
  if target_role is null then raise exception 'Участник не найден'; end if;
  if target_role='owner' then raise exception 'Нельзя удалить владельца группы'; end if;
  if actor_role='owner' or (actor_role='admin' and target_role='member') then
    delete from public.chat_members where chat_id=p_chat_id and user_id=p_user_id;
    delete from public.group_member_restrictions where chat_id=p_chat_id and user_id=p_user_id;
    delete from public.group_member_permission_overrides where chat_id=p_chat_id and user_id=p_user_id;
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
      values(p_chat_id,auth.uid(),p_user_id,'member_removed','Участник удалён из группы');
    return true;
  end if;
  raise exception 'Недостаточно прав для удаления участника';
end; $$;

create or replace function public.set_group_member_restriction(
  p_chat_id uuid,p_user_id uuid,p_duration_minutes integer
) returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare actor_role text; target_role text; until_at timestamptz;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_chat_id is null or p_user_id is null or p_user_id=auth.uid() then raise exception 'Недопустимый участник'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found then raise exception 'Группа не найдена'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() for update;
  select role into target_role from public.chat_members where chat_id=p_chat_id and user_id=p_user_id for update;
  if actor_role not in ('owner','admin') then raise exception 'Недостаточно прав'; end if;
  if target_role is null then raise exception 'Участник не найден'; end if;
  if target_role='owner' then raise exception 'Нельзя ограничить владельца'; end if;
  if actor_role='admin' and target_role<>'member' then raise exception 'Администратор может ограничивать только участников'; end if;
  if p_duration_minutes is null then
    delete from public.group_member_restrictions where chat_id=p_chat_id and user_id=p_user_id;
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
      values(p_chat_id,auth.uid(),p_user_id,'restriction_removed','Временное ограничение снято');
  else
    if p_duration_minutes not between 1 and 10080 then raise exception 'Срок должен быть от 1 минуты до 7 дней'; end if;
    until_at:=now()+make_interval(mins=>p_duration_minutes);
    insert into public.group_member_restrictions(chat_id,user_id,restricted_until,restricted_by,updated_at)
      values(p_chat_id,p_user_id,until_at,auth.uid(),now())
      on conflict(chat_id,user_id) do update set restricted_until=excluded.restricted_until,restricted_by=auth.uid(),updated_at=now();
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
      values(p_chat_id,auth.uid(),p_user_id,'member_restricted','Отправка сообщений ограничена до '||to_char(until_at at time zone 'UTC','YYYY-MM-DD HH24:MI')||' UTC');
  end if;
  return true;
end; $$;

create or replace function public.rename_group(p_chat_id uuid,p_title text)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare actor_role text; allow_admin_edit boolean; clean_title text:=btrim(coalesce(p_title,''));
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if char_length(clean_title) not between 1 and 80 then raise exception 'Название должно содержать от 1 до 80 символов'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found then raise exception 'Группа не найдена'; end if;
  select cm.role,coalesce(gs.admins_can_edit_info,true) into actor_role,allow_admin_edit
    from public.chat_members cm left join public.chat_group_settings gs on gs.chat_id=cm.chat_id
    where cm.chat_id=p_chat_id and cm.user_id=auth.uid() for update of cm;
  if actor_role is null or not (actor_role='owner' or (actor_role='admin' and coalesce(allow_admin_edit,true))) then
    raise exception 'Недостаточно прав для изменения названия группы';
  end if;
  update public.chats set title=clean_title where id=p_chat_id;
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
    values(p_chat_id,auth.uid(),null,'group_renamed','Новое название: '||clean_title);
  return true;
end; $$;

create or replace function public.leave_group(p_chat_id uuid)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare actor_role text; successor uuid; member_count integer;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  perform 1 from public.chats where id=p_chat_id and type='group' for update;
  if not found then raise exception 'Группа не найдена'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() for update;
  if actor_role is null then raise exception 'Вы не состоите в этой группе'; end if;
  select count(*) into member_count from public.chat_members where chat_id=p_chat_id;
  if actor_role='owner' then
    select user_id into successor from public.chat_members where chat_id=p_chat_id and user_id<>auth.uid()
      order by case role when 'admin' then 0 else 1 end,joined_at limit 1 for update;
    if successor is null then
      insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
        values(p_chat_id,auth.uid(),null,'group_closed','Владелец покинул пустую группу; группа удалена');
      delete from public.chats where id=p_chat_id;
      return true;
    end if;
    update public.chat_members set role='owner' where chat_id=p_chat_id and user_id=successor;
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
      values(p_chat_id,auth.uid(),successor,'ownership_transferred','Владение передано при выходе владельца');
  end if;
  delete from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
    values(p_chat_id,auth.uid(),auth.uid(),'member_left','Участник покинул группу');
  return true;
end; $$;

-- 10) Server-side slow mode and anti-flood checks. Advisory transaction locking
-- makes parallel sends from multiple devices obey the same per-user limit.
create or replace function public.enforce_group_anti_spam()
returns trigger language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare chat_kind text; member_role text; slow_seconds integer; max_per_window integer; enabled boolean; recent_count integer;
begin
  select type into chat_kind from public.chats where id=new.chat_id;
  if chat_kind<>'group' or new.message_type<>'text' or new.sender_id is null then return new; end if;
  select role into member_role from public.chat_members where chat_id=new.chat_id and user_id=new.sender_id;
  if member_role in ('owner','admin') then return new; end if;
  select coalesce(slow_mode_seconds,0),coalesce(max_messages_per_10s,8),coalesce(anti_spam_enabled,true)
    into slow_seconds,max_per_window,enabled from public.chat_group_settings where chat_id=new.chat_id;
  if not coalesce(enabled,true) then return new; end if;
  -- Hard limits protect groups from mass mentions and link floods without classifying ordinary discussion.
  if char_length(coalesce(new.body,'')) > 10000 then raise exception 'Сообщение слишком длинное для группы'; end if;
  if (select count(*) from regexp_matches(coalesce(new.body,''), 'https?://', 'gi')) > 8 then
    raise exception 'Автомодерация: в одном сообщении слишком много ссылок';
  end if;
  if (select count(*) from regexp_matches(coalesce(new.body,''), '@[A-Za-z0-9_]{2,32}', 'g')) > 15 then
    raise exception 'Автомодерация: превышен лимит упоминаний в сообщении';
  end if;
  perform pg_advisory_xact_lock(hashtextextended(new.chat_id::text||':'||new.sender_id::text,0));
  -- Check after acquiring the per-sender lock. Otherwise two concurrent retries
  -- could both pass the pre-lock check and the second could be rejected by slow mode.
  if new.client_message_id is not null and exists(
    select 1 from public.messages m where m.chat_id=new.chat_id and m.sender_id=new.sender_id
      and m.client_message_id=new.client_message_id
  ) then return new; end if;
  if coalesce(slow_seconds,0)>0 and exists(
    select 1 from public.messages m where m.chat_id=new.chat_id and m.sender_id=new.sender_id
      and m.created_at>now()-make_interval(secs=>slow_seconds)
  ) then raise exception 'Включён медленный режим. Подождите перед следующим сообщением'; end if;
  select count(*) into recent_count from public.messages m
    where m.chat_id=new.chat_id and m.sender_id=new.sender_id and m.created_at>now()-interval '10 seconds';
  if recent_count>=coalesce(max_per_window,8) then raise exception 'Слишком много сообщений. Попробуйте через несколько секунд'; end if;
  if length(coalesce(new.body,''))>=8 and exists(
    select 1 from public.messages m where m.chat_id=new.chat_id and m.sender_id=new.sender_id
      and m.body=new.body and m.created_at>now()-interval '60 seconds'
  ) then raise exception 'Повторяющееся сообщение временно заблокировано антиспамом'; end if;
  return new;
end; $$;

drop trigger if exists messages_group_anti_spam on public.messages;
create trigger messages_group_anti_spam before insert on public.messages
for each row execute function public.enforce_group_anti_spam();

-- Audit topic state changes as part of the same transaction.
create or replace function public.audit_group_topic_change()
returns trigger language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is not null then
    if tg_op='INSERT' then
      insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
      values(new.chat_id,auth.uid(),null,'topic_created','Создана тема «'||new.title||'»');
      return new;
    elsif tg_op='UPDATE' and old.is_closed is distinct from new.is_closed then
      insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
      values(new.chat_id,auth.uid(),null,case when new.is_closed then 'topic_closed' else 'topic_reopened' end,new.title);
      return new;
    elsif tg_op='DELETE' then
      insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
      values(old.chat_id,auth.uid(),null,'topic_deleted','Удалена тема «'||old.title||'»');
      return old;
    end if;
  end if;
  if tg_op='DELETE' then return old; else return new; end if;
end; $$;

drop trigger if exists group_topics_audit_trigger on public.group_topics;
create trigger group_topics_audit_trigger after insert or update of is_closed or delete on public.group_topics
for each row execute function public.audit_group_topic_change();

-- Avoid double audit entries from topic RPC functions; the trigger is authoritative.

revoke all on function public.group_member_can_send(uuid) from public;
revoke all on function public.group_member_can_send_media(uuid) from public;
revoke all on function public.group_member_can_create_topics(uuid) from public;
revoke all on function public.group_member_can_invite(uuid) from public;
revoke all on function public.get_group_permissions_v2(uuid) from public;
revoke all on function public.update_group_permissions_v2(uuid,boolean,boolean,boolean,boolean,boolean,boolean,boolean,integer,integer,boolean) from public;
revoke all on function public.set_group_member_permissions(uuid,uuid,boolean,boolean,boolean,boolean) from public;
revoke all on function public.get_group_member_permissions(uuid,uuid) from public;
revoke all on function public.add_group_member(uuid,text) from public;
revoke all on function public.create_group_topic(uuid,text,text) from public;
revoke all on function public.list_group_topics(uuid) from public;
revoke all on function public.set_group_topic_closed(uuid,uuid,boolean) from public;
revoke all on function public.delete_group_topic(uuid,uuid) from public;
revoke all on function public.request_group_join(uuid) from public;
revoke all on function public.list_group_join_requests(uuid,integer) from public;
revoke all on function public.review_group_join_request(uuid,uuid,boolean) from public;
revoke all on function public.create_group_invite_link(uuid,integer,integer) from public;
revoke all on function public.accept_group_invite(text) from public;
revoke all on function public.revoke_group_invite_link(uuid,uuid) from public;
revoke all on function public.list_group_invite_links(uuid,integer) from public;
revoke all on function public.report_group_message(uuid,uuid,text,text) from public;
revoke all on function public.report_group_member(uuid,uuid,text,text) from public;
revoke all on function public.list_group_reports(uuid,integer) from public;
revoke all on function public.review_group_report(uuid,uuid,text) from public;
revoke all on function public.bulk_moderate_group_members(uuid,uuid[],text,integer) from public;
revoke all on function public.set_group_member_role(uuid,uuid,text) from public;

grant execute on function public.group_member_can_send(uuid) to authenticated;
grant execute on function public.group_member_can_send_media(uuid) to authenticated;
grant execute on function public.group_member_can_create_topics(uuid) to authenticated;
grant execute on function public.group_member_can_invite(uuid) to authenticated;
grant execute on function public.get_group_permissions_v2(uuid) to authenticated;
grant execute on function public.update_group_permissions_v2(uuid,boolean,boolean,boolean,boolean,boolean,boolean,boolean,integer,integer,boolean) to authenticated;
grant execute on function public.set_group_member_permissions(uuid,uuid,boolean,boolean,boolean,boolean) to authenticated;
grant execute on function public.get_group_member_permissions(uuid,uuid) to authenticated;
grant execute on function public.add_group_member(uuid,text) to authenticated;
grant execute on function public.create_group_topic(uuid,text,text) to authenticated;
grant execute on function public.list_group_topics(uuid) to authenticated;
grant execute on function public.set_group_topic_closed(uuid,uuid,boolean) to authenticated;
grant execute on function public.delete_group_topic(uuid,uuid) to authenticated;
grant execute on function public.request_group_join(uuid) to authenticated;
grant execute on function public.list_group_join_requests(uuid,integer) to authenticated;
grant execute on function public.review_group_join_request(uuid,uuid,boolean) to authenticated;
grant execute on function public.create_group_invite_link(uuid,integer,integer) to authenticated;
grant execute on function public.accept_group_invite(text) to authenticated;
grant execute on function public.revoke_group_invite_link(uuid,uuid) to authenticated;
grant execute on function public.list_group_invite_links(uuid,integer) to authenticated;
grant execute on function public.report_group_message(uuid,uuid,text,text) to authenticated;
grant execute on function public.report_group_member(uuid,uuid,text,text) to authenticated;
grant execute on function public.list_group_reports(uuid,integer) to authenticated;
grant execute on function public.review_group_report(uuid,uuid,text) to authenticated;
grant execute on function public.bulk_moderate_group_members(uuid,uuid[],text,integer) to authenticated;
grant execute on function public.set_group_member_role(uuid,uuid,text) to authenticated;

commit;
