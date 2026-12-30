-- Rate-limit and retention guard for client-reported aggregate call quality telemetry.
-- No audio/video, SDP, IP address or device fingerprint is stored by this table.

create index if not exists call_quality_samples_user_call_time_idx
  on public.call_quality_samples(user_id, call_id, sample_at desc);

create or replace function public.guard_call_quality_sample()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  if new.sample_at is null then new.sample_at := now(); end if;
  if new.sample_at < now() - interval '5 minutes' or new.sample_at > now() + interval '1 minute' then
    raise exception 'invalid_call_quality_sample_time';
  end if;
  -- Prevent a noisy or modified client from flooding telemetry. Samples are
  -- accepted no more frequently than once per 10 seconds per call and user.
  perform pg_advisory_xact_lock(hashtextextended(new.call_id::text || ':' || new.user_id::text, 0));
  if exists (
    select 1 from public.call_quality_samples q
    where q.call_id = new.call_id
      and q.user_id = new.user_id
      and q.sample_at > now() - interval '10 seconds'
  ) then
    return null;
  end if;
  return new;
end;
$$;

drop trigger if exists call_quality_samples_guard on public.call_quality_samples;
create trigger call_quality_samples_guard
before insert on public.call_quality_samples
for each row execute function public.guard_call_quality_sample();

create or replace function public.trim_call_quality_samples()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  delete from public.call_quality_samples
   where user_id = new.user_id
     and sample_at < now() - interval '30 days';
  delete from public.call_quality_samples
   where id in (
     select id from public.call_quality_samples
      where call_id = new.call_id and user_id = new.user_id
      order by sample_at desc, id desc
      offset 1500
   );
  return null;
end;
$$;

drop trigger if exists call_quality_samples_trim on public.call_quality_samples;
create trigger call_quality_samples_trim
after insert on public.call_quality_samples
for each row execute function public.trim_call_quality_samples();

revoke all on function public.guard_call_quality_sample() from public, anon, authenticated;
revoke all on function public.trim_call_quality_samples() from public, anon, authenticated;
