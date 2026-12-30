-- Pulse Messenger 4.33.0 foundation: E2E/MLS transport, offline sync,
-- resumable encrypted backups, scheduled/expiring messages, stickers, locations,
-- and call-quality telemetry. This migration adds storage contracts; it does NOT
-- enable E2E until a reviewed OpenMLS native bridge is shipped by the clients.

-- ---------------------------------------------------------------------------
-- Device identity and MLS directory. Private keys MUST remain on the device.
-- ---------------------------------------------------------------------------
create table if not exists public.pulse_devices (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  device_id text not null check (char_length(device_id) between 8 and 128),
  device_name text not null default 'Android device' check (char_length(device_name) <= 80),
  identity_key text not null check (char_length(identity_key) between 32 and 4096),
  signing_key text not null check (char_length(signing_key) between 32 and 4096),
  status text not null default 'active' check (status in ('active','revoked')),
  created_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now(),
  revoked_at timestamptz,
  unique(user_id, device_id),
  unique(id, user_id)
);
create index if not exists pulse_devices_user_active_idx on public.pulse_devices(user_id, created_at) where status='active';
alter table public.pulse_devices enable row level security;
drop policy if exists pulse_devices_select_authenticated on public.pulse_devices;
create policy pulse_devices_select_authenticated on public.pulse_devices for select to authenticated using (true);
drop policy if exists pulse_devices_insert_self on public.pulse_devices;
create policy pulse_devices_insert_self on public.pulse_devices for insert to authenticated with check (user_id=auth.uid() and status='active');
drop policy if exists pulse_devices_update_self on public.pulse_devices;
create policy pulse_devices_update_self on public.pulse_devices for update to authenticated using (user_id=auth.uid()) with check (user_id=auth.uid());
grant select, insert, update on public.pulse_devices to authenticated;
revoke all on public.pulse_devices from anon;

