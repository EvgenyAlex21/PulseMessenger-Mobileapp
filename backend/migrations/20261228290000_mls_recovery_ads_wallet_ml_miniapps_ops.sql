-- Pulse Messenger 1.0.0
-- MLS release/recovery gates, advertising, double-entry wallet ledger,
-- recommendation model operations, Mini App review lifecycle, and platform operations.
--
-- SAFETY BOUNDARIES:
--  * This migration does NOT activate MLS. A reviewed native OpenMLS client is still required.
--  * Wallet transfers/escrow are disabled until legal + PSP acceptance flags are enabled by service_role.
--  * Ad spending is server-recorded only; campaign approval and billing integration remain deployment-gated.
--  * ML candidate scores are produced by an external model service; no trained model is shipped here.
--  * SQL metadata and review queues do not create an Android OS-process sandbox for WebView.

begin;
create extension if not exists pgcrypto;

-- =============================================================================
-- 4.1 / 4.3: strict MLS release gate v2 and encrypted identity recovery envelopes.
-- =============================================================================
create table if not exists public.pulse_mls_release_attestations_v2 (
  id uuid primary key default gen_random_uuid(),
  release_tag text not null check(char_length(release_tag) between 1 and 80),
  native_library_sha256 text not null check(native_library_sha256 ~ '^[0-9a-f]{64}$'),
  protocol_test_vectors_sha256 text not null check(protocol_test_vectors_sha256 ~ '^[0-9a-f]{64}$'),
  independent_audit_report_sha256 text not null check(independent_audit_report_sha256 ~ '^[0-9a-f]{64}$'),
  openmls_version text not null check(char_length(openmls_version) between 1 and 32),
  ffi_abi_version integer not null check(ffi_abi_version > 0),
  storage_format_version integer not null check(storage_format_version > 0),
  native_unit_tests_passed boolean not null default false,
  rfc9420_interop_tests_passed boolean not null default false,
  jni_runtime_tests_passed boolean not null default false,
  android_runtime_tests_passed boolean not null default false,
  durable_storage_restart_tests_passed boolean not null default false,
  storage_tamper_tests_passed boolean not null default false,
  crash_atomicity_tests_passed boolean not null default false,
  replay_and_epoch_tests_passed boolean not null default false,
  member_add_remove_rekey_tests_passed boolean not null default false,
  revoked_device_exclusion_tests_passed boolean not null default false,
  identity_recovery_export_import_tests_passed boolean not null default false,
  encrypted_media_pipeline_tests_passed boolean not null default false,
  push_preview_redaction_tests_passed boolean not null default false,
  forward_secrecy_erasure_tests_passed boolean not null default false,
  independent_audit_passed boolean not null default false,
  approved boolean not null default false,
  reviewed_by text,
  reviewed_at timestamptz,
  created_at timestamptz not null default now(),
  unique(release_tag,native_library_sha256),
  check(not approved or (
    native_unit_tests_passed and rfc9420_interop_tests_passed and jni_runtime_tests_passed
    and android_runtime_tests_passed and durable_storage_restart_tests_passed
    and storage_tamper_tests_passed and crash_atomicity_tests_passed
    and replay_and_epoch_tests_passed and member_add_remove_rekey_tests_passed
    and revoked_device_exclusion_tests_passed and identity_recovery_export_import_tests_passed
    and encrypted_media_pipeline_tests_passed and push_preview_redaction_tests_passed
    and forward_secrecy_erasure_tests_passed and independent_audit_passed
    and reviewed_by is not null and reviewed_at is not null
  ))
);
alter table public.pulse_mls_release_attestations_v2 enable row level security;
revoke all on public.pulse_mls_release_attestations_v2 from public,anon,authenticated;
grant all on public.pulse_mls_release_attestations_v2 to service_role;

create or replace function public.guard_pulse_mls_v2_attestation_immutable()
returns trigger language plpgsql set search_path=public,pg_temp as $$
begin
  if tg_op='DELETE' then
    if old.approved then raise exception 'approved_mls_attestation_is_immutable'; end if;
    return old;
  end if;
  if old.approved then raise exception 'approved_mls_attestation_is_immutable'; end if;
  return new;
end; $$;
drop trigger if exists pulse_mls_v2_attestation_immutable on public.pulse_mls_release_attestations_v2;
create trigger pulse_mls_v2_attestation_immutable before update or delete
  on public.pulse_mls_release_attestations_v2 for each row
  execute function public.guard_pulse_mls_v2_attestation_immutable();

alter table public.pulse_e2e_conversations
  add column if not exists activation_attestation_v2_id uuid
  references public.pulse_mls_release_attestations_v2(id) on delete restrict,
  add column if not exists required_device_generation bigint not null default 1 check(required_device_generation>0),
  add column if not exists last_rekey_at timestamptz;

create or replace function public.guard_pulse_mls_activation_v2()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE old_att public.pulse_mls_release_attestations%rowtype;
new_att public.pulse_mls_release_attestations_v2%rowtype;
begin
  if new.state='active' then
    if new.activation_attestation_id is null or new.activation_attestation_v2_id is null then
      raise exception 'MLS activation blocked: missing v1/v2 release attestations';
    end if;
    select * into old_att from public.pulse_mls_release_attestations
      where id=new.activation_attestation_id and approved=true;
    select * into new_att from public.pulse_mls_release_attestations_v2
      where id=new.activation_attestation_v2_id and approved=true;
    if old_att.id is null or new_att.id is null
      or old_att.cipher_suite is distinct from new.cipher_suite then
      raise exception 'MLS activation blocked: release attestation missing or incompatible';
    end if;
    if new_att.reviewed_at is null or new_att.independent_audit_passed is not true
      or new_att.rfc9420_interop_tests_passed is not true
      or new_att.durable_storage_restart_tests_passed is not true
      or new_att.encrypted_media_pipeline_tests_passed is not true
      or new_att.revoked_device_exclusion_tests_passed is not true then
      raise exception 'MLS activation blocked: required production gates are incomplete';
    end if;
  end if;
  return new;
end; $$;
drop trigger if exists pulse_mls_activation_guard on public.pulse_e2e_conversations;
create trigger pulse_mls_activation_guard before insert or update of state,activation_attestation_id,activation_attestation_v2_id,cipher_suite
  on public.pulse_e2e_conversations for each row execute function public.guard_pulse_mls_activation_v2();

create table if not exists public.pulse_mls_recovery_envelopes (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  generation bigint not null check(generation>0),
  source_device_proof_id uuid not null references public.pulse_device_proofs(id) on delete restrict,
  format_version integer not null check(format_version=1),
  kdf text not null check(kdf='PBKDF2-HMAC-SHA256-600000'),
  kdf_salt_b64url text not null check(kdf_salt_b64url ~ '^[A-Za-z0-9_-]{20,128}$'),
  aead_nonce_b64url text not null check(aead_nonce_b64url ~ '^[A-Za-z0-9_-]{16,64}$'),
  encrypted_bundle_b64url text not null check(char_length(encrypted_bundle_b64url) between 64 and 5000000),
  bundle_sha256 text not null check(bundle_sha256 ~ '^[0-9a-f]{64}$'),
  ciphertext_sha256 text not null check(ciphertext_sha256 ~ '^[0-9a-f]{64}$'),
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  revoked_at timestamptz,
  unique(user_id,generation),
  check(expires_at>created_at and expires_at<=created_at+interval '90 days')
);
create index if not exists pulse_mls_recovery_user_idx
  on public.pulse_mls_recovery_envelopes(user_id,generation desc)
  where revoked_at is null;
alter table public.pulse_mls_recovery_envelopes enable row level security;
create policy pulse_mls_recovery_select_own on public.pulse_mls_recovery_envelopes
  for select to authenticated using(user_id=auth.uid() and revoked_at is null and expires_at>now());
revoke insert,update,delete on public.pulse_mls_recovery_envelopes from public,anon,authenticated;
grant select on public.pulse_mls_recovery_envelopes to authenticated;
grant all on public.pulse_mls_recovery_envelopes to service_role;

