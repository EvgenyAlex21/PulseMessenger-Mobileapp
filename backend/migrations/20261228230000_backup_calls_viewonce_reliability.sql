-- Pulse Messenger 4.57.0: backup integrity metadata, call liveness, group-call
-- E2E fail-closed guards, and recoverable View-once viewing leases.
-- Apply after migrations through 20261228220000.

begin;

-- Atomic restore-job claim: prevents two Edge Function invocations from deleting or
-- rebuilding the same partially restored archive concurrently. Stale `started` jobs
-- become reclaimable after six hours; failed jobs may be retried immediately.
create or replace function public.pulse_claim_account_backup_restore(p_user_id uuid,p_restore_id uuid)
returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
  if p_user_id is null or p_restore_id is null then raise exception 'invalid_restore_job_key'; end if;
  insert into public.account_backup_restore_jobs(user_id,restore_id,status,result,error_code,updated_at)
    values(p_user_id,p_restore_id,'started',null,null,now())
  on conflict(user_id,restore_id) do update set
    status='started', result=null, error_code=null, updated_at=now()
  where (public.account_backup_restore_jobs.status='failed'
             and public.account_backup_restore_jobs.error_code is distinct from 'restore_staging_expired')
     or (public.account_backup_restore_jobs.status='started'
         and public.account_backup_restore_jobs.updated_at<now()-interval '6 hours');
  get diagnostics affected=row_count;
  return affected=1;
end; $$;
revoke all on function public.pulse_claim_account_backup_restore(uuid,uuid) from public,anon,authenticated;
grant execute on function public.pulse_claim_account_backup_restore(uuid,uuid) to service_role;

-- Keep legacy Storage reads fenced to the current uncompleted 90-second lease.
-- New clients fetch View-once bytes through the one-shot authenticated proxy.
create or replace function public.can_read_pulse_media_path(p_path text)
returns boolean language sql stable security definer set search_path=public,auth,pg_temp as $$
  select auth.uid() is not null and exists(
    select 1 from public.message_attachments a
    join public.messages m on m.id=a.message_id
    join public.chat_members cm on cm.chat_id=m.chat_id and cm.user_id=auth.uid()
    where a.storage_path=p_path
      and not exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=m.chat_id and e.state='active')
      and (not m.view_once or m.sender_id=auth.uid() or exists(
        select 1 from public.message_view_once_receipts r
        where r.message_id=m.id and r.user_id=auth.uid() and r.completed_at is null and r.lease_token is not null
          and r.access_expires_at>now()
      ))
  );
$$;
revoke all on function public.can_read_pulse_media_path(text) from public,anon;
grant execute on function public.can_read_pulse_media_path(text) to authenticated;

-- Activation and media-call start are mutually exclusive. This prevents a chat from
-- switching to E2E while an older plaintext WebRTC/LiveKit session is still active.
create or replace function public.guard_pulse_mls_activation()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare
  attestation public.pulse_mls_release_attestations%rowtype;
  needs_validation boolean := false;
begin
  if new.state='active' then
    -- Serialize E2E activation against call/session creation for the same chat.
    perform pg_advisory_xact_lock(hashtextextended(new.chat_id::text,0));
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
    if exists(
      select 1 from public.call_sessions s
       where s.status in ('ringing','accepted')
         and exists(select 1 from public.chat_members a where a.chat_id=new.chat_id and a.user_id=s.caller_id)
         and exists(select 1 from public.chat_members b where b.chat_id=new.chat_id and b.user_id=s.callee_id)
    ) then raise exception 'MLS activation blocked while a plaintext 1:1 call is active'; end if;
    if exists(select 1 from public.group_call_rooms r where r.chat_id=new.chat_id and r.status in ('created','active')) then
      raise exception 'MLS activation blocked while a LiveKit call room is active';
    end if;
  end if;
  return new;
end; $$;