create table if not exists public.pulse_mls_key_packages (
  id uuid primary key default gen_random_uuid(),
  device_ref uuid not null references public.pulse_devices(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  cipher_suite text not null check (cipher_suite in ('MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519','MLS_128_DHKEMP256_AES128GCM_SHA256_P256','MLS_128_DHKEMX25519_CHACHA20POLY1305_SHA256_Ed25519')),
  key_package text not null check (char_length(key_package) between 64 and 32768),
  package_hash text not null unique check (char_length(package_hash) between 32 and 128),
  created_at timestamptz not null default now(),
  consumed_at timestamptz,
  consumed_by uuid references public.pulse_devices(id) on delete set null
);
create index if not exists pulse_mls_key_packages_available_idx on public.pulse_mls_key_packages(user_id, created_at) where consumed_at is null;
alter table public.pulse_mls_key_packages enable row level security;
drop policy if exists pulse_mls_key_packages_select on public.pulse_mls_key_packages;
create policy pulse_mls_key_packages_select on public.pulse_mls_key_packages for select to authenticated using (auth.uid() is not null);
drop policy if exists pulse_mls_key_packages_insert_self on public.pulse_mls_key_packages;
create policy pulse_mls_key_packages_insert_self on public.pulse_mls_key_packages for insert to authenticated with check (user_id=auth.uid() and exists(select 1 from public.pulse_devices d where d.id=device_ref and d.user_id=auth.uid() and d.status='active'));
grant select, insert on public.pulse_mls_key_packages to authenticated;
revoke all on public.pulse_mls_key_packages from anon;

create table if not exists public.pulse_e2e_conversations (
  chat_id uuid primary key references public.chats(id) on delete cascade,
  protocol text not null default 'MLS' check (protocol='MLS'),
  protocol_version text not null default 'RFC9420',
  cipher_suite text not null,
  state text not null default 'pending' check (state in ('pending','active','paused','needs_rekey')),
  epoch bigint not null default 0 check (epoch >= 0),
  created_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
alter table public.pulse_e2e_conversations enable row level security;
drop policy if exists pulse_e2e_conversations_member_read on public.pulse_e2e_conversations;
create policy pulse_e2e_conversations_member_read on public.pulse_e2e_conversations for select to authenticated using (public.is_chat_member(chat_id));
drop policy if exists pulse_e2e_conversations_member_insert on public.pulse_e2e_conversations;
create policy pulse_e2e_conversations_member_insert on public.pulse_e2e_conversations for insert to authenticated with check (created_by=auth.uid() and state='pending' and public.is_chat_member(chat_id));
grant select, insert on public.pulse_e2e_conversations to authenticated;
revoke all on public.pulse_e2e_conversations from anon;

create table if not exists public.pulse_mls_events (
  id bigint generated always as identity primary key,
  chat_id uuid not null references public.chats(id) on delete cascade,
  sender_device uuid not null references public.pulse_devices(id) on delete cascade,
  event_type text not null check (event_type in ('proposal','commit','welcome','application')),
  epoch bigint not null check (epoch >= 0),
  protocol_version text not null default 'RFC9420',
  ciphertext text not null check (char_length(ciphertext) between 1 and 262144),
  event_hash text not null check (char_length(event_hash) between 32 and 128),
  created_at timestamptz not null default now(),
  unique(chat_id, sender_device, event_hash)
);
create index if not exists pulse_mls_events_chat_order_idx on public.pulse_mls_events(chat_id, epoch, id);
alter table public.pulse_mls_events enable row level security;
drop policy if exists pulse_mls_events_member_read on public.pulse_mls_events;
create policy pulse_mls_events_member_read on public.pulse_mls_events for select to authenticated using (public.is_chat_member(chat_id));
drop policy if exists pulse_mls_events_device_insert on public.pulse_mls_events;
create policy pulse_mls_events_device_insert on public.pulse_mls_events for insert to authenticated with check (public.is_chat_member(chat_id) and exists(select 1 from public.pulse_devices d where d.id=sender_device and d.user_id=auth.uid() and d.status='active'));
grant select, insert on public.pulse_mls_events to authenticated;
revoke all on public.pulse_mls_events from anon;

-- E2E-mode messages may never fall back to plaintext body. Existing chats remain
-- unchanged until an audited client explicitly activates the MLS conversation.
alter table public.messages add column if not exists ciphertext text;
alter table public.messages add column if not exists crypto_protocol text;
alter table public.messages add column if not exists crypto_epoch bigint;
alter table public.messages add column if not exists expires_at timestamptz;
alter table public.messages add column if not exists scheduled_for timestamptz;
create or replace function public.reject_plaintext_in_e2e_chat()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=new.chat_id and e.state='active') then
    if new.body is not null or new.ciphertext is null or new.crypto_protocol is distinct from 'MLS' or new.crypto_epoch is null then
      raise exception 'E2E chat requires an MLS ciphertext envelope';
    end if;
  end if;
  return new;
end; $$;
drop trigger if exists messages_e2e_plaintext_guard on public.messages;
create trigger messages_e2e_plaintext_guard before insert or update of body,ciphertext,crypto_protocol,crypto_epoch on public.messages for each row execute function public.reject_plaintext_in_e2e_chat();

-- ---------------------------------------------------------------------------
-- Offline-first: encrypted, revisioned cross-device drafts.
-- ---------------------------------------------------------------------------
create table if not exists public.chat_drafts (
  user_id uuid not null references auth.users(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  device_id text not null check (char_length(device_id) between 8 and 128),
  revision bigint not null check (revision > 0),
  encrypted_payload text not null check (char_length(encrypted_payload) between 1 and 65536),
  payload_hash text not null check (char_length(payload_hash) between 32 and 128),
  updated_at timestamptz not null default now(),
  primary key(user_id, chat_id)
);
alter table public.chat_drafts enable row level security;
drop policy if exists chat_drafts_select_self_member on public.chat_drafts;
create policy chat_drafts_select_self_member on public.chat_drafts for select to authenticated using(user_id=auth.uid() and public.is_chat_member(chat_id));
drop policy if exists chat_drafts_insert_self_member on public.chat_drafts;
create policy chat_drafts_insert_self_member on public.chat_drafts for insert to authenticated with check(user_id=auth.uid() and public.is_chat_member(chat_id));
drop policy if exists chat_drafts_update_self_member on public.chat_drafts;
create policy chat_drafts_update_self_member on public.chat_drafts for update to authenticated using(user_id=auth.uid() and public.is_chat_member(chat_id)) with check(user_id=auth.uid() and public.is_chat_member(chat_id));
grant select,insert,update,delete on public.chat_drafts to authenticated;
revoke all on public.chat_drafts from anon;

-- Scheduled messages are encrypted payloads. A trusted Edge Function/worker must
-- claim due rows and deliver only after revalidating membership and permissions.
create table if not exists public.scheduled_messages (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  sender_device uuid references public.pulse_devices(id) on delete set null,
  client_message_id uuid not null,
  encrypted_payload text not null check (char_length(encrypted_payload) between 1 and 262144),
  crypto_protocol text not null default 'MLS',
  scheduled_for timestamptz not null,
  status text not null default 'pending' check (status in ('pending','processing','sent','cancelled','failed','expired')),
  attempts integer not null default 0 check (attempts between 0 and 50),
  last_error text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique(user_id, client_message_id),
  check (scheduled_for > created_at and scheduled_for <= created_at + interval '1 year')
);
create index if not exists scheduled_messages_due_idx on public.scheduled_messages(scheduled_for) where status='pending';
alter table public.scheduled_messages enable row level security;
drop policy if exists scheduled_messages_select_self on public.scheduled_messages;
create policy scheduled_messages_select_self on public.scheduled_messages for select to authenticated using(user_id=auth.uid() and public.is_chat_member(chat_id));
drop policy if exists scheduled_messages_insert_self on public.scheduled_messages;
create policy scheduled_messages_insert_self on public.scheduled_messages for insert to authenticated with check(user_id=auth.uid() and public.is_chat_member(chat_id) and scheduled_for > now() and status='pending');
drop policy if exists scheduled_messages_cancel_self on public.scheduled_messages;
create policy scheduled_messages_cancel_self on public.scheduled_messages for update to authenticated using(user_id=auth.uid() and status='pending') with check(user_id=auth.uid() and status='cancelled');
grant select,insert,update on public.scheduled_messages to authenticated;
revoke all on public.scheduled_messages from anon;

-- Per-chat disappearing-message policy. Existing history is not retroactively expired.
create table if not exists public.chat_retention_settings (
  chat_id uuid primary key references public.chats(id) on delete cascade,
  changed_by uuid not null references auth.users(id),
  ttl_seconds integer not null check (ttl_seconds in (0, 3600, 86400, 604800, 2592000)),
  start_from text not null default 'after_read' check (start_from in ('after_send','after_read')),
  updated_at timestamptz not null default now()
);
alter table public.chat_retention_settings enable row level security;
drop policy if exists chat_retention_settings_member_read on public.chat_retention_settings;
create policy chat_retention_settings_member_read on public.chat_retention_settings for select to authenticated using(public.is_chat_member(chat_id));
drop policy if exists chat_retention_settings_member_write on public.chat_retention_settings;
create policy chat_retention_settings_member_write on public.chat_retention_settings for all to authenticated using(public.is_chat_member(chat_id) and changed_by=auth.uid()) with check(public.is_chat_member(chat_id) and changed_by=auth.uid());
grant select,insert,update,delete on public.chat_retention_settings to authenticated;
revoke all on public.chat_retention_settings from anon;

-- ---------------------------------------------------------------------------
-- Stickers and location messages.
-- ---------------------------------------------------------------------------
create table if not exists public.sticker_packs (
  id uuid primary key default gen_random_uuid(),
  title text not null check(char_length(title) between 1 and 80),
  creator_id uuid references auth.users(id) on delete set null,
  is_public boolean not null default false,
  created_at timestamptz not null default now()
);
create table if not exists public.stickers (
  id uuid primary key default gen_random_uuid(),
  pack_id uuid not null references public.sticker_packs(id) on delete cascade,
  storage_path text not null,
  mime_type text not null check(mime_type in ('image/webp','image/png','image/gif','image/webm')),
  width integer not null check(width between 1 and 2048),
  height integer not null check(height between 1 and 2048),
  emoji text,
  sort_order integer not null default 0,
  unique(pack_id, storage_path)
);
alter table public.sticker_packs enable row level security;
alter table public.stickers enable row level security;
drop policy if exists sticker_packs_read_public_or_creator on public.sticker_packs;
create policy sticker_packs_read_public_or_creator on public.sticker_packs for select to authenticated using(is_public or creator_id=auth.uid());
drop policy if exists sticker_packs_create_self on public.sticker_packs;
create policy sticker_packs_create_self on public.sticker_packs for insert to authenticated with check(creator_id=auth.uid());
drop policy if exists stickers_read_visible_pack on public.stickers;
create policy stickers_read_visible_pack on public.stickers for select to authenticated using(exists(select 1 from public.sticker_packs p where p.id=pack_id and (p.is_public or p.creator_id=auth.uid())));
grant select,insert on public.sticker_packs to authenticated;
grant select on public.stickers to authenticated;
revoke all on public.sticker_packs, public.stickers from anon;

create table if not exists public.message_locations (
  message_id uuid primary key references public.messages(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  sender_id uuid not null references auth.users(id) on delete cascade,
  latitude double precision not null check(latitude between -90 and 90),
  longitude double precision not null check(longitude between -180 and 180),
  accuracy_m double precision check(accuracy_m is null or accuracy_m between 0 and 100000),
  label text check(label is null or char_length(label)<=160),
  created_at timestamptz not null default now()
);
alter table public.message_locations enable row level security;
drop policy if exists message_locations_member_read on public.message_locations;
create policy message_locations_member_read on public.message_locations for select to authenticated using(public.is_chat_member(chat_id));
drop policy if exists message_locations_sender_insert on public.message_locations;
create policy message_locations_sender_insert on public.message_locations for insert to authenticated with check(sender_id=auth.uid() and public.is_chat_member(chat_id) and exists(select 1 from public.messages m where m.id=message_locations.message_id and m.chat_id=message_locations.chat_id and m.sender_id=auth.uid()));
grant select,insert on public.message_locations to authenticated;
revoke all on public.message_locations from anon;
create or replace function public.reject_plaintext_location_in_e2e_chat()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=new.chat_id and e.state='active') then
    raise exception 'E2E location must be carried inside the encrypted MLS message';
  end if;
  return new;
end; $$;
drop trigger if exists message_locations_e2e_guard on public.message_locations;
create trigger message_locations_e2e_guard before insert or update on public.message_locations for each row execute function public.reject_plaintext_location_in_e2e_chat();

-- ---------------------------------------------------------------------------
-- Full encrypted backup: manifest + resumable encrypted media objects.
-- Storage objects must be uploaded as ciphertext; never store raw media here.
-- ---------------------------------------------------------------------------
create table if not exists public.backup_manifests (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  schema_version integer not null default 2,
  encrypted_metadata text not null,
  kdf text not null check(kdf in ('Argon2id','PBKDF2-SHA256')),
  salt text not null,
  created_at timestamptz not null default now(),
  completed_at timestamptz,
  status text not null default 'uploading' check(status in ('uploading','complete','failed','deleted')),
  total_bytes bigint not null default 0 check(total_bytes>=0),
  item_count integer not null default 0 check(item_count>=0),
  integrity_root text
);
create index if not exists backup_manifests_owner_idx on public.backup_manifests(owner_id,created_at desc);
create table if not exists public.backup_media_objects (
  id uuid primary key default gen_random_uuid(),
  backup_id uuid not null references public.backup_manifests(id) on delete cascade,
  owner_id uuid not null references auth.users(id) on delete cascade,
  source_object_id text not null,
  encrypted_storage_path text not null,
  encrypted_sha256 text not null check(char_length(encrypted_sha256)=64),
  encrypted_size_bytes bigint not null check(encrypted_size_bytes>0),
  chunk_index integer not null default 0 check(chunk_index>=0),
  chunk_count integer not null default 1 check(chunk_count>0),
  unique(backup_id,source_object_id,chunk_index)
);
alter table public.backup_manifests enable row level security;
alter table public.backup_media_objects enable row level security;
drop policy if exists backup_manifests_owner_all on public.backup_manifests;
create policy backup_manifests_owner_all on public.backup_manifests for all to authenticated using(owner_id=auth.uid()) with check(owner_id=auth.uid());
drop policy if exists backup_media_owner_all on public.backup_media_objects;
create policy backup_media_owner_all on public.backup_media_objects for all to authenticated using(owner_id=auth.uid() and exists(select 1 from public.backup_manifests b where b.id=backup_id and b.owner_id=auth.uid())) with check(owner_id=auth.uid() and exists(select 1 from public.backup_manifests b where b.id=backup_id and b.owner_id=auth.uid()));
grant select,insert,update,delete on public.backup_manifests,public.backup_media_objects to authenticated;
revoke all on public.backup_manifests,public.backup_media_objects from anon;

-- ---------------------------------------------------------------------------
-- Call quality telemetry: bounded aggregate samples, no audio/video content.
-- ---------------------------------------------------------------------------
create table if not exists public.call_quality_samples (
  id bigint generated always as identity primary key,
  call_id uuid not null references public.call_sessions(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  sample_at timestamptz not null default now(),
  transport text not null check(transport in ('p2p','turn','livekit')),
  connection_state text not null check(connection_state in ('new','connecting','connected','disconnected','failed','closed')),
  rtt_ms integer check(rtt_ms is null or rtt_ms between 0 and 60000),
  jitter_ms integer check(jitter_ms is null or jitter_ms between 0 and 10000),
  packet_loss_pct numeric(5,2) check(packet_loss_pct is null or packet_loss_pct between 0 and 100),
  bitrate_kbps integer check(bitrate_kbps is null or bitrate_kbps between 0 and 100000),
  video_fps numeric(5,2) check(video_fps is null or video_fps between 0 and 240),
  network_type text check(network_type is null or network_type in ('wifi','cellular','ethernet','other','unknown'))
);
create index if not exists call_quality_samples_call_time_idx on public.call_quality_samples(call_id,sample_at desc);
alter table public.call_quality_samples enable row level security;
drop policy if exists call_quality_samples_participant_insert on public.call_quality_samples;
create policy call_quality_samples_participant_insert on public.call_quality_samples for insert to authenticated with check(user_id=auth.uid() and exists(select 1 from public.call_sessions c where c.id=call_id and auth.uid() in (c.caller_id,c.callee_id)));
drop policy if exists call_quality_samples_participant_read on public.call_quality_samples;
create policy call_quality_samples_participant_read on public.call_quality_samples for select to authenticated using(exists(select 1 from public.call_sessions c where c.id=call_id and auth.uid() in (c.caller_id,c.callee_id)));
grant select,insert on public.call_quality_samples to authenticated;
revoke all on public.call_quality_samples from anon;

-- Retention cleanup must be scheduled by the operator (pg_cron or Edge Function).
create or replace function public.purge_expired_messages(p_limit integer default 1000)
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
  with doomed as (
    select id from public.messages where expires_at is not null and expires_at <= now()
    order by expires_at limit greatest(1,least(p_limit,10000)) for update skip locked
  ), deleted as (
    delete from public.messages m using doomed d where m.id=d.id returning 1
  ) select count(*) into affected from deleted;
  return affected;
end; $$;
revoke all on function public.purge_expired_messages(integer) from public,anon,authenticated;
grant execute on function public.purge_expired_messages(integer) to service_role;

comment on table public.pulse_devices is 'Public device identity directory only; private identity/session keys never leave client devices.';
comment on table public.pulse_mls_events is 'Opaque MLS protocol events; must be generated and authenticated by a reviewed OpenMLS client bridge.';
comment on table public.chat_drafts is 'Cross-device drafts are encrypted client-side; revision is used for compare-and-set conflict handling.';
comment on table public.backup_media_objects is 'Chunked encrypted media backup index; Storage paths refer only to ciphertext objects.';

-- Revision compare-and-set prevents a delayed device sync from overwriting a newer draft.
create or replace function public.upsert_chat_draft(
  p_chat_id uuid, p_device_id text, p_revision bigint,
  p_encrypted_payload text, p_payload_hash text
) returns text language plpgsql security definer set search_path=public,pg_temp as $$
declare current_revision bigint; current_hash text;
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;
  if p_revision <= 0 or length(p_encrypted_payload) not between 1 and 65536 or length(p_payload_hash) not between 32 and 128 then
    raise exception 'invalid_draft';
  end if;
  select revision,payload_hash into current_revision,current_hash from public.chat_drafts
    where user_id=auth.uid() and chat_id=p_chat_id for update;
  if not found then
    insert into public.chat_drafts(user_id,chat_id,device_id,revision,encrypted_payload,payload_hash)
    values(auth.uid(),p_chat_id,p_device_id,p_revision,p_encrypted_payload,p_payload_hash);
    return 'applied';
  end if;
  if p_revision < current_revision then return 'stale'; end if;
  if p_revision = current_revision then
    if p_payload_hash = current_hash then return 'unchanged'; end if;
    return 'conflict';
  end if;
  update public.chat_drafts set device_id=p_device_id,revision=p_revision,
    encrypted_payload=p_encrypted_payload,payload_hash=p_payload_hash,updated_at=now()
    where user_id=auth.uid() and chat_id=p_chat_id;
  return 'applied';
end; $$;
revoke all on function public.upsert_chat_draft(uuid,text,bigint,text,text) from public,anon;
grant execute on function public.upsert_chat_draft(uuid,text,bigint,text,text) to authenticated;

-- Apply after-send TTL to new messages. After-read TTL starts at the first
-- recipient read; expired rows are physically removed by the service-role purge job.
create or replace function public.apply_message_retention_before_insert()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare policy_row public.chat_retention_settings%rowtype;
begin
  select * into policy_row from public.chat_retention_settings where chat_id=new.chat_id;
  if found and policy_row.ttl_seconds > 0 and policy_row.start_from='after_send' then
    new.expires_at := now() + make_interval(secs => policy_row.ttl_seconds);
  end if;
  return new;
end; $$;
drop trigger if exists messages_apply_retention on public.messages;
create trigger messages_apply_retention before insert on public.messages for each row execute function public.apply_message_retention_before_insert();

create or replace function public.start_message_retention_after_read()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare ttl integer; start_mode text;
begin
  if old.read_at is null and new.read_at is not null then
    select ttl_seconds,start_from into ttl,start_mode from public.chat_retention_settings where chat_id=new.chat_id;
    if coalesce(ttl,0) > 0 and start_mode='after_read' then
      update public.messages set expires_at=coalesce(expires_at,now()+make_interval(secs => ttl)) where id=new.message_id;
    end if;
  end if;
  return new;
end; $$;
drop trigger if exists message_receipts_start_retention on public.message_receipts;
create trigger message_receipts_start_retention after update of read_at on public.message_receipts for each row execute function public.start_message_retention_after_read();

-- Until the Android client encrypts media before upload, block all new plaintext
-- Storage objects in E2E-enabled chats (including uploads from older app versions).
drop policy if exists pulse_media_upload_members on storage.objects;
create policy pulse_media_upload_members on storage.objects
for insert to authenticated with check (
  bucket_id = 'pulse-media'
  and public.is_chat_member((storage.foldername(name))[1]::uuid)
  and not exists (
    select 1 from public.pulse_e2e_conversations e
    where e.chat_id = (storage.foldername(name))[1]::uuid and e.state='active'
  )
);

-- A draft can be cleared by its owner without exposing another member's draft.
drop policy if exists chat_drafts_delete_self_member on public.chat_drafts;
create policy chat_drafts_delete_self_member on public.chat_drafts
for delete to authenticated using(user_id=auth.uid() and public.is_chat_member(chat_id));

-- Device public keys may be rotated only by inserting a new device identity;
-- updates are limited to presentation/heartbeat/revocation fields.
revoke update on public.pulse_devices from authenticated;
grant update(device_name,last_seen_at,status,revoked_at) on public.pulse_devices to authenticated;
create or replace function public.guard_pulse_device_identity_update()
returns trigger language plpgsql set search_path=public,pg_temp as $$
begin
  if new.user_id is distinct from old.user_id
     or new.device_id is distinct from old.device_id
     or new.identity_key is distinct from old.identity_key
     or new.signing_key is distinct from old.signing_key
     or (old.status='revoked' and new.status<>'revoked') then
    raise exception 'device identity is immutable; register a new device';
  end if;
  if new.status='revoked' and new.revoked_at is null then new.revoked_at := now(); end if;
  return new;
end; $$;
drop trigger if exists pulse_devices_identity_guard on public.pulse_devices;
create trigger pulse_devices_identity_guard before update on public.pulse_devices for each row execute function public.guard_pulse_device_identity_update();

-- Extend message kinds without weakening the body/ciphertext guard.
alter table public.messages drop constraint if exists messages_message_type_check;
alter table public.messages add constraint messages_message_type_check
  check(message_type in ('text','image','video','audio','file','voice','system','album','sticker','location'));
alter table public.messages drop constraint if exists messages_body_or_system;
alter table public.messages add constraint messages_body_or_system
  check(body is not null or message_type in ('image','video','audio','file','voice','system','album','sticker','location'));

-- Private backup objects and sticker assets use isolated buckets, not pulse-media.
insert into storage.buckets(id,name,public,file_size_limit)
values ('pulse-backups','pulse-backups',false,52428800)
on conflict(id) do update set public=false,file_size_limit=52428800;
drop policy if exists pulse_backup_objects_owner_all on storage.objects;
create policy pulse_backup_objects_owner_all on storage.objects for all to authenticated
using(bucket_id='pulse-backups' and (storage.foldername(name))[1]=auth.uid()::text)
with check(bucket_id='pulse-backups' and (storage.foldername(name))[1]=auth.uid()::text);

insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values ('pulse-stickers','pulse-stickers',false,5242880,array['image/webp','image/png','image/gif','image/webm'])
on conflict(id) do update set public=false,file_size_limit=5242880,allowed_mime_types=excluded.allowed_mime_types;
drop policy if exists pulse_stickers_read_visible_pack on storage.objects;
create policy pulse_stickers_read_visible_pack on storage.objects for select to authenticated
using(bucket_id='pulse-stickers' and exists(
  select 1 from public.sticker_packs p
  where p.id=(storage.foldername(name))[1]::uuid and (p.is_public or p.creator_id=auth.uid())
));
drop policy if exists pulse_stickers_upload_creator on storage.objects;
create policy pulse_stickers_upload_creator on storage.objects for insert to authenticated
with check(bucket_id='pulse-stickers' and exists(
  select 1 from public.sticker_packs p
  where p.id=(storage.foldername(name))[1]::uuid and p.creator_id=auth.uid()
));
drop policy if exists pulse_stickers_delete_creator on storage.objects;
create policy pulse_stickers_delete_creator on storage.objects for delete to authenticated
using(bucket_id='pulse-stickers' and owner_id=auth.uid()::text and exists(
  select 1 from public.sticker_packs p
  where p.id=(storage.foldername(name))[1]::uuid and p.creator_id=auth.uid()
));
-- Legacy pulse-media objects are plaintext. Once a conversation is E2E-active,
-- do not serve those old objects through the legacy media bucket.
drop policy if exists pulse_media_read_members on storage.objects;
create policy pulse_media_read_members on storage.objects
for select to authenticated using (
  bucket_id = 'pulse-media'
  and public.is_chat_member((storage.foldername(name))[1]::uuid)
  and not exists (
    select 1 from public.pulse_e2e_conversations e
    where e.chat_id = (storage.foldername(name))[1]::uuid and e.state='active'
  )
);

-- Keep an explicit Storage cleanup queue because deleting a message row does not
-- delete its binary objects from Supabase Storage.
create table if not exists public.expired_media_cleanup (
  id bigint generated always as identity primary key,
  storage_path text not null,
  bucket_id text not null default 'pulse-media',
  queued_at timestamptz not null default now(),
  attempts integer not null default 0 check(attempts between 0 and 100),
  last_error text,
  unique(bucket_id,storage_path)
);
alter table public.expired_media_cleanup enable row level security;
revoke all on public.expired_media_cleanup from public,anon,authenticated;
grant select,update,delete on public.expired_media_cleanup to service_role;
create or replace function public.enqueue_expired_message_media()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if old.expires_at is not null and old.expires_at <= now() then
    insert into public.expired_media_cleanup(storage_path,bucket_id)
    select a.storage_path,'pulse-media' from public.message_attachments a where a.message_id=old.id
    on conflict(bucket_id,storage_path) do nothing;
  end if;
  return old;
end; $$;
drop trigger if exists messages_enqueue_expired_media on public.messages;
create trigger messages_enqueue_expired_media before delete on public.messages for each row execute function public.enqueue_expired_message_media();

-- Trusted scheduler claims due ciphertext rows atomically. Delivery remains an
-- Edge Function responsibility: it must re-check membership/permissions and
-- create the final message idempotently before marking the schedule as sent.
alter table public.scheduled_messages add column if not exists crypto_epoch bigint;
create or replace function public.claim_due_scheduled_messages(p_limit integer default 50)
returns setof public.scheduled_messages language plpgsql security definer set search_path=public,pg_temp as $$
begin
  return query
  with due as (
    select id from public.scheduled_messages
    where status='pending' and scheduled_for <= now()
    order by scheduled_for
    limit greatest(1,least(p_limit,200))
    for update skip locked
  )
  update public.scheduled_messages s
     set status='processing', attempts=attempts+1, updated_at=now()
    from due where s.id=due.id
  returning s.*;
end; $$;
revoke all on function public.claim_due_scheduled_messages(integer) from public,anon,authenticated;
grant execute on function public.claim_due_scheduled_messages(integer) to service_role;
alter table public.expired_media_cleanup add column if not exists claimed_at timestamptz;
create or replace function public.claim_expired_media_cleanup(p_limit integer default 100)
returns setof public.expired_media_cleanup language plpgsql security definer set search_path=public,pg_temp as $$
begin
  return query
  with due as (
    select id from public.expired_media_cleanup
    where claimed_at is null or claimed_at < now() - interval '10 minutes'
    order by queued_at
    limit greatest(1,least(p_limit,500))
    for update skip locked
  )
  update public.expired_media_cleanup q
     set claimed_at=now(), attempts=attempts+1
    from due where q.id=due.id
  returning q.*;
end; $$;
revoke all on function public.claim_expired_media_cleanup(integer) from public,anon,authenticated;
grant execute on function public.claim_expired_media_cleanup(integer) to service_role;
