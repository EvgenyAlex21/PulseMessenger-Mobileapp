-- Pulse Messenger 4.58.0 platform completeness pass.
-- Pairwise encrypted linked-device state sync, Bot API callbacks/inline queries/team roles,
-- Mini App policy support, and hierarchical Community roles/audit.
-- This does not create cross-platform clients or MLS/E2E message keys.

begin;

-- ============================================================================
-- 3.8 Linked devices: authenticated liveness and ECDH encrypted sync envelopes.
-- The ECDH public key is independent from the existing ECDSA device proof key.
-- ============================================================================
alter table public.pulse_device_proofs
  add column if not exists sync_public_key text,
  add column if not exists sync_key_fingerprint text,
  add column if not exists sync_key_signature text check(sync_key_signature is null or sync_key_signature ~ '^[A-Za-z0-9_-]{80,128}$');

create table if not exists public.pulse_device_sync_envelopes (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  sender_device_proof_id uuid not null references public.pulse_device_proofs(id) on delete cascade,
  recipient_linked_device_id uuid not null references public.pulse_linked_devices(id) on delete cascade,
  sync_kind text not null check(sync_kind in ('preferences','drafts','local_index','other')),
  revision bigint not null check(revision > 0),
  encrypted_payload text not null check(char_length(encrypted_payload) between 1 and 524288),
  payload_sha256 text not null check(payload_sha256 ~ '^[0-9a-f]{64}$'),
  created_at timestamptz not null default now(),
  acknowledged_at timestamptz
);
-- Append-only revisions: ACK of one envelope must never acknowledge a newer replacement.
do $$ declare item record; begin
  for item in select conname from pg_constraint where conrelid='public.pulse_device_sync_envelopes'::regclass and contype='u' loop
    execute format('alter table public.pulse_device_sync_envelopes drop constraint %I',item.conname);
  end loop;
end $$;
create index if not exists pulse_device_sync_envelopes_inbox_idx
  on public.pulse_device_sync_envelopes(user_id,recipient_linked_device_id,created_at)
  where acknowledged_at is null;
alter table public.pulse_device_sync_envelopes enable row level security;
revoke all on public.pulse_device_sync_envelopes from public,anon,authenticated;

create or replace function public.pulse_assert_current_linked_device_active()
returns boolean language sql stable security definer set search_path=public,auth,pg_temp as $$
  select auth.uid() is not null
    and nullif(auth.jwt()->>'session_id','') is not null
    and exists (
      select 1
      from auth.sessions s
      join public.pulse_linked_devices l on l.session_id=s.id and l.user_id=s.user_id and l.revoked_at is null
      join public.pulse_device_proofs d on d.id=l.device_proof_id and d.user_id=l.user_id and d.status='active'
      where s.id=nullif(auth.jwt()->>'session_id','')::uuid and s.user_id=auth.uid()
    );
$$;

create or replace function public.pulse_list_device_sync_targets()
returns table(linked_device_id uuid,device_proof_id uuid,device_name text,platform text,app_version text,sync_public_key text,sync_key_fingerprint text,proof_public_key text,sync_key_signature text,is_current boolean,last_seen_at timestamptz)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare sid uuid:=nullif(auth.jwt()->>'session_id','')::uuid;
begin
  if not public.pulse_assert_current_linked_device_active() then raise exception 'linked_device_not_active'; end if;
  return query
    select l.id,d.id,l.device_label,d.platform,d.app_version,d.sync_public_key,d.sync_key_fingerprint,d.proof_public_key,d.sync_key_signature,l.session_id=sid,
      greatest(l.last_seen_at,d.last_seen_at)
    from public.pulse_linked_devices l join public.pulse_device_proofs d on d.id=l.device_proof_id and d.user_id=l.user_id
    where l.user_id=auth.uid() and l.revoked_at is null and d.status='active'
    order by l.last_seen_at desc;
end; $$;