-- ---------------------------------------------------------------------------
-- 1) View-once: a failed download or process crash must not burn the only view.
-- A claim is a short lease. It can be re-issued after expiry until completed.
-- The lease token fences late completion/release requests from an older client.
-- ---------------------------------------------------------------------------
alter table public.message_view_once_receipts
  add column if not exists lease_token uuid,
  add column if not exists completed_at timestamptz;

create index if not exists message_view_once_completed_idx
  on public.message_view_once_receipts(message_id, completed_at);

create or replace function public.claim_view_once_message(p_message_id uuid)
returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare
  msg public.messages%rowtype;
  lease timestamptz := now() + interval '90 seconds';
  token uuid := gen_random_uuid();
  prior public.message_view_once_receipts%rowtype;
  changed integer;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  select * into msg from public.messages where id=p_message_id for update;
  if not found or not public.is_chat_member(msg.chat_id) or not msg.view_once or msg.deleted_at is not null then
    raise exception 'view_once_unavailable';
  end if;
  if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=msg.chat_id and e.state='active') then
    raise exception 'E2E view-once content requires a supported MLS client';
  end if;
  if msg.sender_id=auth.uid() then
    return jsonb_build_object('status','sender','message_id',p_message_id);
  end if;
  if msg.view_once_deadline is not null and msg.view_once_deadline<=now() then
    raise exception 'view_once_expired';
  end if;

  select * into prior from public.message_view_once_receipts
   where message_id=p_message_id and user_id=auth.uid() for update;
  if found and prior.completed_at is not null then
    raise exception 'view_once_already_opened';
  end if;
  if found and prior.access_expires_at>now() then
    raise exception 'view_once_claim_in_progress';
  end if;

  insert into public.message_view_once_receipts(message_id,user_id,opened_at,access_expires_at,lease_token,completed_at)
    values(p_message_id,auth.uid(),now(),lease,token,null)
  on conflict(message_id,user_id) do update set
    opened_at=excluded.opened_at,
    access_expires_at=excluded.access_expires_at,
    lease_token=excluded.lease_token
  where public.message_view_once_receipts.completed_at is null
    and public.message_view_once_receipts.access_expires_at<=now();
  get diagnostics changed=row_count;
  if changed<>1 then raise exception 'view_once_claim_in_progress'; end if;

  update public.messages set view_once_deadline=coalesce(view_once_deadline,now()+interval '7 days') where id=p_message_id;
  return jsonb_build_object('status','claimed','access_expires_at',lease,'lease_token',token,'message_id',p_message_id);
end; $$;
revoke all on function public.claim_view_once_message(uuid) from public,anon;
grant execute on function public.claim_view_once_message(uuid) to authenticated;

create or replace function public.complete_view_once_message(p_message_id uuid,p_lease_token uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare
  actor uuid := auth.uid();
  target public.messages%rowtype;
  changed integer;
begin
  if actor is null then raise exception 'authentication_required'; end if;
  if p_lease_token is null then raise exception 'view_once_lease_required'; end if;
  select * into target from public.messages
   where id=p_message_id and view_once=true and public.is_chat_member(chat_id) for update;
  if target.id is null or target.deleted_at is not null then raise exception 'view_once_unavailable'; end if;
  if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=target.chat_id and e.state='active') then
    raise exception 'E2E view-once content requires a supported MLS client';
  end if;
  update public.message_view_once_receipts
     set completed_at=coalesce(completed_at,now()), access_expires_at=least(access_expires_at,now())
   where message_id=p_message_id and user_id=actor and lease_token=p_lease_token
     and completed_at is null;
  get diagnostics changed=row_count;
  if changed=1 and not exists(
    select 1 from public.chat_members cm
     where cm.chat_id=target.chat_id and cm.user_id<>target.sender_id
       and not exists(select 1 from public.message_view_once_receipts r
                       where r.message_id=p_message_id and r.user_id=cm.user_id and r.completed_at is not null)
  ) then
    insert into public.expired_media_cleanup(storage_path,bucket_id)
    select a.storage_path,'pulse-media' from public.message_attachments a where a.message_id=p_message_id
    on conflict(bucket_id,storage_path) do nothing;
  end if;
  return changed=1;
