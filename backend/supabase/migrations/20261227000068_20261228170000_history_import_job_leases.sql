-- Serialize duplicate/retried history import requests with a fenced lease token.
-- A stale lease may be reclaimed after 30 minutes; the prior worker cannot refresh/finalize it.
alter table public.history_import_jobs
  add column if not exists locked_at timestamptz,
  add column if not exists lease_token uuid,
  add column if not exists attempts integer not null default 0;

do $$ begin
  if not exists (
    select 1 from pg_constraint
     where conname = 'history_import_jobs_attempts_check'
       and conrelid = 'public.history_import_jobs'::regclass
  ) then
    alter table public.history_import_jobs
      add constraint history_import_jobs_attempts_check check (attempts between 0 and 50);
  end if;
end $$;

create or replace function public.claim_history_import_job(p_job_id uuid, p_user_id uuid, p_lease_token uuid)
returns boolean
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  if p_job_id is null or p_user_id is null or p_lease_token is null then return false; end if;
  update public.history_import_jobs
     set status = 'started', locked_at = now(), lease_token = p_lease_token,
         attempts = attempts + 1, updated_at = now()
   where id = p_job_id
     and user_id = p_user_id
     and status <> 'completed'
     and attempts < 50
     and (locked_at is null or locked_at < now() - interval '30 minutes');
  return found;
end;
$$;

create or replace function public.refresh_history_import_job_lease(p_job_id uuid, p_user_id uuid, p_lease_token uuid)
returns boolean
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  if p_job_id is null or p_user_id is null or p_lease_token is null then return false; end if;
  update public.history_import_jobs
     set locked_at = now(), updated_at = now()
   where id = p_job_id and user_id = p_user_id and lease_token = p_lease_token
     and status = 'started'
     and locked_at >= now() - interval '30 minutes';
  return found;
end;
$$;

revoke all on function public.claim_history_import_job(uuid, uuid, uuid) from public, anon, authenticated;
revoke all on function public.refresh_history_import_job_lease(uuid, uuid, uuid) from public, anon, authenticated;
grant execute on function public.claim_history_import_job(uuid, uuid, uuid) to service_role;
grant execute on function public.refresh_history_import_job_lease(uuid, uuid, uuid) to service_role;
comment on function public.claim_history_import_job(uuid, uuid, uuid) is 'Atomic service-role-only lease with a fencing token; duplicate requests cannot create duplicate archive chats.';
comment on function public.refresh_history_import_job_lease(uuid, uuid, uuid) is 'Refresh only the active history-import lease token owned by this worker.';