create or replace function public.pulse_store_mls_recovery_envelope(
  p_source_device_proof_id uuid,p_generation bigint,p_kdf text,p_salt_b64url text,
  p_nonce_b64url text,p_encrypted_bundle_b64url text,p_bundle_sha256 text,p_ciphertext_sha256 text
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE result_id uuid;
begin
  if auth.uid() is null or coalesce(auth.jwt()->>'aal','aal1')<>'aal2' then
    raise exception 'aal2_required_for_mls_recovery' using errcode='42501';
  end if;
  if p_kdf<>'PBKDF2-HMAC-SHA256-600000' or p_generation<1
    or p_salt_b64url !~ '^[A-Za-z0-9_-]{20,128}$'
    or p_nonce_b64url !~ '^[A-Za-z0-9_-]{16,64}$'
    or char_length(p_encrypted_bundle_b64url) not between 64 and 5000000
    or p_bundle_sha256 !~ '^[0-9a-f]{64}$' or p_ciphertext_sha256 !~ '^[0-9a-f]{64}$' then
    raise exception 'invalid_mls_recovery_envelope';
  end if;
  if not exists(select 1 from public.pulse_device_proofs d
    where d.id=p_source_device_proof_id and d.user_id=auth.uid() and d.status='active') then
    raise exception 'active_source_device_required' using errcode='42501';
  end if;
  insert into public.pulse_mls_recovery_envelopes(
    user_id,generation,source_device_proof_id,format_version,kdf,kdf_salt_b64url,aead_nonce_b64url,
    encrypted_bundle_b64url,bundle_sha256,ciphertext_sha256,expires_at
  ) values(auth.uid(),p_generation,p_source_device_proof_id,1,p_kdf,p_salt_b64url,p_nonce_b64url,
    p_encrypted_bundle_b64url,p_bundle_sha256,p_ciphertext_sha256,now()+interval '30 days')
  returning id into result_id;
  return result_id;
end; $$;
revoke all on function public.pulse_store_mls_recovery_envelope(uuid,bigint,text,text,text,text,text,text) from public,anon;
grant execute on function public.pulse_store_mls_recovery_envelope(uuid,bigint,text,text,text,text,text,text) to authenticated;

create or replace function public.pulse_revoke_mls_recovery_envelope(p_envelope_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE affected integer;
begin
  if auth.uid() is null or coalesce(auth.jwt()->>'aal','aal1')<>'aal2' then raise exception 'aal2_required' using errcode='42501'; end if;
  update public.pulse_mls_recovery_envelopes set revoked_at=now()
   where id=p_envelope_id and user_id=auth.uid() and revoked_at is null;
  get diagnostics affected=row_count;
  return affected=1;
end; $$;
revoke all on function public.pulse_revoke_mls_recovery_envelope(uuid) from public,anon;
grant execute on function public.pulse_revoke_mls_recovery_envelope(uuid) to authenticated;

create table if not exists public.pulse_mls_device_rekey_queue (
  id bigint generated always as identity primary key,
  chat_id uuid not null references public.chats(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  revoked_device_proof_id uuid not null references public.pulse_device_proofs(id) on delete restrict,
  previous_generation bigint not null check(previous_generation>0),
  target_generation bigint not null check(target_generation>previous_generation),
  status text not null default 'pending' check(status in ('pending','processing','completed','failed')),
  attempts integer not null default 0 check(attempts between 0 and 50),
  created_at timestamptz not null default now(),
  completed_at timestamptz,
  unique(chat_id,revoked_device_proof_id,target_generation)
);
alter table public.pulse_mls_device_rekey_queue enable row level security;
revoke all on public.pulse_mls_device_rekey_queue from public,anon,authenticated;
grant all on public.pulse_mls_device_rekey_queue to service_role;

create or replace function public.pulse_handle_mls_device_revocation()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE device_row public.pulse_devices%rowtype;
convo record;
begin
  if old.status='active' and new.status='revoked' then
    update public.pulse_devices set status='revoked',revoked_at=coalesce(revoked_at,now())
      where user_id=new.user_id and device_id=new.device_id and status='active';
    update public.pulse_mls_key_packages set consumed_at=coalesce(consumed_at,now())
      where user_id=new.user_id and device_ref in (
        select d.id from public.pulse_devices d where d.user_id=new.user_id and d.device_id=new.device_id
      ) and consumed_at is null;
    for convo in
      select e.chat_id,e.required_device_generation
      from public.pulse_e2e_conversations e
      join public.chat_members cm on cm.chat_id=e.chat_id and cm.user_id=new.user_id
      where e.state in ('active','pending','needs_rekey')
    loop
      update public.pulse_e2e_conversations set state='needs_rekey',
        required_device_generation=required_device_generation+1,updated_at=now()
        where chat_id=convo.chat_id;
      insert into public.pulse_mls_device_rekey_queue(chat_id,user_id,revoked_device_proof_id,previous_generation,target_generation)
        values(convo.chat_id,new.user_id,new.id,convo.required_device_generation,convo.required_device_generation+1)
        on conflict(chat_id,revoked_device_proof_id,target_generation) do nothing;
    end loop;
  end if;
  return new;
end; $$;
drop trigger if exists pulse_mls_device_revocation_rekey on public.pulse_device_proofs;
create trigger pulse_mls_device_revocation_rekey after update of status on public.pulse_device_proofs
  for each row execute function public.pulse_handle_mls_device_revocation();
revoke all on function public.pulse_handle_mls_device_revocation() from public,anon,authenticated;

-- Ciphertext-only media manifest. The actual Storage bucket/pipeline is deployment work;
-- this table deliberately contains no media key and grants no authenticated write path.
create table if not exists public.pulse_mls_media_objects (
  id uuid primary key default gen_random_uuid(),
  chat_id uuid not null references public.chats(id) on delete cascade,
  message_id uuid not null references public.messages(id) on delete cascade,
  sender_device uuid not null references public.pulse_devices(id) on delete restrict,
  crypto_epoch bigint not null check(crypto_epoch>=0),
  storage_path text not null check(storage_path !~ '(^/|\.\.|\\)' and char_length(storage_path)<=512),
  ciphertext_sha256 text not null check(ciphertext_sha256 ~ '^[0-9a-f]{64}$'),
  ciphertext_size bigint not null check(ciphertext_size between 1 and 104857600),
  media_kind text not null check(media_kind in ('image','video','audio','document','thumbnail')),
  created_at timestamptz not null default now(),
  unique(chat_id,storage_path),
  unique(message_id,media_kind,storage_path)
);
alter table public.pulse_mls_media_objects enable row level security;
revoke all on public.pulse_mls_media_objects from public,anon,authenticated;
grant all on public.pulse_mls_media_objects to service_role;

-- =============================================================================
-- 4.6: advertising account and campaign lifecycle, moderation, budget pacing, anti-fraud.
-- =============================================================================
create table if not exists public.pulse_ad_accounts (
  id uuid primary key default gen_random_uuid(),
  business_id uuid not null unique references public.business_profiles(id) on delete cascade,
  billing_provider text not null default 'stripe' check(billing_provider in ('stripe')),
  billing_currency text not null check(billing_currency ~ '^[A-Z]{3}$'),
  status text not null default 'pending_billing' check(status in ('pending_billing','active','restricted','closed')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create table if not exists public.pulse_ad_campaigns (
  id uuid primary key default gen_random_uuid(),
  ad_account_id uuid not null references public.pulse_ad_accounts(id) on delete cascade,
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  name text not null check(char_length(btrim(name)) between 2 and 100),
  objective text not null check(objective in ('reach','traffic','engagement','conversions')),
  placements text[] not null default array['feed']::text[] check(placements <@ array['feed','clips','channels','communities']::text[]),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  budget_minor bigint not null check(budget_minor between 100 and 100000000000),
  daily_budget_minor bigint check(daily_budget_minor is null or daily_budget_minor between 100 and 100000000000),
  cpm_minor bigint not null default 0 check(cpm_minor between 0 and 10000000),
  cpc_minor bigint not null default 0 check(cpc_minor between 0 and 10000000),
  spent_minor bigint not null default 0 check(spent_minor>=0 and spent_minor<=budget_minor),
  status text not null default 'draft' check(status in ('draft','pending_review','rejected','approved','active','paused','completed','restricted')),
  starts_at timestamptz,
  ends_at timestamptz,
  created_by uuid not null references auth.users(id),
  reviewed_by uuid references auth.users(id),
  reviewed_at timestamptz,
  review_note text not null default '' check(char_length(review_note)<=1000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  check(ends_at is null or starts_at is null or ends_at>starts_at),
  check((objective='reach' and cpm_minor>0) or (objective<>'reach' and (cpc_minor>0 or cpm_minor>0)))
);
create index if not exists pulse_ad_campaigns_delivery_idx on public.pulse_ad_campaigns(status,starts_at,ends_at) where status='active';
create table if not exists public.pulse_ad_creatives (
  id uuid primary key default gen_random_uuid(),
  campaign_id uuid not null references public.pulse_ad_campaigns(id) on delete cascade,
  format text not null check(format in ('text','image','video')),
  headline text not null check(char_length(btrim(headline)) between 2 and 90),
  body text not null default '' check(char_length(body)<=500),
  media_path text check(media_path is null or (media_path !~ '(^/|\.\.|\\)' and char_length(media_path)<=512)),
  destination_url text not null check(destination_url ~ '^https://[^[:space:]]+$'),
  creative_sha256 text not null check(creative_sha256 ~ '^[0-9a-f]{64}$'),
  status text not null default 'draft' check(status in ('draft','pending_review','approved','rejected','disabled')),
  created_at timestamptz not null default now(),
  check((format='text' and media_path is null) or (format in ('image','video') and media_path is not null))
);
create table if not exists public.pulse_ad_targeting (
  campaign_id uuid primary key references public.pulse_ad_campaigns(id) on delete cascade,
  rules jsonb not null default '{}'::jsonb check(jsonb_typeof(rules)='object'),
  updated_at timestamptz not null default now()
);
create table if not exists public.pulse_ad_delivery_events (
  id bigint generated always as identity primary key,
  campaign_id uuid not null references public.pulse_ad_campaigns(id) on delete cascade,
  creative_id uuid not null references public.pulse_ad_creatives(id) on delete cascade,
  event_type text not null check(event_type in ('impression','click','conversion')),
  viewer_id uuid references auth.users(id) on delete set null,
  device_hash text check(device_hash is null or device_hash ~ '^[0-9a-f]{64}$'),
  idempotency_key uuid not null,
  charged_minor bigint not null default 0 check(charged_minor>=0),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  fraud_score numeric(5,2) not null default 0 check(fraud_score between 0 and 100),
  event_status text not null check(event_status in ('accepted','deduplicated','filtered','budget_exhausted')),
  occurred_at timestamptz not null default now(),
  unique(campaign_id,idempotency_key)
);
create index if not exists pulse_ad_events_campaign_day_idx on public.pulse_ad_delivery_events(campaign_id,occurred_at desc);
create table if not exists public.pulse_ad_review_events (
  id bigint generated always as identity primary key,
  campaign_id uuid not null references public.pulse_ad_campaigns(id) on delete cascade,
  creative_id uuid references public.pulse_ad_creatives(id) on delete cascade,
  reviewer_id uuid references auth.users(id) on delete set null,
  verdict text not null check(verdict in ('approved','rejected','restricted')),
  reason_code text not null check(reason_code in ('approved','misleading','prohibited_targeting','copyright','unsafe_content','policy_other')),
  notes text not null default '' check(char_length(notes)<=2000),
  created_at timestamptz not null default now()
);

create or replace function public.pulse_json_contains_sensitive_targeting(p_value jsonb)
returns boolean language plpgsql immutable set search_path=public,pg_temp as $$
DECLARE item record;
key_value text;
begin
  if jsonb_typeof(p_value)='object' then
    for item in select key,value from jsonb_each(p_value) loop
      key_value:=lower(item.key);
      if key_value=any(array['race','ethnicity','religion','religious_belief','health','medical_condition','disability','sexual_orientation','political_opinion','union_membership','biometric','precise_location','financial_distress','immigration_status']) then return true; end if;
      if public.pulse_json_contains_sensitive_targeting(item.value) then return true; end if;
    end loop;
  elsif jsonb_typeof(p_value)='array' then
    for item in select value as value from jsonb_array_elements(p_value) loop
      if public.pulse_json_contains_sensitive_targeting(item.value) then return true; end if;
    end loop;
  end if;
  return false;
end; $$;

alter table public.pulse_ad_accounts enable row level security;
alter table public.pulse_ad_campaigns enable row level security;
alter table public.pulse_ad_creatives enable row level security;
alter table public.pulse_ad_targeting enable row level security;
alter table public.pulse_ad_delivery_events enable row level security;
alter table public.pulse_ad_review_events enable row level security;
create policy pulse_ad_accounts_member_read on public.pulse_ad_accounts for select to authenticated
  using(public.is_business_member(business_id,'analyst'));
create policy pulse_ad_campaigns_member_read on public.pulse_ad_campaigns for select to authenticated
  using(public.is_business_member(business_id,'analyst'));
create policy pulse_ad_creatives_member_read on public.pulse_ad_creatives for select to authenticated
  using(exists(select 1 from public.pulse_ad_campaigns c where c.id=campaign_id and public.is_business_member(c.business_id,'analyst')));
create policy pulse_ad_targeting_member_read on public.pulse_ad_targeting for select to authenticated
  using(exists(select 1 from public.pulse_ad_campaigns c where c.id=campaign_id and public.is_business_member(c.business_id,'admin')));
revoke insert,update,delete on public.pulse_ad_accounts,pulse_ad_campaigns,pulse_ad_creatives,pulse_ad_targeting,pulse_ad_delivery_events,pulse_ad_review_events from public,anon,authenticated;
grant select on public.pulse_ad_accounts,pulse_ad_campaigns,pulse_ad_creatives,pulse_ad_targeting to authenticated;
grant all on public.pulse_ad_accounts,pulse_ad_campaigns,pulse_ad_creatives,pulse_ad_targeting,pulse_ad_delivery_events,pulse_ad_review_events to service_role;

create or replace function public.pulse_ads_create_campaign(
  p_business_id uuid,p_name text,p_objective text,p_currency text,p_budget_minor bigint,
  p_daily_budget_minor bigint,p_cpm_minor bigint,p_cpc_minor bigint,p_placements text[],p_targeting jsonb
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE account_row public.pulse_ad_accounts%rowtype;
campaign_id uuid;
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'admin') then raise exception 'business_admin_required' using errcode='42501'; end if;
  if p_currency !~ '^[A-Z]{3}$' or p_budget_minor not between 100 and 100000000000
    or coalesce(p_daily_budget_minor,0)<0 or p_daily_budget_minor>p_budget_minor
    or coalesce(p_placements,'{}'::text[]) <@ array['feed','clips','channels','communities']::text[]
    or public.pulse_json_contains_sensitive_targeting(coalesce(p_targeting,'{}'::jsonb)) then
    raise exception 'invalid_or_sensitive_ad_campaign';
  end if;
  select * into account_row from public.pulse_ad_accounts where business_id=p_business_id;
  if not found then
    insert into public.pulse_ad_accounts(business_id,billing_currency) values(p_business_id,p_currency) returning * into account_row;
  end if;
  if account_row.status<>'active' or account_row.billing_currency<>p_currency then raise exception 'ad_billing_account_not_ready'; end if;
  insert into public.pulse_ad_campaigns(ad_account_id,business_id,name,objective,currency,budget_minor,daily_budget_minor,cpm_minor,cpc_minor,placements,created_by)
    values(account_row.id,p_business_id,btrim(p_name),p_objective,p_currency,p_budget_minor,p_daily_budget_minor,p_cpm_minor,p_cpc_minor,coalesce(p_placements,array['feed']::text[]),auth.uid())
    returning id into campaign_id;
  insert into public.pulse_ad_targeting(campaign_id,rules) values(campaign_id,coalesce(p_targeting,'{}'::jsonb));
  return campaign_id;
end; $$;
revoke all on function public.pulse_ads_create_campaign(uuid,text,text,text,bigint,bigint,bigint,bigint,text[],jsonb) from public,anon;
grant execute on function public.pulse_ads_create_campaign(uuid,text,text,text,bigint,bigint,bigint,bigint,text[],jsonb) to authenticated;

create or replace function public.pulse_ads_submit_campaign(p_campaign_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE business_value uuid;
begin
  select business_id into business_value from public.pulse_ad_campaigns where id=p_campaign_id;
  if business_value is null or not public.is_business_member(business_value,'admin') then raise exception 'ad_campaign_access_denied' using errcode='42501'; end if;
  if not exists(select 1 from public.pulse_ad_creatives where campaign_id=p_campaign_id and status in ('draft','rejected','pending_review')) then raise exception 'campaign_requires_creative'; end if;
  if exists(select 1 from public.pulse_ad_targeting where campaign_id=p_campaign_id and public.pulse_json_contains_sensitive_targeting(rules)) then raise exception 'sensitive_targeting_prohibited'; end if;
  update public.pulse_ad_campaigns set status='pending_review',updated_at=now() where id=p_campaign_id and status in ('draft','rejected','paused');
  update public.pulse_ad_creatives set status='pending_review' where campaign_id=p_campaign_id and status in ('draft','rejected');
  return found;
end; $$;
revoke all on function public.pulse_ads_submit_campaign(uuid) from public,anon;
grant execute on function public.pulse_ads_submit_campaign(uuid) to authenticated;

create or replace function public.pulse_ads_review_campaign(
  p_campaign_id uuid,p_verdict text,p_reason_code text,p_notes text default ''
) returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE changed integer;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_verdict not in ('approved','rejected','restricted') or p_reason_code not in ('approved','misleading','prohibited_targeting','copyright','unsafe_content','policy_other') then raise exception 'invalid_ad_review'; end if;
  update public.pulse_ad_campaigns set status=case p_verdict when 'approved' then 'approved' when 'rejected' then 'rejected' else 'restricted' end,
    review_note=left(coalesce(p_notes,''),1000),reviewed_at=now(),updated_at=now()
    where id=p_campaign_id and status='pending_review';
  get diagnostics changed=row_count;
  if changed=0 then return false; end if;
  update public.pulse_ad_creatives set status=case when p_verdict='restricted' then 'disabled' else p_verdict end where campaign_id=p_campaign_id and status='pending_review';
  insert into public.pulse_ad_review_events(campaign_id,reviewer_id,verdict,reason_code,notes)
    values(p_campaign_id,nullif(auth.uid()::text,'')::uuid,p_verdict,p_reason_code,left(coalesce(p_notes,''),2000));
  return true;
end; $$;
revoke all on function public.pulse_ads_review_campaign(uuid,text,text,text) from public,anon,authenticated;
grant execute on function public.pulse_ads_review_campaign(uuid,text,text,text) to service_role;

create or replace function public.pulse_ads_set_campaign_state(p_campaign_id uuid,p_state text)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE business_value uuid;
affected integer;
begin
  select business_id into business_value from public.pulse_ad_campaigns where id=p_campaign_id;
  if business_value is null or not public.is_business_member(business_value,'admin') then raise exception 'ad_campaign_access_denied' using errcode='42501'; end if;
  if p_state not in ('active','paused') then raise exception 'invalid_campaign_state'; end if;
  update public.pulse_ad_campaigns set status=p_state,starts_at=case when p_state='active' then coalesce(starts_at,now()) else starts_at end,updated_at=now()
   where id=p_campaign_id and ((p_state='active' and status in ('approved','paused')) or (p_state='paused' and status='active'));
  get diagnostics affected=row_count;
  return affected=1;
end; $$;
revoke all on function public.pulse_ads_set_campaign_state(uuid,text) from public,anon;
grant execute on function public.pulse_ads_set_campaign_state(uuid,text) to authenticated;

create or replace function public.pulse_ads_record_delivery_event(
  p_campaign_id uuid,p_creative_id uuid,p_event_type text,p_viewer_id uuid,p_device_hash text,p_idempotency_key uuid
) returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE campaign_row public.pulse_ad_campaigns%rowtype;
charge_value bigint;
fraud_value numeric(5,2):=0;
day_spend bigint;
existing public.pulse_ad_delivery_events%rowtype;
result_status text:='accepted';
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_event_type not in ('impression','click','conversion') or p_idempotency_key is null then raise exception 'invalid_ad_event'; end if;
  select * into existing from public.pulse_ad_delivery_events where campaign_id=p_campaign_id and idempotency_key=p_idempotency_key;
  if found then return jsonb_build_object('status','duplicate','charged_minor',existing.charged_minor); end if;
  select * into campaign_row from public.pulse_ad_campaigns where id=p_campaign_id for update;
  if not found or campaign_row.status<>'active' or (campaign_row.starts_at is not null and campaign_row.starts_at>now())
    or (campaign_row.ends_at is not null and campaign_row.ends_at<=now()) then raise exception 'campaign_not_deliverable'; end if;
  if not exists(select 1 from public.pulse_ad_creatives where id=p_creative_id and campaign_id=p_campaign_id and status='approved') then raise exception 'creative_not_approved'; end if;
  if p_device_hash is not null and p_device_hash !~ '^[0-9a-f]{64}$' then raise exception 'invalid_device_hash'; end if;
  if p_viewer_id is not null then
    select count(*)*10 into fraud_value from public.pulse_ad_delivery_events
      where campaign_id=p_campaign_id and viewer_id=p_viewer_id and occurred_at>now()-interval '1 hour' and event_status='accepted';
    fraud_value:=least(100,fraud_value);
  end if;
  if fraud_value>=80 then result_status:='filtered'; charge_value:=0;
  elsif p_event_type='impression' then charge_value:=greatest(1,ceil(campaign_row.cpm_minor::numeric/1000)::bigint);
  elsif p_event_type='click' then
    if p_viewer_id is null or not exists(select 1 from public.pulse_ad_delivery_events where campaign_id=p_campaign_id and creative_id=p_creative_id and viewer_id=p_viewer_id and event_type='impression' and event_status='accepted' and occurred_at>now()-interval '24 hours') then
      result_status:='filtered'; charge_value:=0;
    else charge_value:=campaign_row.cpc_minor; end if;
  else charge_value:=0;
  end if;
  select coalesce(sum(charged_minor),0) into day_spend from public.pulse_ad_delivery_events
    where campaign_id=p_campaign_id and occurred_at>=date_trunc('day',now()) and event_status='accepted';
  if result_status='accepted' and (campaign_row.spent_minor+charge_value>campaign_row.budget_minor
    or (campaign_row.daily_budget_minor is not null and day_spend+charge_value>campaign_row.daily_budget_minor)) then
    result_status:='budget_exhausted'; charge_value:=0;
  end if;
  insert into public.pulse_ad_delivery_events(campaign_id,creative_id,event_type,viewer_id,device_hash,idempotency_key,charged_minor,currency,fraud_score,event_status)
    values(p_campaign_id,p_creative_id,p_event_type,p_viewer_id,p_device_hash,p_idempotency_key,charge_value,campaign_row.currency,fraud_value,result_status);
  if result_status='accepted' and charge_value>0 then
    update public.pulse_ad_campaigns set spent_minor=spent_minor+charge_value,updated_at=now(),
      status=case when spent_minor+charge_value>=budget_minor then 'completed' else status end
      where id=p_campaign_id;
  elsif result_status='budget_exhausted' then
    update public.pulse_ad_campaigns set status='completed',updated_at=now() where id=p_campaign_id;
  end if;
  return jsonb_build_object('status',result_status,'charged_minor',charge_value,'currency',campaign_row.currency,'fraud_score',fraud_value);
end; $$;
revoke all on function public.pulse_ads_record_delivery_event(uuid,uuid,text,uuid,text,uuid) from public,anon,authenticated;
grant execute on function public.pulse_ads_record_delivery_event(uuid,uuid,text,uuid,text,uuid) to service_role;

-- =============================================================================
-- 4.7: double-entry wallet ledger. All money movement is disabled by default.
-- =============================================================================
create table if not exists public.pulse_wallet_runtime (
  singleton boolean primary key default true check(singleton),
  transfers_enabled boolean not null default false,
  escrow_enabled boolean not null default false,
  provider_topups_enabled boolean not null default false,
  withdrawals_enabled boolean not null default false,
  legal_review_passed boolean not null default false,
  psp_live_acceptance_passed boolean not null default false,
  updated_at timestamptz not null default now()
);
insert into public.pulse_wallet_runtime(singleton) values(true) on conflict(singleton) do nothing;
alter table public.pulse_wallet_runtime enable row level security;
revoke all on public.pulse_wallet_runtime from public,anon,authenticated;
grant all on public.pulse_wallet_runtime to service_role;

create table if not exists public.pulse_wallet_accounts (
  id uuid primary key default gen_random_uuid(),
  account_type text not null check(account_type in ('user','provider_clearing','escrow')),
  user_id uuid references auth.users(id) on delete restrict,
  escrow_id uuid,
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  normal_balance text not null check(normal_balance in ('debit','credit')),
  status text not null default 'active' check(status in ('active','frozen','closed')),
  created_at timestamptz not null default now(),
  check((account_type='user' and user_id is not null and escrow_id is null and normal_balance='credit')
    or (account_type='provider_clearing' and user_id is null and escrow_id is null and normal_balance='debit')
    or (account_type='escrow' and user_id is null and escrow_id is not null and normal_balance='credit'))
);
create unique index if not exists pulse_wallet_user_account_uq on public.pulse_wallet_accounts(user_id,currency) where account_type='user';
create unique index if not exists pulse_wallet_provider_account_uq on public.pulse_wallet_accounts(currency) where account_type='provider_clearing';
create unique index if not exists pulse_wallet_escrow_account_uq on public.pulse_wallet_accounts(escrow_id) where account_type='escrow';

create table if not exists public.pulse_wallet_transactions (
  id uuid primary key default gen_random_uuid(),
  transaction_type text not null check(transaction_type in ('provider_credit','p2p_transfer','escrow_lock','escrow_release','escrow_refund','provider_debit')),
  actor_user_id uuid references auth.users(id) on delete set null,
  idempotency_key text not null check(char_length(idempotency_key) between 8 and 128),
  request_hash text not null check(request_hash ~ '^[0-9a-f]{64}$'),
  provider text,
  provider_event_id text,
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  amount_minor bigint not null check(amount_minor>0),
  reference_id uuid,
  status text not null default 'posted' check(status in ('posted','reversed')),
  created_at timestamptz not null default now(),
  unique(actor_user_id,idempotency_key),
  unique(provider,provider_event_id),
  check((provider is null)=(provider_event_id is null))
);
create table if not exists public.pulse_wallet_entries (
  id bigint generated always as identity primary key,
  transaction_id uuid not null references public.pulse_wallet_transactions(id) on delete restrict,
  account_id uuid not null references public.pulse_wallet_accounts(id) on delete restrict,
  entry_side text not null check(entry_side in ('debit','credit')),
  amount_minor bigint not null check(amount_minor>0),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  created_at timestamptz not null default now()
);
create index if not exists pulse_wallet_entries_account_idx on public.pulse_wallet_entries(account_id,created_at desc);
create index if not exists pulse_wallet_entries_transaction_idx on public.pulse_wallet_entries(transaction_id);

create table if not exists public.pulse_wallet_escrows (
  id uuid primary key default gen_random_uuid(),
  payer_user_id uuid not null references auth.users(id) on delete restrict,
  payee_user_id uuid not null references auth.users(id) on delete restrict,
  amount_minor bigint not null check(amount_minor>0),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  reference text not null check(char_length(reference) between 1 and 160),
  status text not null default 'locked' check(status in ('locked','released','refunded','disputed','expired')),
  expires_at timestamptz not null,
  created_at timestamptz not null default now(),
  resolved_at timestamptz,
  check(payer_user_id<>payee_user_id and expires_at>created_at and expires_at<=created_at+interval '180 days')
);

create table if not exists public.pulse_wallet_provider_events (
  id bigint generated always as identity primary key,
  provider text not null check(provider in ('stripe')),
  provider_event_id text not null,
  user_id uuid not null references auth.users(id) on delete restrict,
  payment_reference text not null,
  amount_minor bigint not null check(amount_minor>0),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  verified_at timestamptz not null,
  created_at timestamptz not null default now(),
  unique(provider,provider_event_id)
);

create or replace function public.pulse_wallet_balance(p_account_id uuid)
returns bigint language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
DECLARE result_value bigint;
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_wallet_accounts a where a.id=p_account_id and a.account_type='user' and a.user_id=auth.uid()) then
    raise exception 'wallet_account_access_denied' using errcode='42501';
  end if;
  select coalesce(sum(case when e.entry_side=a.normal_balance then e.amount_minor else -e.amount_minor end),0)::bigint
    into result_value from public.pulse_wallet_accounts a left join public.pulse_wallet_entries e on e.account_id=a.id where a.id=p_account_id group by a.id,a.normal_balance;
  return coalesce(result_value,0);
end; $$;
revoke all on function public.pulse_wallet_balance(uuid) from public,anon;
grant execute on function public.pulse_wallet_balance(uuid) to authenticated;

create or replace function public.guard_pulse_wallet_ledger_immutable()
returns trigger language plpgsql set search_path=public,pg_temp as $$
begin raise exception 'wallet_ledger_is_append_only'; end; $$;
drop trigger if exists pulse_wallet_entries_no_update on public.pulse_wallet_entries;
create trigger pulse_wallet_entries_no_update before update or delete on public.pulse_wallet_entries
  for each row execute function public.guard_pulse_wallet_ledger_immutable();
drop trigger if exists pulse_wallet_transactions_no_delete on public.pulse_wallet_transactions;
create trigger pulse_wallet_transactions_no_delete before delete on public.pulse_wallet_transactions
  for each row execute function public.guard_pulse_wallet_ledger_immutable();

alter table public.pulse_wallet_accounts enable row level security;
alter table public.pulse_wallet_transactions enable row level security;
alter table public.pulse_wallet_entries enable row level security;
alter table public.pulse_wallet_escrows enable row level security;
alter table public.pulse_wallet_provider_events enable row level security;
create policy pulse_wallet_accounts_read_own on public.pulse_wallet_accounts for select to authenticated using(account_type='user' and user_id=auth.uid());
create policy pulse_wallet_transactions_read_own on public.pulse_wallet_transactions for select to authenticated using(actor_user_id=auth.uid());
create policy pulse_wallet_entries_read_own on public.pulse_wallet_entries for select to authenticated using(exists(select 1 from public.pulse_wallet_accounts a where a.id=account_id and a.account_type='user' and a.user_id=auth.uid()));
create policy pulse_wallet_escrows_read_party on public.pulse_wallet_escrows for select to authenticated using(payer_user_id=auth.uid() or payee_user_id=auth.uid());
revoke insert,update,delete on public.pulse_wallet_accounts,pulse_wallet_transactions,pulse_wallet_entries,pulse_wallet_escrows,pulse_wallet_provider_events from public,anon,authenticated;
grant select on public.pulse_wallet_accounts,pulse_wallet_transactions,pulse_wallet_entries,pulse_wallet_escrows to authenticated;
grant all on public.pulse_wallet_accounts,pulse_wallet_transactions,pulse_wallet_entries,pulse_wallet_escrows,pulse_wallet_provider_events to service_role;

create or replace function public.pulse_wallet_transfer(p_to_user_id uuid,p_amount_minor bigint,p_currency text,p_idempotency_key text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE runtime_row public.pulse_wallet_runtime%rowtype;
from_account uuid; to_account uuid; txn uuid; available bigint; req_hash text;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  select * into runtime_row from public.pulse_wallet_runtime where singleton=true;
  if not runtime_row.transfers_enabled or not runtime_row.legal_review_passed or not runtime_row.psp_live_acceptance_passed then raise exception 'wallet_transfers_not_enabled'; end if;
  if p_to_user_id is null or p_to_user_id=auth.uid() or p_amount_minor not between 1 and 1000000000 or p_currency !~ '^[A-Z]{3}$'
    or p_idempotency_key !~ '^[A-Za-z0-9._:-]{8,128}$' then raise exception 'invalid_wallet_transfer'; end if;
  req_hash:=encode(digest(auth.uid()::text||'|'||p_to_user_id::text||'|'||p_amount_minor::text||'|'||p_currency,'sha256'),'hex');
  select id into txn from public.pulse_wallet_transactions where actor_user_id=auth.uid() and idempotency_key=p_idempotency_key;
  if txn is not null then
    if (select request_hash from public.pulse_wallet_transactions where id=txn)<>req_hash then raise exception 'idempotency_key_reused_with_different_request'; end if;
    return txn;
  end if;
  insert into public.pulse_wallet_accounts(account_type,user_id,currency,normal_balance) values('user',auth.uid(),p_currency,'credit')
    on conflict(user_id,currency) where account_type='user' do nothing;
  insert into public.pulse_wallet_accounts(account_type,user_id,currency,normal_balance) values('user',p_to_user_id,p_currency,'credit')
    on conflict(user_id,currency) where account_type='user' do nothing;
  select id into from_account from public.pulse_wallet_accounts where account_type='user' and user_id=auth.uid() and currency=p_currency;
  select id into to_account from public.pulse_wallet_accounts where account_type='user' and user_id=p_to_user_id and currency=p_currency;
  perform 1 from public.pulse_wallet_accounts where id in (from_account,to_account) order by id for update;
  select public.pulse_wallet_balance(from_account) into available;
  if available<p_amount_minor then raise exception 'insufficient_wallet_balance'; end if;
  insert into public.pulse_wallet_transactions(transaction_type,actor_user_id,idempotency_key,request_hash,currency,amount_minor)
    values('p2p_transfer',auth.uid(),p_idempotency_key,req_hash,p_currency,p_amount_minor) returning id into txn;
  insert into public.pulse_wallet_entries(transaction_id,account_id,entry_side,amount_minor,currency)
    values(txn,from_account,'debit',p_amount_minor,p_currency),(txn,to_account,'credit',p_amount_minor,p_currency);
  return txn;
end; $$;
revoke all on function public.pulse_wallet_transfer(uuid,bigint,text,text) from public,anon;
grant execute on function public.pulse_wallet_transfer(uuid,bigint,text,text) to authenticated;

create or replace function public.pulse_wallet_post_provider_credit(
  p_provider text,p_provider_event_id text,p_user_id uuid,p_amount_minor bigint,p_currency text,p_payment_reference text
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE user_account uuid; clearing_account uuid; txn uuid; req_hash text;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_provider<>'stripe' or p_provider_event_id is null or char_length(p_provider_event_id) not between 8 and 160
    or p_user_id is null or p_amount_minor not between 1 and 1000000000 or p_currency !~ '^[A-Z]{3}$'
    or p_payment_reference is null or char_length(p_payment_reference)>160 then raise exception 'invalid_provider_credit'; end if;
  if not exists(select 1 from public.pulse_wallet_runtime where singleton=true and provider_topups_enabled and legal_review_passed and psp_live_acceptance_passed) then raise exception 'wallet_provider_topups_not_enabled'; end if;
  select id into txn from public.pulse_wallet_transactions where provider=p_provider and provider_event_id=p_provider_event_id;
  if txn is not null then return txn; end if;
  insert into public.pulse_wallet_accounts(account_type,user_id,currency,normal_balance) values('user',p_user_id,p_currency,'credit')
    on conflict(user_id,currency) where account_type='user' do nothing;
  insert into public.pulse_wallet_accounts(account_type,currency,normal_balance) values('provider_clearing',p_currency,'debit')
    on conflict(currency) where account_type='provider_clearing' do nothing;
  select id into user_account from public.pulse_wallet_accounts where account_type='user' and user_id=p_user_id and currency=p_currency;
  select id into clearing_account from public.pulse_wallet_accounts where account_type='provider_clearing' and currency=p_currency;
  req_hash:=encode(digest(p_provider||'|'||p_provider_event_id||'|'||p_user_id::text||'|'||p_amount_minor::text||'|'||p_currency,'sha256'),'hex');
  insert into public.pulse_wallet_transactions(transaction_type,actor_user_id,idempotency_key,request_hash,provider,provider_event_id,currency,amount_minor)
    values('provider_credit',null,'provider:'||p_provider_event_id,req_hash,p_provider,p_provider_event_id,p_currency,p_amount_minor) returning id into txn;
  insert into public.pulse_wallet_entries(transaction_id,account_id,entry_side,amount_minor,currency)
    values(txn,clearing_account,'debit',p_amount_minor,p_currency),(txn,user_account,'credit',p_amount_minor,p_currency);
  insert into public.pulse_wallet_provider_events(provider,provider_event_id,user_id,payment_reference,amount_minor,currency,verified_at)
    values(p_provider,p_provider_event_id,p_user_id,p_payment_reference,p_amount_minor,p_currency,now());
  return txn;
end; $$;
revoke all on function public.pulse_wallet_post_provider_credit(text,text,uuid,bigint,text,text) from public,anon,authenticated;
grant execute on function public.pulse_wallet_post_provider_credit(text,text,uuid,bigint,text,text) to service_role;

create or replace function public.pulse_wallet_create_escrow(
  p_payee_user_id uuid,p_amount_minor bigint,p_currency text,p_reference text,p_expires_at timestamptz,p_idempotency_key text
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE runtime_row public.pulse_wallet_runtime%rowtype; from_account uuid; escrow_account uuid; escrow_value uuid; txn uuid; available bigint; req_hash text;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  select * into runtime_row from public.pulse_wallet_runtime where singleton=true;
  if not runtime_row.escrow_enabled or not runtime_row.legal_review_passed or not runtime_row.psp_live_acceptance_passed then raise exception 'wallet_escrow_not_enabled'; end if;
  if p_payee_user_id is null or p_payee_user_id=auth.uid() or p_amount_minor not between 1 and 1000000000
    or p_currency !~ '^[A-Z]{3}$' or char_length(coalesce(p_reference,'')) not between 1 and 160
    or p_expires_at<=now() or p_expires_at>now()+interval '180 days'
    or p_idempotency_key !~ '^[A-Za-z0-9._:-]{8,128}$' then raise exception 'invalid_wallet_escrow'; end if;
  req_hash:=encode(digest(auth.uid()::text||'|'||p_payee_user_id::text||'|'||p_amount_minor::text||'|'||p_currency||'|'||p_reference,'sha256'),'hex');
  select id into txn from public.pulse_wallet_transactions where actor_user_id=auth.uid() and idempotency_key=p_idempotency_key;
  if txn is not null then
    select reference_id into escrow_value from public.pulse_wallet_transactions where id=txn;
    if (select request_hash from public.pulse_wallet_transactions where id=txn)<>req_hash then raise exception 'idempotency_key_reused_with_different_request'; end if;
    return escrow_value;
  end if;
  insert into public.pulse_wallet_accounts(account_type,user_id,currency,normal_balance) values('user',auth.uid(),p_currency,'credit')
    on conflict(user_id,currency) where account_type='user' do nothing;
  select id into from_account from public.pulse_wallet_accounts where account_type='user' and user_id=auth.uid() and currency=p_currency;
  perform 1 from public.pulse_wallet_accounts where id=from_account for update;
  select public.pulse_wallet_balance(from_account) into available;
  if available<p_amount_minor then raise exception 'insufficient_wallet_balance'; end if;
  insert into public.pulse_wallet_escrows(payer_user_id,payee_user_id,amount_minor,currency,reference,expires_at)
    values(auth.uid(),p_payee_user_id,p_amount_minor,p_currency,btrim(p_reference),p_expires_at) returning id into escrow_value;
  insert into public.pulse_wallet_accounts(account_type,escrow_id,currency,normal_balance) values('escrow',escrow_value,p_currency,'credit') returning id into escrow_account;
  insert into public.pulse_wallet_transactions(transaction_type,actor_user_id,idempotency_key,request_hash,currency,amount_minor,reference_id)
    values('escrow_lock',auth.uid(),p_idempotency_key,req_hash,p_currency,p_amount_minor,escrow_value) returning id into txn;
  insert into public.pulse_wallet_entries(transaction_id,account_id,entry_side,amount_minor,currency)
    values(txn,from_account,'debit',p_amount_minor,p_currency),(txn,escrow_account,'credit',p_amount_minor,p_currency);
  return escrow_value;
end; $$;
revoke all on function public.pulse_wallet_create_escrow(uuid,bigint,text,text,timestamptz,text) from public,anon;
grant execute on function public.pulse_wallet_create_escrow(uuid,bigint,text,text,timestamptz,text) to authenticated;

create or replace function public.pulse_wallet_resolve_escrow(p_escrow_id uuid,p_action text,p_idempotency_key text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE escrow_row public.pulse_wallet_escrows%rowtype; escrow_account uuid; target_account uuid; txn uuid; req_hash text; target_user uuid;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if p_action not in ('release','refund') or p_idempotency_key !~ '^[A-Za-z0-9._:-]{8,128}$' then raise exception 'invalid_escrow_resolution'; end if;
  req_hash:=encode(digest(p_escrow_id::text||'|'||p_action,'sha256'),'hex');
  select id into txn from public.pulse_wallet_transactions where actor_user_id=auth.uid() and idempotency_key=p_idempotency_key;
  if txn is not null then
    if (select request_hash from public.pulse_wallet_transactions where id=txn)<>req_hash then raise exception 'idempotency_key_reused_with_different_request'; end if;
    return txn;
  end if;
  select * into escrow_row from public.pulse_wallet_escrows where id=p_escrow_id for update;
  if not found or escrow_row.status<>'locked' or escrow_row.payer_user_id<>auth.uid() then raise exception 'escrow_resolution_denied' using errcode='42501'; end if;
  if p_action='release' and escrow_row.expires_at<=now() then raise exception 'escrow_expired_use_refund'; end if;
  if p_action='release' then target_user:=escrow_row.payee_user_id; else target_user:=escrow_row.payer_user_id; end if;
  select id into escrow_account from public.pulse_wallet_accounts where account_type='escrow' and escrow_id=p_escrow_id;
  insert into public.pulse_wallet_accounts(account_type,user_id,currency,normal_balance) values('user',target_user,escrow_row.currency,'credit')
    on conflict(user_id,currency) where account_type='user' do nothing;
  select id into target_account from public.pulse_wallet_accounts where account_type='user' and user_id=target_user and currency=escrow_row.currency;
  perform 1 from public.pulse_wallet_accounts where id in (escrow_account,target_account) order by id for update;
  insert into public.pulse_wallet_transactions(transaction_type,actor_user_id,idempotency_key,request_hash,currency,amount_minor,reference_id)
    values(case when p_action='release' then 'escrow_release' else 'escrow_refund' end,auth.uid(),p_idempotency_key,req_hash,escrow_row.currency,escrow_row.amount_minor,p_escrow_id)
    returning id into txn;
  insert into public.pulse_wallet_entries(transaction_id,account_id,entry_side,amount_minor,currency)
    values(txn,escrow_account,'debit',escrow_row.amount_minor,escrow_row.currency),(txn,target_account,'credit',escrow_row.amount_minor,escrow_row.currency);
  update public.pulse_wallet_escrows set status=case when p_action='release' then 'released' else 'refunded' end,resolved_at=now() where id=p_escrow_id;
  return txn;
end; $$;
revoke all on function public.pulse_wallet_resolve_escrow(uuid,text,text) from public,anon;
grant execute on function public.pulse_wallet_resolve_escrow(uuid,text,text) to authenticated;

-- =============================================================================
-- 4.8: recommendation feature store, model registry, experiments and anti-gaming.
-- =============================================================================
create or replace function public.pulse_json_has_prohibited_personal_feature(p_value jsonb)
returns boolean language plpgsql immutable set search_path=public,pg_temp as $$
DECLARE item record; key_value text;
begin
  if jsonb_typeof(p_value)='object' then
    for item in select key,value from jsonb_each(p_value) loop
      key_value:=lower(item.key);
      if key_value=any(array['race','ethnicity','religion','health','medical_condition','disability','sexual_orientation','political_opinion','union_membership','biometric','precise_location','financial_distress','immigration_status','credit_score']) then return true; end if;
      if public.pulse_json_has_prohibited_personal_feature(item.value) then return true; end if;
    end loop;
  elsif jsonb_typeof(p_value)='array' then
    for item in select value from jsonb_array_elements(p_value) loop
      if public.pulse_json_has_prohibited_personal_feature(item.value) then return true; end if;
    end loop;
  end if;
  return false;
end; $$;

create table if not exists public.pulse_recommendation_models (
  id uuid primary key default gen_random_uuid(),
  model_name text not null check(char_length(model_name) between 2 and 80),
  model_version text not null check(char_length(model_version) between 1 and 40),
  artifact_sha256 text not null check(artifact_sha256 ~ '^[0-9a-f]{64}$'),
  feature_schema_version integer not null check(feature_schema_version>0),
  evaluation_report_sha256 text not null check(evaluation_report_sha256 ~ '^[0-9a-f]{64}$'),
  safety_report_sha256 text not null check(safety_report_sha256 ~ '^[0-9a-f]{64}$'),
  offline_metrics jsonb not null default '{}'::jsonb check(jsonb_typeof(offline_metrics)='object'),
  safety_metrics jsonb not null default '{}'::jsonb check(jsonb_typeof(safety_metrics)='object'),
  status text not null default 'staged' check(status in ('staged','approved','active','deprecated','rejected')),
  approved_by text,
  approved_at timestamptz,
  created_at timestamptz not null default now(),
  unique(model_name,model_version),
  check(status not in ('approved','active') or (approved_by is not null and approved_at is not null))
);
create table if not exists public.pulse_recommendation_experiments (
  id uuid primary key default gen_random_uuid(),
  name text not null check(char_length(name) between 2 and 100),
  control_model_id uuid not null references public.pulse_recommendation_models(id) on delete restrict,
  variant_model_id uuid not null references public.pulse_recommendation_models(id) on delete restrict,
  traffic_percent smallint not null check(traffic_percent between 1 and 50),
  status text not null default 'draft' check(status in ('draft','running','paused','completed','cancelled')),
  starts_at timestamptz,
  ends_at timestamptz,
  created_at timestamptz not null default now(),
  check(control_model_id<>variant_model_id and (ends_at is null or starts_at is null or ends_at>starts_at))
);
create table if not exists public.pulse_recommendation_assignments (
  experiment_id uuid not null references public.pulse_recommendation_experiments(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  bucket smallint not null check(bucket between 0 and 99),
  model_id uuid not null references public.pulse_recommendation_models(id) on delete restrict,
  assigned_at timestamptz not null default now(),
  primary key(experiment_id,user_id)
);
create table if not exists public.pulse_recommendation_user_features (
  user_id uuid primary key references auth.users(id) on delete cascade,
  feature_schema_version integer not null,
  aggregate_features jsonb not null check(jsonb_typeof(aggregate_features)='object'),
  updated_at timestamptz not null default now(),
  check(not public.pulse_json_has_prohibited_personal_feature(aggregate_features))
);
create table if not exists public.pulse_recommendation_candidates (
  user_id uuid not null references auth.users(id) on delete cascade,
  post_id uuid not null references public.social_posts(id) on delete cascade,
  model_id uuid not null references public.pulse_recommendation_models(id) on delete cascade,
  score numeric(12,8) not null check(score between -1000 and 1000),
  reason_code text not null default 'personalized' check(reason_code in ('personalized','followed_creator','fresh','explore')),
  generated_at timestamptz not null default now(),
  expires_at timestamptz not null,
  primary key(user_id,post_id,model_id),
  check(expires_at>generated_at and expires_at<=generated_at+interval '7 days')
);
create index if not exists pulse_recommendation_candidates_rank_idx on public.pulse_recommendation_candidates(user_id,model_id,score desc,generated_at desc);
create table if not exists public.pulse_recommendation_feedback_events (
  id bigint generated always as identity primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  post_id uuid not null references public.social_posts(id) on delete cascade,
  experiment_id uuid references public.pulse_recommendation_experiments(id) on delete set null,
  event_type text not null check(event_type in ('impression','dwell','skip','complete','like','comment','share','not_interested','report','hide_author')),
  dwell_ms integer check(dwell_ms is null or dwell_ms between 0 and 3600000),
  idempotency_key uuid not null,
  surface text not null default 'feed' check(surface in ('feed','clips','discovery')),
  created_at timestamptz not null default now(),
  unique(user_id,idempotency_key)
);

alter table public.pulse_recommendation_models enable row level security;
alter table public.pulse_recommendation_experiments enable row level security;
alter table public.pulse_recommendation_assignments enable row level security;
alter table public.pulse_recommendation_user_features enable row level security;
alter table public.pulse_recommendation_candidates enable row level security;
alter table public.pulse_recommendation_feedback_events enable row level security;
revoke all on public.pulse_recommendation_models,pulse_recommendation_experiments,pulse_recommendation_assignments,pulse_recommendation_user_features,pulse_recommendation_candidates from public,anon,authenticated;
grant all on public.pulse_recommendation_models,pulse_recommendation_experiments,pulse_recommendation_assignments,pulse_recommendation_user_features,pulse_recommendation_candidates to service_role;
create policy pulse_recommendation_feedback_select_own on public.pulse_recommendation_feedback_events for select to authenticated using(user_id=auth.uid());
create policy pulse_recommendation_feedback_insert_own on public.pulse_recommendation_feedback_events for insert to authenticated
  with check(user_id=auth.uid() and exists(select 1 from public.social_posts p where p.id=post_id and public.can_view_social_post(p.id,auth.uid())));
grant select,insert on public.pulse_recommendation_feedback_events to authenticated;
grant all on public.pulse_recommendation_feedback_events to service_role;

create or replace function public.pulse_assign_recommendation_experiment()
returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE exp public.pulse_recommendation_experiments%rowtype; bucket_value integer; model_value uuid; assigned public.pulse_recommendation_assignments%rowtype;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  select * into exp from public.pulse_recommendation_experiments where status='running'
    and (starts_at is null or starts_at<=now()) and (ends_at is null or ends_at>now()) order by created_at desc limit 1;
  if not found then return jsonb_build_object('experiment_id',null,'model_id',null,'bucket',null); end if;
  select * into assigned from public.pulse_recommendation_assignments where experiment_id=exp.id and user_id=auth.uid();
  if found then return jsonb_build_object('experiment_id',exp.id,'model_id',assigned.model_id,'bucket',assigned.bucket); end if;
  bucket_value:=mod(
    get_byte(decode(substr(md5(exp.id::text||auth.uid()::text),1,8),'hex'),0)::bigint*16777216
    +get_byte(decode(substr(md5(exp.id::text||auth.uid()::text),1,8),'hex'),1)::bigint*65536
    +get_byte(decode(substr(md5(exp.id::text||auth.uid()::text),1,8),'hex'),2)::bigint*256
    +get_byte(decode(substr(md5(exp.id::text||auth.uid()::text),1,8),'hex'),3)::bigint,100)::integer;
  model_value:=case when bucket_value<exp.traffic_percent then exp.variant_model_id else exp.control_model_id end;
  insert into public.pulse_recommendation_assignments(experiment_id,user_id,bucket,model_id)
    values(exp.id,auth.uid(),bucket_value,model_value) on conflict do nothing;
  select * into assigned from public.pulse_recommendation_assignments where experiment_id=exp.id and user_id=auth.uid();
  return jsonb_build_object('experiment_id',exp.id,'model_id',assigned.model_id,'bucket',assigned.bucket);
end; $$;
revoke all on function public.pulse_assign_recommendation_experiment() from public,anon;
grant execute on function public.pulse_assign_recommendation_experiment() to authenticated;

create or replace function public.pulse_get_ranked_recommendation_candidates(p_limit integer default 30)
returns table(post_id uuid,author_id uuid,rank_score numeric,model_id uuid,reason_code text)
language plpgsql volatile security definer set search_path=public,auth,pg_temp as $$
DECLARE model_value uuid;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  select (public.pulse_assign_recommendation_experiment()->>'model_id')::uuid into model_value;
  if model_value is null then
    return query select p.id,p.author_id,0::numeric,null::uuid,'fresh'::text
      from public.social_posts p where p.moderation_status='visible' and public.can_view_social_post(p.id,auth.uid())
        and not exists(select 1 from public.social_feed_feedback f where f.user_id=auth.uid() and ((f.post_id=p.id and f.feedback_type='not_interested') or (f.author_id=p.author_id and f.feedback_type='hide_author')))
      order by p.created_at desc limit least(greatest(coalesce(p_limit,30),1),50);
    return;
  end if;
  return query
    with filtered as (
      select c.post_id,p.author_id,c.score,c.model_id,c.reason_code,
        row_number() over(partition by p.author_id order by c.score desc,c.generated_at desc) author_rank
      from public.pulse_recommendation_candidates c
      join public.pulse_recommendation_models m on m.id=c.model_id and m.status in ('approved','active')
      join public.social_posts p on p.id=c.post_id and p.moderation_status='visible'
      where c.user_id=auth.uid() and c.model_id=model_value and c.expires_at>now()
        and public.can_view_social_post(p.id,auth.uid())
        and not exists(select 1 from public.social_feed_feedback f where f.user_id=auth.uid() and ((f.post_id=p.id and f.feedback_type='not_interested') or (f.author_id=p.author_id and f.feedback_type='hide_author')))
        and not exists(select 1 from public.social_content_reports r where r.post_id=p.id and r.status='removed')
    )
    select f.post_id,f.author_id,f.score,f.model_id,f.reason_code from filtered f
    where f.author_rank<=3 order by f.score desc limit least(greatest(coalesce(p_limit,30),1),50);
end; $$;
revoke all on function public.pulse_get_ranked_recommendation_candidates(integer) from public,anon;
grant execute on function public.pulse_get_ranked_recommendation_candidates(integer) to authenticated;

-- =============================================================================
-- 4.10: versioned Mini App manifest review, permission audit, report and launch binding.
-- This is review/policy enforcement, not an isolated OS-process sandbox.
-- =============================================================================
alter table public.pulse_mini_apps add column if not exists review_status text not null default 'private'
  check(review_status in ('private','pending_review','approved','rejected','suspended'));
alter table public.pulse_mini_apps add column if not exists updated_at timestamptz not null default now();
alter table public.pulse_mini_app_launch_grants add column if not exists version_id uuid;
alter table public.pulse_mini_app_launch_grants add column if not exists manifest_sha256 text;
update public.pulse_mini_apps set review_status='pending_review' where is_public=true and review_status='private';

create table if not exists public.pulse_mini_app_versions (
  id uuid primary key default gen_random_uuid(),
  app_id uuid not null references public.pulse_mini_apps(id) on delete cascade,
  version_number integer not null check(version_number>0),
  manifest jsonb not null check(jsonb_typeof(manifest)='object'),
  manifest_sha256 text not null check(manifest_sha256 ~ '^[0-9a-f]{64}$'),
  declared_permissions text[] not null default '{}' check(declared_permissions <@ array['basic_profile','open_chat','send_message']::text[]),
  review_status text not null default 'pending_review' check(review_status in ('private','pending_review','approved','rejected','suspended')),
  submitted_by uuid not null references auth.users(id),
  reviewed_by uuid references auth.users(id),
  reviewed_at timestamptz,
  review_note text not null default '' check(char_length(review_note)<=2000),
  created_at timestamptz not null default now(),
  unique(app_id,version_number)
);
create table if not exists public.pulse_platform_reviewers (
  user_id uuid primary key references auth.users(id) on delete cascade,
  reviewer_role text not null check(reviewer_role in ('app_reviewer','ads_reviewer','trust_safety','ops_admin')),
  granted_by uuid references auth.users(id),
  granted_at timestamptz not null default now()
);
create table if not exists public.pulse_mini_app_review_events (
  id bigint generated always as identity primary key,
  app_id uuid not null references public.pulse_mini_apps(id) on delete cascade,
  version_id uuid not null references public.pulse_mini_app_versions(id) on delete cascade,
  reviewer_id uuid references auth.users(id) on delete set null,
  verdict text not null check(verdict in ('approved','rejected','suspended')),
  reason_code text not null check(reason_code in ('safe','permission_overreach','privacy_policy_missing','origin_mismatch','malware_suspected','misleading','other')),
  notes text not null default '' check(char_length(notes)<=2000),
  created_at timestamptz not null default now()
);
create table if not exists public.pulse_mini_app_reports (
  id uuid primary key default gen_random_uuid(),
  app_id uuid not null references public.pulse_mini_apps(id) on delete cascade,
  version_id uuid references public.pulse_mini_app_versions(id) on delete set null,
  reporter_id uuid not null references auth.users(id) on delete cascade,
  reason text not null check(reason in ('scam','malware','privacy','impersonation','abuse','other')),
  details text not null default '' check(char_length(details)<=2000),
  status text not null default 'open' check(status in ('open','reviewing','dismissed','actioned')),
  created_at timestamptz not null default now(),
  unique(app_id,reporter_id,reason)
);

alter table public.pulse_mini_app_versions enable row level security;
alter table public.pulse_platform_reviewers enable row level security;
alter table public.pulse_mini_app_review_events enable row level security;
alter table public.pulse_mini_app_reports enable row level security;
revoke all on public.pulse_mini_app_versions,pulse_platform_reviewers,pulse_mini_app_review_events,pulse_mini_app_reports from public,anon,authenticated;
grant all on public.pulse_mini_app_versions,pulse_platform_reviewers,pulse_mini_app_review_events,pulse_mini_app_reports to service_role;

-- Backfill a stable first manifest for existing apps. Public apps require review; private apps remain owner-only.
insert into public.pulse_mini_app_versions(app_id,version_number,manifest,manifest_sha256,declared_permissions,review_status,submitted_by)
select a.id,1,
  jsonb_build_object('title',a.title,'description',a.description,'origin',a.origin,'launch_path',a.launch_path,
    'permissions',a.permissions,'developer_contact',coalesce(a.developer_contact,''),'privacy_policy_url',coalesce(a.privacy_policy_url,''),
    'terms_url',coalesce(a.terms_url,''),'icon_url',coalesce(a.icon_url,'')),
  encode(digest(jsonb_build_object('title',a.title,'description',a.description,'origin',a.origin,'launch_path',a.launch_path,
    'permissions',a.permissions,'developer_contact',coalesce(a.developer_contact,''),'privacy_policy_url',coalesce(a.privacy_policy_url,''),
    'terms_url',coalesce(a.terms_url,''),'icon_url',coalesce(a.icon_url,''))::text,'sha256'),'hex'),
  a.permissions,case when a.is_public then 'pending_review' else 'private' end,a.owner_id
from public.pulse_mini_apps a where not exists(select 1 from public.pulse_mini_app_versions v where v.app_id=a.id);

create or replace function public.pulse_submit_mini_app_version(p_app_id uuid,p_manifest jsonb)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE app_row public.pulse_mini_apps%rowtype; next_version integer; manifest_hash text; result_id uuid; perms text[];
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  select * into app_row from public.pulse_mini_apps where id=p_app_id and owner_id=auth.uid() and enabled for update;
  if not found then raise exception 'mini_app_not_owned'; end if;
  if jsonb_typeof(p_manifest)<>'object' or length(coalesce(p_manifest->>'origin',''))>512
    or coalesce(p_manifest->>'origin','') !~ '^https://[a-z0-9][a-z0-9.-]*(:443)?$'
    or (p_manifest ? 'permissions' and jsonb_typeof(p_manifest->'permissions')<>'array') then raise exception 'invalid_mini_app_manifest'; end if;
  select coalesce(max(version_number),0)+1 into next_version from public.pulse_mini_app_versions where app_id=p_app_id;
  select coalesce(array_agg(value), '{}'::text[]) into perms from jsonb_array_elements_text(coalesce(p_manifest->'permissions','[]'::jsonb));
  if not perms <@ array['basic_profile','open_chat','send_message']::text[] then raise exception 'unsupported_mini_app_permissions'; end if;
  manifest_hash:=encode(digest(p_manifest::text,'sha256'),'hex');
  insert into public.pulse_mini_app_versions(app_id,version_number,manifest,manifest_sha256,declared_permissions,review_status,submitted_by)
    values(p_app_id,next_version,p_manifest,manifest_hash,perms,case when app_row.is_public then 'pending_review' else 'private' end,auth.uid())
    returning id into result_id;
  update public.pulse_mini_apps set review_status=case when is_public then 'pending_review' else 'private' end,updated_at=now() where id=p_app_id;
  return result_id;
end; $$;
revoke all on function public.pulse_submit_mini_app_version(uuid,jsonb) from public,anon;
grant execute on function public.pulse_submit_mini_app_version(uuid,jsonb) to authenticated;

create or replace function public.pulse_review_mini_app_version(p_version_id uuid,p_verdict text,p_reason_code text,p_notes text default '')
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE v public.pulse_mini_app_versions%rowtype; app_owner uuid; affected integer;
begin
  if coalesce(auth.role(),'')<>'service_role' and not exists(select 1 from public.pulse_platform_reviewers r where r.user_id=auth.uid() and r.reviewer_role in ('app_reviewer','trust_safety','ops_admin')) then
    raise exception 'mini_app_review_forbidden' using errcode='42501'; end if;
  if p_verdict not in ('approved','rejected','suspended') or p_reason_code not in ('safe','permission_overreach','privacy_policy_missing','origin_mismatch','malware_suspected','misleading','other') then raise exception 'invalid_review_verdict'; end if;
  select * into v from public.pulse_mini_app_versions where id=p_version_id for update;
  if not found then return false; end if;
  update public.pulse_mini_app_versions set review_status=p_verdict,reviewed_by=auth.uid(),reviewed_at=now(),review_note=left(coalesce(p_notes,''),2000) where id=p_version_id;
  update public.pulse_mini_apps set review_status=p_verdict where id=v.app_id;
  insert into public.pulse_mini_app_review_events(app_id,version_id,reviewer_id,verdict,reason_code,notes)
    values(v.app_id,v.id,auth.uid(),p_verdict,p_reason_code,left(coalesce(p_notes,''),2000));
  if p_verdict in ('rejected','suspended') then
    update public.pulse_mini_app_launch_grants set revoked_at=coalesce(revoked_at,now()) where app_id=v.app_id and revoked_at is null;
  end if;
  return true;
end; $$;
revoke all on function public.pulse_review_mini_app_version(uuid,text,text,text) from public,anon;
grant execute on function public.pulse_review_mini_app_version(uuid,text,text,text) to authenticated,service_role;

create or replace function public.pulse_create_mini_app_launch(p_app_id uuid)
returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE app_row public.pulse_mini_apps%rowtype; v public.pulse_mini_app_versions%rowtype; token_value text; grant_id uuid;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  select * into app_row from public.pulse_mini_apps where id=p_app_id and enabled and (is_public or owner_id=auth.uid());
  if app_row.id is null then raise exception 'mini_app_not_available'; end if;
  select * into v from public.pulse_mini_app_versions where app_id=p_app_id
    and review_status in ('approved','private') order by version_number desc limit 1;
  if v.id is null then raise exception 'mini_app_version_not_approved'; end if;
  if app_row.is_public and (app_row.review_status<>'approved' or v.review_status<>'approved') then raise exception 'mini_app_not_reviewed'; end if;
  if not app_row.is_public and app_row.owner_id<>auth.uid() then raise exception 'private_mini_app_owner_only'; end if;
  token_value:=encode(gen_random_bytes(32),'hex');
  insert into public.pulse_mini_app_launch_grants(app_id,user_id,token_hash,scopes,expires_at,version_id,manifest_sha256)
    values(app_row.id,auth.uid(),encode(digest(token_value,'sha256'),'hex'),v.declared_permissions,now()+interval '15 minutes',v.id,v.manifest_sha256)
    returning id into grant_id;
  return jsonb_build_object('launch_id',grant_id,'launch_token',token_value,'origin',app_row.origin,
    'launch_path',app_row.launch_path,'expires_in',900,'permissions',v.declared_permissions,
    'version_id',v.id,'manifest_sha256',v.manifest_sha256);
end; $$;

create or replace function public.pulse_discover_mini_apps(p_query text default '')
returns table(id uuid,title text,description text,origin text,launch_path text,permissions text[],owner_id uuid,developer_contact text,privacy_policy_url text,terms_url text,icon_url text)
language sql stable security definer set search_path=public,auth,pg_temp as $$
 select a.id,a.title,a.description,a.origin,a.launch_path,a.permissions,a.owner_id,a.developer_contact,a.privacy_policy_url,a.terms_url,a.icon_url
 from public.pulse_mini_apps a where a.enabled and a.is_public and a.review_status='approved'
   and exists(select 1 from public.pulse_mini_app_versions v where v.app_id=a.id and v.review_status='approved')
   and (nullif(trim(coalesce(p_query,'')),'') is null or a.title ilike '%'||left(trim(p_query),80)||'%' or a.description ilike '%'||left(trim(p_query),80)||'%')
 order by a.created_at desc limit 100;
$$;

-- =============================================================================
-- 4.11: support desk, incidents, SLOs, on-call, abuse/fraud signals and rate limits.
-- =============================================================================
create table if not exists public.pulse_support_tickets (
  id uuid primary key default gen_random_uuid(),
  requester_id uuid not null references auth.users(id) on delete cascade,
  category text not null check(category in ('account','billing','privacy','abuse','bug','other')),
  subject text not null check(char_length(btrim(subject)) between 3 and 140),
  description text not null check(char_length(btrim(description)) between 10 and 8000),
  status text not null default 'open' check(status in ('open','triaged','waiting_user','in_progress','resolved','closed')),
  priority text not null default 'normal' check(priority in ('low','normal','high','urgent')),
  assigned_to uuid references auth.users(id) on delete set null,
  first_response_at timestamptz,
  resolved_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create table if not exists public.pulse_support_ticket_messages (
  id bigint generated always as identity primary key,
  ticket_id uuid not null references public.pulse_support_tickets(id) on delete cascade,
  author_id uuid references auth.users(id) on delete set null,
  is_staff_note boolean not null default false,
  body text not null check(char_length(btrim(body)) between 1 and 8000),
  created_at timestamptz not null default now()
);
create table if not exists public.pulse_ops_services (
  service_key text primary key check(service_key ~ '^[a-z0-9._-]{2,80}$'),
  display_name text not null check(char_length(display_name) between 2 and 120),
  criticality text not null check(criticality in ('tier0','tier1','tier2','tier3')),
  enabled boolean not null default true,
  created_at timestamptz not null default now()
);
create table if not exists public.pulse_ops_health_checks (
  id bigint generated always as identity primary key,
  service_key text not null references public.pulse_ops_services(service_key) on delete cascade,
  check_name text not null check(char_length(check_name) between 2 and 100),
  status text not null check(status in ('ok','degraded','failed','unknown')),
  latency_ms integer check(latency_ms is null or latency_ms between 0 and 600000),
  region text not null default 'global' check(char_length(region)<=40),
  details_redacted jsonb not null default '{}'::jsonb check(jsonb_typeof(details_redacted)='object'),
  checked_at timestamptz not null default now()
);
create index if not exists pulse_ops_health_recent_idx on public.pulse_ops_health_checks(service_key,checked_at desc);
create table if not exists public.pulse_ops_slo_policies (
  service_key text not null references public.pulse_ops_services(service_key) on delete cascade,
  objective_key text not null check(char_length(objective_key) between 2 and 80),
  target_ratio numeric(7,6) not null check(target_ratio between 0.5 and 1),
  window_days integer not null check(window_days between 1 and 90),
  error_budget_minutes integer not null check(error_budget_minutes>=0),
  enabled boolean not null default true,
  primary key(service_key,objective_key)
);
create table if not exists public.pulse_ops_incidents (
  id uuid primary key default gen_random_uuid(),
  incident_key text not null unique check(incident_key ~ '^PULSE-[0-9]{6,12}$'),
  service_key text references public.pulse_ops_services(service_key) on delete set null,
  severity text not null check(severity in ('sev1','sev2','sev3','sev4')),
  status text not null default 'open' check(status in ('open','acknowledged','mitigating','monitoring','resolved','closed')),
  title text not null check(char_length(btrim(title)) between 3 and 160),
  summary text not null default '' check(char_length(summary)<=8000),
  created_by text not null,
  assigned_to uuid references auth.users(id) on delete set null,
  acknowledged_at timestamptz,
  resolved_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create table if not exists public.pulse_ops_incident_events (
  id bigint generated always as identity primary key,
  incident_id uuid not null references public.pulse_ops_incidents(id) on delete cascade,
  actor_id uuid references auth.users(id) on delete set null,
  event_type text not null check(event_type in ('created','acknowledged','mitigating','monitoring','resolved','closed','reopened','note','escalated')),
  note text not null default '' check(char_length(note)<=4000),
  created_at timestamptz not null default now()
);
create table if not exists public.pulse_ops_on_call_rotations (
  id uuid primary key default gen_random_uuid(),
  service_key text not null references public.pulse_ops_services(service_key) on delete cascade,
  primary_user_id uuid not null references auth.users(id) on delete cascade,
  secondary_user_id uuid references auth.users(id) on delete set null,
  starts_at timestamptz not null,
  ends_at timestamptz not null,
  created_at timestamptz not null default now(),
  check(ends_at>starts_at and (secondary_user_id is null or secondary_user_id<>primary_user_id))
);
create index if not exists pulse_ops_on_call_window_idx on public.pulse_ops_on_call_rotations(service_key,starts_at,ends_at);
create table if not exists public.pulse_ops_escalations (
  id bigint generated always as identity primary key,
  incident_id uuid not null references public.pulse_ops_incidents(id) on delete cascade,
  target_user_id uuid not null references auth.users(id) on delete cascade,
  escalation_level smallint not null check(escalation_level between 1 and 5),
  channel text not null check(channel in ('in_app','email','webhook')),
  status text not null default 'pending' check(status in ('pending','sent','acknowledged','failed')),
  attempted_at timestamptz,
  acknowledged_at timestamptz,
  created_at timestamptz not null default now()
);
create table if not exists public.pulse_abuse_signals (
  id bigint generated always as identity primary key,
  subject_user_id uuid references auth.users(id) on delete set null,
  subject_hash text not null check(subject_hash ~ '^[0-9a-f]{64}$'),
  signal_type text not null check(signal_type in ('spam','bulk_invite','credential_stuffing','bot_behavior','payment_abuse','ad_fraud','harassment','report_burst','suspicious_login')),
  risk_score numeric(5,2) not null check(risk_score between 0 and 100),
  source text not null check(source in ('auth','messaging','social','ads','commerce','support','system')),
  metadata_redacted jsonb not null default '{}'::jsonb check(jsonb_typeof(metadata_redacted)='object'),
  created_at timestamptz not null default now()
);
create index if not exists pulse_abuse_signals_subject_idx on public.pulse_abuse_signals(subject_hash,created_at desc);
create table if not exists public.pulse_account_safety_restrictions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  restriction text not null check(restriction in ('messaging','invites','posting','payments','login')),
  reason_code text not null check(char_length(reason_code) between 2 and 80),
  expires_at timestamptz,
  issued_by text not null,
  created_at timestamptz not null default now(),
  revoked_at timestamptz,
  check(expires_at is null or expires_at>created_at)
);
create index if not exists pulse_safety_restrictions_active_idx on public.pulse_account_safety_restrictions(user_id,restriction,expires_at) where revoked_at is null;
create table if not exists public.pulse_rate_limit_buckets (
  scope text not null check(char_length(scope) between 2 and 80),
  subject_hash text not null check(subject_hash ~ '^[0-9a-f]{64}$'),
  window_start timestamptz not null,
  request_count integer not null check(request_count>=0),
  updated_at timestamptz not null default now(),
  primary key(scope,subject_hash)
);

alter table public.pulse_support_tickets enable row level security;
alter table public.pulse_support_ticket_messages enable row level security;
alter table public.pulse_ops_services enable row level security;
alter table public.pulse_ops_health_checks enable row level security;
alter table public.pulse_ops_slo_policies enable row level security;
alter table public.pulse_ops_incidents enable row level security;
alter table public.pulse_ops_incident_events enable row level security;
alter table public.pulse_ops_on_call_rotations enable row level security;
alter table public.pulse_ops_escalations enable row level security;
alter table public.pulse_abuse_signals enable row level security;
alter table public.pulse_account_safety_restrictions enable row level security;
alter table public.pulse_rate_limit_buckets enable row level security;
create policy pulse_support_tickets_own_read on public.pulse_support_tickets for select to authenticated using(requester_id=auth.uid());
create policy pulse_support_tickets_own_insert on public.pulse_support_tickets for insert to authenticated with check(requester_id=auth.uid());
create policy pulse_support_ticket_messages_own_read on public.pulse_support_ticket_messages for select to authenticated
  using(not is_staff_note and exists(select 1 from public.pulse_support_tickets t where t.id=ticket_id and t.requester_id=auth.uid()));
revoke update,delete on public.pulse_support_tickets from public,anon,authenticated;
revoke insert,update,delete on public.pulse_support_ticket_messages from public,anon,authenticated;
revoke all on public.pulse_ops_services,pulse_ops_health_checks,pulse_ops_slo_policies,pulse_ops_incidents,pulse_ops_incident_events,pulse_ops_on_call_rotations,pulse_ops_escalations,pulse_abuse_signals,pulse_account_safety_restrictions,pulse_rate_limit_buckets from public,anon,authenticated;
grant select,insert on public.pulse_support_tickets to authenticated;
grant select on public.pulse_support_ticket_messages to authenticated;
grant all on public.pulse_support_tickets,pulse_support_ticket_messages,pulse_ops_services,pulse_ops_health_checks,pulse_ops_slo_policies,pulse_ops_incidents,pulse_ops_incident_events,pulse_ops_on_call_rotations,pulse_ops_escalations,pulse_abuse_signals,pulse_account_safety_restrictions,pulse_rate_limit_buckets to service_role;

create or replace function public.pulse_support_add_message(p_ticket_id uuid,p_body text)
returns bigint language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE msg_id bigint; ticket_row public.pulse_support_tickets%rowtype;
begin
  if auth.uid() is null or char_length(btrim(coalesce(p_body,''))) not between 1 and 8000 then raise exception 'invalid_support_message'; end if;
  select * into ticket_row from public.pulse_support_tickets where id=p_ticket_id and requester_id=auth.uid() for update;
  if not found or ticket_row.status in ('resolved','closed') then raise exception 'support_ticket_not_writable' using errcode='42501'; end if;
  insert into public.pulse_support_ticket_messages(ticket_id,author_id,is_staff_note,body) values(p_ticket_id,auth.uid(),false,btrim(p_body)) returning id into msg_id;
  update public.pulse_support_tickets set status=case when status='waiting_user' then 'in_progress' else status end,updated_at=now() where id=p_ticket_id;
  return msg_id;
end; $$;
revoke all on function public.pulse_support_add_message(uuid,text) from public,anon;
grant execute on function public.pulse_support_add_message(uuid,text) to authenticated;

create or replace function public.pulse_ops_consume_rate_limit(p_scope text,p_subject_hash text,p_limit integer,p_window_seconds integer)
returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE bucket timestamptz; allowed boolean:=false;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_scope !~ '^[a-z0-9._-]{2,80}$' or p_subject_hash !~ '^[0-9a-f]{64}$'
    or p_limit not between 1 and 100000 or p_window_seconds not between 1 and 86400 then raise exception 'invalid_rate_limit'; end if;
  bucket:=to_timestamp(floor(extract(epoch from clock_timestamp())/p_window_seconds)*p_window_seconds);
  insert into public.pulse_rate_limit_buckets(scope,subject_hash,window_start,request_count)
    values(p_scope,p_subject_hash,bucket,1)
    on conflict(scope,subject_hash) do update set
      window_start=case when pulse_rate_limit_buckets.window_start<excluded.window_start then excluded.window_start else pulse_rate_limit_buckets.window_start end,
      request_count=case when pulse_rate_limit_buckets.window_start<excluded.window_start then 1 else pulse_rate_limit_buckets.request_count+1 end,
      updated_at=clock_timestamp()
    where pulse_rate_limit_buckets.window_start<excluded.window_start or pulse_rate_limit_buckets.request_count<p_limit
    returning true into allowed;
  return coalesce(allowed,false);
end; $$;
revoke all on function public.pulse_ops_consume_rate_limit(text,text,integer,integer) from public,anon,authenticated;
grant execute on function public.pulse_ops_consume_rate_limit(text,text,integer,integer) to service_role;

create or replace function public.pulse_ops_record_abuse_signal(p_user_id uuid,p_subject_hash text,p_signal_type text,p_risk_score numeric,p_source text,p_metadata_redacted jsonb default '{}')
returns bigint language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE signal_id bigint;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_subject_hash !~ '^[0-9a-f]{64}$' or p_risk_score not between 0 and 100
    or p_signal_type not in ('spam','bulk_invite','credential_stuffing','bot_behavior','payment_abuse','ad_fraud','harassment','report_burst','suspicious_login')
    or p_source not in ('auth','messaging','social','ads','commerce','support','system')
    or public.pulse_json_has_prohibited_personal_feature(coalesce(p_metadata_redacted,'{}'::jsonb)) then
    raise exception 'invalid_or_sensitive_abuse_signal'; end if;
  insert into public.pulse_abuse_signals(subject_user_id,subject_hash,signal_type,risk_score,source,metadata_redacted)
    values(p_user_id,p_subject_hash,p_signal_type,p_risk_score,p_source,coalesce(p_metadata_redacted,'{}'::jsonb)) returning id into signal_id;
  return signal_id;
end; $$;
revoke all on function public.pulse_ops_record_abuse_signal(uuid,text,text,numeric,text,jsonb) from public,anon,authenticated;
grant execute on function public.pulse_ops_record_abuse_signal(uuid,text,text,numeric,text,jsonb) to service_role;

create or replace function public.pulse_ops_apply_safety_restriction(p_user_id uuid,p_restriction text,p_reason_code text,p_expires_at timestamptz)
returns uuid language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE result_id uuid;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_user_id is null or p_restriction not in ('messaging','invites','posting','payments','login')
    or char_length(coalesce(p_reason_code,'')) not between 2 and 80
    or (p_expires_at is not null and p_expires_at<=now()) then raise exception 'invalid_safety_restriction'; end if;
  insert into public.pulse_account_safety_restrictions(user_id,restriction,reason_code,expires_at,issued_by)
    values(p_user_id,p_restriction,p_reason_code,p_expires_at,'automated_trust_safety') returning id into result_id;
  return result_id;
end; $$;
revoke all on function public.pulse_ops_apply_safety_restriction(uuid,text,text,timestamptz) from public,anon,authenticated;
grant execute on function public.pulse_ops_apply_safety_restriction(uuid,text,text,timestamptz) to service_role;

create or replace function public.pulse_assert_messaging_not_restricted()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if exists(select 1 from public.pulse_account_safety_restrictions r where r.user_id=new.sender_id
    and r.restriction='messaging' and r.revoked_at is null and (r.expires_at is null or r.expires_at>now())) then
    raise exception 'account_messaging_restricted' using errcode='42501';
  end if;
  return new;
end; $$;
drop trigger if exists pulse_message_safety_restriction_guard on public.messages;
create trigger pulse_message_safety_restriction_guard before insert on public.messages
  for each row execute function public.pulse_assert_messaging_not_restricted();
revoke all on function public.pulse_assert_messaging_not_restricted() from public,anon,authenticated;

create or replace function public.pulse_ops_create_incident(p_incident_key text,p_service_key text,p_severity text,p_title text,p_summary text default '')
returns uuid language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE incident_id uuid;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_incident_key !~ '^PULSE-[0-9]{6,12}$' or p_severity not in ('sev1','sev2','sev3','sev4')
    or char_length(btrim(coalesce(p_title,''))) not between 3 and 160 then raise exception 'invalid_incident'; end if;
  insert into public.pulse_ops_incidents(incident_key,service_key,severity,title,summary,created_by)
    values(p_incident_key,p_service_key,p_severity,btrim(p_title),left(coalesce(p_summary,''),8000),'automated_monitor') returning id into incident_id;
  insert into public.pulse_ops_incident_events(incident_id,event_type,note) values(incident_id,'created','Incident opened by monitored health signal.');
  return incident_id;
end; $$;
revoke all on function public.pulse_ops_create_incident(text,text,text,text,text) from public,anon,authenticated;
grant execute on function public.pulse_ops_create_incident(text,text,text,text,text) to service_role;

create or replace function public.pulse_ops_set_incident_state(p_incident_id uuid,p_state text,p_note text default '')
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE affected integer;
event_value text;
begin
  if coalesce(auth.role(),'')<>'service_role' and not exists(select 1 from public.pulse_platform_reviewers r where r.user_id=auth.uid() and r.reviewer_role='ops_admin') then
    raise exception 'ops_access_denied' using errcode='42501'; end if;
  if p_state not in ('acknowledged','mitigating','monitoring','resolved','closed') then raise exception 'invalid_incident_state'; end if;
  update public.pulse_ops_incidents set status=p_state,
    acknowledged_at=case when p_state='acknowledged' then coalesce(acknowledged_at,now()) else acknowledged_at end,
    resolved_at=case when p_state in ('resolved','closed') then coalesce(resolved_at,now()) else null end,
    updated_at=now() where id=p_incident_id and status not in ('closed');
  get diagnostics affected=row_count;
  if affected=1 then
    event_value:=case p_state when 'acknowledged' then 'acknowledged' when 'mitigating' then 'mitigating' when 'monitoring' then 'monitoring' when 'closed' then 'closed' else 'resolved' end;
    insert into public.pulse_ops_incident_events(incident_id,actor_id,event_type,note) values(p_incident_id,auth.uid(),event_value,left(coalesce(p_note,''),4000));
  end if;
  return affected=1;
end; $$;
revoke all on function public.pulse_ops_set_incident_state(uuid,text,text) from public,anon;
grant execute on function public.pulse_ops_set_incident_state(uuid,text,text) to authenticated,service_role;

-- Preserve append-only operational audit evidence.
create or replace function public.pulse_reject_audit_mutation()
returns trigger language plpgsql set search_path=public,pg_temp as $$
begin raise exception 'audit_rows_are_append_only'; end; $$;
drop trigger if exists pulse_ops_incident_events_immutable on public.pulse_ops_incident_events;
create trigger pulse_ops_incident_events_immutable before update or delete on public.pulse_ops_incident_events
  for each row execute function public.pulse_reject_audit_mutation();
drop trigger if exists pulse_abuse_signals_immutable on public.pulse_abuse_signals;
create trigger pulse_abuse_signals_immutable before update or delete on public.pulse_abuse_signals
  for each row execute function public.pulse_reject_audit_mutation();


-- Complete the self-service creative and billing account lifecycle. Only verified
-- provider events can add prepaid funds; campaign delivery can spend only reserved funds.
alter table public.pulse_ad_accounts add column if not exists provider_customer_ref text;
alter table public.pulse_ad_accounts add column if not exists prepaid_balance_minor bigint not null default 0 check(prepaid_balance_minor>=0);
alter table public.pulse_ad_accounts add column if not exists reserved_minor bigint not null default 0 check(reserved_minor>=0);
alter table public.pulse_ad_campaigns add column if not exists reserved_minor bigint not null default 0 check(reserved_minor>=0);
create table if not exists public.pulse_ad_billing_events (
  id bigint generated always as identity primary key,
  ad_account_id uuid not null references public.pulse_ad_accounts(id) on delete cascade,
  provider text not null check(provider='stripe'),
  provider_event_id text not null,
  amount_minor bigint not null check(amount_minor>0),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  verified_at timestamptz not null,
  created_at timestamptz not null default now(),
  unique(provider,provider_event_id)
);
alter table public.pulse_ad_billing_events enable row level security;
revoke all on public.pulse_ad_billing_events from public,anon,authenticated;
grant all on public.pulse_ad_billing_events to service_role;

create or replace function public.pulse_ads_activate_billing_account(p_business_id uuid,p_provider_customer_ref text)
returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_provider_customer_ref is null or char_length(p_provider_customer_ref) not between 3 and 160 then raise exception 'invalid_provider_customer_ref'; end if;
  update public.pulse_ad_accounts set provider_customer_ref=p_provider_customer_ref,status='active',updated_at=now()
    where business_id=p_business_id;
  return found;
end; $$;
revoke all on function public.pulse_ads_activate_billing_account(uuid,text) from public,anon,authenticated;
grant execute on function public.pulse_ads_activate_billing_account(uuid,text) to service_role;

create or replace function public.pulse_ads_fund_account(p_business_id uuid,p_provider_event_id text,p_amount_minor bigint,p_currency text)
returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE account_row public.pulse_ad_accounts%rowtype;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_provider_event_id is null or char_length(p_provider_event_id) not between 8 and 160
    or p_amount_minor not between 1 and 10000000000 or p_currency !~ '^[A-Z]{3}$' then raise exception 'invalid_ad_topup'; end if;
  select * into account_row from public.pulse_ad_accounts where business_id=p_business_id for update;
  if not found or account_row.status<>'active' or account_row.billing_currency<>p_currency then raise exception 'ad_billing_account_not_ready'; end if;
  insert into public.pulse_ad_billing_events(ad_account_id,provider,provider_event_id,amount_minor,currency,verified_at)
    values(account_row.id,'stripe',p_provider_event_id,p_amount_minor,p_currency,now()) on conflict(provider,provider_event_id) do nothing;
  if not found then return false; end if;
  update public.pulse_ad_accounts set prepaid_balance_minor=prepaid_balance_minor+p_amount_minor,updated_at=now() where id=account_row.id;
  return true;
end; $$;
revoke all on function public.pulse_ads_fund_account(uuid,text,bigint,text) from public,anon,authenticated;
grant execute on function public.pulse_ads_fund_account(uuid,text,bigint,text) to service_role;

create or replace function public.pulse_ads_add_creative(
  p_campaign_id uuid,p_format text,p_headline text,p_body text,p_media_path text,p_destination_url text,p_creative_sha256 text
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE business_value uuid; result_id uuid;
begin
  select business_id into business_value from public.pulse_ad_campaigns where id=p_campaign_id;
  if business_value is null or not public.is_business_member(business_value,'admin') then raise exception 'ad_campaign_access_denied' using errcode='42501'; end if;
  insert into public.pulse_ad_creatives(campaign_id,format,headline,body,media_path,destination_url,creative_sha256)
    values(p_campaign_id,p_format,btrim(p_headline),coalesce(p_body,''),p_media_path,p_destination_url,p_creative_sha256)
    returning id into result_id;
  return result_id;
end; $$;
revoke all on function public.pulse_ads_add_creative(uuid,text,text,text,text,text,text) from public,anon;
grant execute on function public.pulse_ads_add_creative(uuid,text,text,text,text,text,text) to authenticated;

create or replace function public.pulse_ads_campaign_report(p_campaign_id uuid)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
DECLARE business_value uuid; result jsonb;
begin
  select business_id into business_value from public.pulse_ad_campaigns where id=p_campaign_id;
  if business_value is null or not public.is_business_member(business_value,'analyst') then raise exception 'ad_campaign_access_denied' using errcode='42501'; end if;
  select jsonb_build_object(
    'campaign_id',c.id,'status',c.status,'currency',c.currency,'budget_minor',c.budget_minor,
    'spent_minor',c.spent_minor,'impressions',(select count(*) from public.pulse_ad_delivery_events e where e.campaign_id=c.id and e.event_type='impression' and e.event_status='accepted'),
    'clicks',(select count(*) from public.pulse_ad_delivery_events e where e.campaign_id=c.id and e.event_type='click' and e.event_status='accepted'),
    'conversions',(select count(*) from public.pulse_ad_delivery_events e where e.campaign_id=c.id and e.event_type='conversion' and e.event_status='accepted'),
    'filtered_events',(select count(*) from public.pulse_ad_delivery_events e where e.campaign_id=c.id and e.event_status='filtered'),
    'ctr',(select coalesce(count(*) filter(where event_type='click')::numeric/nullif(count(*) filter(where event_type='impression'),0),0) from public.pulse_ad_delivery_events e where e.campaign_id=c.id and e.event_status='accepted')
  ) into result from public.pulse_ad_campaigns c where c.id=p_campaign_id;
  return result;
end; $$;
revoke all on function public.pulse_ads_campaign_report(uuid) from public,anon;
grant execute on function public.pulse_ads_campaign_report(uuid) to authenticated;

-- Reserve campaign budget at activation; pauses return unspent reserved funds.
create or replace function public.pulse_ads_set_campaign_state(p_campaign_id uuid,p_state text)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE c public.pulse_ad_campaigns%rowtype; a public.pulse_ad_accounts%rowtype; affected integer; unused bigint;
begin
  select * into c from public.pulse_ad_campaigns where id=p_campaign_id for update;
  if not found or not public.is_business_member(c.business_id,'admin') then raise exception 'ad_campaign_access_denied' using errcode='42501'; end if;
  select * into a from public.pulse_ad_accounts where id=c.ad_account_id for update;
  if p_state='active' and c.status in ('approved','paused') then
    unused:=c.budget_minor-c.spent_minor;
    if a.prepaid_balance_minor<unused then raise exception 'ad_account_insufficient_prepaid_balance'; end if;
    update public.pulse_ad_accounts set prepaid_balance_minor=prepaid_balance_minor-unused,reserved_minor=reserved_minor+unused,updated_at=now() where id=a.id;
    update public.pulse_ad_campaigns set status='active',reserved_minor=unused,starts_at=coalesce(starts_at,now()),updated_at=now() where id=p_campaign_id;
    return true;
  elsif p_state='paused' and c.status='active' then
    unused:=greatest(c.reserved_minor,0);
    update public.pulse_ad_accounts set prepaid_balance_minor=prepaid_balance_minor+unused,reserved_minor=greatest(reserved_minor-unused,0),updated_at=now() where id=a.id;
    update public.pulse_ad_campaigns set status='paused',reserved_minor=0,updated_at=now() where id=p_campaign_id;
    return true;
  end if;
  return false;
end; $$;
revoke all on function public.pulse_ads_set_campaign_state(uuid,text) from public,anon;
grant execute on function public.pulse_ads_set_campaign_state(uuid,text) to authenticated;

-- Update delivery charging to consume only the reservation attached to the campaign.
create or replace function public.pulse_ads_record_delivery_event(
  p_campaign_id uuid,p_creative_id uuid,p_event_type text,p_viewer_id uuid,p_device_hash text,p_idempotency_key uuid
) returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE c public.pulse_ad_campaigns%rowtype; account_row public.pulse_ad_accounts%rowtype;
charge_value bigint:=0; fraud_value numeric(5,2):=0; daily_spend bigint; existing public.pulse_ad_delivery_events%rowtype; result_status text:='accepted';
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_event_type not in ('impression','click','conversion') or p_idempotency_key is null then raise exception 'invalid_ad_event'; end if;
  select * into existing from public.pulse_ad_delivery_events where campaign_id=p_campaign_id and idempotency_key=p_idempotency_key;
  if found then return jsonb_build_object('status','duplicate','charged_minor',existing.charged_minor); end if;
  select * into c from public.pulse_ad_campaigns where id=p_campaign_id for update;
  if not found or c.status<>'active' or (c.starts_at is not null and c.starts_at>now()) or (c.ends_at is not null and c.ends_at<=now()) then raise exception 'campaign_not_deliverable'; end if;
  if not exists(select 1 from public.pulse_ad_creatives where id=p_creative_id and campaign_id=p_campaign_id and status='approved') then raise exception 'creative_not_approved'; end if;
  if p_device_hash is not null and p_device_hash !~ '^[0-9a-f]{64}$' then raise exception 'invalid_device_hash'; end if;
  if p_viewer_id is not null then
    select least(100,count(*)*10)::numeric into fraud_value from public.pulse_ad_delivery_events
      where campaign_id=p_campaign_id and viewer_id=p_viewer_id and occurred_at>now()-interval '1 hour' and event_status='accepted';
  end if;
  if fraud_value>=80 then result_status:='filtered';
  elsif p_event_type='impression' then charge_value:=greatest(1,ceil(c.cpm_minor::numeric/1000)::bigint);
  elsif p_event_type='click' then
    if p_viewer_id is null or not exists(select 1 from public.pulse_ad_delivery_events where campaign_id=p_campaign_id and creative_id=p_creative_id and viewer_id=p_viewer_id and event_type='impression' and event_status='accepted' and occurred_at>now()-interval '24 hours') then result_status:='filtered';
    else charge_value:=c.cpc_minor; end if;
  end if;
  select coalesce(sum(charged_minor),0) into daily_spend from public.pulse_ad_delivery_events
    where campaign_id=p_campaign_id and occurred_at>=date_trunc('day',now()) and event_status='accepted';
  if result_status='accepted' and ((c.daily_budget_minor is not null and daily_spend+charge_value>c.daily_budget_minor)
    or charge_value>greatest(c.reserved_minor,0)) then result_status:='budget_exhausted'; charge_value:=0; end if;
  select * into account_row from public.pulse_ad_accounts where id=c.ad_account_id for update;
  if charge_value>account_row.reserved_minor then result_status:='budget_exhausted'; charge_value:=0; end if;
  insert into public.pulse_ad_delivery_events(campaign_id,creative_id,event_type,viewer_id,device_hash,idempotency_key,charged_minor,currency,fraud_score,event_status)
    values(p_campaign_id,p_creative_id,p_event_type,p_viewer_id,p_device_hash,p_idempotency_key,charge_value,c.currency,fraud_value,result_status);
  if result_status='accepted' and charge_value>0 then
    update public.pulse_ad_accounts set reserved_minor=reserved_minor-charge_value,updated_at=now() where id=account_row.id;
    update public.pulse_ad_campaigns set spent_minor=spent_minor+charge_value,reserved_minor=greatest(reserved_minor-charge_value,0),updated_at=now(),status=case when spent_minor+charge_value>=budget_minor then 'completed' else status end where id=p_campaign_id;
    if (select status from public.pulse_ad_campaigns where id=p_campaign_id)='completed' then
      update public.pulse_ad_accounts set prepaid_balance_minor=prepaid_balance_minor+(select reserved_minor from public.pulse_ad_campaigns where id=p_campaign_id),
        reserved_minor=greatest(reserved_minor-(select reserved_minor from public.pulse_ad_campaigns where id=p_campaign_id),0),updated_at=now() where id=account_row.id;
      update public.pulse_ad_campaigns set reserved_minor=0 where id=p_campaign_id;
    end if;
  elsif result_status='budget_exhausted' then
    update public.pulse_ad_accounts set prepaid_balance_minor=prepaid_balance_minor+greatest(c.reserved_minor,0),reserved_minor=greatest(reserved_minor-greatest(c.reserved_minor,0),0),updated_at=now() where id=account_row.id;
    update public.pulse_ad_campaigns set status='completed',reserved_minor=0,updated_at=now() where id=p_campaign_id;
  end if;
  return jsonb_build_object('status',result_status,'charged_minor',charge_value,'currency',c.currency,'fraud_score',fraud_value);
end; $$;
revoke all on function public.pulse_ads_record_delivery_event(uuid,uuid,text,uuid,text,uuid) from public,anon,authenticated;
grant execute on function public.pulse_ads_record_delivery_event(uuid,uuid,text,uuid,text,uuid) to service_role;



-- =============================================================================
-- Final hardening for 1.0.0: balanced ledger, safe escrow gating, version-bound
-- Mini App grants, server-enforced support/feedback limits and ops bootstrap.
-- =============================================================================

-- A wallet transaction is not valid unless it balances exactly at commit time.
create or replace function public.pulse_wallet_assert_transaction_balanced()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE txn_id uuid; debit_total numeric; credit_total numeric; entry_count integer; currency_count integer;
begin
  if tg_table_name='pulse_wallet_transactions' then txn_id:=new.id; else txn_id:=new.transaction_id; end if;
  select count(*),coalesce(sum(amount_minor) filter(where entry_side='debit'),0),
    coalesce(sum(amount_minor) filter(where entry_side='credit'),0),count(distinct currency)
    into entry_count,debit_total,credit_total,currency_count
    from public.pulse_wallet_entries where transaction_id=txn_id;
  if entry_count<2 or debit_total<>credit_total or currency_count<>1 then
    raise exception 'wallet_transaction_unbalanced';
  end if;
  return null;
end; $$;
drop trigger if exists pulse_wallet_transaction_balanced_from_txn on public.pulse_wallet_transactions;
create constraint trigger pulse_wallet_transaction_balanced_from_txn
  after insert on public.pulse_wallet_transactions deferrable initially deferred
  for each row execute function public.pulse_wallet_assert_transaction_balanced();
drop trigger if exists pulse_wallet_transaction_balanced_from_entry on public.pulse_wallet_entries;
create constraint trigger pulse_wallet_transaction_balanced_from_entry
  after insert on public.pulse_wallet_entries deferrable initially deferred
  for each row execute function public.pulse_wallet_assert_transaction_balanced();

drop trigger if exists pulse_wallet_transactions_immutable on public.pulse_wallet_transactions;
create trigger pulse_wallet_transactions_immutable before update or delete on public.pulse_wallet_transactions
  for each row execute function public.guard_pulse_wallet_ledger_immutable();

-- Make escrow accounts referentially consistent and prevent direct account creation.
do $$ begin
  if not exists(select 1 from pg_constraint where conname='pulse_wallet_accounts_escrow_id_uq') then
    alter table public.pulse_wallet_accounts add constraint pulse_wallet_accounts_escrow_id_uq unique(escrow_id);
  end if;
  if not exists(select 1 from pg_constraint where conname='pulse_wallet_accounts_escrow_fk') then
    alter table public.pulse_wallet_accounts add constraint pulse_wallet_accounts_escrow_fk
      foreign key(escrow_id) references public.pulse_wallet_escrows(id) on delete restrict;
  end if;
end $$;

create or replace function public.pulse_wallet_resolve_escrow(p_escrow_id uuid,p_action text,p_idempotency_key text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE escrow_row public.pulse_wallet_escrows%rowtype; runtime_row public.pulse_wallet_runtime%rowtype;
escrow_account uuid; target_account uuid; txn uuid; req_hash text; target_user uuid;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  select * into runtime_row from public.pulse_wallet_runtime where singleton=true;
  if not runtime_row.escrow_enabled or not runtime_row.legal_review_passed or not runtime_row.psp_live_acceptance_passed then
    raise exception 'wallet_escrow_not_enabled';
  end if;
  if p_action not in ('release','refund') or coalesce(p_idempotency_key,'') !~ '^[A-Za-z0-9._:-]{8,128}$' then raise exception 'invalid_escrow_resolution'; end if;
  req_hash:=encode(digest(p_escrow_id::text||'|'||p_action,'sha256'),'hex');
  select id into txn from public.pulse_wallet_transactions where actor_user_id=auth.uid() and idempotency_key=p_idempotency_key;
  if txn is not null then
    if (select request_hash from public.pulse_wallet_transactions where id=txn)<>req_hash then raise exception 'idempotency_key_reused_with_different_request'; end if;
    return txn;
  end if;
  select * into escrow_row from public.pulse_wallet_escrows where id=p_escrow_id for update;
  if not found or escrow_row.status<>'locked' or escrow_row.payer_user_id<>auth.uid() then raise exception 'escrow_resolution_denied' using errcode='42501'; end if;
  if p_action='release' and escrow_row.expires_at<=now() then raise exception 'escrow_expired_use_refund'; end if;
  if p_action='release' then target_user:=escrow_row.payee_user_id; else target_user:=escrow_row.payer_user_id; end if;
  select id into escrow_account from public.pulse_wallet_accounts where account_type='escrow' and escrow_id=p_escrow_id;
  insert into public.pulse_wallet_accounts(account_type,user_id,currency,normal_balance)
    values('user',target_user,escrow_row.currency,'credit') on conflict(user_id,currency) where account_type='user' do nothing;
  select id into target_account from public.pulse_wallet_accounts where account_type='user' and user_id=target_user and currency=escrow_row.currency;
  perform 1 from public.pulse_wallet_accounts where id in (escrow_account,target_account) order by id for update;
  insert into public.pulse_wallet_transactions(transaction_type,actor_user_id,idempotency_key,request_hash,currency,amount_minor,reference_id)
    values(case when p_action='release' then 'escrow_release' else 'escrow_refund' end,auth.uid(),p_idempotency_key,req_hash,escrow_row.currency,escrow_row.amount_minor,p_escrow_id)
    returning id into txn;
  insert into public.pulse_wallet_entries(transaction_id,account_id,entry_side,amount_minor,currency)
    values(txn,escrow_account,'debit',escrow_row.amount_minor,escrow_row.currency),(txn,target_account,'credit',escrow_row.amount_minor,escrow_row.currency);
  update public.pulse_wallet_escrows set status=case when p_action='release' then 'released' else 'refunded' end,resolved_at=now() where id=p_escrow_id;
  return txn;
end; $$;
revoke all on function public.pulse_wallet_resolve_escrow(uuid,text,text) from public,anon;
grant execute on function public.pulse_wallet_resolve_escrow(uuid,text,text) to authenticated;

-- Wallet transfers now lock both accounts in deterministic order and reject frozen accounts.
create or replace function public.pulse_wallet_transfer(p_to_user_id uuid,p_amount_minor bigint,p_currency text,p_idempotency_key text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE runtime_row public.pulse_wallet_runtime%rowtype; from_account uuid; to_account uuid; txn uuid;
available bigint; req_hash text;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  select * into runtime_row from public.pulse_wallet_runtime where singleton=true;
  if not runtime_row.transfers_enabled or not runtime_row.legal_review_passed or not runtime_row.psp_live_acceptance_passed then raise exception 'wallet_transfers_not_enabled'; end if;
  if p_to_user_id is null or p_to_user_id=auth.uid() or p_amount_minor not between 1 and 1000000000
    or p_currency !~ '^[A-Z]{3}$' or coalesce(p_idempotency_key,'') !~ '^[A-Za-z0-9._:-]{8,128}$' then raise exception 'invalid_wallet_transfer'; end if;
  req_hash:=encode(digest(auth.uid()::text||'|'||p_to_user_id::text||'|'||p_amount_minor::text||'|'||p_currency,'sha256'),'hex');
  select id into txn from public.pulse_wallet_transactions where actor_user_id=auth.uid() and idempotency_key=p_idempotency_key;
  if txn is not null then
    if (select request_hash from public.pulse_wallet_transactions where id=txn)<>req_hash then raise exception 'idempotency_key_reused_with_different_request'; end if;
    return txn;
  end if;
  insert into public.pulse_wallet_accounts(account_type,user_id,currency,normal_balance) values('user',auth.uid(),p_currency,'credit') on conflict(user_id,currency) where account_type='user' do nothing;
  insert into public.pulse_wallet_accounts(account_type,user_id,currency,normal_balance) values('user',p_to_user_id,p_currency,'credit') on conflict(user_id,currency) where account_type='user' do nothing;
  select id into from_account from public.pulse_wallet_accounts where account_type='user' and user_id=auth.uid() and currency=p_currency;
  select id into to_account from public.pulse_wallet_accounts where account_type='user' and user_id=p_to_user_id and currency=p_currency;
  perform 1 from public.pulse_wallet_accounts where id in (from_account,to_account) order by id for update;
  if exists(select 1 from public.pulse_wallet_accounts where id in (from_account,to_account) and status<>'active') then raise exception 'wallet_account_not_active'; end if;
  select public.pulse_wallet_balance(from_account) into available;
  if available<p_amount_minor then raise exception 'insufficient_wallet_balance'; end if;
  insert into public.pulse_wallet_transactions(transaction_type,actor_user_id,idempotency_key,request_hash,currency,amount_minor)
    values('p2p_transfer',auth.uid(),p_idempotency_key,req_hash,p_currency,p_amount_minor) returning id into txn;
  insert into public.pulse_wallet_entries(transaction_id,account_id,entry_side,amount_minor,currency)
    values(txn,from_account,'debit',p_amount_minor,p_currency),(txn,to_account,'credit',p_amount_minor,p_currency);
  return txn;
end; $$;
revoke all on function public.pulse_wallet_transfer(uuid,bigint,text,text) from public,anon;
grant execute on function public.pulse_wallet_transfer(uuid,bigint,text,text) to authenticated;

-- Bind grants to an immutable manifest version; old unbound grants are revoked.
do $$ begin
  if not exists(select 1 from pg_constraint where conname='pulse_mini_app_launch_version_fk') then
    alter table public.pulse_mini_app_launch_grants add constraint pulse_mini_app_launch_version_fk
      foreign key(version_id) references public.pulse_mini_app_versions(id) on delete restrict;
  end if;
end $$;
create index if not exists pulse_mini_app_launch_version_idx on public.pulse_mini_app_launch_grants(version_id) where revoked_at is null;
update public.pulse_mini_app_launch_grants set revoked_at=coalesce(revoked_at,now()) where version_id is null and revoked_at is null;

-- Narrow authenticated rate limiter. Arbitrary service scopes remain service_role-only.
create or replace function public.pulse_consume_user_rate_limit(p_scope text,p_limit integer,p_window_seconds integer)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE subject_hash text; bucket timestamptz; allowed boolean:=false;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if p_scope not in ('recommendation.feedback','support.ticket.create','support.ticket.message')
    or p_limit not between 1 and 1000 or p_window_seconds not between 1 and 86400 then raise exception 'invalid_user_rate_limit'; end if;
  subject_hash:=encode(digest(auth.uid()::text,'sha256'),'hex');
  bucket:=to_timestamp(floor(extract(epoch from clock_timestamp())/p_window_seconds)*p_window_seconds);
  insert into public.pulse_rate_limit_buckets(scope,subject_hash,window_start,request_count)
    values(p_scope,subject_hash,bucket,1)
    on conflict(scope,subject_hash) do update set
      window_start=case when pulse_rate_limit_buckets.window_start<excluded.window_start then excluded.window_start else pulse_rate_limit_buckets.window_start end,
      request_count=case when pulse_rate_limit_buckets.window_start<excluded.window_start then 1 else pulse_rate_limit_buckets.request_count+1 end,
      updated_at=clock_timestamp()
    where pulse_rate_limit_buckets.window_start<excluded.window_start or pulse_rate_limit_buckets.request_count<p_limit
    returning true into allowed;
  return coalesce(allowed,false);
end; $$;
revoke all on function public.pulse_consume_user_rate_limit(text,integer,integer) from public,anon;
grant execute on function public.pulse_consume_user_rate_limit(text,integer,integer) to authenticated;

-- No client may forge model feedback or model output. Feedback enters through a rate-limited RPC.
revoke insert on public.pulse_recommendation_feedback_events from public,anon,authenticated;
create or replace function public.pulse_record_recommendation_feedback(
  p_post_id uuid,p_event_type text,p_surface text,p_dwell_ms integer,p_idempotency_key uuid
) returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE allowed boolean; exp_id uuid;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if p_event_type not in ('impression','dwell','skip','complete','like','comment','share','not_interested','report','hide_author')
    or p_surface not in ('feed','clips','discovery') or p_idempotency_key is null
    or (p_dwell_ms is not null and p_dwell_ms not between 0 and 3600000) then raise exception 'invalid_recommendation_feedback'; end if;
  if not exists(select 1 from public.social_posts p where p.id=p_post_id and public.can_view_social_post(p.id,auth.uid())) then raise exception 'post_not_accessible' using errcode='42501'; end if;
  select public.pulse_consume_user_rate_limit('recommendation.feedback',240,3600) into allowed;
  if not allowed then raise exception 'recommendation_feedback_rate_limited'; end if;
  select (public.pulse_assign_recommendation_experiment()->>'experiment_id')::uuid into exp_id;
  insert into public.pulse_recommendation_feedback_events(user_id,post_id,experiment_id,event_type,dwell_ms,idempotency_key,surface)
    values(auth.uid(),p_post_id,exp_id,p_event_type,p_dwell_ms,p_idempotency_key,p_surface) on conflict(user_id,idempotency_key) do nothing;
  return found;
end; $$;
revoke all on function public.pulse_record_recommendation_feedback(uuid,text,text,integer,uuid) from public,anon;
grant execute on function public.pulse_record_recommendation_feedback(uuid,text,text,integer,uuid) to authenticated;

-- A public Mini App must always be served from an approved immutable version.
create or replace function public.pulse_review_mini_app_version(p_version_id uuid,p_verdict text,p_reason_code text,p_notes text default '')
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE v public.pulse_mini_app_versions%rowtype; latest_id uuid; new_app_status text;
begin
  if coalesce(auth.role(),'')<>'service_role' and not exists(select 1 from public.pulse_platform_reviewers r where r.user_id=auth.uid() and r.reviewer_role in ('app_reviewer','trust_safety','ops_admin')) then raise exception 'mini_app_review_forbidden' using errcode='42501'; end if;
  if p_verdict not in ('approved','rejected','suspended') or p_reason_code not in ('safe','permission_overreach','privacy_policy_missing','origin_mismatch','malware_suspected','misleading','other') then raise exception 'invalid_review_verdict'; end if;
  select * into v from public.pulse_mini_app_versions where id=p_version_id for update;
  if not found then return false; end if;
  update public.pulse_mini_app_versions set review_status=p_verdict,reviewed_by=auth.uid(),reviewed_at=now(),review_note=left(coalesce(p_notes,''),2000) where id=p_version_id;
  select id into latest_id from public.pulse_mini_app_versions where app_id=v.app_id order by version_number desc limit 1;
  select case when a.is_public then case when latest_id=v.id and p_verdict='approved' then 'approved' else 'pending_review' end else 'private' end
    into new_app_status from public.pulse_mini_apps a where a.id=v.app_id;
  update public.pulse_mini_apps set review_status=new_app_status,updated_at=now() where id=v.app_id;
  insert into public.pulse_mini_app_review_events(app_id,version_id,reviewer_id,verdict,reason_code,notes)
    values(v.app_id,v.id,auth.uid(),p_verdict,p_reason_code,left(coalesce(p_notes,''),2000));
  if p_verdict in ('rejected','suspended') then update public.pulse_mini_app_launch_grants set revoked_at=coalesce(revoked_at,now()) where app_id=v.app_id and revoked_at is null; end if;
  return true;
end; $$;
revoke all on function public.pulse_review_mini_app_version(uuid,text,text,text) from public,anon;
grant execute on function public.pulse_review_mini_app_version(uuid,text,text,text) to authenticated,service_role;

-- Avoid treating support tickets as a public write endpoint: first ticket and follow-ups are rate limited.
create or replace function public.pulse_support_create_ticket(p_category text,p_subject text,p_description text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE result_id uuid; allowed boolean;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if p_category not in ('account','billing','privacy','abuse','bug','other')
    or char_length(btrim(coalesce(p_subject,''))) not between 3 and 140
    or char_length(btrim(coalesce(p_description,''))) not between 10 and 8000 then raise exception 'invalid_support_ticket'; end if;
  select public.pulse_consume_user_rate_limit('support.ticket.create',5,86400) into allowed;
  if not allowed then raise exception 'support_ticket_rate_limited'; end if;
  insert into public.pulse_support_tickets(requester_id,category,subject,description)
    values(auth.uid(),p_category,btrim(p_subject),btrim(p_description)) returning id into result_id;
  return result_id;
end; $$;
revoke insert on public.pulse_support_tickets from public,anon,authenticated;
grant select on public.pulse_support_tickets to authenticated;
revoke all on function public.pulse_support_create_ticket(text,text,text) from public,anon;
grant execute on function public.pulse_support_create_ticket(text,text,text) to authenticated;




-- User support follow-ups are limited as well; staff-only notes stay service-role only.
create or replace function public.pulse_support_add_message(p_ticket_id uuid,p_body text)
returns bigint language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE msg_id bigint; ticket_row public.pulse_support_tickets%rowtype; allowed boolean;
begin
  if auth.uid() is null or char_length(btrim(coalesce(p_body,''))) not between 1 and 8000 then raise exception 'invalid_support_message'; end if;
  select * into ticket_row from public.pulse_support_tickets where id=p_ticket_id and requester_id=auth.uid() for update;
  if not found or ticket_row.status in ('resolved','closed') then raise exception 'support_ticket_not_writable' using errcode='42501'; end if;
  select public.pulse_consume_user_rate_limit('support.ticket.message',30,3600) into allowed;
  if not allowed then raise exception 'support_message_rate_limited'; end if;
  insert into public.pulse_support_ticket_messages(ticket_id,author_id,is_staff_note,body) values(p_ticket_id,auth.uid(),false,btrim(p_body)) returning id into msg_id;
  update public.pulse_support_tickets set status=case when status='waiting_user' then 'in_progress' else status end,updated_at=now() where id=p_ticket_id;
  return msg_id;
end; $$;
revoke all on function public.pulse_support_add_message(uuid,text) from public,anon;
grant execute on function public.pulse_support_add_message(uuid,text) to authenticated;

-- Bootstrap known service inventory; these rows describe checks to be emitted by deployed monitors.
insert into public.pulse_ops_services(service_key,display_name,criticality) values
 ('auth','Authentication','tier0'),('messaging-api','Messaging API','tier0'),('postgres','Supabase PostgreSQL','tier0'),
 ('storage','Supabase Storage','tier1'),('realtime','Supabase Realtime','tier1'),('push','Push notifications','tier1'),
 ('calls','WebRTC / LiveKit','tier1'),('commerce','Payments and commerce','tier1'),('ads','Advertising delivery','tier2'),
 ('mini-app-api','Mini App API','tier2'),('recommendations','Recommendation service','tier2'),('support','Support desk','tier2')
on conflict(service_key) do update set display_name=excluded.display_name,criticality=excluded.criticality;

create or replace function public.pulse_ops_record_health_check(
  p_service_key text,p_check_name text,p_status text,p_latency_ms integer,p_region text,p_details_redacted jsonb default '{}'
) returns uuid language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE check_id uuid; failures integer; incident_value uuid; incident_key_value text; on_call record;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_status not in ('ok','degraded','failed','unknown') or char_length(coalesce(p_check_name,'')) not between 2 and 100
    or (p_latency_ms is not null and p_latency_ms not between 0 and 600000)
    or public.pulse_json_has_prohibited_personal_feature(coalesce(p_details_redacted,'{}'::jsonb)) then raise exception 'invalid_health_check'; end if;
  if not exists(select 1 from public.pulse_ops_services where service_key=p_service_key and enabled) then raise exception 'unknown_or_disabled_service'; end if;
  insert into public.pulse_ops_health_checks(service_key,check_name,status,latency_ms,region,details_redacted)
    values(p_service_key,p_check_name,p_status,p_latency_ms,left(coalesce(p_region,'global'),40),coalesce(p_details_redacted,'{}'::jsonb)) returning id into check_id;
  if p_status='failed' then
    select count(*) into failures from public.pulse_ops_health_checks
      where service_key=p_service_key and check_name=p_check_name and status='failed' and checked_at>now()-interval '5 minutes';
    if failures>=3 and not exists(select 1 from public.pulse_ops_incidents where service_key=p_service_key and status not in ('resolved','closed') and created_at>now()-interval '30 minutes') then
      incident_key_value:='PULSE-'||to_char(clock_timestamp(),'YYMMDDHH24MI')||lpad((floor(random()*100)::integer)::text,2,'0');
      insert into public.pulse_ops_incidents(incident_key,service_key,severity,title,summary,created_by)
        values(incident_key_value,p_service_key,'sev2','Repeated health check failures: '||p_service_key,
          'Three or more failed checks for '||p_check_name||' during the preceding five minutes. Details are redacted; inspect the monitoring provider.', 'automated_monitor')
        returning id into incident_value;
      insert into public.pulse_ops_incident_events(incident_id,event_type,note)
        values(incident_value,'created','Automatically opened after repeated failed health checks.');
      for on_call in select distinct primary_user_id as user_id from public.pulse_ops_on_call_rotations
        where service_key=p_service_key and starts_at<=now() and ends_at>now() union
        select distinct secondary_user_id from public.pulse_ops_on_call_rotations
        where service_key=p_service_key and secondary_user_id is not null and starts_at<=now() and ends_at>now()
      loop
        insert into public.pulse_ops_escalations(incident_id,target_user_id,escalation_level,channel)
          values(incident_value,on_call.user_id,1,'webhook') on conflict do nothing;
      end loop;
    end if;
  end if;
  return check_id;
end; $$;
revoke all on function public.pulse_ops_record_health_check(text,text,text,integer,text,jsonb) from public,anon,authenticated;
grant execute on function public.pulse_ops_record_health_check(text,text,text,integer,text,jsonb) to service_role;

create or replace function public.pulse_ops_escalate_unacknowledged(p_after_minutes integer default 10)
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE affected integer;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_after_minutes not between 1 and 120 then raise exception 'invalid_escalation_window'; end if;
  insert into public.pulse_ops_escalations(incident_id,target_user_id,escalation_level,channel)
  select i.id,coalesce(r.secondary_user_id,r.primary_user_id),2,'webhook'
  from public.pulse_ops_incidents i
  join lateral (select primary_user_id,secondary_user_id from public.pulse_ops_on_call_rotations r
    where r.service_key=i.service_key and r.starts_at<=now() and r.ends_at>now() order by r.starts_at desc limit 1) r on true
  where i.status='open' and i.severity in ('sev1','sev2') and i.created_at<now()-make_interval(mins=>p_after_minutes)
    and not exists(select 1 from public.pulse_ops_escalations e where e.incident_id=i.id and e.target_user_id=coalesce(r.secondary_user_id,r.primary_user_id) and e.escalation_level>=2)
  on conflict do nothing;
  get diagnostics affected=row_count;
  return affected;
end; $$;
revoke all on function public.pulse_ops_escalate_unacknowledged(integer) from public,anon,authenticated;
grant execute on function public.pulse_ops_escalate_unacknowledged(integer) to service_role;

-- External model service publishes only scored candidates for an approved model.
create or replace function public.pulse_recommendation_publish_candidates(p_model_id uuid,p_candidates jsonb)
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE item jsonb; inserted_count integer:=0; expires_value timestamptz;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if jsonb_typeof(p_candidates)<>'array' or jsonb_array_length(p_candidates)>500 then raise exception 'invalid_candidate_batch'; end if;
  if not exists(select 1 from public.pulse_recommendation_models where id=p_model_id and status in ('approved','active')) then raise exception 'recommendation_model_not_approved'; end if;
  for item in select value from jsonb_array_elements(p_candidates) loop
    if coalesce(item->>'user_id','') !~ '^[0-9a-fA-F-]{36}$' or coalesce(item->>'post_id','') !~ '^[0-9a-fA-F-]{36}$'
      or coalesce(item->>'score','') !~ '^-?[0-9]+(\.[0-9]{1,8})?$'
      or coalesce(item->>'reason_code','personalized') not in ('personalized','followed_creator','fresh','explore') then raise exception 'invalid_recommendation_candidate'; end if;
    expires_value:=now()+interval '24 hours';
    insert into public.pulse_recommendation_candidates(user_id,post_id,model_id,score,reason_code,expires_at)
      select (item->>'user_id')::uuid,(item->>'post_id')::uuid,p_model_id,(item->>'score')::numeric,
        coalesce(item->>'reason_code','personalized'),expires_value
      where exists(select 1 from public.social_posts p where p.id=(item->>'post_id')::uuid and p.moderation_status='visible')
    on conflict(user_id,post_id,model_id) do update set score=excluded.score,reason_code=excluded.reason_code,generated_at=now(),expires_at=excluded.expires_at;
    if found then inserted_count:=inserted_count+1; end if;
  end loop;
  return inserted_count;
end; $$;
revoke all on function public.pulse_recommendation_publish_candidates(uuid,jsonb) from public,anon,authenticated;
grant execute on function public.pulse_recommendation_publish_candidates(uuid,jsonb) to service_role;

create or replace function public.pulse_ads_request_account(p_business_id uuid,p_currency text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE result_id uuid;
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'admin') then raise exception 'business_access_denied' using errcode='42501'; end if;
  if p_currency !~ '^[A-Z]{3}$' then raise exception 'invalid_ad_currency'; end if;
  insert into public.pulse_ad_accounts(business_id,billing_currency,status)
    values(p_business_id,p_currency,'pending_billing') on conflict(business_id) do update set updated_at=now()
    returning id into result_id;
  return result_id;
end; $$;
revoke all on function public.pulse_ads_request_account(uuid,text) from public,anon;
grant execute on function public.pulse_ads_request_account(uuid,text) to authenticated;




-- =============================================================================
-- Final service workflows: escrow disputes, support staff console, recommender
-- model approvals and operational reporting. External teams/services still needed.
-- =============================================================================

-- Escrow disputes freeze both parties' funds until a privileged, auditable decision.
create table if not exists public.pulse_wallet_escrow_disputes (
  id uuid primary key default gen_random_uuid(),
  escrow_id uuid not null unique references public.pulse_wallet_escrows(id) on delete restrict,
  opened_by uuid not null references auth.users(id) on delete restrict,
  reason_code text not null check(reason_code in ('not_received','not_as_described','unauthorized','other')),
  details text not null default '' check(char_length(details)<=4000),
  evidence_sha256 text check(evidence_sha256 is null or evidence_sha256 ~ '^[0-9a-f]{64}$'),
  status text not null default 'open' check(status in ('open','reviewing','released','refunded','rejected')),
  reviewer_id uuid references auth.users(id) on delete set null,
  decision_note text not null default '' check(char_length(decision_note)<=4000),
  created_at timestamptz not null default now(),
  resolved_at timestamptz
);
alter table public.pulse_wallet_escrow_disputes enable row level security;
create policy pulse_wallet_escrow_disputes_party_read on public.pulse_wallet_escrow_disputes for select to authenticated
  using(exists(select 1 from public.pulse_wallet_escrows e where e.id=escrow_id and (e.payer_user_id=auth.uid() or e.payee_user_id=auth.uid())));
revoke insert,update,delete on public.pulse_wallet_escrow_disputes from public,anon,authenticated;
grant select on public.pulse_wallet_escrow_disputes to authenticated;
grant all on public.pulse_wallet_escrow_disputes to service_role;
create unique index if not exists pulse_wallet_escrow_resolution_once_uq
  on public.pulse_wallet_transactions(reference_id) where reference_id is not null and transaction_type in ('escrow_release','escrow_refund');

create or replace function public.pulse_wallet_dispute_escrow(p_escrow_id uuid,p_reason_code text,p_details text default '',p_evidence_sha256 text default null)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE escrow_row public.pulse_wallet_escrows%rowtype; dispute_id uuid;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if p_reason_code not in ('not_received','not_as_described','unauthorized','other') or char_length(coalesce(p_details,''))>4000
    or (p_evidence_sha256 is not null and p_evidence_sha256 !~ '^[0-9a-f]{64}$') then raise exception 'invalid_escrow_dispute'; end if;
  select * into escrow_row from public.pulse_wallet_escrows where id=p_escrow_id for update;
  if not found or auth.uid() not in (escrow_row.payer_user_id,escrow_row.payee_user_id) or escrow_row.status<>'locked'
    or escrow_row.expires_at<=now() then raise exception 'escrow_dispute_not_allowed' using errcode='42501'; end if;
  insert into public.pulse_wallet_escrow_disputes(escrow_id,opened_by,reason_code,details,evidence_sha256)
    values(p_escrow_id,auth.uid(),p_reason_code,left(coalesce(p_details,''),4000),p_evidence_sha256) returning id into dispute_id;
  update public.pulse_wallet_escrows set status='disputed' where id=p_escrow_id;
  return dispute_id;
end; $$;
revoke all on function public.pulse_wallet_dispute_escrow(uuid,text,text,text) from public,anon;
grant execute on function public.pulse_wallet_dispute_escrow(uuid,text,text,text) to authenticated;

create or replace function public.pulse_wallet_resolve_escrow_dispute(p_dispute_id uuid,p_action text,p_note text default '')
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE d public.pulse_wallet_escrow_disputes%rowtype; e public.pulse_wallet_escrows%rowtype;
escrow_account uuid; target_account uuid; target_user uuid; txn uuid; req_hash text;
begin
  if coalesce(auth.role(),'')<>'service_role' and not exists(select 1 from public.pulse_platform_reviewers r where r.user_id=auth.uid() and r.reviewer_role in ('trust_safety','ops_admin','billing_ops')) then raise exception 'escrow_dispute_review_forbidden' using errcode='42501'; end if;
  if p_action not in ('release','refund') then raise exception 'invalid_escrow_dispute_resolution'; end if;
  select * into d from public.pulse_wallet_escrow_disputes where id=p_dispute_id for update;
  if not found or d.status not in ('open','reviewing') then raise exception 'escrow_dispute_not_open'; end if;
  select * into e from public.pulse_wallet_escrows where id=d.escrow_id for update;
  if not found or e.status<>'disputed' then raise exception 'escrow_not_disputed'; end if;
  if p_action='release' then target_user:=e.payee_user_id; else target_user:=e.payer_user_id; end if;
  select id into escrow_account from public.pulse_wallet_accounts where account_type='escrow' and escrow_id=e.id;
  insert into public.pulse_wallet_accounts(account_type,user_id,currency,normal_balance)
    values('user',target_user,e.currency,'credit') on conflict(user_id,currency) where account_type='user' do nothing;
  select id into target_account from public.pulse_wallet_accounts where account_type='user' and user_id=target_user and currency=e.currency;
  perform 1 from public.pulse_wallet_accounts where id in (escrow_account,target_account) order by id for update;
  req_hash:=encode(digest(e.id::text||'|'||p_action||'|dispute|'||d.id::text,'sha256'),'hex');
  insert into public.pulse_wallet_transactions(transaction_type,actor_user_id,idempotency_key,request_hash,currency,amount_minor,reference_id)
    values(case when p_action='release' then 'escrow_release' else 'escrow_refund' end,auth.uid(),
      'dispute:'||d.id::text,req_hash,e.currency,e.amount_minor,e.id) returning id into txn;
  insert into public.pulse_wallet_entries(transaction_id,account_id,entry_side,amount_minor,currency)
    values(txn,escrow_account,'debit',e.amount_minor,e.currency),(txn,target_account,'credit',e.amount_minor,e.currency);
  update public.pulse_wallet_escrows set status=case when p_action='release' then 'released' else 'refunded' end,resolved_at=now() where id=e.id;
  update public.pulse_wallet_escrow_disputes set status=case when p_action='release' then 'released' else 'refunded' end,
    reviewer_id=auth.uid(),decision_note=left(coalesce(p_note,''),4000),resolved_at=now() where id=d.id;
  return txn;
end; $$;
revoke all on function public.pulse_wallet_resolve_escrow_dispute(uuid,text,text) from public,anon,authenticated;
grant execute on function public.pulse_wallet_resolve_escrow_dispute(uuid,text,text) to service_role;

-- Staff roles are explicitly provisioned; account owners cannot self-assign platform roles.
alter table public.pulse_platform_reviewers drop constraint if exists pulse_platform_reviewers_reviewer_role_check;
alter table public.pulse_platform_reviewers add constraint pulse_platform_reviewers_reviewer_role_check
  check(reviewer_role in ('app_reviewer','ads_reviewer','trust_safety','ops_admin','support_agent','billing_ops'));

create or replace function public.pulse_support_staff_list_tickets(p_status text default null,p_limit integer default 50)
returns table(id uuid,requester_id uuid,category text,subject text,status text,priority text,assigned_to uuid,created_at timestamptz,updated_at timestamptz,first_response_at timestamptz)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
begin
  if coalesce(auth.role(),'')<>'service_role' and not exists(select 1 from public.pulse_platform_reviewers r where r.user_id=auth.uid() and r.reviewer_role in ('support_agent','billing_ops','trust_safety','ops_admin')) then raise exception 'support_staff_required' using errcode='42501'; end if;
  if p_status is not null and p_status not in ('open','triaged','waiting_user','in_progress','resolved','closed') then raise exception 'invalid_ticket_status'; end if;
  return query select t.id,t.requester_id,t.category,t.subject,t.status,t.priority,t.assigned_to,t.created_at,t.updated_at,t.first_response_at
    from public.pulse_support_tickets t where p_status is null or t.status=p_status
    order by case t.priority when 'urgent' then 0 when 'high' then 1 when 'normal' then 2 else 3 end,t.created_at asc
    limit least(greatest(coalesce(p_limit,50),1),200);
end; $$;
revoke all on function public.pulse_support_staff_list_tickets(text,integer) from public,anon;
grant execute on function public.pulse_support_staff_list_tickets(text,integer) to authenticated,service_role;

create or replace function public.pulse_support_staff_reply(p_ticket_id uuid,p_body text,p_internal_note boolean default false)
returns bigint language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE msg_id bigint; staff_ok boolean;
begin
  staff_ok:=coalesce(auth.role(),'')='service_role' or exists(select 1 from public.pulse_platform_reviewers r where r.user_id=auth.uid() and r.reviewer_role in ('support_agent','billing_ops','trust_safety','ops_admin'));
  if not staff_ok then raise exception 'support_staff_required' using errcode='42501'; end if;
  if char_length(btrim(coalesce(p_body,''))) not between 1 and 8000 then raise exception 'invalid_support_message'; end if;
  if not exists(select 1 from public.pulse_support_tickets where id=p_ticket_id and status not in ('resolved','closed') for update) then raise exception 'support_ticket_not_writable'; end if;
  insert into public.pulse_support_ticket_messages(ticket_id,author_id,is_staff_note,body)
    values(p_ticket_id,auth.uid(),coalesce(p_internal_note,false),btrim(p_body)) returning id into msg_id;
  if not p_internal_note then
    update public.pulse_support_tickets set first_response_at=coalesce(first_response_at,now()),status='waiting_user',updated_at=now() where id=p_ticket_id;
  end if;
  return msg_id;
end; $$;
revoke all on function public.pulse_support_staff_reply(uuid,text,boolean) from public,anon;
grant execute on function public.pulse_support_staff_reply(uuid,text,boolean) to authenticated,service_role;

create or replace function public.pulse_support_staff_update_ticket(p_ticket_id uuid,p_status text,p_priority text,p_assigned_to uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE staff_ok boolean;
begin
  staff_ok:=coalesce(auth.role(),'')='service_role' or exists(select 1 from public.pulse_platform_reviewers r where r.user_id=auth.uid() and r.reviewer_role in ('support_agent','billing_ops','trust_safety','ops_admin'));
  if not staff_ok then raise exception 'support_staff_required' using errcode='42501'; end if;
  if p_status not in ('open','triaged','waiting_user','in_progress','resolved','closed') or p_priority not in ('low','normal','high','urgent') then raise exception 'invalid_ticket_state'; end if;
  if p_assigned_to is not null and not exists(select 1 from public.pulse_platform_reviewers r where r.user_id=p_assigned_to and r.reviewer_role in ('support_agent','billing_ops','trust_safety','ops_admin')) then raise exception 'assignee_not_support_staff'; end if;
  update public.pulse_support_tickets set status=p_status,priority=p_priority,assigned_to=p_assigned_to,
    resolved_at=case when p_status in ('resolved','closed') then coalesce(resolved_at,now()) else null end,updated_at=now() where id=p_ticket_id;
  return found;
end; $$;
revoke all on function public.pulse_support_staff_update_ticket(uuid,text,text,uuid) from public,anon;
grant execute on function public.pulse_support_staff_update_ticket(uuid,text,text,uuid) to authenticated,service_role;

-- Model promotions require reviewed evaluation/safety evidence; model serving remains external.
create or replace function public.pulse_recommendation_review_model(p_model_id uuid,p_approved boolean,p_note text default '')
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE m public.pulse_recommendation_models%rowtype;
begin
  if coalesce(auth.role(),'')<>'service_role' and not exists(select 1 from public.pulse_platform_reviewers r where r.user_id=auth.uid() and r.reviewer_role in ('trust_safety','ops_admin')) then raise exception 'recommendation_model_review_forbidden' using errcode='42501'; end if;
  select * into m from public.pulse_recommendation_models where id=p_model_id for update;
  if not found or m.status not in ('staged','approved') then return false; end if;
  if p_approved and (
    not (m.offline_metrics ?& array['ndcg_at_10','recall_at_20','catalog_coverage','author_diversity'])
    or not (m.safety_metrics @> '{"sensitive_feature_scan_passed":true,"moderation_filter_passed":true,"exposure_caps_passed":true,"anti_gaming_passed":true}'::jsonb)
  ) then raise exception 'recommendation_model_evaluation_incomplete'; end if;
  update public.pulse_recommendation_models set status=case when p_approved then 'approved' else 'rejected' end,
    approved_by=case when p_approved then coalesce(auth.uid()::text,'service_role') else null end,
    approved_at=case when p_approved then now() else null end,
    safety_metrics=safety_metrics||jsonb_build_object('review_note',left(coalesce(p_note,''),1000),'reviewed_at',now())
    where id=p_model_id;
  return true;
end; $$;
revoke all on function public.pulse_recommendation_review_model(uuid,boolean,text) from public,anon;
grant execute on function public.pulse_recommendation_review_model(uuid,boolean,text) to authenticated,service_role;

create or replace function public.pulse_recommendation_activate_model(p_model_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE m public.pulse_recommendation_models%rowtype;
begin
  if coalesce(auth.role(),'')<>'service_role' and not exists(select 1 from public.pulse_platform_reviewers r where r.user_id=auth.uid() and r.reviewer_role='ops_admin') then raise exception 'recommendation_model_activation_forbidden' using errcode='42501'; end if;
  select * into m from public.pulse_recommendation_models where id=p_model_id for update;
  if not found or m.status<>'approved' then raise exception 'recommendation_model_not_approved'; end if;
  update public.pulse_recommendation_models set status='deprecated' where status='active' and id<>p_model_id;
  update public.pulse_recommendation_models set status='active' where id=p_model_id;
  return true;
end; $$;
revoke all on function public.pulse_recommendation_activate_model(uuid) from public,anon;
grant execute on function public.pulse_recommendation_activate_model(uuid) to authenticated,service_role;

create or replace function public.pulse_ops_get_dashboard(p_hours integer default 24)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
DECLARE result_value jsonb;
begin
  if coalesce(auth.role(),'')<>'service_role' and not exists(select 1 from public.pulse_platform_reviewers r where r.user_id=auth.uid() and r.reviewer_role='ops_admin') then raise exception 'ops_dashboard_forbidden' using errcode='42501'; end if;
  if p_hours not between 1 and 168 then raise exception 'invalid_dashboard_window'; end if;
  select jsonb_build_object(
    'window_hours',p_hours,
    'services',(select coalesce(jsonb_agg(jsonb_build_object('service_key',s.service_key,'display_name',s.display_name,'criticality',s.criticality,
      'last_status',h.status,'last_checked_at',h.checked_at,'latency_ms',h.latency_ms) order by s.criticality,s.service_key),'[]'::jsonb)
      from public.pulse_ops_services s left join lateral (select status,checked_at,latency_ms from public.pulse_ops_health_checks x where x.service_key=s.service_key order by checked_at desc limit 1) h on true where s.enabled),
    'open_incidents',(select count(*) from public.pulse_ops_incidents where status not in ('resolved','closed')),
    'incidents',(select coalesce(jsonb_agg(jsonb_build_object('incident_key',incident_key,'service_key',service_key,'severity',severity,'status',status,'title',title,'created_at',created_at) order by created_at desc),'[]'::jsonb) from public.pulse_ops_incidents where created_at>now()-make_interval(hours=>p_hours)),
    'failed_checks',(select count(*) from public.pulse_ops_health_checks where checked_at>now()-make_interval(hours=>p_hours) and status='failed'),
    'degraded_checks',(select count(*) from public.pulse_ops_health_checks where checked_at>now()-make_interval(hours=>p_hours) and status='degraded')
  ) into result_value;
  return result_value;
end; $$;
revoke all on function public.pulse_ops_get_dashboard(integer) from public,anon;
grant execute on function public.pulse_ops_get_dashboard(integer) to authenticated,service_role;




-- Authenticated monitor payloads carry a UUID to reject signed request replays.
create table if not exists public.pulse_ops_monitor_ingest_events (
  event_id uuid primary key,
  payload_sha256 text not null check(payload_sha256 ~ '^[0-9a-f]{64}$'),
  created_at timestamptz not null default now()
);
alter table public.pulse_ops_monitor_ingest_events enable row level security;
revoke all on public.pulse_ops_monitor_ingest_events from public,anon,authenticated;
grant all on public.pulse_ops_monitor_ingest_events to service_role;




-- =============================================================================
-- 4.7 / 4.11 hardening: AAL2 for user money movement and retry-safe ops ingest.
-- =============================================================================
create or replace function public.guard_pulse_wallet_user_action_aal2()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE current_role text:=coalesce(auth.role(),'');
begin
  if new.transaction_type in ('p2p_transfer','escrow_lock','escrow_release','escrow_refund')
     and current_role<>'service_role' then
    if auth.uid() is null or coalesce(auth.jwt()->>'aal','aal1')<>'aal2' then
      raise exception 'aal2_required_for_wallet_mutation' using errcode='42501';
    end if;
    if new.actor_user_id is distinct from auth.uid() then
      raise exception 'wallet_actor_must_match_authenticated_user' using errcode='42501';
    end if;
  end if;
  return new;
end; $$;
drop trigger if exists pulse_wallet_user_action_aal2 on public.pulse_wallet_transactions;
create trigger pulse_wallet_user_action_aal2 before insert on public.pulse_wallet_transactions
  for each row execute function public.guard_pulse_wallet_user_action_aal2();

create or replace function public.guard_pulse_wallet_dispute_aal2()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
begin
  if coalesce(auth.role(),'')<>'service_role' then
    if auth.uid() is null or coalesce(auth.jwt()->>'aal','aal1')<>'aal2' then
      raise exception 'aal2_required_for_wallet_dispute' using errcode='42501';
    end if;
    if new.opened_by is distinct from auth.uid() then
      raise exception 'wallet_dispute_actor_mismatch' using errcode='42501';
    end if;
  end if;
  return new;
end; $$;
drop trigger if exists pulse_wallet_dispute_aal2 on public.pulse_wallet_escrow_disputes;
create trigger pulse_wallet_dispute_aal2 before insert on public.pulse_wallet_escrow_disputes
  for each row execute function public.guard_pulse_wallet_dispute_aal2();

create table if not exists public.pulse_wallet_runtime_audit (
  id bigint generated always as identity primary key,
  actor text not null,
  action text not null check(action in ('updated','enabled','disabled')),
  previous_state jsonb not null,
  new_state jsonb not null,
  legal_evidence_sha256 text check(legal_evidence_sha256 is null or legal_evidence_sha256 ~ '^[0-9a-f]{64}$'),
  psp_evidence_sha256 text check(psp_evidence_sha256 is null or psp_evidence_sha256 ~ '^[0-9a-f]{64}$'),
  note text not null check(char_length(note) between 8 and 1000),
  created_at timestamptz not null default now()
);
alter table public.pulse_wallet_runtime_audit enable row level security;
revoke all on public.pulse_wallet_runtime_audit from public,anon,authenticated;
grant all on public.pulse_wallet_runtime_audit to service_role;

create or replace function public.pulse_wallet_set_runtime_flags(
  p_transfers_enabled boolean,p_escrow_enabled boolean,p_provider_topups_enabled boolean,
  p_withdrawals_enabled boolean,p_legal_review_passed boolean,p_psp_live_acceptance_passed boolean,
  p_legal_evidence_sha256 text,p_psp_evidence_sha256 text,p_note text
) returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE prior jsonb; next_value jsonb; feature_enabled boolean;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if char_length(btrim(coalesce(p_note,''))) not between 8 and 1000 then raise exception 'runtime_change_note_required'; end if;
  feature_enabled:=coalesce(p_transfers_enabled,false) or coalesce(p_escrow_enabled,false)
    or coalesce(p_provider_topups_enabled,false) or coalesce(p_withdrawals_enabled,false);
  if feature_enabled and (not coalesce(p_legal_review_passed,false) or not coalesce(p_psp_live_acceptance_passed,false)
    or coalesce(p_legal_evidence_sha256,'') !~ '^[0-9a-f]{64}$'
    or coalesce(p_psp_evidence_sha256,'') !~ '^[0-9a-f]{64}$') then
    raise exception 'wallet_enablement_requires_legal_and_psp_evidence';
  end if;
  select to_jsonb(w) into prior from public.pulse_wallet_runtime w where singleton=true for update;
  update public.pulse_wallet_runtime set transfers_enabled=coalesce(p_transfers_enabled,false),
    escrow_enabled=coalesce(p_escrow_enabled,false),provider_topups_enabled=coalesce(p_provider_topups_enabled,false),
    withdrawals_enabled=coalesce(p_withdrawals_enabled,false),legal_review_passed=coalesce(p_legal_review_passed,false),
    psp_live_acceptance_passed=coalesce(p_psp_live_acceptance_passed,false),updated_at=now()
    where singleton=true returning jsonb_build_object('transfers_enabled',transfers_enabled,'escrow_enabled',escrow_enabled,
      'provider_topups_enabled',provider_topups_enabled,'withdrawals_enabled',withdrawals_enabled,
      'legal_review_passed',legal_review_passed,'psp_live_acceptance_passed',psp_live_acceptance_passed,
      'updated_at',updated_at) into next_value;
  insert into public.pulse_wallet_runtime_audit(actor,action,previous_state,new_state,legal_evidence_sha256,psp_evidence_sha256,note)
    values('service_role',case when feature_enabled then 'enabled' when coalesce(prior->>'transfers_enabled','false')='true'
      or coalesce(prior->>'escrow_enabled','false')='true' or coalesce(prior->>'provider_topups_enabled','false')='true'
      or coalesce(prior->>'withdrawals_enabled','false')='true' then 'disabled' else 'updated' end,
      coalesce(prior,'{}'::jsonb),coalesce(next_value,'{}'::jsonb),p_legal_evidence_sha256,p_psp_evidence_sha256,btrim(p_note));
  return true;
end; $$;
revoke all on function public.pulse_wallet_set_runtime_flags(boolean,boolean,boolean,boolean,boolean,boolean,text,text,text) from public,anon,authenticated;
grant execute on function public.pulse_wallet_set_runtime_flags(boolean,boolean,boolean,boolean,boolean,boolean,text,text,text) to service_role;

-- A single viewer/idempotency key may bind to one campaign globally, not once per campaign.
create table if not exists public.pulse_ad_impression_claims (
  viewer_id uuid not null references auth.users(id) on delete cascade,
  idempotency_key uuid not null,
  campaign_id uuid not null references public.pulse_ad_campaigns(id) on delete cascade,
  creative_id uuid not null references public.pulse_ad_creatives(id) on delete cascade,
  event_status text not null check(event_status in ('processing','accepted','filtered','budget_exhausted')),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  charged_minor bigint not null default 0 check(charged_minor>=0),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  primary key(viewer_id,idempotency_key)
);
alter table public.pulse_ad_impression_claims enable row level security;
revoke all on public.pulse_ad_impression_claims from public,anon,authenticated;
grant all on public.pulse_ad_impression_claims to service_role;

create or replace function public.pulse_ads_serve_impression(
  p_campaign_id uuid,p_creative_id uuid,p_viewer_id uuid,p_idempotency_key uuid
) returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE claim public.pulse_ad_impression_claims%rowtype; event_result jsonb; inserted_count integer;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_campaign_id is null or p_creative_id is null or p_viewer_id is null or p_idempotency_key is null then raise exception 'invalid_ad_impression_claim'; end if;
  insert into public.pulse_ad_impression_claims(viewer_id,idempotency_key,campaign_id,creative_id,event_status,currency)
    select p_viewer_id,p_idempotency_key,c.id,p_creative_id,'processing',c.currency
      from public.pulse_ad_campaigns c
     where c.id=p_campaign_id and c.status='active'
    on conflict(viewer_id,idempotency_key) do nothing;
  get diagnostics inserted_count=row_count;
  if inserted_count=0 then
    select * into claim from public.pulse_ad_impression_claims
      where viewer_id=p_viewer_id and idempotency_key=p_idempotency_key for update;
    if not found then raise exception 'ad_impression_claim_missing'; end if;
    return jsonb_build_object('status',claim.event_status,'duplicate',true,'campaign_id',claim.campaign_id,
      'creative_id',claim.creative_id,'currency',claim.currency,'charged_minor',claim.charged_minor);
  end if;
  event_result:=public.pulse_ads_record_delivery_event(p_campaign_id,p_creative_id,'impression',p_viewer_id,null,p_idempotency_key);
  if event_result->>'status'='duplicate' then
    select to_jsonb(e) into event_result from public.pulse_ad_delivery_events e
      where e.campaign_id=p_campaign_id and e.idempotency_key=p_idempotency_key;
    if event_result is null then raise exception 'ad_duplicate_event_unavailable'; end if;
    if event_result->>'event_status'='accepted' then
      update public.pulse_ad_impression_claims set event_status='accepted',
        charged_minor=coalesce((event_result->>'charged_minor')::bigint,0),updated_at=now()
        where viewer_id=p_viewer_id and idempotency_key=p_idempotency_key;
      return jsonb_build_object('status','accepted','duplicate',false,'campaign_id',p_campaign_id,
        'creative_id',p_creative_id,'currency',event_result->>'currency','charged_minor',event_result->'charged_minor');
    end if;
    delete from public.pulse_ad_impression_claims where viewer_id=p_viewer_id and idempotency_key=p_idempotency_key;
    return jsonb_build_object('status',coalesce(event_result->>'event_status','filtered'),'retry_next',true,'duplicate',false);
  end if;
  if event_result->>'status' in ('filtered','budget_exhausted') then
    delete from public.pulse_ad_impression_claims where viewer_id=p_viewer_id and idempotency_key=p_idempotency_key;
    return event_result||jsonb_build_object('retry_next',true,'duplicate',false);
  end if;
  update public.pulse_ad_impression_claims set event_status=(event_result->>'status')::text,
    charged_minor=coalesce((event_result->>'charged_minor')::bigint,0),updated_at=now()
    where viewer_id=p_viewer_id and idempotency_key=p_idempotency_key;
  return event_result||jsonb_build_object('duplicate',false,'campaign_id',p_campaign_id,'creative_id',p_creative_id);
end; $$;
revoke all on function public.pulse_ads_serve_impression(uuid,uuid,uuid,uuid) from public,anon,authenticated;
grant execute on function public.pulse_ads_serve_impression(uuid,uuid,uuid,uuid) to service_role;

-- Monitoring event claim: retries are allowed after transient failures and replay IDs are bound to payload hashes.
alter table public.pulse_ops_monitor_ingest_events add column if not exists status text not null default 'processing'
  check(status in ('processing','processed'));
alter table public.pulse_ops_monitor_ingest_events add column if not exists processing_started_at timestamptz not null default now();
alter table public.pulse_ops_monitor_ingest_events add column if not exists processed_at timestamptz;
create or replace function public.pulse_ops_claim_monitor_event(p_event_id uuid,p_payload_sha256 text)
returns text language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE prior public.pulse_ops_monitor_ingest_events%rowtype;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_event_id is null or coalesce(p_payload_sha256,'') !~ '^[0-9a-f]{64}$' then raise exception 'invalid_monitor_event_claim'; end if;
  select * into prior from public.pulse_ops_monitor_ingest_events where event_id=p_event_id for update;
  if not found then
    insert into public.pulse_ops_monitor_ingest_events(event_id,payload_sha256,status,processing_started_at)
      values(p_event_id,p_payload_sha256,'processing',now());
    return 'claimed';
  end if;
  if prior.payload_sha256<>p_payload_sha256 then return 'payload_conflict'; end if;
  if prior.status='processed' then return 'duplicate'; end if;
  if prior.processing_started_at>now()-interval '2 minutes' then return 'in_progress'; end if;
  update public.pulse_ops_monitor_ingest_events set processing_started_at=now() where event_id=p_event_id;
  return 'claimed';
end; $$;
revoke all on function public.pulse_ops_claim_monitor_event(uuid,text) from public,anon,authenticated;
grant execute on function public.pulse_ops_claim_monitor_event(uuid,text) to service_role;

create or replace function public.pulse_ops_finish_monitor_event(p_event_id uuid,p_payload_sha256 text,p_success boolean)
returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE affected integer;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_success then
    update public.pulse_ops_monitor_ingest_events set status='processed',processed_at=now()
      where event_id=p_event_id and payload_sha256=p_payload_sha256 and status='processing';
  else
    delete from public.pulse_ops_monitor_ingest_events where event_id=p_event_id and payload_sha256=p_payload_sha256 and status='processing';
  end if;
  get diagnostics affected=row_count;
  return affected=1;
end; $$;
revoke all on function public.pulse_ops_finish_monitor_event(uuid,text,boolean) from public,anon,authenticated;
grant execute on function public.pulse_ops_finish_monitor_event(uuid,text,boolean) to service_role;


-- Mini App reporting endpoint: reporters can submit a report, but cannot write review state.
create or replace function public.pulse_submit_mini_app_report(p_app_id uuid,p_version_id uuid,p_reason text,p_details text default '')
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
DECLARE report_id uuid; allowed boolean; app_row public.pulse_mini_apps%rowtype;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if p_reason not in ('scam','malware','privacy','impersonation','abuse','other') or char_length(coalesce(p_details,''))>2000 then raise exception 'invalid_mini_app_report'; end if;
  select * into app_row from public.pulse_mini_apps where id=p_app_id and is_public and enabled;
  if not found or app_row.owner_id=auth.uid() then raise exception 'mini_app_not_reportable' using errcode='42501'; end if;
  select public.pulse_consume_user_rate_limit('support.ticket.create',5,86400) into allowed;
  if not allowed then raise exception 'mini_app_report_rate_limited'; end if;
  if p_version_id is not null and not exists(select 1 from public.pulse_mini_app_versions where id=p_version_id and app_id=p_app_id) then raise exception 'mini_app_version_mismatch'; end if;
  insert into public.pulse_mini_app_reports(app_id,version_id,reporter_id,reason,details)
    values(p_app_id,p_version_id,auth.uid(),p_reason,left(coalesce(p_details,''),2000))
    on conflict(app_id,reporter_id,reason) do update set details=excluded.details,status='open'
    returning id into report_id;
  return report_id;
end; $$;
revoke all on function public.pulse_submit_mini_app_report(uuid,uuid,text,text) from public,anon;
grant execute on function public.pulse_submit_mini_app_report(uuid,uuid,text,text) to authenticated;


-- Outbound on-call webhook dispatcher. This is a delivery adapter, not an assurance of human 24/7 coverage.
alter table public.pulse_ops_escalations add column if not exists attempt_count integer not null default 0 check(attempt_count>=0);
alter table public.pulse_ops_escalations add column if not exists last_attempted_at timestamptz;
alter table public.pulse_ops_escalations add column if not exists delivery_lease_until timestamptz;
alter table public.pulse_ops_escalations add column if not exists last_error text not null default '' check(char_length(last_error)<=500);
alter table public.pulse_ops_escalations add column if not exists provider_reference text check(provider_reference is null or char_length(provider_reference)<=200);
create index if not exists pulse_ops_escalations_dispatch_idx on public.pulse_ops_escalations(status,created_at)
  where channel='webhook' and status in ('pending','failed');

create or replace function public.pulse_ops_lease_pending_escalations(p_limit integer default 25)
returns table(escalation_id bigint,target_user_id uuid,incident_key text,severity text,title text,summary text,service_key text,
  escalation_level integer,attempt_count integer)
language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  if p_limit not between 1 and 100 then raise exception 'invalid_escalation_batch_size'; end if;
  return query
  with picked as (
    select e.id from public.pulse_ops_escalations e
    where e.channel='webhook' and e.status in ('pending','failed') and e.attempt_count<8
      and (e.delivery_lease_until is null or e.delivery_lease_until<now())
      and (e.last_attempted_at is null or e.last_attempted_at<now()-make_interval(secs=>least(900,30*power(2,least(e.attempt_count,4))::integer)))
    order by e.created_at asc for update skip locked limit p_limit
  ), leased as (
    update public.pulse_ops_escalations e set delivery_lease_until=now()+interval '2 minutes',
      last_attempted_at=now(),attempt_count=e.attempt_count+1
    from picked p where e.id=p.id
    returning e.id,e.target_user_id,e.incident_id,e.escalation_level,e.attempt_count
  )
  select l.id,l.target_user_id,i.incident_key,i.severity,i.title,i.summary,i.service_key,l.escalation_level,l.attempt_count
  from leased l join public.pulse_ops_incidents i on i.id=l.incident_id;
end; $$;
revoke all on function public.pulse_ops_lease_pending_escalations(integer) from public,anon,authenticated;
grant execute on function public.pulse_ops_lease_pending_escalations(integer) to service_role;

create or replace function public.pulse_ops_finish_escalation_delivery(p_escalation_id bigint,p_success boolean,p_error text default '',p_provider_reference text default null)
returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
DECLARE affected integer;
begin
  if coalesce(auth.role(),'')<>'service_role' then raise exception 'service_role_required'; end if;
  update public.pulse_ops_escalations set status=case when p_success then 'sent' else 'failed' end,
    attempted_at=now(),delivery_lease_until=null,last_error=case when p_success then '' else left(coalesce(p_error,'delivery_failed'),500) end,
    provider_reference=case when p_success then left(coalesce(p_provider_reference,''),200) else provider_reference end
    where id=p_escalation_id and channel='webhook' and status in ('pending','failed') and delivery_lease_until>now();
  get diagnostics affected=row_count;
  return affected=1;
end; $$;
revoke all on function public.pulse_ops_finish_escalation_delivery(bigint,boolean,text,text) from public,anon,authenticated;
grant execute on function public.pulse_ops_finish_escalation_delivery(bigint,boolean,text,text) to service_role;


-- Idempotent escalation identity: keep the oldest historical record if an earlier run raced.
delete from public.pulse_ops_escalations a using public.pulse_ops_escalations b
 where a.incident_id=b.incident_id and a.target_user_id=b.target_user_id
   and a.escalation_level=b.escalation_level and a.id>b.id;
create unique index if not exists pulse_ops_escalation_target_level_uq
  on public.pulse_ops_escalations(incident_id,target_user_id,escalation_level);


create or replace function public.pulse_wallet_public_status()
returns jsonb language sql stable security definer set search_path=public,pg_temp as $$
  select jsonb_build_object(
    'transfers_enabled',transfers_enabled and legal_review_passed and psp_live_acceptance_passed,
    'escrow_enabled',escrow_enabled and legal_review_passed and psp_live_acceptance_passed,
    'provider_topups_enabled',provider_topups_enabled and legal_review_passed and psp_live_acceptance_passed,
    'withdrawals_enabled',withdrawals_enabled and legal_review_passed and psp_live_acceptance_passed,
    'legal_review_passed',legal_review_passed,
    'psp_live_acceptance_passed',psp_live_acceptance_passed
  ) from public.pulse_wallet_runtime where singleton=true;
$$;
revoke all on function public.pulse_wallet_public_status() from public,anon;
grant execute on function public.pulse_wallet_public_status() to authenticated;

commit;