end; $$;
revoke all on function public.complete_view_once_message(uuid,uuid) from public,anon;
grant execute on function public.complete_view_once_message(uuid,uuid) to authenticated;
-- Disable the historical tokenless overload created in earlier releases.
-- Keeping it executable would let an old client bypass the lease fencing token.
revoke all on function public.complete_view_once_message(uuid) from public,anon,authenticated;

create or replace function public.release_view_once_message(p_message_id uuid,p_lease_token uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor uuid:=auth.uid(); changed integer;
begin
  if actor is null then raise exception 'authentication_required'; end if;
  if p_lease_token is null then raise exception 'view_once_lease_required'; end if;
  delete from public.message_view_once_receipts r
   using public.messages m
   where r.message_id=p_message_id and r.user_id=actor and r.lease_token=p_lease_token
     and r.completed_at is null and r.access_expires_at>now()
     and m.id=r.message_id and m.view_once=true and public.is_chat_member(m.chat_id)
     and not exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=m.chat_id and e.state='active');
  get diagnostics changed=row_count;
  return changed=1;
end; $$;
revoke all on function public.release_view_once_message(uuid,uuid) from public,anon;
grant execute on function public.release_view_once_message(uuid,uuid) to authenticated;

create or replace function public.purge_expired_messages(p_limit integer default 1000)
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
  with doomed as (
    select m.id from public.messages m
    where (m.expires_at is not null and m.expires_at<=now())
       or (m.view_once and m.view_once_deadline is not null and m.view_once_deadline<=now())
       or (m.view_once and m.view_once_deadline is null and m.created_at<=now()-interval '7 days'
           and not exists(
             select 1 from public.chat_members cm
              where cm.chat_id=m.chat_id and cm.user_id<>m.sender_id
                and not exists(select 1 from public.message_view_once_receipts r
                                where r.message_id=m.id and r.user_id=cm.user_id and r.completed_at is not null)
           ))
    order by coalesce(m.expires_at,m.view_once_deadline,m.created_at)
    limit greatest(1,least(p_limit,10000)) for update skip locked
  ), deleted as (delete from public.messages m using doomed d where m.id=d.id returning 1)
  select count(*) into affected from deleted;
  return affected;
end; $$;
revoke all on function public.purge_expired_messages(integer) from public,anon,authenticated;
grant execute on function public.purge_expired_messages(integer) to service_role;

comment on column public.message_view_once_receipts.lease_token is 'Random fencing token for the current uncompleted View-once viewing lease.';
comment on column public.message_view_once_receipts.completed_at is 'Set only after a lease holder has downloaded the full object and the client rendered the ephemeral viewer.';

-- ---------------------------------------------------------------------------
-- 2) 1:1 calls: explicit liveness heartbeat and orphan-call cleanup.
-- ---------------------------------------------------------------------------
alter table public.call_sessions
  add column if not exists last_heartbeat_at timestamptz not null default now();
create index if not exists call_sessions_liveness_idx
  on public.call_sessions(status,last_heartbeat_at)
  where status in ('ringing','accepted');

