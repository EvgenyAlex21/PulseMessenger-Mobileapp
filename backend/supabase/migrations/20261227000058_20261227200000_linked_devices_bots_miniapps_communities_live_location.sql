-- Pulse Messenger 4.52.0 platform expansion.
-- Adds secure linked-device approval, bot management/API contracts, Mini App registry,
-- community containers, live-location sharing, and single-view completion cleanup.
-- No service_role secret or long-lived bot credential is stored in the Android client.

begin;

-- A revoked Supabase refresh-session is also denied by every restrictive RLS
-- policy installed for MFA in 4.51.0. This closes the access-JWT grace window
-- for PostgREST/Storage operations after a linked device is revoked.
create or replace function public.pulse_mfa_aal2_allowed()
returns boolean language sql stable security definer set search_path='' as $$
 select
   (select auth.uid()) is null
   or (
     exists (
       select 1 from auth.sessions s
       where s.id = nullif((select auth.jwt()->>'session_id'),'')::uuid
         and s.user_id = (select auth.uid())
     )
     and (
       not exists (select 1 from auth.mfa_factors f where f.user_id=(select auth.uid()) and f.status='verified')
       or coalesce((select auth.jwt()->>'aal'),'aal1')='aal2'
     )
   );
$$;
revoke all on function public.pulse_mfa_aal2_allowed() from public,anon;
grant execute on function public.pulse_mfa_aal2_allowed() to authenticated,authenticator;

-- -----------------------------------------------------------------------------
-- 4.3 Linked devices: QR/pair-secret request + proof signed by the old device.
-- The new device must already have an active installation proof (4.47+).
-- -----------------------------------------------------------------------------
create table if not exists public.pulse_device_pairings (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  source_device_proof_id uuid not null references public.pulse_device_proofs(id) on delete cascade,
  pair_secret_hash text not null check (pair_secret_hash ~ '^[0-9a-f]{64}$'),
  approval_nonce text not null check (char_length(approval_nonce) between 32 and 128),
  status text not null default 'waiting' check (status in ('waiting','requested','approved','expired','cancelled')),
  expires_at timestamptz not null,
  created_at timestamptz not null default now(),
  approved_at timestamptz,
  check (expires_at > created_at and expires_at <= created_at + interval '15 minutes')
);
create index if not exists pulse_device_pairings_user_idx on public.pulse_device_pairings(user_id,created_at desc);

create table if not exists public.pulse_device_pairing_requests (
  id uuid primary key default gen_random_uuid(),
  pairing_id uuid not null references public.pulse_device_pairings(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  target_device_proof_id uuid not null references public.pulse_device_proofs(id) on delete cascade,
  target_session_id uuid not null,
  device_label text not null check (char_length(device_label) between 1 and 100),
  status text not null default 'pending' check (status in ('pending','approved','rejected','expired')),
  created_at timestamptz not null default now(),
  decided_at timestamptz,
  unique(pairing_id,target_device_proof_id)
);
create index if not exists pulse_device_pairing_requests_pending_idx on public.pulse_device_pairing_requests(pairing_id,created_at) where status='pending';

create table if not exists public.pulse_linked_devices (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  device_proof_id uuid not null references public.pulse_device_proofs(id) on delete cascade,
  session_id uuid not null,
  device_label text not null check (char_length(device_label) between 1 and 100),
  linked_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now(),
  sync_cursor bigint not null default 0 check (sync_cursor >= 0),
  revoked_at timestamptz,
  unique(user_id,device_proof_id),
  unique(user_id,session_id)
);
create index if not exists pulse_linked_devices_active_idx on public.pulse_linked_devices(user_id,last_seen_at desc) where revoked_at is null;

create table if not exists public.pulse_device_sync_blobs (
  user_id uuid not null references auth.users(id) on delete cascade,
  device_id uuid not null references public.pulse_linked_devices(id) on delete cascade,
  sync_kind text not null check (sync_kind in ('preferences','drafts','local_index','other')),
  revision bigint not null check (revision > 0),
  encrypted_payload text not null check (char_length(encrypted_payload) between 1 and 524288),
  payload_sha256 text not null check (payload_sha256 ~ '^[0-9a-f]{64}$'),
  updated_at timestamptz not null default now(),
  primary key(user_id,device_id,sync_kind)
);

alter table public.pulse_device_pairings enable row level security;
alter table public.pulse_device_pairing_requests enable row level security;
alter table public.pulse_linked_devices enable row level security;
alter table public.pulse_device_sync_blobs enable row level security;
revoke all on public.pulse_device_pairings,public.pulse_device_pairing_requests,public.pulse_linked_devices,public.pulse_device_sync_blobs from public,anon,authenticated;
grant select on public.pulse_linked_devices to authenticated;

create or replace function public.pulse_create_device_pairing(p_source_device_proof_id uuid)
returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor uuid := auth.uid(); secret_value text; pairing_id uuid; nonce_value text;
begin
  if actor is null then raise exception 'authentication_required'; end if;
  if not exists(select 1 from public.pulse_device_proofs d where d.id=p_source_device_proof_id and d.user_id=actor and d.status='active') then raise exception 'source_device_not_trusted'; end if;
  secret_value := encode(gen_random_bytes(32),'hex');
  nonce_value := encode(gen_random_bytes(32),'hex');
  insert into public.pulse_linked_devices(user_id,device_proof_id,session_id,device_label)
  select actor,d.id,nullif(auth.jwt()->>'session_id','')::uuid,d.device_name from public.pulse_device_proofs d
  where d.id=p_source_device_proof_id and d.user_id=actor and d.status='active'
  on conflict(user_id,device_proof_id) do update set session_id=excluded.session_id,device_label=excluded.device_label,last_seen_at=now(),revoked_at=null;
  insert into public.pulse_device_pairings(user_id,source_device_proof_id,pair_secret_hash,approval_nonce,expires_at)
  values(actor,p_source_device_proof_id,encode(digest(secret_value,'sha256'),'hex'),nonce_value,now()+interval '10 minutes') returning id into pairing_id;
  return jsonb_build_object('pairing_id',pairing_id,'pair_secret',secret_value,'approval_nonce',nonce_value,'expires_at',now()+interval '10 minutes');
end; $$;

create or replace function public.pulse_request_device_pairing(
  p_pairing_id uuid,p_pair_secret text,p_target_device_proof_id uuid,p_device_label text
) returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor uuid := auth.uid(); pair_row public.pulse_device_pairings%rowtype; request_id uuid; sid uuid;
begin
  if actor is null then raise exception 'authentication_required'; end if;
  sid := nullif(auth.jwt()->>'session_id','')::uuid;
  if sid is null then raise exception 'session_id_required'; end if;
  select * into pair_row from public.pulse_device_pairings where id=p_pairing_id for update;
  if not found or pair_row.user_id<>actor or pair_row.status not in ('waiting','requested') or pair_row.expires_at<=now()
    or pair_row.pair_secret_hash<>encode(digest(coalesce(p_pair_secret,''),'sha256'),'hex') then raise exception 'pairing_invalid_or_expired'; end if;
  if pair_row.source_device_proof_id=p_target_device_proof_id then raise exception 'cannot_pair_same_device'; end if;
  if not exists(select 1 from public.pulse_device_proofs d where d.id=p_target_device_proof_id and d.user_id=actor and d.status='active') then raise exception 'target_device_not_trusted'; end if;
  insert into public.pulse_device_pairing_requests(pairing_id,user_id,target_device_proof_id,target_session_id,device_label)
  values(p_pairing_id,actor,p_target_device_proof_id,sid,left(trim(coalesce(p_device_label,'New device')),100))
  on conflict(pairing_id,target_device_proof_id) do update set target_session_id=excluded.target_session_id,device_label=excluded.device_label,status='pending',created_at=now(),decided_at=null
  returning id into request_id;
  update public.pulse_device_pairings set status='requested' where id=p_pairing_id;
  return jsonb_build_object('request_id',request_id,'status','pending');
end; $$;

create or replace function public.pulse_list_device_pairing_requests(p_source_device_proof_id uuid)
returns table(request_id uuid,pairing_id uuid,target_device_proof_id uuid,device_name text,platform text,app_version text,fingerprint text,approval_nonce text,created_at timestamptz)
language plpgsql security definer set search_path=public,auth,pg_temp as $$
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_device_proofs d where d.id=p_source_device_proof_id and d.user_id=auth.uid() and d.status='active') then raise exception 'source_device_not_trusted'; end if;
  return query select r.id,r.pairing_id,r.target_device_proof_id,d.device_name,d.platform,d.app_version,d.proof_key_fingerprint,p.approval_nonce,r.created_at
    from public.pulse_device_pairing_requests r
    join public.pulse_device_pairings p on p.id=r.pairing_id
    join public.pulse_device_proofs d on d.id=r.target_device_proof_id
   where p.source_device_proof_id=p_source_device_proof_id and p.user_id=auth.uid()
     and p.status='requested' and p.expires_at>now() and r.status='pending'
   order by r.created_at asc limit 20;
end; $$;