create or replace function public.pulse_put_device_sync_envelope(
  p_recipient_linked_device_id uuid,p_sync_kind text,p_revision bigint,p_encrypted_payload text,p_payload_sha256 text
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare sid uuid:=nullif(auth.jwt()->>'session_id','')::uuid; sender_id uuid; result_id uuid;
begin
  if not public.pulse_assert_current_linked_device_active() then raise exception 'linked_device_not_active'; end if;
  if p_sync_kind not in ('preferences','drafts','local_index','other') or p_revision<=0
    or char_length(coalesce(p_encrypted_payload,'')) not between 1 and 524288
    or p_payload_sha256 !~ '^[0-9a-f]{64}$'
    or encode(digest(convert_to(p_encrypted_payload,'UTF8'),'sha256'),'hex')<>p_payload_sha256 then
    raise exception 'invalid_sync_envelope';
  end if;
  select l.device_proof_id into sender_id from public.pulse_linked_devices l
    where l.user_id=auth.uid() and l.session_id=sid and l.revoked_at is null for update;
  if sender_id is null or not exists(select 1 from public.pulse_device_proofs d where d.id=sender_id and d.user_id=auth.uid() and d.status='active' and d.sync_public_key is not null) then
    raise exception 'sender_sync_key_missing';
  end if;
  if not exists(select 1 from public.pulse_linked_devices target join public.pulse_device_proofs d on d.id=target.device_proof_id
    where target.id=p_recipient_linked_device_id and target.user_id=auth.uid() and target.revoked_at is null
      and target.session_id<>sid and d.status='active' and d.sync_public_key is not null and d.sync_key_signature is not null) then
    raise exception 'recipient_not_ready';
  end if;
  insert into public.pulse_device_sync_envelopes(user_id,sender_device_proof_id,recipient_linked_device_id,sync_kind,revision,encrypted_payload,payload_sha256)
  values(auth.uid(),sender_id,p_recipient_linked_device_id,p_sync_kind,p_revision,p_encrypted_payload,p_payload_sha256)
  returning id into result_id;
  -- Retain acknowledged envelopes briefly for diagnosis, then prune this user's old history.
  delete from public.pulse_device_sync_envelopes where user_id=auth.uid() and acknowledged_at<now()-interval '30 days';
  return result_id;
end; $$;

create or replace function public.pulse_list_pending_device_sync_envelopes()
returns table(id uuid,sender_device_proof_id uuid,sender_device_name text,sender_sync_public_key text,sender_proof_public_key text,sender_sync_key_signature text,sync_kind text,revision bigint,encrypted_payload text,payload_sha256 text,created_at timestamptz)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare sid uuid:=nullif(auth.jwt()->>'session_id','')::uuid; target_id uuid;
begin
  if not public.pulse_assert_current_linked_device_active() then raise exception 'linked_device_not_active'; end if;
  select l.id into target_id from public.pulse_linked_devices l where l.user_id=auth.uid() and l.session_id=sid and l.revoked_at is null;
  return query select e.id,e.sender_device_proof_id,d.device_name,d.sync_public_key,d.proof_public_key,d.sync_key_signature,e.sync_kind,e.revision,e.encrypted_payload,e.payload_sha256,e.created_at
    from public.pulse_device_sync_envelopes e
    join public.pulse_device_proofs d on d.id=e.sender_device_proof_id and d.user_id=e.user_id and d.status='active'
    where e.user_id=auth.uid() and e.recipient_linked_device_id=target_id and e.acknowledged_at is null and d.sync_key_signature is not null
    order by e.created_at asc,e.id asc limit 50;
end; $$;

create or replace function public.pulse_ack_device_sync_envelope(p_envelope_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare sid uuid:=nullif(auth.jwt()->>'session_id','')::uuid; target_id uuid; affected integer;
begin
  if not public.pulse_assert_current_linked_device_active() then raise exception 'linked_device_not_active'; end if;
  select id into target_id from public.pulse_linked_devices where user_id=auth.uid() and session_id=sid and revoked_at is null;
  update public.pulse_device_sync_envelopes set acknowledged_at=coalesce(acknowledged_at,now())
    where id=p_envelope_id and user_id=auth.uid() and recipient_linked_device_id=target_id;
  get diagnostics affected=row_count;
  return affected=1;
end; $$;

-- ============================================================================
-- 3.9 Bot API: inline queries, callback lifecycle, keyboards, teams and analytics.
-- ============================================================================
alter table public.pulse_bots add column if not exists inline_enabled boolean not null default true;
alter table public.pulse_bot_updates drop constraint if exists pulse_bot_updates_update_type_check;
alter table public.pulse_bot_updates add constraint pulse_bot_updates_update_type_check
  check(update_type in ('message','membership','callback','callback_query','inline_query','channel_post','edited_message'));

create table if not exists public.pulse_bot_team_members (
  bot_id uuid not null references public.pulse_bots(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null check(role in ('manager','developer','analyst')),
  invited_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  primary key(bot_id,user_id)
);
alter table public.pulse_bot_team_members enable row level security;
revoke all on public.pulse_bot_team_members from public,anon,authenticated;

create table if not exists public.pulse_bot_message_markup (
  message_id uuid primary key references public.messages(id) on delete cascade,
  bot_id uuid not null references public.pulse_bots(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  reply_markup jsonb not null check(octet_length(reply_markup::text)<=16384),
  created_at timestamptz not null default now()
);
alter table public.pulse_bot_message_markup enable row level security;
revoke all on public.pulse_bot_message_markup from public,anon,authenticated;
drop policy if exists pulse_bot_message_markup_member_read on public.pulse_bot_message_markup;
create policy pulse_bot_message_markup_member_read on public.pulse_bot_message_markup for select to authenticated
  using (exists(select 1 from public.chat_members m where m.chat_id=pulse_bot_message_markup.chat_id and m.user_id=auth.uid())
    and not exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=pulse_bot_message_markup.chat_id and e.state='active'));
grant select on public.pulse_bot_message_markup to authenticated;

create table if not exists public.pulse_bot_callback_queries (
  id uuid primary key default gen_random_uuid(),
  bot_id uuid not null references public.pulse_bots(id) on delete cascade,
  message_id uuid not null references public.messages(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  callback_data text not null check(char_length(callback_data) between 1 and 64),
  response_text text,
  show_alert boolean not null default false,
  answered_at timestamptz,
  expires_at timestamptz not null default now()+interval '2 minutes',
  created_at timestamptz not null default now()
);
create index if not exists pulse_bot_callback_pending_idx on public.pulse_bot_callback_queries(bot_id,created_at) where answered_at is null;
alter table public.pulse_bot_callback_queries enable row level security;
revoke all on public.pulse_bot_callback_queries from public,anon,authenticated;

create table if not exists public.pulse_bot_inline_queries (
  id uuid primary key default gen_random_uuid(),
  bot_id uuid not null references public.pulse_bots(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  query text not null check(char_length(query)<=256),
  results jsonb,
  answered boolean not null default false,
  expires_at timestamptz not null default now()+interval '60 seconds',
  created_at timestamptz not null default now()
);
create index if not exists pulse_bot_inline_query_pending_idx on public.pulse_bot_inline_queries(bot_id,created_at) where answered=false;
alter table public.pulse_bot_inline_queries enable row level security;
revoke all on public.pulse_bot_inline_queries from public,anon,authenticated;

create table if not exists public.pulse_bot_audit_events (
  id bigint generated always as identity primary key,
  bot_id uuid not null references public.pulse_bots(id) on delete cascade,
  actor_id uuid references auth.users(id) on delete set null,
  action text not null check(char_length(action) between 1 and 64),
  details jsonb not null default '{}'::jsonb check(octet_length(details::text)<=4096),
  created_at timestamptz not null default now()
);
alter table public.pulse_bot_audit_events enable row level security;
revoke all on public.pulse_bot_audit_events from public,anon,authenticated;

create or replace function public.pulse_bot_can_manage(p_bot_id uuid,p_user_id uuid)
returns boolean language sql stable security definer set search_path=public,auth,pg_temp as $$
  select exists(select 1 from public.pulse_bots b where b.id=p_bot_id and b.owner_id=p_user_id and b.enabled)
    or exists(select 1 from public.pulse_bot_team_members t where t.bot_id=p_bot_id and t.user_id=p_user_id and t.role in ('manager','developer'));
$$;

create or replace function public.pulse_set_bot_developer(p_bot_id uuid,p_username text,p_role text)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare target uuid; affected integer;
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_bots where id=p_bot_id and owner_id=auth.uid() and enabled) then raise exception 'bot_owner_required'; end if;
  if p_role not in ('manager','developer','analyst') then raise exception 'invalid_bot_team_role'; end if;
  select id into target from public.profiles where lower(username)=lower(trim(coalesce(p_username,''))) limit 1;
  if target is null or target=auth.uid() then raise exception 'bot_team_user_not_found'; end if;
  insert into public.pulse_bot_team_members(bot_id,user_id,role,invited_by) values(p_bot_id,target,p_role,auth.uid())
  on conflict(bot_id,user_id) do update set role=excluded.role,invited_by=excluded.invited_by,created_at=now();
  insert into public.pulse_bot_audit_events(bot_id,actor_id,action,details) values(p_bot_id,auth.uid(),'team_role_changed',jsonb_build_object('target_user_id',target,'role',p_role));
  return true;
end; $$;

create or replace function public.pulse_remove_bot_developer(p_bot_id uuid,p_user_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_bots where id=p_bot_id and owner_id=auth.uid()) then raise exception 'bot_owner_required'; end if;
  delete from public.pulse_bot_team_members where bot_id=p_bot_id and user_id=p_user_id;
  get diagnostics affected=row_count;
  if affected=1 then insert into public.pulse_bot_audit_events(bot_id,actor_id,action,details) values(p_bot_id,auth.uid(),'team_member_removed',jsonb_build_object('target_user_id',p_user_id)); end if;
  return affected=1;
end; $$;

create or replace function public.pulse_list_bot_team(p_bot_id uuid)
returns table(user_id uuid,username text,display_name text,role text,created_at timestamptz)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_bots b where b.id=p_bot_id and (b.owner_id=auth.uid() or exists(select 1 from public.pulse_bot_team_members t where t.bot_id=b.id and t.user_id=auth.uid() and t.role in ('manager','developer','analyst')))) then raise exception 'bot_team_access_denied'; end if;
  return query select t.user_id,p.username,p.display_name,t.role,t.created_at from public.pulse_bot_team_members t join public.profiles p on p.id=t.user_id where t.bot_id=p_bot_id order by t.created_at;
end; $$;

create or replace function public.pulse_get_bot_analytics(p_bot_id uuid,p_days integer default 30)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare days_value integer:=greatest(1,least(coalesce(p_days,30),90)); result jsonb;
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_bots b where b.id=p_bot_id and (b.owner_id=auth.uid() or exists(select 1 from public.pulse_bot_team_members t where t.bot_id=b.id and t.user_id=auth.uid() and t.role in ('manager','analyst')))) then raise exception 'bot_analytics_access_denied'; end if;
  select jsonb_build_object(
    'updates',count(*),
    'messages',count(*) filter(where u.update_type in ('message','edited_message')),
    'callbacks',count(*) filter(where u.update_type='callback_query'),
    'inline_queries',count(*) filter(where u.update_type='inline_query'),
    'memberships',count(*) filter(where u.update_type='membership'),
    'active_users',count(distinct nullif(u.payload->>'user_id',''))
  ) into result from public.pulse_bot_updates u where u.bot_id=p_bot_id and u.created_at>=now()-make_interval(days=>days_value);
  return coalesce(result,'{}'::jsonb)||jsonb_build_object('days',days_value);
end; $$;

create or replace function public.pulse_submit_bot_inline_query(p_username text,p_query text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare target public.pulse_bots%rowtype; query_id uuid;
begin
  if auth.uid() is null or char_length(coalesce(p_query,''))>256 then raise exception 'invalid_inline_query'; end if;
  select * into target from public.pulse_bots where username=lower(trim(coalesce(p_username,''))) and enabled and inline_enabled;
  if target.id is null then raise exception 'inline_bot_unavailable'; end if;
  insert into public.pulse_bot_inline_queries(bot_id,user_id,query) values(target.id,auth.uid(),trim(coalesce(p_query,''))) returning id into query_id;
  insert into public.pulse_bot_updates(bot_id,update_type,payload) values(target.id,'inline_query',jsonb_build_object('inline_query_id',query_id,'user_id',auth.uid(),'query',trim(coalesce(p_query,''))));
  return query_id;
end; $$;

create or replace function public.pulse_get_bot_inline_query_results(p_inline_query_id uuid)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare item public.pulse_bot_inline_queries%rowtype;
begin
  select * into item from public.pulse_bot_inline_queries where id=p_inline_query_id and user_id=auth.uid();
  if item.id is null then raise exception 'inline_query_not_found'; end if;
  if item.expires_at<=now() then raise exception 'inline_query_expired'; end if;
  return jsonb_build_object('answered',item.answered,'results',coalesce(item.results,'[]'::jsonb),'expires_at',item.expires_at);
end; $$;

create or replace function public.pulse_press_bot_callback(p_message_id uuid,p_callback_data text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare markup public.pulse_bot_message_markup%rowtype; callback_id uuid; row_button jsonb; found_button boolean:=false;
begin
  if auth.uid() is null or char_length(coalesce(p_callback_data,'')) not between 1 and 64 then raise exception 'invalid_callback'; end if;
  select * into markup from public.pulse_bot_message_markup where message_id=p_message_id;
  if markup.message_id is null or not exists(select 1 from public.chat_members where chat_id=markup.chat_id and user_id=auth.uid()) then raise exception 'callback_forbidden'; end if;
  if exists(select 1 from public.pulse_e2e_conversations where chat_id=markup.chat_id and state='active') then raise exception 'bot_callbacks_disabled_for_e2e_chat'; end if;
  if not exists(select 1 from public.pulse_bots where id=markup.bot_id and enabled) then raise exception 'bot_disabled'; end if;
  select true into found_button from jsonb_array_elements(coalesce(markup.reply_markup->'inline_keyboard','[]'::jsonb)) r
    cross join lateral jsonb_array_elements(r) b where b->>'callback_data'=p_callback_data limit 1;
  if not coalesce(found_button,false) then raise exception 'callback_data_not_in_keyboard'; end if;
  insert into public.pulse_bot_callback_queries(bot_id,message_id,chat_id,user_id,callback_data) values(markup.bot_id,markup.message_id,markup.chat_id,auth.uid(),p_callback_data) returning id into callback_id;
  insert into public.pulse_bot_updates(bot_id,update_type,payload) values(markup.bot_id,'callback_query',jsonb_build_object('callback_query_id',callback_id,'message_id',markup.message_id,'chat_id',markup.chat_id,'user_id',auth.uid(),'data',p_callback_data));
  return callback_id;
end; $$;

create or replace function public.pulse_get_message_bot_markup(p_message_id uuid)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare chat_value uuid; result jsonb;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  select chat_id into chat_value from public.messages where id=p_message_id;
  if chat_value is null or not exists(select 1 from public.chat_members where chat_id=chat_value and user_id=auth.uid()) then raise exception 'message_not_found'; end if;
  if exists(select 1 from public.pulse_e2e_conversations where chat_id=chat_value and state='active') then raise exception 'bot_markup_disabled_for_e2e_chat'; end if;
  select reply_markup into result from public.pulse_bot_message_markup where message_id=p_message_id;
  return coalesce(result,'{}'::jsonb);
end; $$;

create or replace function public.pulse_get_bot_callback_result(p_callback_id uuid)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare item public.pulse_bot_callback_queries%rowtype;
begin
  select * into item from public.pulse_bot_callback_queries where id=p_callback_id and user_id=auth.uid();
  if item.id is null then raise exception 'callback_not_found'; end if;
  if item.expires_at<=now() then raise exception 'callback_expired'; end if;
  return jsonb_build_object('answered',item.answered_at is not null,'text',item.response_text,'show_alert',item.show_alert);
end; $$;

-- ============================================================================
-- 3.10 Mini Apps: stronger per-origin configuration and launch/session metadata.
-- No claim of OS-process isolation; WebView hardening remains client-side.
-- ============================================================================
alter table public.pulse_mini_apps add column if not exists developer_contact text not null default '' check(char_length(developer_contact)<=254);
alter table public.pulse_mini_apps add column if not exists privacy_policy_url text not null default '' check(privacy_policy_url='' or privacy_policy_url ~ '^https://[^[:space:]]+$');
alter table public.pulse_mini_apps add column if not exists terms_url text not null default '' check(terms_url='' or terms_url ~ '^https://[^[:space:]]+$');
alter table public.pulse_mini_apps add column if not exists icon_url text not null default '' check(icon_url='' or icon_url ~ '^https://[^[:space:]]+$');
alter table public.pulse_mini_app_launch_grants add column if not exists last_used_at timestamptz;
create index if not exists pulse_mini_app_public_catalog_idx on public.pulse_mini_apps(is_public,created_at desc) where enabled;

create or replace function public.pulse_discover_mini_apps(p_query text default '')
returns table(id uuid,title text,description text,origin text,launch_path text,permissions text[],owner_id uuid,privacy_policy_url text,terms_url text,icon_url text)
language sql stable security definer set search_path=public,auth,pg_temp as $$
 select a.id,a.title,a.description,a.origin,a.launch_path,a.permissions,a.owner_id,a.privacy_policy_url,a.terms_url,a.icon_url
 from public.pulse_mini_apps a where a.enabled and a.is_public
   and (nullif(trim(coalesce(p_query,'')),'') is null or a.title ilike '%'||left(trim(p_query),80)||'%' or a.description ilike '%'||left(trim(p_query),80)||'%')
 order by a.created_at desc limit 100;
$$;

-- ============================================================================
-- 3.11 Communities: nested hierarchy, effective inherited roles and audit trail.
-- Maximum depth 8; a community has at most one parent to avoid role ambiguity.
-- ============================================================================
alter table public.pulse_communities add column if not exists parent_community_id uuid references public.pulse_communities(id) on delete set null;
alter table public.pulse_communities add column if not exists hierarchy_order integer not null default 0;
create index if not exists pulse_communities_parent_idx on public.pulse_communities(parent_community_id,hierarchy_order,created_at);

create table if not exists public.pulse_community_audit_events (
 id bigint generated always as identity primary key,
 community_id uuid references public.pulse_communities(id) on delete set null,
 community_title text not null,
 actor_id uuid references auth.users(id) on delete set null,
 action text not null check(char_length(action) between 1 and 64),
 target_user_id uuid references auth.users(id) on delete set null,
 details jsonb not null default '{}'::jsonb check(octet_length(details::text)<=4096),
 created_at timestamptz not null default now()
);
create index if not exists pulse_community_audit_recent_idx on public.pulse_community_audit_events(community_id,created_at desc);
alter table public.pulse_community_audit_events enable row level security;
revoke all on public.pulse_community_audit_events from public,anon,authenticated;

create or replace function public.pulse_community_effective_role(p_community_id uuid,p_user_id uuid default auth.uid())
returns text language sql stable security definer set search_path=public,auth,pg_temp as $$
 with recursive ancestors(id,parent_community_id,depth,path) as (
   select c.id,c.parent_community_id,0,array[c.id] from public.pulse_communities c where c.id=p_community_id
   union all
   select p.id,p.parent_community_id,a.depth+1,a.path||p.id
   from ancestors a join public.pulse_communities p on p.id=a.parent_community_id
   where a.depth<8 and not p.id=any(a.path)
 ), candidates as (
   select m.role,case when a.depth=0 then 100 else 50-a.depth end priority,
     case when a.depth=0 then m.role when m.role in ('owner','admin') then 'admin' else 'member' end effective_role
   from ancestors a join public.pulse_community_members m on m.community_id=a.id and m.user_id=p_user_id
 )
 select effective_role from candidates order by priority desc,
   case effective_role when 'owner' then 3 when 'admin' then 2 else 1 end desc limit 1;
$$;

create or replace function public.pulse_set_community_parent(p_community_id uuid,p_parent_community_id uuid,p_display_order integer default 0)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare depth_to_parent integer;
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid() and role='owner') then raise exception 'child_community_owner_required'; end if;
  if p_parent_community_id is not null then
    if not exists(select 1 from public.pulse_community_members where community_id=p_parent_community_id and user_id=auth.uid() and role in ('owner','admin')) then raise exception 'parent_community_admin_required'; end if;
    if p_parent_community_id=p_community_id then raise exception 'community_hierarchy_cycle'; end if;
    if exists(with recursive descendants(id,depth,path) as (
      select p_community_id,0,array[p_community_id]
      union all select c.id,d.depth+1,d.path||c.id from descendants d join public.pulse_communities c on c.parent_community_id=d.id
      where d.depth<9 and not c.id=any(d.path)
    ) select 1 from descendants where id=p_parent_community_id) then raise exception 'community_hierarchy_cycle'; end if;
    with recursive ancestors(id,parent_community_id,depth) as (
      select id,parent_community_id,0 from public.pulse_communities where id=p_parent_community_id
      union all select p.id,p.parent_community_id,a.depth+1 from ancestors a join public.pulse_communities p on p.id=a.parent_community_id where a.depth<9
    ) select coalesce(max(depth),0) into depth_to_parent from ancestors;
    if depth_to_parent>=7 then raise exception 'community_hierarchy_max_depth_8'; end if;
  end if;
  update public.pulse_communities set parent_community_id=p_parent_community_id,hierarchy_order=greatest(-10000,least(coalesce(p_display_order,0),10000)),updated_at=now()
    where id=p_community_id;
  if not found then raise exception 'community_not_found'; end if;
  insert into public.pulse_community_audit_events(community_id,community_title,actor_id,action,details)
    select id,title,auth.uid(),'parent_changed',jsonb_build_object('parent_community_id',p_parent_community_id) from public.pulse_communities where id=p_community_id;
  return true;
end; $$;

create or replace function public.pulse_list_community_hierarchy(p_root_community_id uuid default null)
returns table(id uuid,parent_community_id uuid,title text,role text,depth integer,hierarchy_order integer,is_private boolean)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  return query
  with recursive tree(id,parent_community_id,title,depth,hierarchy_order,is_private,path) as (
    select c.id,c.parent_community_id,c.title,0,c.hierarchy_order,c.is_private,array[c.id]
      from public.pulse_communities c
     where (p_root_community_id is null and c.parent_community_id is null)
        or c.id=p_root_community_id
    union all
    select c.id,c.parent_community_id,c.title,t.depth+1,c.hierarchy_order,c.is_private,t.path||c.id
      from tree t join public.pulse_communities c on c.parent_community_id=t.id
     where t.depth<8 and not c.id=any(t.path)
  )
  select t.id,t.parent_community_id,t.title,public.pulse_community_effective_role(t.id,auth.uid()),t.depth,t.hierarchy_order,t.is_private
    from tree t where public.pulse_community_effective_role(t.id,auth.uid()) is not null
   order by t.depth,t.parent_community_id nulls first,t.hierarchy_order,t.title;
end; $$;

create or replace function public.pulse_set_community_member_role(p_community_id uuid,p_user_id uuid,p_role text)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor_role text; affected integer;
begin
  actor_role:=public.pulse_community_effective_role(p_community_id,auth.uid());
  if actor_role is distinct from 'owner' and actor_role is distinct from 'admin' then raise exception 'community_admin_required'; end if;
  if p_role not in ('admin','member') or p_user_id=auth.uid() then raise exception 'invalid_community_role_change'; end if;
  if not exists(select 1 from public.pulse_community_members where community_id=p_community_id and user_id=p_user_id) then raise exception 'direct_community_member_not_found'; end if;
  if exists(select 1 from public.pulse_community_members where community_id=p_community_id and user_id=p_user_id and role='owner') then raise exception 'community_owner_role_immutable'; end if;
  if actor_role='admin' and p_role='admin' then raise exception 'only_owner_can_promote_admin'; end if;
  update public.pulse_community_members set role=p_role where community_id=p_community_id and user_id=p_user_id;
  get diagnostics affected=row_count;
  if affected=1 then
    insert into public.pulse_community_audit_events(community_id,community_title,actor_id,action,target_user_id,details)
      select id,title,auth.uid(),'member_role_changed',p_user_id,jsonb_build_object('role',p_role) from public.pulse_communities where id=p_community_id;
  end if;
  return affected=1;
end; $$;

create or replace function public.pulse_list_community_audit(p_community_id uuid,p_limit integer default 100)
returns table(id bigint,actor_id uuid,action text,target_user_id uuid,details jsonb,created_at timestamptz)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
begin
  if coalesce(public.pulse_community_effective_role(p_community_id,auth.uid()),'') not in ('owner','admin') then raise exception 'community_audit_access_denied'; end if;
  return query select e.id,e.actor_id,e.action,e.target_user_id,e.details,e.created_at from public.pulse_community_audit_events e
    where e.community_id=p_community_id order by e.created_at desc limit greatest(1,least(coalesce(p_limit,100),200));
end; $$;

create or replace function public.pulse_audit_community_mutation()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare cid uuid; actor uuid:=auth.uid(); action_name text; title_value text; target_user uuid; details_value jsonb:='{}'::jsonb;
begin
  if tg_table_name='pulse_communities' then
    cid:=case when tg_op='DELETE' then old.id else new.id end;
    title_value:=case when tg_op='DELETE' then old.title else new.title end;
    action_name:=case when tg_op='INSERT' then 'community_created' when tg_op='DELETE' then 'community_deleted' else 'community_updated' end;
  elsif tg_table_name='pulse_community_members' then
    cid:=case when tg_op='DELETE' then old.community_id else new.community_id end;
    target_user:=case when tg_op='DELETE' then old.user_id else new.user_id end;
    action_name:=case when tg_op='INSERT' then 'member_joined' when tg_op='DELETE' then 'member_left' else 'member_updated' end;
    details_value:=jsonb_build_object('role',case when tg_op='DELETE' then old.role else new.role end);
  elsif tg_table_name='pulse_community_chats' then
    cid:=case when tg_op='DELETE' then old.community_id else new.community_id end;
    action_name:=case when tg_op='INSERT' then 'group_linked' else 'group_unlinked' end;
    details_value:=jsonb_build_object('chat_id',case when tg_op='DELETE' then old.chat_id else new.chat_id end);
  else
    cid:=case when tg_op='DELETE' then old.community_id else new.community_id end;
    action_name:=case when tg_op='INSERT' then 'channel_linked' else 'channel_unlinked' end;
    details_value:=jsonb_build_object('channel_id',case when tg_op='DELETE' then old.channel_id else new.channel_id end);
  end if;
  if title_value is null then select c.title into title_value from public.pulse_communities c where c.id=cid; end if;
  insert into public.pulse_community_audit_events(community_id,community_title,actor_id,action,target_user_id,details)
    values(cid,coalesce(title_value,'Deleted community'),actor,action_name,target_user,details_value);
  if tg_op='DELETE' then return old; else return new; end if;
end; $$;

drop trigger if exists pulse_community_audit_community on public.pulse_communities;
create trigger pulse_community_audit_community after insert or update or delete on public.pulse_communities for each row execute function public.pulse_audit_community_mutation();
drop trigger if exists pulse_community_audit_members on public.pulse_community_members;
create trigger pulse_community_audit_members after insert or update or delete on public.pulse_community_members for each row execute function public.pulse_audit_community_mutation();
drop trigger if exists pulse_community_audit_groups on public.pulse_community_chats;
create trigger pulse_community_audit_groups after insert or delete on public.pulse_community_chats for each row execute function public.pulse_audit_community_mutation();
drop trigger if exists pulse_community_audit_channels on public.pulse_community_channels;
create trigger pulse_community_audit_channels after insert or delete on public.pulse_community_channels for each row execute function public.pulse_audit_community_mutation();

-- Rebuild the community listing with inherited access. Existing client columns remain unchanged.
drop function if exists public.pulse_list_communities();
create function public.pulse_list_communities()
returns table(id uuid,title text,description text,role text,members_count bigint,groups_count bigint,channels_count bigint,is_private boolean,invite_code text)
language sql stable security definer set search_path=public,auth,pg_temp as $$
 select c.id,c.title,c.description,public.pulse_community_effective_role(c.id,auth.uid()),
   (select count(*) from public.pulse_community_members x where x.community_id=c.id),
   (select count(*) from public.pulse_community_chats x where x.community_id=c.id),
   (select count(*) from public.pulse_community_channels x where x.community_id=c.id),c.is_private,
   case when public.pulse_community_effective_role(c.id,auth.uid()) in ('owner','admin') then c.invite_code else null end
 from public.pulse_communities c where public.pulse_community_effective_role(c.id,auth.uid()) is not null
 order by c.updated_at desc;
$$;

create or replace function public.pulse_list_community_children(p_community_id uuid)
returns table(kind text,id uuid,title text,display_order integer)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
begin
 if public.pulse_community_effective_role(p_community_id,auth.uid()) is null then raise exception 'community_member_required'; end if;
 return query
 select 'group'::text,c.id,c.title,cc.display_order from public.pulse_community_chats cc join public.chats c on c.id=cc.chat_id
 where cc.community_id=p_community_id and exists(select 1 from public.chat_members m where m.chat_id=c.id and m.user_id=auth.uid())
 union all
 select case when cl.is_announcement then 'announcement' else 'channel' end::text,ch.id,ch.title,cl.display_order
 from public.pulse_community_channels cl join public.pulse_channels ch on ch.id=cl.channel_id
 where cl.community_id=p_community_id and exists(select 1 from public.pulse_channel_members m where m.channel_id=ch.id and m.user_id=auth.uid())
 union all
 select 'community'::text,c.id,c.title,c.hierarchy_order from public.pulse_communities c
 where c.parent_community_id=p_community_id and public.pulse_community_effective_role(c.id,auth.uid()) is not null
 order by 1,4,3;
end; $$;

-- Update community manager checks to include inherited manager roles.
create or replace function public.pulse_link_community_chat(p_community_id uuid,p_chat_id uuid,p_display_order integer default 0)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor_role text; owner_role text; cm record; affected integer; already_member boolean; has_community_grant boolean;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 actor_role:=public.pulse_community_effective_role(p_community_id,auth.uid());
 if coalesce(actor_role,'') not in ('owner','admin') then raise exception 'community_admin_required'; end if;
 select role into owner_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
 if owner_role not in ('owner','admin') then raise exception 'chat_admin_required'; end if;
 if not exists(select 1 from public.chats where id=p_chat_id and type='group') then raise exception 'only_group_chats_can_be_linked'; end if;
 insert into public.pulse_community_chats(community_id,chat_id,display_order) values(p_community_id,p_chat_id,p_display_order) on conflict do update set display_order=excluded.display_order;
 for cm in
   with recursive ancestors(id,parent_community_id,depth) as (
     select id,parent_community_id,0 from public.pulse_communities where id=p_community_id
     union all select p.id,p.parent_community_id,a.depth+1 from ancestors a join public.pulse_communities p on p.id=a.parent_community_id where a.depth<8
   ) select m.user_id,ancestors.id as grant_id from ancestors join public.pulse_community_members m on m.community_id=ancestors.id
 loop
   select exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=cm.user_id) into already_member;
   select exists(select 1 from public.pulse_community_child_memberships where user_id=cm.user_id and child_kind='group' and child_id=p_chat_id) into has_community_grant;
   insert into public.chat_members(chat_id,user_id,role) values(p_chat_id,cm.user_id,'member') on conflict do nothing;
   get diagnostics affected=row_count;
   if affected=1 or (already_member and has_community_grant) then
     insert into public.pulse_community_child_memberships(community_id,user_id,child_kind,child_id) values(cm.grant_id,cm.user_id,'group',p_chat_id) on conflict do nothing;
   end if;
 end loop;
 update public.pulse_communities set updated_at=now() where id=p_community_id;
 return true;
end; $$;

create or replace function public.pulse_link_community_channel(p_community_id uuid,p_channel_id uuid,p_display_order integer default 0,p_is_announcement boolean default false)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor_role text; cm record; affected integer; already_member boolean; has_community_grant boolean;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 actor_role:=public.pulse_community_effective_role(p_community_id,auth.uid());
 if coalesce(actor_role,'') not in ('owner','admin') then raise exception 'community_admin_required'; end if;
 if not exists(select 1 from public.pulse_channels c where c.id=p_channel_id and (c.owner_id=auth.uid() or exists(select 1 from public.pulse_channel_members m where m.channel_id=c.id and m.user_id=auth.uid() and m.role in ('owner','admin')))) then raise exception 'channel_admin_required'; end if;
 insert into public.pulse_community_channels(community_id,channel_id,display_order,is_announcement) values(p_community_id,p_channel_id,p_display_order,p_is_announcement) on conflict do update set display_order=excluded.display_order,is_announcement=excluded.is_announcement;
 for cm in
   with recursive ancestors(id,parent_community_id,depth) as (
     select id,parent_community_id,0 from public.pulse_communities where id=p_community_id
     union all select p.id,p.parent_community_id,a.depth+1 from ancestors a join public.pulse_communities p on p.id=a.parent_community_id where a.depth<8
   ) select m.user_id,ancestors.id as grant_id from ancestors join public.pulse_community_members m on m.community_id=ancestors.id
 loop
   select exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=cm.user_id) into already_member;
   select exists(select 1 from public.pulse_community_child_memberships where user_id=cm.user_id and child_kind='channel' and child_id=p_channel_id) into has_community_grant;
   insert into public.pulse_channel_members(channel_id,user_id,role) values(p_channel_id,cm.user_id,'member') on conflict do nothing;
   get diagnostics affected=row_count;
   if affected=1 or (already_member and has_community_grant) then
     insert into public.pulse_community_child_memberships(community_id,user_id,child_kind,child_id) values(cm.grant_id,cm.user_id,'channel',p_channel_id) on conflict do nothing;
   end if;
 end loop;
 update public.pulse_communities set updated_at=now() where id=p_community_id;
 return true;
end; $$;

-- New community parent setter is intentionally owner-only for both nodes; no inherited admin can move a tree.
-- User-facing direct membership remains in pulse_community_members; effective access is resolved from ancestors.

-- Additional production contracts used by the 4.58 Android screens and Bot API.

-- Enqueue every bot update for webhook delivery. Existing producers may also enqueue;
-- the unique key makes this idempotent and keeps polling/webhook delivery consistent.
create or replace function public.pulse_enqueue_bot_update_webhook()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  insert into public.pulse_bot_webhook_queue(bot_id,update_id)
  select new.bot_id,new.id from public.pulse_bot_webhooks w where w.bot_id=new.bot_id and w.active
  on conflict(bot_id,update_id) do nothing;
  return new;
end; $$;
drop trigger if exists pulse_bot_update_webhook_enqueue on public.pulse_bot_updates;
create trigger pulse_bot_update_webhook_enqueue after insert on public.pulse_bot_updates
for each row execute function public.pulse_enqueue_bot_update_webhook();

create or replace function public.pulse_bot_send_message_with_markup(
  p_bot_id uuid,p_chat_id uuid,p_text text,p_reply_markup jsonb default null
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare bot public.pulse_bots%rowtype; new_id uuid; row_json jsonb; button_json jsonb; rows_count integer:=0; row_count integer; text_value text; callback_value text; url_value text;
begin
  select * into bot from public.pulse_bots where id=p_bot_id and enabled;
  if bot.id is null then raise exception 'bot_disabled'; end if;
  if char_length(trim(coalesce(p_text,''))) not between 1 and 4000 then raise exception 'invalid_message'; end if;
  if not exists(select 1 from public.pulse_bot_chat_permissions p where p.bot_id=p_bot_id and p.chat_id=p_chat_id and p.can_send)
     or not exists(select 1 from public.chat_members m where m.chat_id=p_chat_id and m.user_id=bot.owner_id) then raise exception 'bot_chat_permission_denied'; end if;
  if p_reply_markup is not null then
    if jsonb_typeof(p_reply_markup)<>'object' or jsonb_typeof(p_reply_markup->'inline_keyboard')<>'array'
       or jsonb_array_length(p_reply_markup->'inline_keyboard') not between 1 and 8 then raise exception 'invalid_inline_keyboard'; end if;
    for row_json in select value from jsonb_array_elements(p_reply_markup->'inline_keyboard') loop
      rows_count:=rows_count+1;
      if jsonb_typeof(row_json)<>'array' then raise exception 'invalid_inline_keyboard_row'; end if;
      row_count:=jsonb_array_length(row_json);
      if row_count not between 1 and 8 then raise exception 'invalid_inline_keyboard_row_size'; end if;
      for button_json in select value from jsonb_array_elements(row_json) loop
        text_value:=button_json->>'text'; callback_value:=button_json->>'callback_data'; url_value:=button_json->>'url';
        if jsonb_typeof(button_json)<>'object' or char_length(coalesce(text_value,'')) not between 1 and 64
           or ((callback_value is null)=(url_value is null)) then raise exception 'invalid_inline_keyboard_button'; end if;
        if callback_value is not null and char_length(callback_value) not between 1 and 64 then raise exception 'invalid_callback_data'; end if;
        if url_value is not null and (char_length(url_value)>2048 or url_value !~ '^https://[^[:space:]]+$') then raise exception 'invalid_keyboard_url'; end if;
      end loop;
    end loop;
  end if;
  insert into public.messages(chat_id,sender_id,body,message_type,archived_sender_name,bot_id)
    values(p_chat_id,bot.owner_id,trim(p_text),'text',bot.name,p_bot_id) returning id into new_id;
  if p_reply_markup is not null then
    insert into public.pulse_bot_message_markup(message_id,bot_id,chat_id,reply_markup)
      values(new_id,p_bot_id,p_chat_id,p_reply_markup);
  end if;
  return new_id;
end; $$;

create or replace function public.pulse_set_bot_inline_enabled(p_bot_id uuid,p_enabled boolean)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_bots b where b.id=p_bot_id and b.enabled and (b.owner_id=auth.uid() or exists(select 1 from public.pulse_bot_team_members t where t.bot_id=b.id and t.user_id=auth.uid() and t.role in ('manager','developer')))) then raise exception 'bot_configuration_access_denied'; end if;
  update public.pulse_bots set inline_enabled=coalesce(p_enabled,false),updated_at=now() where id=p_bot_id and enabled and (owner_id=auth.uid() or exists(select 1 from public.pulse_bot_team_members t where t.bot_id=p_bot_id and t.user_id=auth.uid() and t.role in ('manager','developer')));
  get diagnostics affected=row_count;
  if affected=1 then insert into public.pulse_bot_audit_events(bot_id,actor_id,action,details) values(p_bot_id,auth.uid(),'inline_mode_changed',jsonb_build_object('enabled',p_enabled)); end if;
  return affected=1;
end; $$;

create or replace function public.pulse_get_bot_platform_settings(p_bot_id uuid)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare item public.pulse_bots%rowtype;
begin
  select * into item from public.pulse_bots b where b.id=p_bot_id and (b.owner_id=auth.uid() or exists(
    select 1 from public.pulse_bot_team_members t where t.bot_id=b.id and t.user_id=auth.uid() and t.role in ('manager','developer','analyst')
  ));
  if item.id is null then raise exception 'bot_settings_access_denied'; end if;
  return jsonb_build_object('inline_enabled',item.inline_enabled);
end; $$;


-- Bot team roles are effective permissions, not just labels in the UI.
-- Owners retain exclusive control over token revocation and team membership.
drop function if exists public.pulse_list_my_bots();
create function public.pulse_list_my_bots()
returns table(id uuid,name text,username text,description text,start_message text,enabled boolean,created_at timestamptz,token_prefix text,last_used_at timestamptz,access_role text)
language sql stable security definer set search_path=public,auth,pg_temp as $$
 select b.id,b.name,b.username,b.description,b.start_message,b.enabled,b.created_at,
   case when b.owner_id=auth.uid() then t.token_prefix else null end,
   case when b.owner_id=auth.uid() then t.last_used_at else null end,
   case when b.owner_id=auth.uid() then 'owner' else team.role end
 from public.pulse_bots b
 left join lateral (select token_prefix,last_used_at from public.pulse_bot_tokens where bot_id=b.id and revoked_at is null order by created_at desc limit 1) t on true
 left join public.pulse_bot_team_members team on team.bot_id=b.id and team.user_id=auth.uid()
 where b.enabled and (b.owner_id=auth.uid() or team.user_id=auth.uid())
 order by b.created_at desc;
$$;

create or replace function public.pulse_set_bot_start_message(p_bot_id uuid,p_start_message text)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
 if auth.uid() is null or char_length(coalesce(p_start_message,''))>2000 then raise exception 'invalid_bot_start_message'; end if;
 update public.pulse_bots set start_message=trim(coalesce(p_start_message,'')),updated_at=now()
  where id=p_bot_id and enabled and (owner_id=auth.uid() or exists(
   select 1 from public.pulse_bot_team_members t where t.bot_id=p_bot_id and t.user_id=auth.uid() and t.role in ('manager','developer')
  ));
 get diagnostics affected=row_count;
 if affected=1 then insert into public.pulse_bot_audit_events(bot_id,actor_id,action,details) values(p_bot_id,auth.uid(),'start_message_changed','{}'::jsonb); end if;
 return affected=1;
end; $$;

create or replace function public.pulse_set_bot_commands(p_bot_id uuid,p_commands jsonb)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare item jsonb; total integer;
begin
 if auth.uid() is null or jsonb_typeof(p_commands)<>'array' then raise exception 'invalid_bot_commands'; end if;
 if not exists(select 1 from public.pulse_bots b where b.id=p_bot_id and b.enabled and (b.owner_id=auth.uid() or exists(
   select 1 from public.pulse_bot_team_members t where t.bot_id=b.id and t.user_id=auth.uid() and t.role in ('manager','developer')
  ))) then raise exception 'bot_configuration_access_denied'; end if;
 total:=jsonb_array_length(p_commands);
 if total>100 then raise exception 'too_many_bot_commands'; end if;
 for item in select value from jsonb_array_elements(p_commands) loop
   if coalesce(item->>'command','') !~ '^[a-z0-9_]{1,32}$' or char_length(coalesce(item->>'description','')) not between 1 and 256 then raise exception 'invalid_bot_command'; end if;
 end loop;
 delete from public.pulse_bot_commands where bot_id=p_bot_id;
 insert into public.pulse_bot_commands(bot_id,command,description,sort_order)
 select p_bot_id,lower(x.command),x.description,coalesce(x.sort_order,ordinality::integer)
 from jsonb_to_recordset(p_commands) with ordinality as x(command text,description text,sort_order integer,ordinality bigint);
 insert into public.pulse_bot_audit_events(bot_id,actor_id,action,details) values(p_bot_id,auth.uid(),'commands_changed',jsonb_build_object('count',total));
 return true;
end; $$;

create or replace function public.pulse_set_bot_chat_permission(p_bot_id uuid,p_chat_id uuid,p_can_read boolean,p_can_send boolean)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare role_value text;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select role into role_value from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
 if role_value is distinct from 'owner' and role_value is distinct from 'admin' then raise exception 'chat_admin_required'; end if;
 if not exists(select 1 from public.pulse_bots b where b.id=p_bot_id and b.enabled and (b.owner_id=auth.uid() or exists(
   select 1 from public.pulse_bot_team_members t where t.bot_id=b.id and t.user_id=auth.uid() and t.role in ('manager','developer')
  ))) then raise exception 'bot_configuration_access_denied'; end if;
 insert into public.pulse_bot_chat_permissions(bot_id,chat_id,can_read,can_send) values(p_bot_id,p_chat_id,p_can_read,p_can_send)
 on conflict(bot_id,chat_id) do update set can_read=excluded.can_read,can_send=excluded.can_send;
 insert into public.pulse_bot_audit_events(bot_id,actor_id,action,details) values(p_bot_id,auth.uid(),'chat_permission_changed',jsonb_build_object('chat_id',p_chat_id,'can_read',p_can_read,'can_send',p_can_send));
 return true;
end; $$;

create or replace function public.pulse_set_bot_channel_permission(p_bot_id uuid,p_channel_id uuid,p_can_read boolean,p_can_post boolean)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare role_value text;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select role into role_value from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid();
 if role_value is distinct from 'owner' and role_value is distinct from 'admin' then raise exception 'channel_admin_required'; end if;
 if not exists(select 1 from public.pulse_bots b where b.id=p_bot_id and b.enabled and (b.owner_id=auth.uid() or exists(
   select 1 from public.pulse_bot_team_members t where t.bot_id=b.id and t.user_id=auth.uid() and t.role in ('manager','developer')
  ))) then raise exception 'bot_configuration_access_denied'; end if;
 insert into public.pulse_bot_channel_permissions(bot_id,channel_id,can_read,can_post) values(p_bot_id,p_channel_id,p_can_read,p_can_post)
 on conflict(bot_id,channel_id) do update set can_read=excluded.can_read,can_post=excluded.can_post;
 insert into public.pulse_bot_audit_events(bot_id,actor_id,action,details) values(p_bot_id,auth.uid(),'channel_permission_changed',jsonb_build_object('channel_id',p_channel_id,'can_read',p_can_read,'can_post',p_can_post));
 return true;
end; $$;

-- Rich Mini App registry metadata, without broadening the JS permission surface.
create or replace function public.pulse_register_mini_app_v2(
  p_title text,p_description text,p_origin text,p_launch_path text default '/',p_permissions text[] default '{}',
  p_is_public boolean default false,p_developer_contact text default '',p_privacy_policy_url text default '',
  p_terms_url text default '',p_icon_url text default ''
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare app_id uuid; clean_origin text:=lower(trim(coalesce(p_origin,''))); contact_value text:=trim(coalesce(p_developer_contact,''));
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  if char_length(trim(coalesce(p_title,''))) not between 2 and 64
    or clean_origin !~ '^https://[a-z0-9][a-z0-9.-]*(:443)?$'
    or coalesce(array_length(p_permissions,1),0)>3
    or not (coalesce(p_permissions,'{}') <@ array['basic_profile','open_chat','send_message']::text[])
    or left(coalesce(p_launch_path,'/'),1)<>'/' or char_length(coalesce(p_launch_path,'/'))>512
    or p_launch_path ~ '(^|/)\.\.(/|$)' then raise exception 'invalid_mini_app_manifest'; end if;
  if contact_value<>'' and (char_length(contact_value)>254 or contact_value !~* '^[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}$') then raise exception 'invalid_mini_app_contact'; end if;
  if coalesce(p_privacy_policy_url,'')<>'' and (char_length(p_privacy_policy_url)>2048 or p_privacy_policy_url !~ '^https://[^[:space:]]+$') then raise exception 'invalid_privacy_policy_url'; end if;
  if coalesce(p_terms_url,'')<>'' and (char_length(p_terms_url)>2048 or p_terms_url !~ '^https://[^[:space:]]+$') then raise exception 'invalid_terms_url'; end if;
  if coalesce(p_icon_url,'')<>'' and (char_length(p_icon_url)>2048 or p_icon_url !~ '^https://[^[:space:]]+$') then raise exception 'invalid_icon_url'; end if;
  insert into public.pulse_mini_apps(owner_id,title,description,origin,launch_path,permissions,is_public,developer_contact,privacy_policy_url,terms_url,icon_url)
    values(auth.uid(),trim(p_title),left(trim(coalesce(p_description,'')),280),clean_origin,coalesce(p_launch_path,'/'),coalesce(p_permissions,'{}'),coalesce(p_is_public,false),contact_value,coalesce(p_privacy_policy_url,''),coalesce(p_terms_url,''),coalesce(p_icon_url,''))
    returning id into app_id;
  return app_id;
end; $$;

create or replace function public.pulse_list_mini_apps_v2()
returns table(id uuid,title text,description text,origin text,launch_path text,permissions text[],is_public boolean,owner_id uuid,developer_contact text,privacy_policy_url text,terms_url text,icon_url text)
language sql stable security definer set search_path=public,auth,pg_temp as $$
  select a.id,a.title,a.description,a.origin,a.launch_path,a.permissions,a.is_public,a.owner_id,a.developer_contact,a.privacy_policy_url,a.terms_url,a.icon_url
  from public.pulse_mini_apps a where a.enabled and (a.is_public or a.owner_id=auth.uid()) order by a.created_at desc limit 100;
$$;

drop function if exists public.pulse_discover_mini_apps(text);

create or replace function public.pulse_discover_mini_apps(p_query text default '')
returns table(id uuid,title text,description text,origin text,launch_path text,permissions text[],owner_id uuid,developer_contact text,privacy_policy_url text,terms_url text,icon_url text)
language sql stable security definer set search_path=public,auth,pg_temp as $$
 select a.id,a.title,a.description,a.origin,a.launch_path,a.permissions,a.owner_id,a.developer_contact,a.privacy_policy_url,a.terms_url,a.icon_url
 from public.pulse_mini_apps a where a.enabled and a.is_public
   and (nullif(trim(coalesce(p_query,'')),'') is null or a.title ilike '%'||left(trim(p_query),80)||'%' or a.description ilike '%'||left(trim(p_query),80)||'%')
 order by a.created_at desc limit 100;
$$;

-- Community member directory and manager audit APIs. No email/phone fields are exposed.
create or replace function public.pulse_list_community_members(p_community_id uuid)
returns table(user_id uuid,username text,display_name text,role text,joined_at timestamptz)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
begin
  if coalesce(public.pulse_community_effective_role(p_community_id,auth.uid()),'') not in ('owner','admin') then raise exception 'community_member_list_forbidden'; end if;
  return query select m.user_id,p.username,p.display_name,m.role,m.joined_at
    from public.pulse_community_members m join public.profiles p on p.id=m.user_id
    where m.community_id=p_community_id order by case m.role when 'owner' then 0 when 'admin' then 1 else 2 end,m.joined_at;
end; $$;

create or replace function public.pulse_remove_community_member(p_community_id uuid,p_user_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor_role text; target_role text; grant_row record; affected integer;
begin
  actor_role:=public.pulse_community_effective_role(p_community_id,auth.uid());
  if coalesce(actor_role,'') not in ('owner','admin') then raise exception 'community_admin_required'; end if;
  select role into target_role from public.pulse_community_members where community_id=p_community_id and user_id=p_user_id for update;
  if target_role is null then return false; end if;
  if target_role='owner' or (target_role='admin' and actor_role<>'owner') or p_user_id=auth.uid() then raise exception 'community_member_removal_forbidden'; end if;
  delete from public.pulse_community_members where community_id=p_community_id and user_id=p_user_id;
  for grant_row in
    with recursive tree(id,depth,path) as (
      select p_community_id,0,array[p_community_id]
      union all select c.id,t.depth+1,t.path||c.id from tree t join public.pulse_communities c on c.parent_community_id=t.id where t.depth<8 and not c.id=any(t.path)
    )
    select g.community_id,g.child_kind,g.child_id from public.pulse_community_child_memberships g join tree t on t.id=g.community_id where g.user_id=p_user_id
      and not exists (
        with recursive ancestors(id,parent_community_id,depth,path) as (
          select c.id,c.parent_community_id,0,array[c.id] from public.pulse_communities c where c.id=g.community_id
          union all select p.id,p.parent_community_id,a.depth+1,a.path||p.id from ancestors a join public.pulse_communities p on p.id=a.parent_community_id where a.depth<8 and not p.id=any(a.path)
        ) select 1 from ancestors a join public.pulse_community_members m on m.community_id=a.id and m.user_id=p_user_id
      )
  loop
    delete from public.pulse_community_child_memberships where community_id=grant_row.community_id and user_id=p_user_id and child_kind=grant_row.child_kind and child_id=grant_row.child_id;
    if not exists(select 1 from public.pulse_community_child_memberships x where x.user_id=p_user_id and x.child_kind=grant_row.child_kind and x.child_id=grant_row.child_id) then
      if grant_row.child_kind='group' then delete from public.chat_members where chat_id=grant_row.child_id and user_id=p_user_id and role='member';
      else delete from public.pulse_channel_members where channel_id=grant_row.child_id and user_id=p_user_id and role='member'; end if;
    end if;
  end loop;
  return true;
end; $$;

-- Joining a parent community grants membership to descendants' linked groups/channels.
-- Direct memberships and independently acquired memberships are never removed by this grant.
create or replace function public.pulse_join_community(p_invite_code text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare root_id uuid; node record; child record; already_member boolean; has_community_grant boolean; affected integer;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  select id into root_id from public.pulse_communities where invite_code=lower(trim(coalesce(p_invite_code,''))) for update;
  if root_id is null then raise exception 'community_invite_invalid'; end if;
  insert into public.pulse_community_members(community_id,user_id,role) values(root_id,auth.uid(),'member') on conflict do nothing;
  for node in
    with recursive tree(id,depth,path) as (
      select root_id,0,array[root_id]
      union all select c.id,t.depth+1,t.path||c.id from tree t join public.pulse_communities c on c.parent_community_id=t.id
       where t.depth<8 and not c.id=any(t.path)
    ) select id from tree order by depth
  loop
    for child in select chat_id as id,'group'::text as kind from public.pulse_community_chats where community_id=node.id loop
      select exists(select 1 from public.chat_members where chat_id=child.id and user_id=auth.uid()) into already_member;
      select exists(select 1 from public.pulse_community_child_memberships where user_id=auth.uid() and child_kind='group' and child_id=child.id) into has_community_grant;
      insert into public.chat_members(chat_id,user_id,role) values(child.id,auth.uid(),'member') on conflict do nothing;
      get diagnostics affected=row_count;
      if affected=1 or (already_member and has_community_grant) then
        insert into public.pulse_community_child_memberships(community_id,user_id,child_kind,child_id) values(node.id,auth.uid(),'group',child.id) on conflict do nothing;
      end if;
    end loop;
    for child in select channel_id as id from public.pulse_community_channels where community_id=node.id loop
      select exists(select 1 from public.pulse_channel_members where channel_id=child.id and user_id=auth.uid()) into already_member;
      select exists(select 1 from public.pulse_community_child_memberships where user_id=auth.uid() and child_kind='channel' and child_id=child.id) into has_community_grant;
      insert into public.pulse_channel_members(channel_id,user_id,role) values(child.id,auth.uid(),'member') on conflict do nothing;
      get diagnostics affected=row_count;
      if affected=1 or (already_member and has_community_grant) then
        insert into public.pulse_community_child_memberships(community_id,user_id,child_kind,child_id) values(node.id,auth.uid(),'channel',child.id) on conflict do nothing;
      end if;
    end loop;
  end loop;
  return root_id;
end; $$;

-- Reconcile grants when a nested community is re-parented. This applies current ancestor
-- memberships to all child groups/channels and removes grants that are no longer covered.
create or replace function public.pulse_reconcile_community_tree_memberships(p_root_community_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare node record; member_row record; child record; grant_row record; inserted integer; has_grant boolean;
begin
  for node in
    with recursive tree(id,depth,path) as (
      select c.id,0,array[c.id] from public.pulse_communities c where c.id=p_root_community_id
      union all select c.id,t.depth+1,t.path||c.id from tree t join public.pulse_communities c on c.parent_community_id=t.id where t.depth<8 and not c.id=any(t.path)
    ) select id from tree
  loop
    for member_row in
      with recursive ancestors(id,parent_community_id,depth,path) as (
        select c.id,c.parent_community_id,0,array[c.id] from public.pulse_communities c where c.id=node.id
        union all select p.id,p.parent_community_id,a.depth+1,a.path||p.id from ancestors a join public.pulse_communities p on p.id=a.parent_community_id where a.depth<8 and not p.id=any(a.path)
      ) select distinct m.user_id from ancestors a join public.pulse_community_members m on m.community_id=a.id
    loop
      for child in select chat_id as id,'group'::text as kind from public.pulse_community_chats where community_id=node.id loop
        insert into public.chat_members(chat_id,user_id,role) values(child.id,member_row.user_id,'member') on conflict do nothing;
        get diagnostics inserted=row_count;
        select exists(select 1 from public.pulse_community_child_memberships where community_id=node.id and user_id=member_row.user_id and child_kind='group' and child_id=child.id) into has_grant;
        if inserted=1 or has_grant then insert into public.pulse_community_child_memberships(community_id,user_id,child_kind,child_id) values(node.id,member_row.user_id,'group',child.id) on conflict do nothing; end if;
      end loop;
      for child in select channel_id as id from public.pulse_community_channels where community_id=node.id loop
        insert into public.pulse_channel_members(channel_id,user_id,role) values(child.id,member_row.user_id,'member') on conflict do nothing;
        get diagnostics inserted=row_count;
        select exists(select 1 from public.pulse_community_child_memberships where community_id=node.id and user_id=member_row.user_id and child_kind='channel' and child_id=child.id) into has_grant;
        if inserted=1 or has_grant then insert into public.pulse_community_child_memberships(community_id,user_id,child_kind,child_id) values(node.id,member_row.user_id,'channel',child.id) on conflict do nothing; end if;
      end loop;
    end loop;
  end loop;
  for grant_row in
    with recursive tree(id,depth,path) as (
      select c.id,0,array[c.id] from public.pulse_communities c where c.id=p_root_community_id
      union all select c.id,t.depth+1,t.path||c.id from tree t join public.pulse_communities c on c.parent_community_id=t.id where t.depth<8 and not c.id=any(t.path)
    ) select g.community_id,g.user_id,g.child_kind,g.child_id from public.pulse_community_child_memberships g join tree t on t.id=g.community_id
      where not exists (
        with recursive ancestors(id,parent_community_id,depth,path) as (
          select c.id,c.parent_community_id,0,array[c.id] from public.pulse_communities c where c.id=g.community_id
          union all select p.id,p.parent_community_id,a.depth+1,a.path||p.id from ancestors a join public.pulse_communities p on p.id=a.parent_community_id where a.depth<8 and not p.id=any(a.path)
        ) select 1 from ancestors a join public.pulse_community_members m on m.community_id=a.id and m.user_id=g.user_id
      )
  loop
    delete from public.pulse_community_child_memberships where community_id=grant_row.community_id and user_id=grant_row.user_id and child_kind=grant_row.child_kind and child_id=grant_row.child_id;
    if not exists(select 1 from public.pulse_community_child_memberships x where x.user_id=grant_row.user_id and x.child_kind=grant_row.child_kind and x.child_id=grant_row.child_id) then
      if grant_row.child_kind='group' then delete from public.chat_members where chat_id=grant_row.child_id and user_id=grant_row.user_id and role='member';
      else delete from public.pulse_channel_members where channel_id=grant_row.child_id and user_id=grant_row.user_id and role='member'; end if;
    end if;
  end loop;
  return true;
end; $$;

create or replace function public.pulse_set_community_parent(p_community_id uuid,p_parent_community_id uuid,p_display_order integer default 0)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare depth_to_parent integer; subtree_depth integer;
begin
  -- Serialize tree mutations so concurrent re-parent requests cannot create a cycle.
  perform pg_advisory_xact_lock(hashtextextended('pulse-community-tree-v1',0));
  perform 1 from public.pulse_communities where id=p_community_id for update;
  if auth.uid() is null or not exists(select 1 from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid() and role='owner') then raise exception 'child_community_owner_required'; end if;
  if p_parent_community_id is not null then
    if not exists(select 1 from public.pulse_community_members where community_id=p_parent_community_id and user_id=auth.uid() and role in ('owner','admin')) then raise exception 'parent_community_admin_required'; end if;
    if p_parent_community_id=p_community_id then raise exception 'community_hierarchy_cycle'; end if;
    if exists(with recursive descendants(id,depth,path) as (
      select p_community_id,0,array[p_community_id]
      union all select c.id,d.depth+1,d.path||c.id from descendants d join public.pulse_communities c on c.parent_community_id=d.id where d.depth<9 and not c.id=any(d.path)
    ) select 1 from descendants where id=p_parent_community_id) then raise exception 'community_hierarchy_cycle'; end if;
    with recursive ancestors(id,parent_community_id,depth,path) as (
      select id,parent_community_id,0,array[id] from public.pulse_communities where id=p_parent_community_id
      union all select p.id,p.parent_community_id,a.depth+1,a.path||p.id from ancestors a join public.pulse_communities p on p.id=a.parent_community_id where a.depth<9 and not p.id=any(a.path)
    ) select coalesce(max(depth),0) into depth_to_parent from ancestors;
    with recursive descendants(id,depth,path) as (
      select p_community_id,0,array[p_community_id]
      union all select c.id,d.depth+1,d.path||c.id from descendants d join public.pulse_communities c on c.parent_community_id=d.id where d.depth<9 and not c.id=any(d.path)
    ) select coalesce(max(depth),0) into subtree_depth from descendants;
    if depth_to_parent + 1 + subtree_depth > 8 then raise exception 'community_hierarchy_max_depth_8'; end if;
  end if;
  update public.pulse_communities set parent_community_id=p_parent_community_id,hierarchy_order=greatest(-10000,least(coalesce(p_display_order,0),10000)),updated_at=now() where id=p_community_id;
  if not found then raise exception 'community_not_found'; end if;
  perform public.pulse_reconcile_community_tree_memberships(p_community_id);
  insert into public.pulse_community_audit_events(community_id,community_title,actor_id,action,details)
    select id,title,auth.uid(),'parent_changed',jsonb_build_object('parent_community_id',p_parent_community_id) from public.pulse_communities where id=p_community_id;
  return true;
end; $$;

-- Leaving a parent also revokes inherited child-resource grants, but preserves
-- access still covered by direct membership in a child or by another ancestor.
create or replace function public.pulse_leave_community(p_community_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor_role text; grant_row record;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  select role into actor_role from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid() for update;
  if actor_role='owner' then raise exception 'owner_must_transfer_or_delete_community'; end if;
  if actor_role is null then return false; end if;
  delete from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid();
  for grant_row in
    with recursive tree(id,depth,path) as (
      select p_community_id,0,array[p_community_id]
      union all select c.id,t.depth+1,t.path||c.id from tree t join public.pulse_communities c on c.parent_community_id=t.id where t.depth<8 and not c.id=any(t.path)
    )
    select g.community_id,g.child_kind,g.child_id from public.pulse_community_child_memberships g join tree t on t.id=g.community_id where g.user_id=auth.uid()
      and not exists (
        with recursive ancestors(id,parent_community_id,depth,path) as (
          select c.id,c.parent_community_id,0,array[c.id] from public.pulse_communities c where c.id=g.community_id
          union all select p.id,p.parent_community_id,a.depth+1,a.path||p.id from ancestors a join public.pulse_communities p on p.id=a.parent_community_id where a.depth<8 and not p.id=any(a.path)
        ) select 1 from ancestors a join public.pulse_community_members m on m.community_id=a.id and m.user_id=auth.uid()
      )
  loop
    delete from public.pulse_community_child_memberships where community_id=grant_row.community_id and user_id=auth.uid() and child_kind=grant_row.child_kind and child_id=grant_row.child_id;
    if not exists(select 1 from public.pulse_community_child_memberships x where x.user_id=auth.uid() and x.child_kind=grant_row.child_kind and x.child_id=grant_row.child_id) then
      if grant_row.child_kind='group' then delete from public.chat_members where chat_id=grant_row.child_id and user_id=auth.uid() and role='member';
      else delete from public.pulse_channel_members where channel_id=grant_row.child_id and user_id=auth.uid() and role='member'; end if;
    end if;
  end loop;
  return true;
end; $$;

-- ============================================================================
-- Privileges: all public RPCs are authenticated; all table data remains private.
-- ============================================================================
revoke all on function public.pulse_list_my_bots() from public,anon;
revoke all on function public.pulse_list_communities() from public,anon;
revoke all on function public.pulse_assert_current_linked_device_active() from public,anon;
revoke all on function public.pulse_list_device_sync_targets() from public,anon;
revoke all on function public.pulse_put_device_sync_envelope(uuid,text,bigint,text,text) from public,anon;
revoke all on function public.pulse_list_pending_device_sync_envelopes() from public,anon;
revoke all on function public.pulse_ack_device_sync_envelope(uuid) from public,anon;
revoke all on function public.pulse_bot_can_manage(uuid,uuid) from public,anon;
revoke all on function public.pulse_set_bot_developer(uuid,text,text) from public,anon;
revoke all on function public.pulse_remove_bot_developer(uuid,uuid) from public,anon;
revoke all on function public.pulse_list_bot_team(uuid) from public,anon;
revoke all on function public.pulse_get_bot_analytics(uuid,integer) from public,anon;
revoke all on function public.pulse_submit_bot_inline_query(text,text) from public,anon;
revoke all on function public.pulse_get_bot_inline_query_results(uuid) from public,anon;
revoke all on function public.pulse_press_bot_callback(uuid,text) from public,anon;
revoke all on function public.pulse_get_message_bot_markup(uuid) from public,anon;
revoke all on function public.pulse_get_bot_callback_result(uuid) from public,anon;
revoke all on function public.pulse_discover_mini_apps(text) from public,anon;
revoke all on function public.pulse_community_effective_role(uuid,uuid) from public,anon;
revoke all on function public.pulse_reconcile_community_tree_memberships(uuid) from public,anon,authenticated;
revoke all on function public.pulse_set_community_parent(uuid,uuid,integer) from public,anon;
revoke all on function public.pulse_list_community_hierarchy(uuid) from public,anon;
revoke all on function public.pulse_set_community_member_role(uuid,uuid,text) from public,anon;
revoke all on function public.pulse_list_community_audit(uuid,integer) from public,anon;
revoke all on function public.pulse_bot_send_message_with_markup(uuid,uuid,text,jsonb) from public,anon,authenticated;
revoke all on function public.pulse_set_bot_inline_enabled(uuid,boolean) from public,anon;
revoke all on function public.pulse_get_bot_platform_settings(uuid) from public,anon;
revoke all on function public.pulse_remove_community_member(uuid,uuid) from public,anon;
revoke all on function public.pulse_register_mini_app_v2(text,text,text,text,text[],boolean,text,text,text,text) from public,anon;
revoke all on function public.pulse_list_mini_apps_v2() from public,anon;
revoke all on function public.pulse_list_community_members(uuid) from public,anon;
revoke all on function public.pulse_enqueue_bot_update_webhook() from public,anon,authenticated;
grant execute on function public.pulse_list_my_bots() to authenticated;
grant execute on function public.pulse_list_communities() to authenticated;
grant execute on function public.pulse_assert_current_linked_device_active() to authenticated;
-- Device sync key registration is performed only by linked-device Edge Function after ECDSA proof verification.
grant execute on function public.pulse_list_device_sync_targets() to authenticated;
grant execute on function public.pulse_put_device_sync_envelope(uuid,text,bigint,text,text) to authenticated;
grant execute on function public.pulse_list_pending_device_sync_envelopes() to authenticated;
grant execute on function public.pulse_ack_device_sync_envelope(uuid) to authenticated;
grant execute on function public.pulse_set_bot_developer(uuid,text,text) to authenticated;
grant execute on function public.pulse_remove_bot_developer(uuid,uuid) to authenticated;
grant execute on function public.pulse_list_bot_team(uuid) to authenticated;
grant execute on function public.pulse_get_bot_analytics(uuid,integer) to authenticated;
grant execute on function public.pulse_submit_bot_inline_query(text,text) to authenticated;
grant execute on function public.pulse_get_bot_inline_query_results(uuid) to authenticated;
grant execute on function public.pulse_press_bot_callback(uuid,text) to authenticated;
grant execute on function public.pulse_get_message_bot_markup(uuid) to authenticated;
grant execute on function public.pulse_get_bot_callback_result(uuid) to authenticated;
grant execute on function public.pulse_discover_mini_apps(text) to authenticated;
grant execute on function public.pulse_set_community_parent(uuid,uuid,integer) to authenticated;
grant execute on function public.pulse_list_community_hierarchy(uuid) to authenticated;
grant execute on function public.pulse_set_community_member_role(uuid,uuid,text) to authenticated;
grant execute on function public.pulse_list_community_audit(uuid,integer) to authenticated;
grant execute on function public.pulse_bot_send_message_with_markup(uuid,uuid,text,jsonb) to service_role;
grant execute on function public.pulse_set_bot_inline_enabled(uuid,boolean) to authenticated;
grant execute on function public.pulse_get_bot_platform_settings(uuid) to authenticated;
grant execute on function public.pulse_remove_community_member(uuid,uuid) to authenticated;
grant execute on function public.pulse_register_mini_app_v2(text,text,text,text,text[],boolean,text,text,text,text) to authenticated;
grant execute on function public.pulse_list_mini_apps_v2() to authenticated;
grant execute on function public.pulse_list_community_members(uuid) to authenticated;

commit;
