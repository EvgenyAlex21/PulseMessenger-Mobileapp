-- Pulse Messenger 4.35.0: privacy-bounded LiveKit SFU quality telemetry.
-- Apply after 20261226_group_calls_sfu.sql and 20261226_next_generation_messaging.sql.

begin;

create table if not exists public.group_call_quality_samples (
  id bigint generated always as identity primary key,
  room_id uuid not null references public.group_call_rooms(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  sample_at timestamptz not null default now(),
  transport text not null default 'livekit' check (transport = 'livekit'),
  connection_state text not null check (connection_state in ('new','connecting','connected','disconnected','failed','closed')),
  rtt_ms integer check (rtt_ms is null or rtt_ms between 0 and 60000),
  jitter_ms integer check (jitter_ms is null or jitter_ms between 0 and 10000),
  packet_loss_pct numeric(5,2) check (packet_loss_pct is null or packet_loss_pct between 0 and 100)
);

create index if not exists group_call_quality_room_time_idx
  on public.group_call_quality_samples(room_id, sample_at desc);

alter table public.group_call_quality_samples enable row level security;
drop policy if exists group_call_quality_participant_insert on public.group_call_quality_samples;
create policy group_call_quality_participant_insert
  on public.group_call_quality_samples for insert to authenticated
  with check (
    user_id = auth.uid()
    and exists (
      select 1
      from public.group_call_rooms r
      join public.chat_members cm on cm.chat_id = r.chat_id
      where r.id = room_id and cm.user_id = auth.uid() and r.status = 'active'
    )
  );
drop policy if exists group_call_quality_participant_read on public.group_call_quality_samples;
create policy group_call_quality_participant_read
  on public.group_call_quality_samples for select to authenticated
  using (
    exists (
      select 1
      from public.group_call_rooms r
      join public.chat_members cm on cm.chat_id = r.chat_id
      where r.id = room_id and cm.user_id = auth.uid()
    )
  );
grant select, insert on public.group_call_quality_samples to authenticated;
grant usage, select on sequence public.group_call_quality_samples_id_seq to authenticated;
revoke all on public.group_call_quality_samples from anon;

create or replace function public.guard_group_call_quality_sample()
returns trigger language plpgsql security definer set search_path = public, pg_temp as $$
begin
  if new.sample_at is null then new.sample_at := now(); end if;
  if new.sample_at < now() - interval '5 minutes' or new.sample_at > now() + interval '1 minute' then
    raise exception 'invalid_group_call_quality_sample_time';
  end if;
  perform pg_advisory_xact_lock(hashtextextended(new.room_id::text || ':' || new.user_id::text, 0));
  if exists (
    select 1 from public.group_call_quality_samples q
    where q.room_id = new.room_id and q.user_id = new.user_id
      and q.sample_at > now() - interval '10 seconds'
  ) then
    return null;
  end if;
  return new;
end;
$$;

drop trigger if exists group_call_quality_guard on public.group_call_quality_samples;
create trigger group_call_quality_guard
  before insert on public.group_call_quality_samples
  for each row execute function public.guard_group_call_quality_sample();

create or replace function public.trim_group_call_quality_samples()
returns trigger language plpgsql security definer set search_path = public, pg_temp as $$
begin
  delete from public.group_call_quality_samples where user_id = new.user_id
    and sample_at < now() - interval '30 days';
  delete from public.group_call_quality_samples where id in (
    select id from public.group_call_quality_samples
     where room_id = new.room_id and user_id = new.user_id
     order by sample_at desc, id desc offset 1500
  );
  return null;
end;
$$;

drop trigger if exists group_call_quality_trim on public.group_call_quality_samples;
create trigger group_call_quality_trim after insert on public.group_call_quality_samples
  for each row execute function public.trim_group_call_quality_samples();

revoke all on function public.guard_group_call_quality_sample() from public, anon, authenticated;
revoke all on function public.trim_group_call_quality_samples() from public, anon, authenticated;
comment on table public.group_call_quality_samples is
  'Aggregated LiveKit RTT/jitter/loss only. No media, IP, SDP, track identifiers or device fingerprint.';

commit;
