-- Pulse Messenger 4.35.0: resilient maintenance claims.
-- Safe to apply after 20261226_next_generation_messaging.sql.

begin;

create index if not exists scheduled_messages_status_due_updated_idx
  on public.scheduled_messages(status, scheduled_for, updated_at);

-- A worker may crash after claiming a row. Reclaim stale processing rows; mark
-- exhausted rows failed so the attempts CHECK constraint is never exceeded.
update public.scheduled_messages
   set status = 'failed',
       last_error = coalesce(last_error, 'delivery_attempt_limit_reached'),
       updated_at = now()
 where status = 'processing'
   and attempts >= 50
   and updated_at < now() - interval '15 minutes';

create or replace function public.claim_due_scheduled_messages(p_limit integer default 50)
returns setof public.scheduled_messages
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  -- A row left in processing because an Edge Function crashed is eligible
  -- again after 15 minutes. Claiming is atomic and bounded by the table CHECK.
  return query
  with due as (
    select s.id
      from public.scheduled_messages s
     where s.attempts < 50
       and (
         (s.status = 'pending' and s.scheduled_for <= now())
         or (s.status = 'processing' and s.updated_at < now() - interval '15 minutes')
       )
     order by s.scheduled_for, s.created_at
     limit greatest(1, least(coalesce(p_limit, 50), 200))
     for update skip locked
  )
  update public.scheduled_messages s
     set status = 'processing',
         attempts = s.attempts + 1,
         updated_at = now()
    from due
   where s.id = due.id
  returning s.*;
end;
$$;
revoke all on function public.claim_due_scheduled_messages(integer) from public, anon, authenticated;
grant execute on function public.claim_due_scheduled_messages(integer) to service_role;

-- Do not repeatedly claim poisoned or exhausted cleanup entries. Valid objects
-- are still retried after a transient Storage failure, up to 100 attempts.
create or replace function public.claim_expired_media_cleanup(p_limit integer default 100)
returns setof public.expired_media_cleanup
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  return query
  with exhausted as (
    update public.expired_media_cleanup q
       set last_error = coalesce(q.last_error, 'cleanup_attempt_limit_reached'),
           claimed_at = coalesce(q.claimed_at, now())
     where q.attempts >= 100
       and (q.claimed_at is null or q.claimed_at < now() - interval '10 minutes')
    returning q.id
  ), due as (
    select q.id
      from public.expired_media_cleanup q
     where q.attempts < 100
       and (q.claimed_at is null or q.claimed_at < now() - interval '10 minutes')
     order by q.queued_at, q.id
     limit greatest(1, least(coalesce(p_limit, 100), 500))
     for update skip locked
  )
  update public.expired_media_cleanup q
     set claimed_at = now(), attempts = q.attempts + 1
    from due
   where q.id = due.id
  returning q.*;
end;
$$;
revoke all on function public.claim_expired_media_cleanup(integer) from public, anon, authenticated;
grant execute on function public.claim_expired_media_cleanup(integer) to service_role;

comment on function public.claim_due_scheduled_messages(integer) is
  'Atomically claims due MLS ciphertext schedules and reclaims stale worker leases; service_role only.';
comment on function public.claim_expired_media_cleanup(integer) is
  'Atomically claims expired media cleanup jobs with bounded attempts and stale-lease recovery; service_role only.';

commit;
