-- Pulse Messenger 4.28.0 — media albums, attachment text search, contact discovery and user safety.
-- Apply after the existing 20261226_* migrations. This migration is idempotent.

-- Albums are one message with several rows in message_attachments.
alter table public.messages drop constraint if exists messages_message_type_check;
alter table public.messages add constraint messages_message_type_check
  check (message_type in ('text','image','video','audio','file','voice','system','album'));
alter table public.messages drop constraint if exists messages_body_or_system;
alter table public.messages add constraint messages_body_or_system
  check (body is not null or message_type in ('image','video','audio','file','voice','system','album'));

-- Per-user OCR/transcription index. Extracted text is private to the account that requested it.
create table if not exists public.message_attachment_search_index (
  attachment_id uuid not null references public.message_attachments(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  search_text text not null,
  source text not null default 'ocr' check (source in ('ocr','transcription')),
  updated_at timestamptz not null default now(),
  primary key (attachment_id,user_id,source)
);
-- pg_trgm provides the operator class used by the search index.
create extension if not exists pg_trgm;
create index if not exists message_attachment_search_text_trgm_idx
  on public.message_attachment_search_index using gin (search_text gin_trgm_ops);
create index if not exists message_attachment_search_user_idx
  on public.message_attachment_search_index(user_id,updated_at desc);
alter table public.message_attachment_search_index enable row level security;
drop policy if exists attachment_search_index_read_self on public.message_attachment_search_index;
create policy attachment_search_index_read_self on public.message_attachment_search_index
  for select to authenticated using (user_id = auth.uid());
revoke all on public.message_attachment_search_index from anon, authenticated;
grant select on public.message_attachment_search_index to authenticated;

create or replace function public.save_attachment_search_text(
  p_storage_path text,
  p_search_text text,
  p_source text default 'ocr'
) returns boolean
language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare attachment_row public.message_attachments%rowtype;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if coalesce(p_source,'ocr') not in ('ocr','transcription') then raise exception 'Недопустимый источник текста'; end if;
  if length(coalesce(p_search_text,'')) > 50000 then raise exception 'Распознанный текст слишком длинный'; end if;
  select ma.* into attachment_row
  from public.message_attachments ma
  join public.messages m on m.id=ma.message_id
  join public.chat_members cm on cm.chat_id=m.chat_id and cm.user_id=auth.uid()
  where ma.storage_path=p_storage_path
  limit 1;
  if not found then raise exception 'Вложение не найдено или недоступно'; end if;
  insert into public.message_attachment_search_index(attachment_id,user_id,search_text,source,updated_at)
  values(attachment_row.id,auth.uid(),left(trim(coalesce(p_search_text,'')),50000),p_source,now())
  on conflict(attachment_id,user_id,source) do update set
    search_text=excluded.search_text,updated_at=now();
  return true;
end; $$;
revoke all on function public.save_attachment_search_text(text,text,text) from public;
grant execute on function public.save_attachment_search_text(text,text,text) to authenticated;

-- Privacy preferences, including who is allowed to initiate a personal conversation.
alter table public.profiles add column if not exists who_can_message_first text not null default 'everyone'
  check (who_can_message_first in ('everyone','friends','nobody'));
alter table public.profiles add column if not exists allow_phone_discovery boolean not null default false;

create or replace function public.update_my_message_privacy(p_who_can_message_first text,p_allow_phone_discovery boolean)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if coalesce(p_who_can_message_first,'everyone') not in ('everyone','friends','nobody') then raise exception 'Некорректное правило первого сообщения'; end if;
  update public.profiles set who_can_message_first=p_who_can_message_first,
    allow_phone_discovery=coalesce(p_allow_phone_discovery,false),updated_at=now()
  where id=auth.uid();
  return found;
end; $$;
revoke all on function public.update_my_message_privacy(text,boolean) from public;
grant execute on function public.update_my_message_privacy(text,boolean) to authenticated;

-- Bidirectional block state. A blocked user is not told who blocked them through this API.
create table if not exists public.user_blocks (
  blocker_id uuid not null references auth.users(id) on delete cascade,
  blocked_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key(blocker_id,blocked_id),
  constraint user_blocks_no_self check(blocker_id <> blocked_id)
);
create index if not exists user_blocks_blocked_idx on public.user_blocks(blocked_id,blocker_id);
alter table public.user_blocks enable row level security;
drop policy if exists user_blocks_read_own on public.user_blocks;
create policy user_blocks_read_own on public.user_blocks for select to authenticated using(blocker_id=auth.uid());
revoke all on public.user_blocks from anon,authenticated;
grant select on public.user_blocks to authenticated;

create or replace function public.set_user_block(p_user_id uuid,p_blocked boolean)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_user_id is null or p_user_id=auth.uid() then raise exception 'Нельзя заблокировать этот профиль'; end if;
  if not exists(select 1 from public.profiles where id=p_user_id) then raise exception 'Пользователь не найден'; end if;
  if coalesce(p_blocked,false) then
    insert into public.user_blocks(blocker_id,blocked_id) values(auth.uid(),p_user_id) on conflict do nothing;
    delete from public.friend_requests where status in ('pending','accepted')
      and ((sender_id=auth.uid() and receiver_id=p_user_id) or (sender_id=p_user_id and receiver_id=auth.uid()));
  else
    delete from public.user_blocks where blocker_id=auth.uid() and blocked_id=p_user_id;
  end if;
  return true;
end; $$;

create or replace function public.list_blocked_users()
returns table(user_id uuid,display_name text,username text,avatar_url text,created_at timestamptz)
language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select p.id,coalesce(p.display_name,'Пользователь'),p.username,p.avatar_url,b.created_at
  from public.user_blocks b join public.profiles p on p.id=b.blocked_id
  where b.blocker_id=auth.uid() order by b.created_at desc;
$$;
revoke all on function public.set_user_block(uuid,boolean) from public;
revoke all on function public.list_blocked_users() from public;
grant execute on function public.set_user_block(uuid,boolean) to authenticated;
grant execute on function public.list_blocked_users() to authenticated;

-- Protect every friend-request entry point, including the older username-based RPC.
create or replace function public.prevent_friend_request_when_blocked()
returns trigger language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if exists (
    select 1 from public.user_blocks b
    where (b.blocker_id=new.sender_id and b.blocked_id=new.receiver_id)
       or (b.blocker_id=new.receiver_id and b.blocked_id=new.sender_id)
  ) then
    raise exception 'Невозможно отправить заявку этому пользователю';
  end if;
  return new;
end; $$;
drop trigger if exists friend_requests_block_guard on public.friend_requests;
create trigger friend_requests_block_guard before insert or update of sender_id,receiver_id on public.friend_requests
for each row execute function public.prevent_friend_request_when_blocked();
revoke all on function public.prevent_friend_request_when_blocked() from public;

-- User reports are stored privately and are not directly readable by ordinary users.
create table if not exists public.user_reports (
  id uuid primary key default gen_random_uuid(),
  reporter_id uuid not null references auth.users(id) on delete cascade,
  subject_user_id uuid not null references auth.users(id) on delete cascade,
  message_id uuid references public.messages(id) on delete set null,
  reason text not null check(reason in ('spam','harassment','impersonation','scam','inappropriate_content','other')),
  details text not null default '',
  status text not null default 'open' check(status in ('open','reviewing','resolved','dismissed')),
  created_at timestamptz not null default now(),
  constraint user_reports_no_self check(reporter_id <> subject_user_id)
);
create index if not exists user_reports_open_idx on public.user_reports(status,created_at desc);
alter table public.user_reports enable row level security;
drop policy if exists user_reports_read_own on public.user_reports;
create policy user_reports_read_own on public.user_reports for select to authenticated using(reporter_id=auth.uid());
revoke all on public.user_reports from anon,authenticated;
grant select on public.user_reports to authenticated;

create or replace function public.report_user(
  p_user_id uuid,p_reason text,p_details text default '',p_message_id uuid default null
) returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare report_id uuid;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_user_id is null or p_user_id=auth.uid() then raise exception 'Некорректный пользователь'; end if;
  if p_reason not in ('spam','harassment','impersonation','scam','inappropriate_content','other') then raise exception 'Выберите причину жалобы'; end if;
  if not exists(select 1 from public.profiles where id=p_user_id) then raise exception 'Пользователь не найден'; end if;
  if p_message_id is not null and not exists(
    select 1 from public.messages m join public.chat_members cm on cm.chat_id=m.chat_id and cm.user_id=auth.uid()
    where m.id=p_message_id and m.sender_id=p_user_id
  ) then raise exception 'Сообщение не найдено или недоступно'; end if;
  if (select count(*) from public.user_reports where reporter_id=auth.uid() and created_at > now()-interval '1 hour') >= 10 then
    raise exception 'Достигнут лимит жалоб. Повторите позже.';
  end if;
  insert into public.user_reports(reporter_id,subject_user_id,message_id,reason,details)
  values(auth.uid(),p_user_id,p_message_id,p_reason,left(trim(coalesce(p_details,'')),1000)) returning id into report_id;
  return report_id;
end; $$;
revoke all on function public.report_user(uuid,text,text,uuid) from public;
grant execute on function public.report_user(uuid,text,text,uuid) to authenticated;

-- ID variant is used for explicitly matched phone-book entries (username may be absent).
create or replace function public.send_friend_request_by_id(p_user_id uuid)
returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare request_id uuid;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_user_id is null or p_user_id=auth.uid() then raise exception 'Нельзя добавить самого себя'; end if;
  if not exists(select 1 from public.profiles where id=p_user_id) then raise exception 'Пользователь не найден'; end if;
  if exists(select 1 from public.user_blocks b where
    (b.blocker_id=auth.uid() and b.blocked_id=p_user_id) or (b.blocker_id=p_user_id and b.blocked_id=auth.uid())) then
    raise exception 'Невозможно отправить заявку этому пользователю';
  end if;
  if exists(select 1 from public.friend_requests where status='accepted' and
    ((sender_id=auth.uid() and receiver_id=p_user_id) or (sender_id=p_user_id and receiver_id=auth.uid()))) then
    raise exception 'Вы уже друзья';
  end if;
  select id into request_id from public.friend_requests where
    ((sender_id=auth.uid() and receiver_id=p_user_id) or (sender_id=p_user_id and receiver_id=auth.uid()))
    and status='pending' limit 1;
  if request_id is not null then return request_id; end if;
  insert into public.friend_requests(sender_id,receiver_id) values(auth.uid(),p_user_id)
    on conflict(sender_id,receiver_id) do update set status='pending',updated_at=now()
    returning id into request_id;
  return request_id;
end; $$;
revoke all on function public.send_friend_request_by_id(uuid) from public;
grant execute on function public.send_friend_request_by_id(uuid) to authenticated;

-- Phone contact matching: caller explicitly opts in, up to 100 numbers per call,
-- at most 5 batches/day. Only profiles with discovery enabled and confirmed phone are returned.
create table if not exists public.phone_discovery_limits (
  user_id uuid not null references auth.users(id) on delete cascade,
  usage_day date not null default current_date,
  request_count integer not null default 0,
  primary key(user_id,usage_day)
);
revoke all on public.phone_discovery_limits from public,anon,authenticated;

create or replace function public.find_users_by_phone(p_phone_numbers text[])
returns table(user_id uuid,display_name text,username text,avatar_url text)
language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare used integer; normalized text[];
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if coalesce(array_length(p_phone_numbers,1),0) > 100 then raise exception 'За один поиск можно проверить не более 100 контактов'; end if;
  insert into public.phone_discovery_limits(user_id,usage_day,request_count)
  values(auth.uid(),current_date,1)
  on conflict(user_id,usage_day) do update set request_count=phone_discovery_limits.request_count+1
  returning request_count into used;
  if used > 5 then raise exception 'Превышен дневной лимит поиска контактов'; end if;
  select array_agg(distinct digits) into normalized
  from unnest(coalesce(p_phone_numbers,'{}'::text[])) raw(value)
  cross join lateral (select regexp_replace(coalesce(raw.value,''),'[^0-9]','','g') as digits) n
  where length(digits) between 8 and 15;
  if normalized is null then return; end if;
  return query
    select distinct p.id,coalesce(p.display_name,'Пользователь'),p.username,p.avatar_url
    from auth.users u join public.profiles p on p.id=u.id
    where u.phone_confirmed_at is not null
      and regexp_replace(coalesce(u.phone,''),'[^0-9]','','g')=any(normalized)
      and p.allow_phone_discovery=true and p.id<>auth.uid()
      and not exists(select 1 from public.user_blocks b where (b.blocker_id=p.id and b.blocked_id=auth.uid()) or (b.blocker_id=auth.uid() and b.blocked_id=p.id));
end; $$;
revoke all on function public.find_users_by_phone(text[]) from public;
grant execute on function public.find_users_by_phone(text[]) to authenticated;

-- Per-account transcription usage. Only the Edge Function service role may consume quota.
create table if not exists public.attachment_transcription_limits (
  user_id uuid not null references auth.users(id) on delete cascade,
  usage_day date not null default current_date,
  request_count integer not null default 0,
  primary key(user_id,usage_day)
);
revoke all on public.attachment_transcription_limits from public,anon,authenticated;
create or replace function public.consume_transcription_quota(p_user_id uuid)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare used integer;
begin
  if auth.role() <> 'service_role' then raise exception 'service_role_required'; end if;
  if p_user_id is null then raise exception 'missing_user'; end if;
  insert into public.attachment_transcription_limits(user_id,usage_day,request_count)
  values(p_user_id,current_date,1)
  on conflict(user_id,usage_day) do update set request_count=attachment_transcription_limits.request_count+1
  returning request_count into used;
  if used > 50 then raise exception 'daily_transcription_limit'; end if;
  return true;
end; $$;
revoke all on function public.consume_transcription_quota(uuid) from public,anon,authenticated;
grant execute on function public.consume_transcription_quota(uuid) to service_role;

-- First-message enforcement and block protection on the server (not just UI).
create or replace function public.enforce_personal_message_privacy()
returns trigger language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare target uuid; policy text;
begin
  -- Trusted backend jobs may create system rows with the service-role key.
  -- Authenticated clients must always write as the signed-in user.
  if auth.role() = 'service_role' then return new; end if;
  if auth.uid() is null or new.sender_id <> auth.uid() then raise exception 'Отправитель не совпадает с текущим аккаунтом'; end if;
  if not exists(select 1 from public.chats where id=new.chat_id and type='personal') then return new; end if;
  select cm.user_id into target from public.chat_members cm
  where cm.chat_id=new.chat_id and cm.user_id<>new.sender_id limit 1;
  if target is null then return new; end if;
  if exists(select 1 from public.user_blocks b where
    (b.blocker_id=new.sender_id and b.blocked_id=target) or (b.blocker_id=target and b.blocked_id=new.sender_id)) then
    raise exception 'Невозможно отправить сообщение этому пользователю';
  end if;
  if exists(select 1 from public.messages m where m.chat_id=new.chat_id) then return new; end if;
  select coalesce(p.who_can_message_first,'everyone') into policy from public.profiles p where p.id=target;
  if policy='nobody' then raise exception 'Пользователь запретил первые сообщения'; end if;
  if policy='friends' and not exists(
    select 1 from public.friend_requests fr where fr.status='accepted' and
      ((fr.sender_id=new.sender_id and fr.receiver_id=target) or (fr.sender_id=target and fr.receiver_id=new.sender_id))
  ) then raise exception 'Сначала отправьте заявку в друзья'; end if;
  return new;
end; $$;
drop trigger if exists messages_enforce_personal_privacy on public.messages;
create trigger messages_enforce_personal_privacy before insert on public.messages
for each row execute function public.enforce_personal_message_privacy();
revoke all on function public.enforce_personal_message_privacy() from public;

-- Extend global search with the current user's OCR/transcription index.