create or replace function public.pulse_reject_device_pairing_request(p_source_device_proof_id uuid,p_request_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer; pair_id uuid;
begin
 if auth.uid() is null or not exists(select 1 from public.pulse_device_proofs d where d.id=p_source_device_proof_id and d.user_id=auth.uid() and d.status='active') then raise exception 'source_device_not_trusted'; end if;
 update public.pulse_device_pairing_requests r set status='rejected',decided_at=now()
 from public.pulse_device_pairings p
 where r.id=p_request_id and r.pairing_id=p.id and p.source_device_proof_id=p_source_device_proof_id and p.user_id=auth.uid()
   and p.expires_at>now() and r.status='pending';
 get diagnostics affected=row_count;
 if affected=1 then
   select pairing_id into pair_id from public.pulse_device_pairing_requests where id=p_request_id;
   if not exists(select 1 from public.pulse_device_pairing_requests where pairing_id=pair_id and status='pending') then
     update public.pulse_device_pairings set status='cancelled' where id=pair_id and status in ('waiting','requested');
   end if;
 end if;
 return affected=1;
end; $$;

create or replace function public.pulse_finalize_device_pairing(
 p_pairing_id uuid,p_request_id uuid,p_user_id uuid
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare p public.pulse_device_pairings%rowtype; r public.pulse_device_pairing_requests%rowtype; new_link_id uuid;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  select * into p from public.pulse_device_pairings where id=p_pairing_id and user_id=p_user_id for update;
  select * into r from public.pulse_device_pairing_requests where id=p_request_id and pairing_id=p_pairing_id and user_id=p_user_id for update;
  if p.id is null or r.id is null or p.status<>'requested' or p.expires_at<=now() or r.status<>'pending' then raise exception 'pairing_not_pending'; end if;
  if not exists(select 1 from public.pulse_device_proofs d where d.id=p.source_device_proof_id and d.user_id=p_user_id and d.status='active')
     or not exists(select 1 from public.pulse_device_proofs d where d.id=r.target_device_proof_id and d.user_id=p_user_id and d.status='active') then raise exception 'device_proof_revoked'; end if;
  insert into public.pulse_linked_devices(user_id,device_proof_id,session_id,device_label)
  values(p_user_id,r.target_device_proof_id,r.target_session_id,r.device_label)
  on conflict(user_id,device_proof_id) do update set session_id=excluded.session_id,device_label=excluded.device_label,last_seen_at=now(),revoked_at=null
  returning id into new_link_id;
  update public.pulse_device_pairing_requests set status='approved',decided_at=now() where id=r.id;
  update public.pulse_device_pairings set status='approved',approved_at=now() where id=p.id;
  return new_link_id;
end; $$;

create or replace function public.pulse_device_pairing_status(p_pairing_id uuid,p_target_device_proof_id uuid)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare r public.pulse_device_pairing_requests%rowtype; p public.pulse_device_pairings%rowtype;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select * into r from public.pulse_device_pairing_requests where pairing_id=p_pairing_id and target_device_proof_id=p_target_device_proof_id and user_id=auth.uid();
 select * into p from public.pulse_device_pairings where id=p_pairing_id and user_id=auth.uid();
 if r.id is null or p.id is null then raise exception 'pairing_not_found'; end if;
 return jsonb_build_object('status',r.status,'expires_at',p.expires_at);
end; $$;

create or replace function public.pulse_touch_linked_device(p_device_proof_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare sid uuid:=nullif(auth.jwt()->>'session_id','')::uuid; affected integer;
begin
 if auth.uid() is null or sid is null then raise exception 'authentication_required'; end if;
 update public.pulse_linked_devices set last_seen_at=now()
 where user_id=auth.uid() and device_proof_id=p_device_proof_id and session_id=sid and revoked_at is null;
 get diagnostics affected=row_count;
 update public.pulse_device_proofs set last_seen_at=now()
 where id=p_device_proof_id and user_id=auth.uid() and status='active';
 return affected=1;
end; $$;

create or replace function public.pulse_list_linked_devices()
returns table(id uuid,device_proof_id uuid,device_name text,platform text,app_version text,fingerprint text,linked_at timestamptz,last_seen_at timestamptz,is_current boolean,status text)
language sql stable security definer set search_path=public,auth,pg_temp as $$
 select l.id,l.device_proof_id,d.device_name,d.platform,d.app_version,d.proof_key_fingerprint,l.linked_at,greatest(l.last_seen_at,coalesce(a.last_seen_at,l.last_seen_at)),
   l.session_id=nullif(auth.jwt()->>'session_id','')::uuid,case when l.revoked_at is null then 'active' else 'revoked' end
 from public.pulse_linked_devices l join public.pulse_device_proofs d on d.id=l.device_proof_id
 left join public.pulse_auth_session_devices a on a.session_id=l.session_id and a.user_id=l.user_id
 where l.user_id=auth.uid() order by greatest(l.last_seen_at,coalesce(a.last_seen_at,l.last_seen_at)) desc;
$$;

create or replace function public.pulse_revoke_linked_device(p_linked_device_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor uuid:=auth.uid(); current_sid uuid:=nullif(auth.jwt()->>'session_id','')::uuid; target public.pulse_linked_devices%rowtype;
begin
 if actor is null or current_sid is null then raise exception 'authentication_required'; end if;
 select * into target from public.pulse_linked_devices where id=p_linked_device_id and user_id=actor for update;
 if target.id is null or target.revoked_at is not null then return false; end if;
 if target.session_id=current_sid then raise exception 'cannot_revoke_current_device'; end if;
 update public.pulse_linked_devices set revoked_at=now() where id=target.id;
 update public.pulse_device_proofs set status='revoked',revoked_at=now() where id=target.device_proof_id and user_id=actor and status='active';
 delete from auth.sessions where id=target.session_id and user_id=actor;
 return true;
end; $$;

create or replace function public.pulse_put_device_sync_blob(p_device_id uuid,p_sync_kind text,p_revision bigint,p_encrypted_payload text,p_payload_sha256 text)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
begin
 if auth.uid() is null or p_sync_kind not in ('preferences','drafts','local_index','other') or p_revision<=0
   or length(p_encrypted_payload) not between 1 and 524288 or p_payload_sha256 !~ '^[0-9a-f]{64}$' then raise exception 'invalid_sync_blob'; end if;
 if not exists(select 1 from public.pulse_linked_devices where id=p_device_id and user_id=auth.uid() and revoked_at is null) then raise exception 'linked_device_not_active'; end if;
 insert into public.pulse_device_sync_blobs(user_id,device_id,sync_kind,revision,encrypted_payload,payload_sha256)
 values(auth.uid(),p_device_id,p_sync_kind,p_revision,p_encrypted_payload,p_payload_sha256)
 on conflict(user_id,device_id,sync_kind) do update set revision=excluded.revision,encrypted_payload=excluded.encrypted_payload,payload_sha256=excluded.payload_sha256,updated_at=now()
 where public.pulse_device_sync_blobs.revision<excluded.revision;
 return true;
end; $$;

-- -----------------------------------------------------------------------------
-- 4.4 Bot platform. Bot tokens are hashed at rest and shown only once at creation.
-- -----------------------------------------------------------------------------
create table if not exists public.pulse_bots (
 id uuid primary key default gen_random_uuid(), owner_id uuid not null references auth.users(id) on delete cascade,
 name text not null check(char_length(name) between 2 and 64), username text not null unique check(username ~ '^[a-z][a-z0-9_]{4,31}_bot$'),
 description text not null default '' check(char_length(description)<=300), start_message text not null default '' check(char_length(start_message)<=2000),
 enabled boolean not null default true, created_at timestamptz not null default now(), updated_at timestamptz not null default now()
);
create table if not exists public.pulse_bot_commands (
 bot_id uuid not null references public.pulse_bots(id) on delete cascade,
 command text not null check(command ~ '^[a-z0-9_]{1,32}$'),
 description text not null check(char_length(description) between 1 and 256),
 sort_order integer not null default 0 check(sort_order between 0 and 1000),
 primary key(bot_id,command)
);
alter table public.pulse_bot_commands enable row level security;
revoke all on public.pulse_bot_commands from public,anon,authenticated;
alter table public.messages add column if not exists bot_id uuid references public.pulse_bots(id) on delete set null;
create index if not exists messages_bot_id_idx on public.messages(bot_id) where bot_id is not null;

create table if not exists public.pulse_bot_tokens (
 id uuid primary key default gen_random_uuid(), bot_id uuid not null references public.pulse_bots(id) on delete cascade,
 token_hash text not null unique check(token_hash ~ '^[0-9a-f]{64}$'), token_prefix text not null check(char_length(token_prefix) between 8 and 20),
 created_at timestamptz not null default now(), last_used_at timestamptz, revoked_at timestamptz
);
create table if not exists public.pulse_bot_chat_permissions (
 bot_id uuid not null references public.pulse_bots(id) on delete cascade, chat_id uuid not null references public.chats(id) on delete cascade,
 can_read boolean not null default false, can_send boolean not null default false, can_manage boolean not null default false,
 created_at timestamptz not null default now(), primary key(bot_id,chat_id), check(can_manage=false or (can_read and can_send))
);
create table if not exists public.pulse_bot_channel_permissions (
 bot_id uuid not null references public.pulse_bots(id) on delete cascade,
 channel_id uuid not null references public.pulse_channels(id) on delete cascade,
 can_read boolean not null default false, can_post boolean not null default false,
 created_at timestamptz not null default now(), primary key(bot_id,channel_id)
);
alter table public.pulse_channel_messages add column if not exists bot_id uuid references public.pulse_bots(id) on delete set null;
alter table public.pulse_channel_messages add column if not exists author_name_override text check(author_name_override is null or char_length(author_name_override)<=80);
create index if not exists pulse_channel_messages_bot_id_idx on public.pulse_channel_messages(bot_id) where bot_id is not null;
create table if not exists public.pulse_bot_updates (
 id bigint generated always as identity primary key, bot_id uuid not null references public.pulse_bots(id) on delete cascade,
 update_type text not null check(update_type in ('message','membership','callback')),
 payload jsonb not null check(octet_length(payload::text)<=65536), created_at timestamptz not null default now(), delivered_at timestamptz
);
create index if not exists pulse_bot_updates_pending_idx on public.pulse_bot_updates(bot_id,id) where delivered_at is null;
create table if not exists public.pulse_bot_webhooks (
 bot_id uuid primary key references public.pulse_bots(id) on delete cascade,
 webhook_url text not null check(webhook_url ~ '^https://[^[:space:]]+$' and char_length(webhook_url)<=2048),
 secret_hash text not null check(secret_hash ~ '^[0-9a-f]{64}$'), active boolean not null default true,
 created_at timestamptz not null default now(), updated_at timestamptz not null default now()
);
create table if not exists public.pulse_bot_webhook_queue (
 id bigint generated always as identity primary key, bot_id uuid not null references public.pulse_bots(id) on delete cascade,
 update_id bigint not null references public.pulse_bot_updates(id) on delete cascade,
 attempts integer not null default 0, next_attempt_at timestamptz not null default now(), delivered_at timestamptz, last_status integer,
 unique(bot_id,update_id)
);

create table if not exists public.pulse_bot_api_windows (
 bot_id uuid not null references public.pulse_bots(id) on delete cascade,
 action text not null,
 window_start timestamptz not null,
 request_count integer not null check(request_count between 1 and 1000),
 primary key(bot_id,action)
);
alter table public.pulse_bot_api_windows enable row level security;
revoke all on public.pulse_bot_api_windows from public,anon,authenticated;

create or replace function public.pulse_consume_bot_api_limit(p_bot_id uuid,p_action text,p_limit integer default 60)
returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
declare current_count integer;
begin
 if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
 insert into public.pulse_bot_api_windows(bot_id,action,window_start,request_count)
 values(p_bot_id,p_action,date_trunc('minute',now()),1)
 on conflict(bot_id,action) do update set
   window_start=excluded.window_start,
   request_count=case when public.pulse_bot_api_windows.window_start<excluded.window_start then 1 else public.pulse_bot_api_windows.request_count+1 end
 where public.pulse_bot_api_windows.window_start<excluded.window_start
    or public.pulse_bot_api_windows.request_count<greatest(1,least(coalesce(p_limit,60),120))
 returning request_count into current_count;
 return current_count is not null;
end; $$;

alter table public.pulse_bots enable row level security; alter table public.pulse_bot_tokens enable row level security;
alter table public.pulse_bot_chat_permissions enable row level security; alter table public.pulse_bot_channel_permissions enable row level security; alter table public.pulse_bot_updates enable row level security;
alter table public.pulse_bot_webhooks enable row level security; alter table public.pulse_bot_webhook_queue enable row level security;
revoke all on public.pulse_bots,public.pulse_bot_tokens,public.pulse_bot_commands,public.pulse_bot_chat_permissions,public.pulse_bot_channel_permissions,public.pulse_bot_updates,public.pulse_bot_webhooks,public.pulse_bot_webhook_queue from public,anon,authenticated;

create or replace function public.pulse_create_bot(p_name text,p_username text,p_description text default '')
returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor uuid:=auth.uid(); bot_id uuid; raw_token text; bot_username text:=lower(trim(coalesce(p_username,'')));
begin
 if actor is null then raise exception 'authentication_required'; end if;
 if char_length(trim(coalesce(p_name,''))) not between 2 and 64 or bot_username !~ '^[a-z][a-z0-9_]{4,27}_bot$' or char_length(coalesce(p_description,''))>300 then raise exception 'invalid_bot_profile'; end if;
 insert into public.pulse_bots(owner_id,name,username,description) values(actor,trim(p_name),bot_username,trim(coalesce(p_description,''))) returning id into bot_id;
 raw_token := 'pbot_'||encode(gen_random_bytes(32),'hex');
 insert into public.pulse_bot_tokens(bot_id,token_hash,token_prefix) values(bot_id,encode(digest(raw_token,'sha256'),'hex'),left(raw_token,14));
 return jsonb_build_object('id',bot_id,'name',trim(p_name),'username',bot_username,'token',raw_token,'created_at',now());
end; $$;

create or replace function public.pulse_list_my_bots()
returns table(id uuid,name text,username text,description text,start_message text,enabled boolean,created_at timestamptz,token_prefix text,last_used_at timestamptz)
language sql stable security definer set search_path=public,auth,pg_temp as $$
 select b.id,b.name,b.username,b.description,b.start_message,b.enabled,b.created_at,t.token_prefix,t.last_used_at
 from public.pulse_bots b left join lateral (select token_prefix,last_used_at from public.pulse_bot_tokens where bot_id=b.id and revoked_at is null order by created_at desc limit 1) t on true
 where b.owner_id=auth.uid() order by b.created_at desc;
$$;

create or replace function public.pulse_revoke_bot(p_bot_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 update public.pulse_bots set enabled=false,updated_at=now() where id=p_bot_id and owner_id=auth.uid() and enabled;
 get diagnostics affected=row_count;
 update public.pulse_bot_tokens set revoked_at=coalesce(revoked_at,now()) where bot_id=p_bot_id;
 return affected=1;
end; $$;

create or replace function public.pulse_set_bot_start_message(p_bot_id uuid,p_start_message text)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
 if auth.uid() is null or char_length(coalesce(p_start_message,''))>2000 then raise exception 'invalid_bot_start_message'; end if;
 update public.pulse_bots set start_message=trim(coalesce(p_start_message,'')),updated_at=now() where id=p_bot_id and owner_id=auth.uid() and enabled;
 get diagnostics affected=row_count;
 return affected=1;
end; $$;

create or replace function public.pulse_set_bot_commands(p_bot_id uuid,p_commands jsonb)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare item jsonb; total integer;
begin
 if auth.uid() is null or jsonb_typeof(p_commands)<>'array' then raise exception 'invalid_bot_commands'; end if;
 if not exists(select 1 from public.pulse_bots where id=p_bot_id and owner_id=auth.uid() and enabled) then raise exception 'bot_not_owned'; end if;
 total:=jsonb_array_length(p_commands);
 if total>100 then raise exception 'too_many_bot_commands'; end if;
 for item in select value from jsonb_array_elements(p_commands) loop
   if coalesce(item->>'command','') !~ '^[a-z0-9_]{1,32}$' or char_length(coalesce(item->>'description','')) not between 1 and 256 then raise exception 'invalid_bot_command'; end if;
 end loop;
 delete from public.pulse_bot_commands where bot_id=p_bot_id;
 insert into public.pulse_bot_commands(bot_id,command,description,sort_order)
 select p_bot_id,lower(x.command),x.description,coalesce(x.sort_order,ordinality::integer)
 from jsonb_to_recordset(p_commands) with ordinality as x(command text,description text,sort_order integer,ordinality bigint);
 return true;
end; $$;

create or replace function public.pulse_set_bot_chat_permission(p_bot_id uuid,p_chat_id uuid,p_can_read boolean,p_can_send boolean)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare role_value text;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select role into role_value from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
 if role_value is distinct from 'owner' and role_value is distinct from 'admin' then raise exception 'chat_admin_required'; end if;
 if not exists(select 1 from public.pulse_bots where id=p_bot_id and owner_id=auth.uid() and enabled) then raise exception 'bot_not_owned'; end if;
 insert into public.pulse_bot_chat_permissions(bot_id,chat_id,can_read,can_send) values(p_bot_id,p_chat_id,p_can_read,p_can_send)
 on conflict(bot_id,chat_id) do update set can_read=excluded.can_read,can_send=excluded.can_send;
 return true;
end; $$;

create or replace function public.pulse_authenticate_bot(p_token_hash text)
returns table(bot_id uuid,owner_id uuid,bot_name text,bot_username text)
language plpgsql security definer set search_path=public,auth,pg_temp as $$
begin
 if p_token_hash !~ '^[0-9a-f]{64}$' then return; end if;
 return query update public.pulse_bot_tokens t set last_used_at=now()
   from public.pulse_bots b where t.bot_id=b.id and t.token_hash=p_token_hash and t.revoked_at is null and b.enabled
   returning b.id,b.owner_id,b.name,b.username;
end; $$;

create or replace function public.pulse_bot_send_message(p_bot_id uuid,p_chat_id uuid,p_text text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare bot public.pulse_bots%rowtype; new_id uuid;
begin
 select * into bot from public.pulse_bots where id=p_bot_id and enabled;
 if bot.id is null then raise exception 'bot_disabled'; end if;
 if char_length(trim(coalesce(p_text,''))) not between 1 and 4000 then raise exception 'invalid_message'; end if;
 if not exists(select 1 from public.pulse_bot_chat_permissions p where p.bot_id=p_bot_id and p.chat_id=p_chat_id and p.can_send)
    or not exists(select 1 from public.chat_members m where m.chat_id=p_chat_id and m.user_id=bot.owner_id) then raise exception 'bot_chat_permission_denied'; end if;
 insert into public.messages(chat_id,sender_id,body,message_type,archived_sender_name,bot_id)
 values(p_chat_id,bot.owner_id,trim(p_text),'text',bot.name,p_bot_id) returning id into new_id;
 return new_id;
end; $$;

create or replace function public.pulse_set_bot_channel_permission(p_bot_id uuid,p_channel_id uuid,p_can_read boolean,p_can_post boolean)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare role_value text;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select role into role_value from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid();
 if role_value is distinct from 'owner' and role_value is distinct from 'admin' then raise exception 'channel_admin_required'; end if;
 if not exists(select 1 from public.pulse_bots where id=p_bot_id and owner_id=auth.uid() and enabled) then raise exception 'bot_not_owned'; end if;
 insert into public.pulse_bot_channel_permissions(bot_id,channel_id,can_read,can_post)
 values(p_bot_id,p_channel_id,p_can_read,p_can_post)
 on conflict(bot_id,channel_id) do update set can_read=excluded.can_read,can_post=excluded.can_post;
 return true;
end; $$;

create or replace function public.pulse_bot_send_channel_message(p_bot_id uuid,p_channel_id uuid,p_text text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare bot public.pulse_bots%rowtype; new_id uuid;
begin
 select * into bot from public.pulse_bots where id=p_bot_id and enabled;
 if bot.id is null then raise exception 'bot_disabled'; end if;
 if char_length(trim(coalesce(p_text,''))) not between 1 and 2000 then raise exception 'invalid_channel_message'; end if;
 if not exists(select 1 from public.pulse_bot_channel_permissions p where p.bot_id=p_bot_id and p.channel_id=p_channel_id and p.can_post)
   or not exists(select 1 from public.pulse_channel_members m where m.channel_id=p_channel_id and m.user_id=bot.owner_id and m.role in ('owner','admin')) then raise exception 'bot_channel_permission_denied'; end if;
 insert into public.pulse_channel_messages(channel_id,author_id,body,published_at,bot_id,author_name_override)
 values(p_channel_id,bot.owner_id,trim(p_text),now(),p_bot_id,bot.name) returning id into new_id;
 return new_id;
end; $$;

-- Queue message updates from groups and channels, while never echoing the bot's own post to itself.
create or replace function public.pulse_enqueue_bot_channel_updates()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare target record; update_id bigint; payload jsonb;
begin
 if new.bot_id is not null then
   -- Other bots may still receive it, but a bot never receives its own message as an update.
   null;
 end if;
 payload:=jsonb_build_object('message_id',new.id,'channel_id',new.channel_id,'sender_id',new.author_id,
   'sender_name',coalesce(nullif(new.author_name_override,''),'Участник'),'text',new.body,'created_at',new.created_at);
 for target in select p.bot_id from public.pulse_bot_channel_permissions p join public.pulse_bots b on b.id=p.bot_id
   where p.channel_id=new.channel_id and p.can_read and b.enabled and (new.bot_id is null or p.bot_id<>new.bot_id) loop
   insert into public.pulse_bot_updates(bot_id,update_type,payload) values(target.bot_id,'message',payload) returning id into update_id;
   if exists(select 1 from public.pulse_bot_webhooks w where w.bot_id=target.bot_id and w.active) then
     insert into public.pulse_bot_webhook_queue(bot_id,update_id) values(target.bot_id,update_id) on conflict do nothing;
   end if;
 end loop;
 return new;
end; $$;
drop trigger if exists pulse_bot_update_on_channel_message on public.pulse_channel_messages;
create trigger pulse_bot_update_on_channel_message after insert on public.pulse_channel_messages for each row execute function public.pulse_enqueue_bot_channel_updates();

-- Preserve the existing channel feed contract while using the bot display name for bot posts.
drop function if exists public.list_channel_messages(uuid);
create function public.list_channel_messages(p_channel_id uuid)
returns table(
  message_id uuid,author_name text,body text,created_at timestamptz,is_pinned boolean,
  media_items jsonb,likes_count bigint,liked_by_me boolean,comments_count bigint,
  views_count bigint,forwards_count bigint,poll_id uuid,poll_question text,poll_closed boolean,
  poll_options jsonb,my_option_id uuid
)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then
    raise exception 'Подпишитесь на канал, чтобы читать публикации';
  end if;
  return query
  select m.id,coalesce(nullif(m.author_name_override,''),b.name,nullif(pr.display_name,''),pr.username,'Автор'),m.body,m.created_at,m.is_pinned,
    coalesce(m.media_items,'[]'::jsonb),
    (select count(*) from public.pulse_channel_post_reactions r where r.message_id=m.id),
    exists(select 1 from public.pulse_channel_post_reactions r where r.message_id=m.id and r.user_id=auth.uid() and r.reaction='like'),
    (select count(*) from public.pulse_channel_post_comments c where c.message_id=m.id),
    (select count(*) from public.pulse_channel_post_views v where v.message_id=m.id),
    (select count(*) from public.pulse_channel_post_forwards f where f.message_id=m.id),
    po.id,po.question,coalesce(po.is_closed,false),
    coalesce((select jsonb_agg(jsonb_build_object('option_id',o.id,'text',o.option_text,'votes',(select count(*) from public.pulse_channel_poll_votes v where v.option_id=o.id),
      'voted_by_me',exists(select 1 from public.pulse_channel_poll_votes v where v.option_id=o.id and v.user_id=auth.uid())) order by o.sort_order)
      from public.pulse_channel_poll_options o where o.poll_id=po.id),'[]'::jsonb),
    (select v.option_id from public.pulse_channel_poll_votes v where v.poll_id=po.id and v.user_id=auth.uid() limit 1)
  from public.pulse_channel_messages m
  left join public.profiles pr on pr.id=m.author_id
  left join public.pulse_bots b on b.id=m.bot_id
  left join public.pulse_channel_polls po on po.message_id=m.id
  where m.channel_id=p_channel_id and m.published_at is not null and m.published_at<=now()
  order by m.is_pinned desc,m.published_at desc limit 100;
end; $$;

-- Automatically queue new messages only for bots explicitly granted read permission.
create or replace function public.pulse_enqueue_bot_updates()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare target record; update_id bigint; payload jsonb; reply_text text;
begin
 if new.bot_id is not null then return new; end if;
 payload:=jsonb_build_object('message_id',new.id,'chat_id',new.chat_id,'sender_id',new.sender_id,'text',new.body,'message_type',new.message_type,'created_at',new.created_at);
 for target in select p.bot_id,p.can_send,b.start_message from public.pulse_bot_chat_permissions p join public.pulse_bots b on b.id=p.bot_id
   where p.chat_id=new.chat_id and p.can_read and b.enabled loop
   insert into public.pulse_bot_updates(bot_id,update_type,payload) values(target.bot_id,'message',payload) returning id into update_id;
   if target.can_send and lower(trim(split_part(coalesce(new.body,''),' ',1)))='/start' and target.start_message<>'' then
     insert into public.messages(chat_id,sender_id,body,message_type,archived_sender_name,bot_id)
       values(new.chat_id,(select owner_id from public.pulse_bots where id=target.bot_id),target.start_message,'text',(select name from public.pulse_bots where id=target.bot_id),target.bot_id);
   elsif target.can_send and lower(trim(new.body)) in ('/help','/commands') then
     select string_agg('/'||c.command||' — '||c.description,E'\n' order by c.sort_order,c.command) into reply_text from public.pulse_bot_commands c where c.bot_id=target.bot_id;
     if coalesce(reply_text,'')<>'' then
       insert into public.messages(chat_id,sender_id,body,message_type,archived_sender_name,bot_id)
         values(new.chat_id,(select owner_id from public.pulse_bots where id=target.bot_id),reply_text,'text',(select name from public.pulse_bots where id=target.bot_id),target.bot_id);
     end if;
   end if;
   if exists(select 1 from public.pulse_bot_webhooks w where w.bot_id=target.bot_id and w.active) then
     insert into public.pulse_bot_webhook_queue(bot_id,update_id) values(target.bot_id,update_id) on conflict do nothing;
   end if;
 end loop;
 return new;
end; $$;
drop trigger if exists pulse_bot_update_on_message on public.messages;
create trigger pulse_bot_update_on_message after insert on public.messages for each row execute function public.pulse_enqueue_bot_updates();

-- Deliver membership updates only to bots with explicit read permission.
create or replace function public.pulse_enqueue_bot_group_membership_updates()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare target record; update_id bigint; target_chat uuid; target_user uuid; event_name text; payload jsonb;
begin
 if tg_op='INSERT' then target_chat:=new.chat_id; target_user:=new.user_id; event_name:='joined';
 else target_chat:=old.chat_id; target_user:=old.user_id; event_name:='left'; end if;
 payload:=jsonb_build_object('chat_id',target_chat,'user_id',target_user,'event',event_name,'occurred_at',now());
 for target in select p.bot_id from public.pulse_bot_chat_permissions p join public.pulse_bots b on b.id=p.bot_id
   where p.chat_id=target_chat and p.can_read and b.enabled loop
   insert into public.pulse_bot_updates(bot_id,update_type,payload) values(target.bot_id,'membership',payload) returning id into update_id;
   if exists(select 1 from public.pulse_bot_webhooks w where w.bot_id=target.bot_id and w.active) then
     insert into public.pulse_bot_webhook_queue(bot_id,update_id) values(target.bot_id,update_id) on conflict do nothing;
   end if;
 end loop;
 if tg_op='DELETE' then return old; else return new; end if;
end; $$;
drop trigger if exists pulse_bot_group_membership_update on public.chat_members;
create trigger pulse_bot_group_membership_update after insert or delete on public.chat_members
for each row execute function public.pulse_enqueue_bot_group_membership_updates();

create or replace function public.pulse_enqueue_bot_channel_membership_updates()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare target record; update_id bigint; target_channel uuid; target_user uuid; event_name text; payload jsonb;
begin
 if tg_op='INSERT' then target_channel:=new.channel_id; target_user:=new.user_id; event_name:='joined';
 else target_channel:=old.channel_id; target_user:=old.user_id; event_name:='left'; end if;
 payload:=jsonb_build_object('channel_id',target_channel,'user_id',target_user,'event',event_name,'occurred_at',now());
 for target in select p.bot_id from public.pulse_bot_channel_permissions p join public.pulse_bots b on b.id=p.bot_id
   where p.channel_id=target_channel and p.can_read and b.enabled loop
   insert into public.pulse_bot_updates(bot_id,update_type,payload) values(target.bot_id,'membership',payload) returning id into update_id;
   if exists(select 1 from public.pulse_bot_webhooks w where w.bot_id=target.bot_id and w.active) then
     insert into public.pulse_bot_webhook_queue(bot_id,update_id) values(target.bot_id,update_id) on conflict do nothing;
   end if;
 end loop;
 if tg_op='DELETE' then return old; else return new; end if;
end; $$;
drop trigger if exists pulse_bot_channel_membership_update on public.pulse_channel_members;
create trigger pulse_bot_channel_membership_update after insert or delete on public.pulse_channel_members
for each row execute function public.pulse_enqueue_bot_channel_membership_updates();

-- -----------------------------------------------------------------------------
-- 4.5 Mini Apps registry and revocable, short-lived launch grants.
-- The Android WebView will not receive the user's Supabase access/refresh tokens.
-- -----------------------------------------------------------------------------
create table if not exists public.pulse_mini_apps (
 id uuid primary key default gen_random_uuid(), owner_id uuid not null references auth.users(id) on delete cascade,
 title text not null check(char_length(title) between 2 and 64), description text not null default '' check(char_length(description)<=280),
 origin text not null check(origin ~ '^https://[a-z0-9][a-z0-9.-]*(:443)?$'),
 launch_path text not null default '/' check(left(launch_path,1)='/' and length(launch_path)<=512 and launch_path !~ '(^|/)\.\.(/|$)'),
 permissions text[] not null default '{}' check(permissions <@ array['basic_profile','open_chat','send_message']::text[]),
 is_public boolean not null default false, enabled boolean not null default true, created_at timestamptz not null default now(),
 unique(owner_id,origin,title)
);
create table if not exists public.pulse_mini_app_launch_grants (
 id uuid primary key default gen_random_uuid(), app_id uuid not null references public.pulse_mini_apps(id) on delete cascade,
 user_id uuid not null references auth.users(id) on delete cascade, token_hash text not null unique check(token_hash ~ '^[0-9a-f]{64}$'),
 scopes text[] not null default '{}', expires_at timestamptz not null, revoked_at timestamptz,
 created_at timestamptz not null default now(), check(expires_at<=created_at+interval '30 minutes')
);
create table if not exists public.pulse_mini_app_api_windows (
 grant_id uuid not null references public.pulse_mini_app_launch_grants(id) on delete cascade,
 action text not null check(action in ('getContext','listChats','sendMessage')),
 window_start timestamptz not null,
 request_count integer not null check(request_count between 1 and 1000),
 primary key(grant_id,action)
);
alter table public.pulse_mini_app_api_windows enable row level security;
revoke all on public.pulse_mini_app_api_windows from public,anon,authenticated;

create or replace function public.pulse_consume_mini_app_api_limit(p_grant_id uuid,p_action text,p_limit integer default 60)
returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
declare allowed_count integer;
begin
 if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
 if p_action not in ('getContext','listChats','sendMessage') then raise exception 'invalid_mini_app_action'; end if;
 insert into public.pulse_mini_app_api_windows(grant_id,action,window_start,request_count)
 values(p_grant_id,p_action,date_trunc('minute',now()),1)
 on conflict(grant_id,action) do update set
   window_start=excluded.window_start,
   request_count=case when public.pulse_mini_app_api_windows.window_start<excluded.window_start then 1 else public.pulse_mini_app_api_windows.request_count+1 end
 where public.pulse_mini_app_api_windows.window_start<excluded.window_start
    or public.pulse_mini_app_api_windows.request_count<greatest(1,least(coalesce(p_limit,60),120))
 returning request_count into allowed_count;
 return allowed_count is not null;
end; $$;

alter table public.pulse_mini_apps enable row level security; alter table public.pulse_mini_app_launch_grants enable row level security;
revoke all on public.pulse_mini_apps,public.pulse_mini_app_launch_grants from public,anon,authenticated;

create or replace function public.pulse_register_mini_app(p_title text,p_description text,p_origin text,p_launch_path text default '/',p_permissions text[] default '{}',p_is_public boolean default false)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare app_id uuid; clean_origin text:=lower(trim(coalesce(p_origin,'')));
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 if char_length(trim(coalesce(p_title,''))) not between 2 and 64 or clean_origin !~ '^https://[a-z0-9][a-z0-9.-]*(:443)?$'
   or coalesce(array_length(p_permissions,1),0)>4 or not (coalesce(p_permissions,'{}') <@ array['basic_profile','open_chat','send_message']::text[])
   or left(coalesce(p_launch_path,'/'),1)<>'/' or char_length(coalesce(p_launch_path,'/'))>512 or p_launch_path ~ '(^|/)\.\.(/|$)' then raise exception 'invalid_mini_app_manifest'; end if;
 insert into public.pulse_mini_apps(owner_id,title,description,origin,launch_path,permissions,is_public)
 values(auth.uid(),trim(p_title),left(trim(coalesce(p_description,'')),280),clean_origin,coalesce(p_launch_path,'/'),coalesce(p_permissions,'{}'),coalesce(p_is_public,false)) returning id into app_id;
 return app_id;
end; $$;

create or replace function public.pulse_list_mini_apps()
returns table(id uuid,title text,description text,origin text,launch_path text,permissions text[],is_public boolean,owner_id uuid)
language sql stable security definer set search_path=public,auth,pg_temp as $$
 select a.id,a.title,a.description,a.origin,a.launch_path,a.permissions,a.is_public,a.owner_id
 from public.pulse_mini_apps a where a.enabled and (a.is_public or a.owner_id=auth.uid()) order by a.created_at desc limit 100;
$$;

create or replace function public.pulse_create_mini_app_launch(p_app_id uuid)
returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare app public.pulse_mini_apps%rowtype; token_value text; grant_id uuid;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select * into app from public.pulse_mini_apps where id=p_app_id and enabled and (is_public or owner_id=auth.uid());
 if app.id is null then raise exception 'mini_app_not_available'; end if;
 token_value:=encode(gen_random_bytes(32),'hex');
 insert into public.pulse_mini_app_launch_grants(app_id,user_id,token_hash,scopes,expires_at)
 values(app.id,auth.uid(),encode(digest(token_value,'sha256'),'hex'),app.permissions,now()+interval '15 minutes') returning id into grant_id;
 return jsonb_build_object('launch_id',grant_id,'launch_token',token_value,'origin',app.origin,'launch_path',app.launch_path,'expires_in',900,'permissions',app.permissions);
end; $$;

create or replace function public.pulse_revoke_mini_app_launch(p_launch_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 update public.pulse_mini_app_launch_grants set revoked_at=coalesce(revoked_at,now()) where id=p_launch_id and user_id=auth.uid() and revoked_at is null;
 get diagnostics affected=row_count;
 return affected=1;
end; $$;

create or replace function public.pulse_remove_mini_app(p_app_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 update public.pulse_mini_apps set enabled=false where id=p_app_id and owner_id=auth.uid() and enabled;
 get diagnostics affected=row_count;
 update public.pulse_mini_app_launch_grants set revoked_at=now() where app_id=p_app_id and user_id=auth.uid() and revoked_at is null;
 return affected=1;
end; $$;

-- -----------------------------------------------------------------------------
-- 4.6 Communities: one container can aggregate groups (chats) and channels.
-- Community membership mirrors access into linked child resources.
-- -----------------------------------------------------------------------------
create table if not exists public.pulse_communities (
 id uuid primary key default gen_random_uuid(), owner_id uuid not null references auth.users(id) on delete cascade,
 title text not null check(char_length(title) between 3 and 80), description text not null default '' check(char_length(description)<=500),
 invite_code text not null unique check(char_length(invite_code)=32), is_private boolean not null default true,
 created_at timestamptz not null default now(), updated_at timestamptz not null default now()
);
create table if not exists public.pulse_community_members (
 community_id uuid not null references public.pulse_communities(id) on delete cascade, user_id uuid not null references auth.users(id) on delete cascade,
 role text not null default 'member' check(role in ('owner','admin','member')), joined_at timestamptz not null default now(),
 primary key(community_id,user_id)
);
create table if not exists public.pulse_community_chats (
 community_id uuid not null references public.pulse_communities(id) on delete cascade, chat_id uuid not null references public.chats(id) on delete cascade,
 display_order integer not null default 0, linked_at timestamptz not null default now(), primary key(community_id,chat_id)
);
create table if not exists public.pulse_community_channels (
 community_id uuid not null references public.pulse_communities(id) on delete cascade, channel_id uuid not null references public.pulse_channels(id) on delete cascade,
 display_order integer not null default 0, is_announcement boolean not null default false,
 linked_at timestamptz not null default now(), primary key(community_id,channel_id)
);
alter table public.pulse_community_channels add column if not exists is_announcement boolean not null default false;
create table if not exists public.pulse_community_child_memberships (
 community_id uuid not null references public.pulse_communities(id) on delete cascade,
 user_id uuid not null references auth.users(id) on delete cascade,
 child_kind text not null check(child_kind in ('group','channel')),
 child_id uuid not null,
 created_at timestamptz not null default now(),
 primary key(community_id,user_id,child_kind,child_id)
);
alter table public.pulse_community_child_memberships enable row level security;
revoke all on public.pulse_community_child_memberships from public,anon,authenticated;
alter table public.pulse_communities enable row level security; alter table public.pulse_community_members enable row level security;
alter table public.pulse_community_chats enable row level security; alter table public.pulse_community_channels enable row level security;
revoke all on public.pulse_communities,public.pulse_community_members,public.pulse_community_chats,public.pulse_community_channels from public,anon,authenticated;

create or replace function public.pulse_create_community(p_title text,p_description text default '',p_is_private boolean default true)
returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare cid uuid; code text;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 if char_length(trim(coalesce(p_title,''))) not between 3 and 80 or char_length(coalesce(p_description,''))>500 then raise exception 'invalid_community'; end if;
 code:=encode(gen_random_bytes(16),'hex');
 insert into public.pulse_communities(owner_id,title,description,invite_code,is_private)
 values(auth.uid(),trim(p_title),trim(coalesce(p_description,'')),code,coalesce(p_is_private,true)) returning id into cid;
 insert into public.pulse_community_members(community_id,user_id,role) values(cid,auth.uid(),'owner');
 return jsonb_build_object('id',cid,'invite_code',code);
end; $$;

create or replace function public.pulse_list_communities()
returns table(id uuid,title text,description text,role text,members_count bigint,groups_count bigint,channels_count bigint,is_private boolean,invite_code text)
language sql stable security definer set search_path=public,auth,pg_temp as $$
 select c.id,c.title,c.description,m.role,(select count(*) from public.pulse_community_members x where x.community_id=c.id),
 (select count(*) from public.pulse_community_chats x where x.community_id=c.id),(select count(*) from public.pulse_community_channels x where x.community_id=c.id),c.is_private,
 case when m.role in ('owner','admin') then c.invite_code else null end
 from public.pulse_communities c join public.pulse_community_members m on m.community_id=c.id and m.user_id=auth.uid()
 order by c.updated_at desc;
$$;

create or replace function public.pulse_discover_public_communities(p_query text default '')
returns table(id uuid,title text,description text,members_count bigint,groups_count bigint,channels_count bigint)
language sql stable security definer set search_path=public,auth,pg_temp as $$
 select c.id,c.title,c.description,
   (select count(*) from public.pulse_community_members x where x.community_id=c.id),
   (select count(*) from public.pulse_community_chats x where x.community_id=c.id),
   (select count(*) from public.pulse_community_channels x where x.community_id=c.id)
 from public.pulse_communities c
 where c.is_private=false and (nullif(trim(coalesce(p_query,'')),'') is null or c.title ilike '%'||left(trim(p_query),80)||'%' or c.description ilike '%'||left(trim(p_query),80)||'%')
   and not exists(select 1 from public.pulse_community_members m where m.community_id=c.id and m.user_id=auth.uid())
 order by c.updated_at desc limit 50;
$$;

create or replace function public.pulse_join_public_community(p_community_id uuid)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare invite text;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select invite_code into invite from public.pulse_communities where id=p_community_id and is_private=false;
 if invite is null then raise exception 'public_community_not_found'; end if;
 return public.pulse_join_community(invite);
end; $$;

create or replace function public.pulse_join_community(p_invite_code text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare cid uuid; child record; already_member boolean; has_community_grant boolean; affected integer;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select id into cid from public.pulse_communities where invite_code=lower(trim(coalesce(p_invite_code,''))) for update;
 if cid is null then raise exception 'community_invite_invalid'; end if;
 insert into public.pulse_community_members(community_id,user_id,role) values(cid,auth.uid(),'member') on conflict do nothing;
 for child in select chat_id as id,'group'::text as kind from public.pulse_community_chats where community_id=cid loop
   select exists(select 1 from public.chat_members where chat_id=child.id and user_id=auth.uid()) into already_member;
   select exists(select 1 from public.pulse_community_child_memberships where user_id=auth.uid() and child_kind='group' and child_id=child.id) into has_community_grant;
   insert into public.chat_members(chat_id,user_id,role) values(child.id,auth.uid(),'member') on conflict do nothing;
   get diagnostics affected=row_count;
   if affected=1 or (already_member and has_community_grant) then
     insert into public.pulse_community_child_memberships(community_id,user_id,child_kind,child_id) values(cid,auth.uid(),'group',child.id) on conflict do nothing;
   end if;
 end loop;
 for child in select channel_id as id from public.pulse_community_channels where community_id=cid loop
   select exists(select 1 from public.pulse_channel_members where channel_id=child.id and user_id=auth.uid()) into already_member;
   select exists(select 1 from public.pulse_community_child_memberships where user_id=auth.uid() and child_kind='channel' and child_id=child.id) into has_community_grant;
   insert into public.pulse_channel_members(channel_id,user_id,role) values(child.id,auth.uid(),'member') on conflict do nothing;
   get diagnostics affected=row_count;
   if affected=1 or (already_member and has_community_grant) then
     insert into public.pulse_community_child_memberships(community_id,user_id,child_kind,child_id) values(cid,auth.uid(),'channel',child.id) on conflict do nothing;
   end if;
 end loop;
 return cid;
end; $$;

create or replace function public.pulse_link_community_chat(p_community_id uuid,p_chat_id uuid,p_display_order integer default 0)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor_role text; owner_role text; cm record; affected integer; already_member boolean; has_community_grant boolean;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select role into actor_role from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid();
 if actor_role is distinct from 'owner' and actor_role is distinct from 'admin' then raise exception 'community_admin_required'; end if;
 select role into owner_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
 if owner_role is distinct from 'owner' and owner_role is distinct from 'admin' then raise exception 'chat_admin_required'; end if;
 if not exists(select 1 from public.chats where id=p_chat_id and type='group') then raise exception 'only_group_chats_can_be_linked'; end if;
 insert into public.pulse_community_chats(community_id,chat_id,display_order) values(p_community_id,p_chat_id,p_display_order) on conflict do update set display_order=excluded.display_order;
 for cm in select user_id from public.pulse_community_members where community_id=p_community_id loop
   select exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=cm.user_id) into already_member;
   select exists(select 1 from public.pulse_community_child_memberships where user_id=cm.user_id and child_kind='group' and child_id=p_chat_id) into has_community_grant;
   insert into public.chat_members(chat_id,user_id,role) values(p_chat_id,cm.user_id,'member') on conflict do nothing;
   get diagnostics affected=row_count;
   if affected=1 or (already_member and has_community_grant) then
     insert into public.pulse_community_child_memberships(community_id,user_id,child_kind,child_id) values(p_community_id,cm.user_id,'group',p_chat_id) on conflict do nothing;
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
 select role into actor_role from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid();
 if actor_role is distinct from 'owner' and actor_role is distinct from 'admin' then raise exception 'community_admin_required'; end if;
 if not exists(select 1 from public.pulse_channels c where c.id=p_channel_id and (c.owner_id=auth.uid() or exists(select 1 from public.pulse_channel_members m where m.channel_id=c.id and m.user_id=auth.uid() and m.role in ('owner','admin')))) then raise exception 'channel_admin_required'; end if;
 insert into public.pulse_community_channels(community_id,channel_id,display_order,is_announcement) values(p_community_id,p_channel_id,p_display_order,p_is_announcement) on conflict do update set display_order=excluded.display_order,is_announcement=excluded.is_announcement;
 for cm in select user_id from public.pulse_community_members where community_id=p_community_id loop
   select exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=cm.user_id) into already_member;
   select exists(select 1 from public.pulse_community_child_memberships where user_id=cm.user_id and child_kind='channel' and child_id=p_channel_id) into has_community_grant;
   insert into public.pulse_channel_members(channel_id,user_id,role) values(p_channel_id,cm.user_id,'member') on conflict do nothing;
   get diagnostics affected=row_count;
   if affected=1 or (already_member and has_community_grant) then
     insert into public.pulse_community_child_memberships(community_id,user_id,child_kind,child_id) values(p_community_id,cm.user_id,'channel',p_channel_id) on conflict do nothing;
   end if;
 end loop;
 update public.pulse_communities set updated_at=now() where id=p_community_id;
 return true;
end; $$;

create or replace function public.pulse_delete_community(p_community_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare link record; affected integer;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 if not exists(select 1 from public.pulse_communities where id=p_community_id and owner_id=auth.uid()) then raise exception 'community_owner_required'; end if;
 for link in select user_id,child_kind,child_id from public.pulse_community_child_memberships where community_id=p_community_id loop
   if not exists(select 1 from public.pulse_community_child_memberships x where x.user_id=link.user_id and x.child_kind=link.child_kind and x.child_id=link.child_id and x.community_id<>p_community_id) then
     if link.child_kind='group' then delete from public.chat_members where chat_id=link.child_id and user_id=link.user_id and role='member';
     else delete from public.pulse_channel_members where channel_id=link.child_id and user_id=link.user_id and role='member'; end if;
   end if;
 end loop;
 delete from public.pulse_communities where id=p_community_id and owner_id=auth.uid();
 get diagnostics affected=row_count;
 return affected=1;
end; $$;

create or replace function public.pulse_leave_community(p_community_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor_role text; link record;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select role into actor_role from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid();
 if actor_role='owner' then raise exception 'owner_must_transfer_or_delete_community'; end if;
 if actor_role is null then return false; end if;
 for link in select child_kind,child_id from public.pulse_community_child_memberships where community_id=p_community_id and user_id=auth.uid() loop
   delete from public.pulse_community_child_memberships where community_id=p_community_id and user_id=auth.uid() and child_kind=link.child_kind and child_id=link.child_id;
   if not exists(select 1 from public.pulse_community_child_memberships x where x.user_id=auth.uid() and x.child_kind=link.child_kind and x.child_id=link.child_id) then
     if link.child_kind='group' then delete from public.chat_members where chat_id=link.child_id and user_id=auth.uid() and role='member';
     else delete from public.pulse_channel_members where channel_id=link.child_id and user_id=auth.uid() and role='member'; end if;
   end if;
 end loop;
 delete from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid();
 return true;
end; $$;

-- -----------------------------------------------------------------------------
-- 4.7 Live location: explicit share session, latest-point-only storage, expiry <= 8h.
-- No route history is kept. App updates points while the foreground sharing UI is active.
-- -----------------------------------------------------------------------------
create table if not exists public.pulse_live_location_sessions (
 id uuid primary key default gen_random_uuid(), chat_id uuid not null references public.chats(id) on delete cascade,
 user_id uuid not null references auth.users(id) on delete cascade, started_at timestamptz not null default now(),
 expires_at timestamptz not null, stopped_at timestamptz, label text not null default 'Геопозиция',
 check(expires_at>started_at and expires_at<=started_at+interval '8 hours')
);
create index if not exists pulse_live_location_active_idx on public.pulse_live_location_sessions(chat_id,expires_at) where stopped_at is null;
create table if not exists public.pulse_live_location_points (
 session_id uuid primary key references public.pulse_live_location_sessions(id) on delete cascade,
 latitude double precision not null check(latitude between -90 and 90), longitude double precision not null check(longitude between -180 and 180),
 accuracy_m double precision check(accuracy_m between 0 and 100000), updated_at timestamptz not null default now()
);
alter table public.pulse_live_location_sessions enable row level security; alter table public.pulse_live_location_points enable row level security;
revoke all on public.pulse_live_location_sessions,public.pulse_live_location_points from public,anon,authenticated;

create or replace function public.pulse_start_live_location(p_chat_id uuid,p_duration_minutes integer,p_label text default 'Геопозиция')
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare sid uuid;
begin
 if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;
 if p_duration_minutes not in (15,30,60,120,240,480) then raise exception 'invalid_live_location_duration'; end if;
 insert into public.pulse_live_location_sessions(chat_id,user_id,expires_at,label)
 values(p_chat_id,auth.uid(),now()+make_interval(mins=>p_duration_minutes),left(trim(coalesce(p_label,'Геопозиция')),80)) returning id into sid;
 return sid;
end; $$;

create or replace function public.pulse_update_live_location(p_session_id uuid,p_latitude double precision,p_longitude double precision,p_accuracy_m double precision default null)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare target public.pulse_live_location_sessions%rowtype;
begin
 if auth.uid() is null or p_latitude is null or p_longitude is null or p_latitude not between -90 and 90 or p_longitude not between -180 and 180
    or (p_accuracy_m is not null and p_accuracy_m not between 0 and 100000) then raise exception 'invalid_live_location_point'; end if;
 select * into target from public.pulse_live_location_sessions where id=p_session_id and user_id=auth.uid() for update;
 if target.id is null or target.stopped_at is not null or target.expires_at<=now() then raise exception 'live_location_session_inactive'; end if;
 insert into public.pulse_live_location_points(session_id,latitude,longitude,accuracy_m,updated_at)
 values(p_session_id,p_latitude,p_longitude,p_accuracy_m,now())
 on conflict(session_id) do update set latitude=excluded.latitude,longitude=excluded.longitude,accuracy_m=excluded.accuracy_m,updated_at=now();
 return true;
end; $$;

create or replace function public.pulse_stop_live_location(p_session_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 update public.pulse_live_location_sessions set stopped_at=now() where id=p_session_id and user_id=auth.uid() and stopped_at is null;
 get diagnostics affected=row_count;
 delete from public.pulse_live_location_points where session_id=p_session_id;
 return affected=1;
end; $$;

create or replace function public.pulse_list_live_locations(p_chat_id uuid)
returns table(session_id uuid,user_id uuid,display_name text,latitude double precision,longitude double precision,accuracy_m double precision,updated_at timestamptz,expires_at timestamptz,label text)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
begin
 if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;
 return query select s.id,s.user_id,coalesce(p.display_name,'Участник'),pt.latitude,pt.longitude,pt.accuracy_m,pt.updated_at,s.expires_at,s.label
 from public.pulse_live_location_sessions s join public.pulse_live_location_points pt on pt.session_id=s.id
 left join public.profiles p on p.id=s.user_id
 where s.chat_id=p_chat_id and s.stopped_at is null and s.expires_at>now() and pt.updated_at>now()-interval '3 minutes'
 order by pt.updated_at desc;
end; $$;

create or replace function public.pulse_purge_expired_live_locations()
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
 delete from public.pulse_live_location_sessions where expires_at<=now() or stopped_at<now()-interval '1 day';
 get diagnostics affected=row_count;
 return affected;
end; $$;
revoke all on function public.pulse_purge_expired_live_locations() from public,anon,authenticated;
grant execute on function public.pulse_purge_expired_live_locations() to service_role;

-- Realtime can deliver the latest point changes to group members. Polling remains fallback.
do $$ begin
  alter publication supabase_realtime add table public.pulse_live_location_sessions;
exception when duplicate_object then null; when undefined_object then null; end $$;
do $$ begin
  alter publication supabase_realtime add table public.pulse_live_location_points;
exception when duplicate_object then null; when undefined_object then null; end $$;

-- -----------------------------------------------------------------------------
-- 4.8 View-once completion: close action immediately invalidates lease and queues bytes
-- for Storage cleanup. Signed URLs remain valid until their short expiry, so use 30 seconds.
-- -----------------------------------------------------------------------------
create or replace function public.complete_view_once_message(p_message_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor uuid:=auth.uid(); changed integer; target public.messages%rowtype;
begin
 if actor is null then raise exception 'authentication_required'; end if;
 select * into target from public.messages where id=p_message_id and view_once=true and public.is_chat_member(chat_id);
 if target.id is null then raise exception 'view_once_unavailable'; end if;
 update public.message_view_once_receipts r set access_expires_at=least(r.access_expires_at,now())
 where r.message_id=p_message_id and r.user_id=actor;
 get diagnostics changed=row_count;
 if changed=1 and not exists(
   select 1 from public.chat_members cm where cm.chat_id=target.chat_id and cm.user_id<>target.sender_id
    and not exists(select 1 from public.message_view_once_receipts r where r.message_id=p_message_id and r.user_id=cm.user_id)
 ) then
   insert into public.expired_media_cleanup(storage_path,bucket_id)
   select a.storage_path,'pulse-media' from public.message_attachments a where a.message_id=p_message_id
   on conflict(bucket_id,storage_path) do nothing;
 end if;
 return changed=1;
end; $$;

-- Community navigation and unlink operations. Membership granted by another source
-- (direct invitation or another community) is retained when one container is unlinked.
create or replace function public.pulse_list_community_children(p_community_id uuid)
returns table(kind text,id uuid,title text,display_order integer)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
begin
 if auth.uid() is null or not exists(select 1 from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid()) then
   raise exception 'community_member_required';
 end if;
 return query
 select 'group'::text,c.id,c.title,cc.display_order
 from public.pulse_community_chats cc join public.chats c on c.id=cc.chat_id
 where cc.community_id=p_community_id and exists(select 1 from public.chat_members m where m.chat_id=c.id and m.user_id=auth.uid())
 union all
 select case when cl.is_announcement then 'announcement' else 'channel' end::text,ch.id,ch.title,cl.display_order
 from public.pulse_community_channels cl join public.pulse_channels ch on ch.id=cl.channel_id
 where cl.community_id=p_community_id and exists(select 1 from public.pulse_channel_members m where m.channel_id=ch.id and m.user_id=auth.uid())
 order by 1,4,3;
end; $$;

create or replace function public.pulse_unlink_community_chat(p_community_id uuid,p_chat_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor_role text; member_row record; affected integer;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select role into actor_role from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid();
 if actor_role is distinct from 'owner' and actor_role is distinct from 'admin' then raise exception 'community_admin_required'; end if;
 delete from public.pulse_community_chats where community_id=p_community_id and chat_id=p_chat_id;
 get diagnostics affected=row_count;
 if affected=0 then return false; end if;
 for member_row in select user_id from public.pulse_community_child_memberships where community_id=p_community_id and child_kind='group' and child_id=p_chat_id loop
   delete from public.pulse_community_child_memberships where community_id=p_community_id and user_id=member_row.user_id and child_kind='group' and child_id=p_chat_id;
   if not exists(select 1 from public.pulse_community_child_memberships x where x.user_id=member_row.user_id and x.child_kind='group' and x.child_id=p_chat_id) then
     delete from public.chat_members where chat_id=p_chat_id and user_id=member_row.user_id and role='member';
   end if;
 end loop;
 update public.pulse_communities set updated_at=now() where id=p_community_id;
 return true;
end; $$;

create or replace function public.pulse_unlink_community_channel(p_community_id uuid,p_channel_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor_role text; member_row record; affected integer;
begin
 if auth.uid() is null then raise exception 'authentication_required'; end if;
 select role into actor_role from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid();
 if actor_role is distinct from 'owner' and actor_role is distinct from 'admin' then raise exception 'community_admin_required'; end if;
 delete from public.pulse_community_channels where community_id=p_community_id and channel_id=p_channel_id;
 get diagnostics affected=row_count;
 if affected=0 then return false; end if;
 for member_row in select user_id from public.pulse_community_child_memberships where community_id=p_community_id and child_kind='channel' and child_id=p_channel_id loop
   delete from public.pulse_community_child_memberships where community_id=p_community_id and user_id=member_row.user_id and child_kind='channel' and child_id=p_channel_id;
   if not exists(select 1 from public.pulse_community_child_memberships x where x.user_id=member_row.user_id and x.child_kind='channel' and x.child_id=p_channel_id) then
     delete from public.pulse_channel_members where channel_id=p_channel_id and user_id=member_row.user_id and role='member';
   end if;
 end loop;
 update public.pulse_communities set updated_at=now() where id=p_community_id;
 return true;
end; $$;

-- Bot webhook queue: atomically lease pending rows so concurrent workers do not
-- deliver the same update. A crashed worker's lease expires after two minutes.
alter table public.pulse_bot_webhook_queue add column if not exists claimed_at timestamptz;
create or replace function public.pulse_claim_bot_webhooks(p_limit integer default 50)
returns table(queue_id bigint,bot_id uuid,update_id bigint,attempts integer,webhook_url text,secret_hash text,webhook_active boolean,update_type text,payload jsonb,created_at timestamptz)
language plpgsql security definer set search_path=public,pg_temp as $$
begin
 if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
 return query
 with picked as (
   select q.id from public.pulse_bot_webhook_queue q
   where q.delivered_at is null and q.next_attempt_at<=now() and (q.claimed_at is null or q.claimed_at<now()-interval '2 minutes')
   order by q.id for update skip locked limit greatest(1,least(coalesce(p_limit,50),100))
 ), leased as (
   update public.pulse_bot_webhook_queue q set claimed_at=now(),attempts=q.attempts+1 from picked p where q.id=p.id
   returning q.id,q.bot_id,q.update_id,q.attempts
 )
 select l.id,l.bot_id,l.update_id,l.attempts,w.webhook_url,w.secret_hash,w.active,u.update_type,u.payload,u.created_at
 from leased l left join public.pulse_bot_webhooks w on w.bot_id=l.bot_id
 left join public.pulse_bot_updates u on u.id=l.update_id;
end; $$;

create or replace function public.pulse_purge_old_bot_updates(p_days integer default 14)
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
 if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
 delete from public.pulse_bot_updates where delivered_at is not null and created_at<now()-make_interval(days=>greatest(1,least(coalesce(p_days,14),90)));
 get diagnostics affected=row_count;
 return affected;
end; $$;

create or replace function public.pulse_purge_expired_device_pairings()
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
 if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
 update public.pulse_device_pairing_requests r set status='expired',decided_at=coalesce(decided_at,now())
 from public.pulse_device_pairings p where r.pairing_id=p.id and p.expires_at<=now() and r.status='pending';
 update public.pulse_device_pairings set status='expired' where expires_at<=now() and status in ('waiting','requested');
 delete from public.pulse_device_pairings where created_at<now()-interval '90 days';
 get diagnostics affected=row_count;
 return affected;
end; $$;

create or replace function public.pulse_purge_bot_api_windows()
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
 if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
 delete from public.pulse_bot_api_windows where window_start<now()-interval '1 day';
 get diagnostics affected=row_count;
 return affected;
end; $$;

create or replace function public.pulse_purge_mini_app_artifacts()
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer; total integer:=0;
begin
 if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
 delete from public.pulse_mini_app_api_windows where window_start<now()-interval '1 day';
 get diagnostics affected=row_count; total:=total+affected;
 delete from public.pulse_mini_app_launch_grants where (expires_at<now()-interval '1 day') or (revoked_at is not null and revoked_at<now()-interval '1 day');
 get diagnostics affected=row_count; total:=total+affected;
 return total;
end; $$;

-- Grant execution only to authenticated users for user-facing RPCs.
revoke all on function public.pulse_create_device_pairing(uuid) from public,anon;
revoke all on function public.pulse_request_device_pairing(uuid,text,uuid,text) from public,anon;
revoke all on function public.pulse_list_device_pairing_requests(uuid) from public,anon;
revoke all on function public.pulse_reject_device_pairing_request(uuid,uuid) from public,anon;
revoke all on function public.pulse_device_pairing_status(uuid,uuid) from public,anon;
revoke all on function public.pulse_touch_linked_device(uuid) from public,anon;
revoke all on function public.pulse_list_linked_devices() from public,anon;
revoke all on function public.pulse_revoke_linked_device(uuid) from public,anon;
revoke all on function public.pulse_put_device_sync_blob(uuid,text,bigint,text,text) from public,anon;
revoke all on function public.pulse_create_bot(text,text,text) from public,anon;
revoke all on function public.pulse_list_my_bots() from public,anon;
revoke all on function public.pulse_revoke_bot(uuid) from public,anon;
revoke all on function public.pulse_set_bot_start_message(uuid,text) from public,anon;
revoke all on function public.pulse_set_bot_commands(uuid,jsonb) from public,anon;
revoke all on function public.pulse_set_bot_chat_permission(uuid,uuid,boolean,boolean) from public,anon;
revoke all on function public.pulse_set_bot_channel_permission(uuid,uuid,boolean,boolean) from public,anon;
revoke all on function public.pulse_set_bot_channel_permission(uuid,uuid,boolean,boolean) from public,anon;
revoke all on function public.pulse_bot_send_channel_message(uuid,uuid,text) from public,anon,authenticated;
revoke all on function public.pulse_register_mini_app(text,text,text,text,text[],boolean) from public,anon;
revoke all on function public.pulse_list_mini_apps() from public,anon;
revoke all on function public.pulse_create_mini_app_launch(uuid) from public,anon;
revoke all on function public.pulse_consume_mini_app_api_limit(uuid,text,integer) from public,anon,authenticated;
revoke all on function public.pulse_revoke_mini_app_launch(uuid) from public,anon;
revoke all on function public.pulse_remove_mini_app(uuid) from public,anon;
revoke all on function public.pulse_create_community(text,text,boolean) from public,anon;
revoke all on function public.pulse_list_communities() from public,anon;
revoke all on function public.pulse_discover_public_communities(text) from public,anon;
revoke all on function public.pulse_join_public_community(uuid) from public,anon;
revoke all on function public.pulse_delete_community(uuid) from public,anon;
revoke all on function public.pulse_join_community(text) from public,anon;
revoke all on function public.pulse_link_community_chat(uuid,uuid,integer) from public,anon;
revoke all on function public.pulse_link_community_channel(uuid,uuid,integer,boolean) from public,anon;
revoke all on function public.pulse_leave_community(uuid) from public,anon;
revoke all on function public.pulse_list_community_children(uuid) from public,anon;
revoke all on function public.pulse_unlink_community_chat(uuid,uuid) from public,anon;
revoke all on function public.pulse_unlink_community_channel(uuid,uuid) from public,anon;
revoke all on function public.pulse_claim_bot_webhooks(integer) from public,anon,authenticated;
revoke all on function public.pulse_purge_old_bot_updates(integer) from public,anon,authenticated;
revoke all on function public.pulse_purge_expired_device_pairings() from public,anon,authenticated;
revoke all on function public.pulse_purge_mini_app_artifacts() from public,anon,authenticated;
revoke all on function public.pulse_consume_bot_api_limit(uuid,text,integer) from public,anon,authenticated;
revoke all on function public.pulse_purge_bot_api_windows() from public,anon,authenticated;
revoke all on function public.pulse_start_live_location(uuid,integer,text) from public,anon;
revoke all on function public.pulse_update_live_location(uuid,double precision,double precision,double precision) from public,anon;
revoke all on function public.pulse_stop_live_location(uuid) from public,anon;
revoke all on function public.pulse_list_live_locations(uuid) from public,anon;
revoke all on function public.complete_view_once_message(uuid) from public,anon;

-- Privileged routines are service-role only; clients cannot forge link approvals or bot identity.
revoke all on function public.pulse_finalize_device_pairing(uuid,uuid,uuid) from public,anon,authenticated;
revoke all on function public.pulse_authenticate_bot(text) from public,anon,authenticated;
revoke all on function public.pulse_bot_send_message(uuid,uuid,text) from public,anon,authenticated;
grant execute on function public.pulse_finalize_device_pairing(uuid,uuid,uuid) to service_role;
grant execute on function public.pulse_authenticate_bot(text) to service_role;
grant execute on function public.pulse_bot_send_message(uuid,uuid,text) to service_role;
grant execute on function public.pulse_bot_send_channel_message(uuid,uuid,text) to service_role;

grant execute on function public.pulse_create_device_pairing(uuid) to authenticated;
grant execute on function public.pulse_request_device_pairing(uuid,text,uuid,text) to authenticated;
grant execute on function public.pulse_list_device_pairing_requests(uuid) to authenticated;
grant execute on function public.pulse_reject_device_pairing_request(uuid,uuid) to authenticated;
grant execute on function public.pulse_device_pairing_status(uuid,uuid) to authenticated;
grant execute on function public.pulse_touch_linked_device(uuid) to authenticated;
grant execute on function public.pulse_list_linked_devices() to authenticated;
grant execute on function public.pulse_revoke_linked_device(uuid) to authenticated;
grant execute on function public.pulse_put_device_sync_blob(uuid,text,bigint,text,text) to authenticated;
grant execute on function public.pulse_create_bot(text,text,text) to authenticated;
grant execute on function public.pulse_list_my_bots() to authenticated;
grant execute on function public.pulse_revoke_bot(uuid) to authenticated;
grant execute on function public.pulse_set_bot_start_message(uuid,text) to authenticated;
grant execute on function public.pulse_set_bot_commands(uuid,jsonb) to authenticated;
grant execute on function public.pulse_set_bot_chat_permission(uuid,uuid,boolean,boolean) to authenticated;
grant execute on function public.pulse_set_bot_channel_permission(uuid,uuid,boolean,boolean) to authenticated;
grant execute on function public.pulse_register_mini_app(text,text,text,text,text[],boolean) to authenticated;
grant execute on function public.pulse_list_mini_apps() to authenticated;
grant execute on function public.pulse_create_mini_app_launch(uuid) to authenticated;
grant execute on function public.pulse_consume_mini_app_api_limit(uuid,text,integer) to service_role;
grant execute on function public.pulse_revoke_mini_app_launch(uuid) to authenticated;
grant execute on function public.pulse_remove_mini_app(uuid) to authenticated;
grant execute on function public.pulse_create_community(text,text,boolean) to authenticated;
grant execute on function public.pulse_list_communities() to authenticated;
grant execute on function public.pulse_discover_public_communities(text) to authenticated;
grant execute on function public.pulse_join_public_community(uuid) to authenticated;
grant execute on function public.pulse_delete_community(uuid) to authenticated;
grant execute on function public.pulse_join_community(text) to authenticated;
grant execute on function public.pulse_link_community_chat(uuid,uuid,integer) to authenticated;
grant execute on function public.pulse_link_community_channel(uuid,uuid,integer,boolean) to authenticated;
grant execute on function public.pulse_leave_community(uuid) to authenticated;
grant execute on function public.pulse_list_community_children(uuid) to authenticated;
grant execute on function public.pulse_unlink_community_chat(uuid,uuid) to authenticated;
grant execute on function public.pulse_unlink_community_channel(uuid,uuid) to authenticated;
grant execute on function public.pulse_claim_bot_webhooks(integer) to service_role;
grant execute on function public.pulse_purge_old_bot_updates(integer) to service_role;
grant execute on function public.pulse_purge_expired_device_pairings() to service_role;
grant execute on function public.pulse_purge_mini_app_artifacts() to service_role;
grant execute on function public.pulse_consume_bot_api_limit(uuid,text,integer) to service_role;
grant execute on function public.pulse_purge_bot_api_windows() to service_role;
grant execute on function public.pulse_start_live_location(uuid,integer,text) to authenticated;
grant execute on function public.pulse_update_live_location(uuid,double precision,double precision,double precision) to authenticated;
grant execute on function public.pulse_stop_live_location(uuid) to authenticated;
grant execute on function public.pulse_list_live_locations(uuid) to authenticated;
grant execute on function public.complete_view_once_message(uuid) to authenticated;

-- PostgREST resource schema reload.
notify pgrst,'reload schema';
commit;