create or replace function public.pulse_call_heartbeat(p_call_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare changed integer;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  update public.call_sessions set last_heartbeat_at=now()
   where id=p_call_id and auth.uid() in (caller_id,callee_id) and status in ('ringing','accepted');
  get diagnostics changed=row_count;
  return changed=1;
end; $$;
revoke all on function public.pulse_call_heartbeat(uuid) from public,anon;
grant execute on function public.pulse_call_heartbeat(uuid) to authenticated;

-- Permit the service-only stale-call sweeper to transition sessions; ordinary
-- authenticated transitions remain constrained by touch_call_session().
create or replace function public.touch_call_session()
returns trigger language plpgsql as $$
declare maintenance_mode boolean := coalesce(current_setting('pulse.allow_call_maintenance',true),'off')='on';
begin
  if new.caller_id <> old.caller_id or new.callee_id <> old.callee_id or new.call_type <> old.call_type then
    raise exception 'Call participants and call type are immutable';
  end if;
  if new.offer_sdp is distinct from old.offer_sdp
     and (auth.uid() <> old.caller_id or old.status <> 'ringing' or old.offer_sdp is not null) then
    raise exception 'Only the caller may set the initial offer';
  end if;
  if new.answer_sdp is distinct from old.answer_sdp
     and (auth.uid() <> old.callee_id or old.status <> 'accepted' or old.answer_sdp is not null) then
    raise exception 'Only the callee may set the initial answer';
  end if;
  if new.status is distinct from old.status and not maintenance_mode then
    if old.status = 'ringing' then
      if not ((auth.uid() = old.callee_id and new.status in ('accepted','rejected'))
           or (auth.uid() = old.caller_id and new.status in ('ended','missed'))) then
        raise exception 'Invalid ringing call transition';
      end if;
    elsif old.status = 'accepted' then
      if new.status <> 'ended' or auth.uid() not in (old.caller_id,old.callee_id) then
        raise exception 'Invalid active call transition';
      end if;
    else
      raise exception 'A completed call cannot be changed';
    end if;
  end if;
  new.updated_at := now();
  if new.status in ('rejected','ended','missed') and old.status not in ('rejected','ended','missed') then
    new.ended_at := now();
  end if;
  return new;
end; $$;

create or replace function public.pulse_sweep_stale_call_sessions(p_limit integer default 500)
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
  perform set_config('pulse.allow_call_maintenance','on',true);
  with stale as (
    select id,status from public.call_sessions
     where (status='ringing' and created_at < now()-interval '75 seconds')
        or (status='accepted' and last_heartbeat_at < now()-interval '75 seconds')
     order by case when status='ringing' then created_at else last_heartbeat_at end
     limit greatest(1,least(p_limit,5000)) for update skip locked
  )
  update public.call_sessions s
     set status=case when stale.status='ringing' then 'missed' else 'ended' end
    from stale where s.id=stale.id;
  get diagnostics affected=row_count;
  return affected;
end; $$;
revoke all on function public.pulse_sweep_stale_call_sessions(integer) from public,anon,authenticated;
grant execute on function public.pulse_sweep_stale_call_sessions(integer) to service_role;

-- Serialize call creation with MLS activation. Both operations take the same
-- transaction-scoped advisory lock for the matching personal chat, then re-check state.
create or replace function public.reject_call_session_for_e2e()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare target_chat uuid;
begin
  select c.id into target_chat from public.chats c
   where c.type='personal'
     and exists(select 1 from public.chat_members a where a.chat_id=c.id and a.user_id=new.caller_id)
     and exists(select 1 from public.chat_members b where b.chat_id=c.id and b.user_id=new.callee_id)
   order by c.created_at desc limit 1;
  if target_chat is null then raise exception 'Personal chat for call participants was not found'; end if;
  perform pg_advisory_xact_lock(hashtextextended(target_chat::text,0));
  if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=target_chat and e.state='active') then
    raise exception 'Calls are not available in MLS-active chats until E2E media support is enabled';
  end if;
  return new;
end; $$;
drop trigger if exists call_sessions_e2e_guard on public.call_sessions;
create trigger call_sessions_e2e_guard before insert on public.call_sessions
for each row execute function public.reject_call_session_for_e2e();
revoke all on function public.reject_call_session_for_e2e() from public,anon,authenticated;

