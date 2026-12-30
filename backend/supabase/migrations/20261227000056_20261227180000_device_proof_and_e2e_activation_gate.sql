-- Pulse Messenger 4.47.0 — account-bound device proof keys and MLS activation gate.
-- This adds authenticated installation proof; it does NOT make the ECDSA proof key an MLS key.

create table if not exists public.pulse_device_proofs (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  device_id text not null check (device_id ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'),
  proof_public_key text not null check (char_length(proof_public_key) between 80 and 512),
  proof_key_fingerprint text not null check (proof_key_fingerprint ~ '^[0-9a-f]{64}$'),
  device_name text not null default 'Android device' check (char_length(device_name) between 1 and 80),
  platform text not null default 'android' check (platform in ('android')),
  app_version text not null default 'unknown' check (char_length(app_version) between 1 and 40),
  status text not null default 'active' check (status in ('active','revoked')),
  created_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now(),
  revoked_at timestamptz,
  unique (user_id, device_id),
  unique (user_id, proof_key_fingerprint)
);
create index if not exists pulse_device_proofs_user_active_idx
  on public.pulse_device_proofs(user_id, last_seen_at desc) where status='active';
alter table public.pulse_device_proofs enable row level security;
drop policy if exists pulse_device_proofs_select_own on public.pulse_device_proofs;
create policy pulse_device_proofs_select_own on public.pulse_device_proofs
  for select to authenticated using (user_id=auth.uid());
revoke all on public.pulse_device_proofs from public, anon, authenticated;
grant select on public.pulse_device_proofs to authenticated;
grant all on public.pulse_device_proofs to service_role;

create or replace function public.guard_pulse_device_proof_identity()
returns trigger language plpgsql set search_path=public,pg_temp as $$
begin
  if new.user_id is distinct from old.user_id
     or new.device_id is distinct from old.device_id
     or new.proof_public_key is distinct from old.proof_public_key
     or new.proof_key_fingerprint is distinct from old.proof_key_fingerprint
     or new.created_at is distinct from old.created_at then
    raise exception 'device proof identity is immutable; register a new installation';
  end if;
  if old.status='revoked' and new.status<>'revoked' then
    raise exception 'a revoked device proof identity cannot be reactivated';
  end if;
  if new.status='revoked' and new.revoked_at is null then new.revoked_at := now(); end if;
  return new;
end; $$;
drop trigger if exists pulse_device_proofs_identity_guard on public.pulse_device_proofs;
create trigger pulse_device_proofs_identity_guard before update on public.pulse_device_proofs
  for each row execute function public.guard_pulse_device_proof_identity();

create or replace function public.pulse_revoke_device_proof(p_device_proof_id uuid)
returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  update public.pulse_device_proofs
     set status='revoked', revoked_at=now()
   where id=p_device_proof_id and user_id=auth.uid() and status='active';
  get diagnostics affected = row_count;
  return affected=1;
end; $$;
revoke all on function public.pulse_revoke_device_proof(uuid) from public,anon;
grant execute on function public.pulse_revoke_device_proof(uuid) to authenticated;

-- One-time enrollment challenges are only readable/writable by the Edge Function service role.
create table if not exists public.pulse_device_enrollment_challenges (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  device_id text not null,
  proof_public_key text not null,
  nonce text not null check (char_length(nonce) between 32 and 128),
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  consumed_at timestamptz,
  check (expires_at > created_at and expires_at <= created_at + interval '10 minutes'),
  check (consumed_at is null or consumed_at >= created_at)
);
create index if not exists pulse_device_enrollment_challenges_expiry_idx
  on public.pulse_device_enrollment_challenges(expires_at);
create index if not exists pulse_device_enrollment_challenges_device_window_idx
  on public.pulse_device_enrollment_challenges(user_id,device_id,created_at desc);
alter table public.pulse_device_enrollment_challenges enable row level security;
revoke all on public.pulse_device_enrollment_challenges from public,anon,authenticated;
grant all on public.pulse_device_enrollment_challenges to service_role;

-- Atomic per-account/per-installation rate limiting. Advisory transaction locking prevents
-- concurrent Edge Function requests from racing past the five-challenge window.
create or replace function public.pulse_issue_device_enrollment_challenge(
  p_user_id uuid,
  p_device_id text,
  p_proof_public_key text,
  p_nonce text,
  p_expires_at timestamptz
) returns jsonb
language plpgsql security definer set search_path=public,pg_temp as $$
declare
  recent_count integer;
  inserted record;
  window_now timestamptz;
begin
  if p_user_id is null or p_device_id is null
     or p_device_id !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
     or p_proof_public_key is null or char_length(p_proof_public_key) not between 80 and 512
     or p_nonce is null or char_length(p_nonce) not between 32 and 128
     or p_expires_at is null then
    raise exception 'invalid_device_challenge_parameters';
  end if;

  perform pg_advisory_xact_lock(hashtext(p_user_id::text), hashtext(p_device_id));
  -- Use wall-clock time after acquiring the lock: now() is fixed at transaction start.
  window_now := clock_timestamp();
  if p_expires_at <= window_now or p_expires_at > window_now + interval '10 minutes' then
    raise exception 'invalid_device_challenge_expiry';
  end if;
  select count(*) into recent_count
    from public.pulse_device_enrollment_challenges
   where user_id=p_user_id and device_id=p_device_id
     and created_at > window_now - interval '5 minutes';
  if recent_count >= 5 then
    return jsonb_build_object('rate_limited', true);
  end if;

  insert into public.pulse_device_enrollment_challenges(
    user_id,device_id,proof_public_key,nonce,created_at,expires_at
  ) values (
    p_user_id,p_device_id,p_proof_public_key,p_nonce,window_now,p_expires_at
  ) returning id,nonce,expires_at into inserted;

  return jsonb_build_object(
    'rate_limited', false,
    'challenge_id', inserted.id,
    'nonce', inserted.nonce,
    'expires_at', inserted.expires_at
  );
end; $$;
revoke all on function public.pulse_issue_device_enrollment_challenge(uuid,text,text,text,timestamptz) from public,anon,authenticated;
grant execute on function public.pulse_issue_device_enrollment_challenge(uuid,text,text,text,timestamptz) to service_role;

-- Harden the dormant MLS directory until a reviewed OpenMLS bridge is shipped.
-- Public-key material remains discoverable only by the owning account for now;
-- authenticated clients cannot self-register or upload arbitrary MLS events/key packages.
drop policy if exists pulse_devices_select_authenticated on public.pulse_devices;
drop policy if exists pulse_devices_insert_self on public.pulse_devices;
drop policy if exists pulse_devices_update_self on public.pulse_devices;
create policy pulse_devices_select_own on public.pulse_devices
  for select to authenticated using (user_id=auth.uid());
revoke all on public.pulse_devices from public,anon,authenticated;
grant select on public.pulse_devices to authenticated;
revoke all on public.pulse_mls_key_packages from public,anon,authenticated;
grant select on public.pulse_mls_key_packages to authenticated;
drop policy if exists pulse_mls_key_packages_select on public.pulse_mls_key_packages;
drop policy if exists pulse_mls_key_packages_insert_self on public.pulse_mls_key_packages;
create policy pulse_mls_key_packages_select_own on public.pulse_mls_key_packages
  for select to authenticated using (user_id=auth.uid());
drop policy if exists pulse_mls_events_device_insert on public.pulse_mls_events;
revoke all on public.pulse_mls_events from public,anon,authenticated;
grant select on public.pulse_mls_events to authenticated;

-- An MLS chat may become active only after a trusted service-side attestation says that the
-- native client, media encryption, persistence, replay handling and independent review passed.
create table if not exists public.pulse_mls_release_attestations (
  id uuid primary key default gen_random_uuid(),
  release_tag text not null check (char_length(release_tag) between 1 and 80),
  native_library_sha256 text not null check (native_library_sha256 ~ '^[0-9a-f]{64}$'),
  cipher_suite text not null check (cipher_suite in (
    'MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519',
    'MLS_128_DHKEMP256_AES128GCM_SHA256_P256',
    'MLS_128_DHKEMX25519_CHACHA20POLY1305_SHA256_Ed25519'
  )),
  native_tests_passed boolean not null default false,
  android_runtime_tests_passed boolean not null default false,
  durable_storage_tests_passed boolean not null default false,
  replay_epoch_tests_passed boolean not null default false,
  encrypted_media_tests_passed boolean not null default false,
  multi_device_revocation_tests_passed boolean not null default false,
  independent_review_passed boolean not null default false,
  approved boolean not null default false,
  reviewed_by text,
  reviewed_at timestamptz,
  created_at timestamptz not null default now(),
  check (not approved or (
    native_tests_passed and android_runtime_tests_passed and durable_storage_tests_passed
    and replay_epoch_tests_passed and encrypted_media_tests_passed
    and multi_device_revocation_tests_passed and independent_review_passed
    and reviewed_by is not null and reviewed_at is not null
  ))
);
alter table public.pulse_mls_release_attestations enable row level security;
revoke all on public.pulse_mls_release_attestations from public,anon,authenticated;
grant all on public.pulse_mls_release_attestations to service_role;

-- Once a release gate is approved, preserve the exact attested artifact and test record.
create or replace function public.guard_pulse_mls_release_attestation_immutability()
returns trigger language plpgsql set search_path=public,pg_temp as $$
begin
  if tg_op='DELETE' then
    if old.approved then raise exception 'approved MLS release attestations are immutable'; end if;
    return old;
  end if;
  if old.approved then raise exception 'approved MLS release attestations are immutable'; end if;
  return new;
end; $$;
drop trigger if exists pulse_mls_release_attestation_immutable on public.pulse_mls_release_attestations;
create trigger pulse_mls_release_attestation_immutable before update or delete
  on public.pulse_mls_release_attestations for each row
  execute function public.guard_pulse_mls_release_attestation_immutability();

alter table public.pulse_e2e_conversations
  add column if not exists activation_attestation_id uuid
  references public.pulse_mls_release_attestations(id) on delete restrict;

-- There is no production MLS client in 4.46.0; do not preserve a manually/incorrectly
-- activated flag that could disable plaintext sending without a usable decrypting client.
update public.pulse_e2e_conversations
   set state='pending', activation_attestation_id=null, updated_at=now()
 where state='active';

create or replace function public.guard_pulse_mls_activation()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare
  attestation public.pulse_mls_release_attestations%rowtype;
  needs_validation boolean := false;
begin
  if new.state='active' then
    -- Keep INSERT and UPDATE paths separate: OLD is undefined for INSERT triggers.
    if tg_op='INSERT' then
      needs_validation := true;
    else
      needs_validation := old.state is distinct from 'active'
        or old.activation_attestation_id is distinct from new.activation_attestation_id
        or old.cipher_suite is distinct from new.cipher_suite;
    end if;

    if needs_validation then
      if new.activation_attestation_id is null then
        raise exception 'MLS activation blocked: no approved client attestation';
      end if;
      select * into attestation from public.pulse_mls_release_attestations
        where id=new.activation_attestation_id and approved=true;
      if not found or attestation.cipher_suite is distinct from new.cipher_suite then
        raise exception 'MLS activation blocked: release attestation is missing or incompatible';
      end if;
    end if;
  end if;
  return new;
end; $$;
drop trigger if exists pulse_mls_activation_guard on public.pulse_e2e_conversations;
create trigger pulse_mls_activation_guard before insert or update of state,activation_attestation_id,cipher_suite
  on public.pulse_e2e_conversations for each row execute function public.guard_pulse_mls_activation();

comment on table public.pulse_device_proofs is
  'Account-bound Android Keystore ECDSA proof-of-possession keys for installation enrollment; not MLS identity keys.';
comment on table public.pulse_device_enrollment_challenges is
  'Single-use, short-lived device enrollment challenges; server-only via Edge Function.';
comment on table public.pulse_mls_release_attestations is
  'Service-only release gate; MLS cannot be activated until all native, Android, persistence, media, revocation and independent-review checks are attested.';
