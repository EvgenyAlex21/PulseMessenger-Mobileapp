-- Pulse Messenger 4.28.0 — authenticated ICE restart signaling for 1:1 calls.
-- Apply after the existing call_sessions / call_ice_candidates migrations.

create table if not exists public.call_signaling_events (
  id bigint generated always as identity primary key,
  call_id uuid not null references public.call_sessions(id) on delete cascade,
  sender_id uuid not null references auth.users(id) on delete cascade,
  target_id uuid not null references auth.users(id) on delete cascade,
  event_type text not null check (event_type in ('restart_request','offer','answer')),
  negotiation_id uuid not null,
  sdp text,
  created_at timestamptz not null default now(),
  constraint call_signaling_events_distinct check (sender_id <> target_id),
  constraint call_signaling_events_sdp check (
    (event_type = 'restart_request' and sdp is null) or
    (event_type in ('offer','answer') and sdp is not null and length(sdp) <= 200000)
  )
);
create unique index if not exists call_signaling_events_idempotency_idx
  on public.call_signaling_events(call_id, sender_id, event_type, negotiation_id);
create index if not exists call_signaling_events_inbox_idx
  on public.call_signaling_events(target_id, call_id, id);

alter table public.call_signaling_events enable row level security;
revoke all on public.call_signaling_events from anon, authenticated;
grant select, insert on public.call_signaling_events to authenticated;
grant usage, select on sequence public.call_signaling_events_id_seq to authenticated;

drop policy if exists call_signaling_events_read_target on public.call_signaling_events;
create policy call_signaling_events_read_target on public.call_signaling_events
for select to authenticated using (
  target_id = auth.uid() and exists (
    select 1 from public.call_sessions s where s.id = call_id
      and s.status = 'accepted' and auth.uid() in (s.caller_id,s.callee_id)
  )
);

drop policy if exists call_signaling_events_insert_participant on public.call_signaling_events;
create policy call_signaling_events_insert_participant on public.call_signaling_events
for insert to authenticated with check (
  sender_id = auth.uid() and exists (
    select 1 from public.call_sessions s where s.id = call_id and s.status = 'accepted'
      and ((s.caller_id = auth.uid() and s.callee_id = target_id)
        or (s.callee_id = auth.uid() and s.caller_id = target_id))
  )
);