-- A call cannot be started from a chat marked MLS-active until the media-call
-- path has its own verified MLS/identity-binding protocol.
drop policy if exists call_sessions_insert_chat_members on public.call_sessions;
create policy call_sessions_insert_chat_members on public.call_sessions
for insert to authenticated
with check (
  caller_id=auth.uid() and status='ringing' and offer_sdp is null and answer_sdp is null and ended_at is null
  and exists (
    select 1 from public.chats c
     where c.type='personal'
       and exists(select 1 from public.chat_members a where a.chat_id=c.id and a.user_id=auth.uid())
       and exists(select 1 from public.chat_members b where b.chat_id=c.id and b.user_id=callee_id)
       and not exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=c.id and e.state='active')
  )
);

-- ---------------------------------------------------------------------------
-- 3) Group calls: presence timestamp and the same MLS fail-closed boundary.
-- ---------------------------------------------------------------------------
alter table public.group_call_participants
  add column if not exists last_seen_at timestamptz not null default now();
create index if not exists group_call_participants_last_seen_idx
  on public.group_call_participants(room_id,last_seen_at) where left_at is null;

create or replace function public.pulse_group_call_heartbeat(p_room_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare changed integer;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  update public.group_call_participants p
     set last_seen_at=now()
    from public.group_call_rooms r
   where p.room_id=p_room_id and p.user_id=auth.uid() and p.left_at is null and not p.is_banned
     and r.id=p.room_id and r.status<>'ended'
     and exists(select 1 from public.chat_members cm where cm.chat_id=r.chat_id and cm.user_id=auth.uid())
     and not exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=r.chat_id and e.state='active');
  get diagnostics changed=row_count;
  return changed=1;
end; $$;
revoke all on function public.pulse_group_call_heartbeat(uuid) from public,anon;
grant execute on function public.pulse_group_call_heartbeat(uuid) to authenticated;

create or replace function public.pulse_sweep_stale_group_call_participants(p_limit integer default 1000)
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
  with stale as (
    select room_id,user_id from public.group_call_participants
     where left_at is null and last_seen_at < now()-interval '90 seconds'
     order by last_seen_at
     limit greatest(1,least(p_limit,10000)) for update skip locked
  )
  update public.group_call_participants p set left_at=now()
    from stale s where p.room_id=s.room_id and p.user_id=s.user_id and p.left_at is null;
  get diagnostics affected=row_count;
  update public.group_call_rooms r set status='ended',ended_at=coalesce(r.ended_at,now())
   where r.status in ('created','active')
     and (r.status='active' or r.created_at<now()-interval '90 seconds')
     and not exists(
     select 1 from public.group_call_participants p where p.room_id=r.id and p.left_at is null and not p.is_banned
   );
  return affected;
end; $$;
revoke all on function public.pulse_sweep_stale_group_call_participants(integer) from public,anon,authenticated;
grant execute on function public.pulse_sweep_stale_group_call_participants(integer) to service_role;

-- Keep group room inserts unavailable for active MLS chats even if an Edge Function
-- is accidentally deployed without the application-layer guard.
create or replace function public.reject_group_call_room_for_e2e()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
begin
  perform pg_advisory_xact_lock(hashtextextended(new.chat_id::text,0));
  if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=new.chat_id and e.state='active') then
    raise exception 'Group calls are not available in MLS-active chats until E2E media support is enabled';
  end if;
  return new;
end; $$;
drop trigger if exists group_call_room_e2e_guard on public.group_call_rooms;
create trigger group_call_room_e2e_guard before insert on public.group_call_rooms
for each row execute function public.reject_group_call_room_for_e2e();
revoke all on function public.reject_group_call_room_for_e2e() from public,anon,authenticated;

comment on column public.call_sessions.last_heartbeat_at is 'Updated by authenticated call participants; maintenance closes calls orphaned by process/network loss.';
comment on column public.group_call_participants.last_seen_at is 'Authenticated room presence heartbeat. LiveKit SFU presence remains authoritative for connected media.';

notify pgrst,'reload schema';
commit;
