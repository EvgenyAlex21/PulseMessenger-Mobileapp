-- Pulse Messenger 1.0.0: authenticated 1:1 WebRTC call signaling.
-- Run in Supabase SQL Editor. Signaling rows contain SDP/ICE only; media stays peer-to-peer.

create table if not exists public.call_sessions (
    id uuid primary key default gen_random_uuid(),
    caller_id uuid not null references auth.users(id) on delete cascade,
    callee_id uuid not null references auth.users(id) on delete cascade,
    call_type text not null check (call_type in ('audio', 'video')),
    status text not null default 'ringing'
        check (status in ('ringing', 'accepted', 'rejected', 'ended', 'missed')),
    offer_sdp text,
    answer_sdp text,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    ended_at timestamptz,
    constraint call_sessions_not_self check (caller_id <> callee_id)
);

create table if not exists public.call_ice_candidates (
    id bigint generated always as identity primary key,
    call_id uuid not null references public.call_sessions(id) on delete cascade,
    sender_id uuid not null references auth.users(id) on delete cascade,
    target_id uuid not null references auth.users(id) on delete cascade,
    candidate text not null,
    sdp_mid text,
    sdp_mline_index integer not null default 0,
    created_at timestamptz not null default now(),
    constraint call_ice_not_self check (sender_id <> target_id)
);

create index if not exists idx_call_sessions_callee_status
    on public.call_sessions(callee_id, status, created_at desc);
create index if not exists idx_call_sessions_caller_status
    on public.call_sessions(caller_id, status, created_at desc);
create index if not exists idx_call_ice_target_call_id
    on public.call_ice_candidates(target_id, call_id, id);

alter table public.call_sessions enable row level security;
alter table public.call_ice_candidates enable row level security;

-- A call may only be initiated between members of an existing personal chat.
drop policy if exists call_sessions_insert_chat_members on public.call_sessions;
create policy call_sessions_insert_chat_members on public.call_sessions
for insert to authenticated
with check (
    caller_id = auth.uid()
    and status = 'ringing'
    and offer_sdp is null
    and answer_sdp is null
    and ended_at is null
    and exists (
        select 1
          from public.chats c
         where c.type = 'personal'
           and exists (select 1 from public.chat_members a where a.chat_id = c.id and a.user_id = auth.uid())
           and exists (select 1 from public.chat_members b where b.chat_id = c.id and b.user_id = callee_id)
    )
);

drop policy if exists call_sessions_read_participants on public.call_sessions;
create policy call_sessions_read_participants on public.call_sessions
for select to authenticated
using (caller_id = auth.uid() or callee_id = auth.uid());

drop policy if exists call_sessions_update_participants on public.call_sessions;
create policy call_sessions_update_participants on public.call_sessions
for update to authenticated
using (caller_id = auth.uid() or callee_id = auth.uid())
with check (caller_id = auth.uid() or callee_id = auth.uid());

-- Each ICE candidate can only be sent by one participant to the other participant.
drop policy if exists call_ice_read_participants on public.call_ice_candidates;
create policy call_ice_read_participants on public.call_ice_candidates
for select to authenticated
using (
    exists (
        select 1 from public.call_sessions s
        where s.id = call_id and (s.caller_id = auth.uid() or s.callee_id = auth.uid())
    )
);

drop policy if exists call_ice_insert_sender on public.call_ice_candidates;
create policy call_ice_insert_sender on public.call_ice_candidates
for insert to authenticated
with check (
    sender_id = auth.uid()
    and exists (
        select 1 from public.call_sessions s
        where s.id = call_id
          and ((s.caller_id = auth.uid() and s.callee_id = target_id)
            or (s.callee_id = auth.uid() and s.caller_id = target_id))
          and s.status in ('ringing', 'accepted')
    )
);

-- Do not allow the Android client to rewrite participant identity or call type.
revoke all on public.call_sessions from authenticated;
grant select on public.call_sessions to authenticated;
grant insert (caller_id, callee_id, call_type, status) on public.call_sessions to authenticated;
grant update (status, offer_sdp, answer_sdp) on public.call_sessions to authenticated;
revoke all on public.call_ice_candidates from authenticated;
grant select on public.call_ice_candidates to authenticated;
grant insert (call_id, sender_id, target_id, candidate, sdp_mid, sdp_mline_index)
    on public.call_ice_candidates to authenticated;

-- Set ended_at and updated_at consistently when call status changes.
create or replace function public.touch_call_session()
returns trigger language plpgsql as $$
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
    if new.status is distinct from old.status then
        if old.status = 'ringing' then
            if not ((auth.uid() = old.callee_id and new.status in ('accepted', 'rejected'))
                 or (auth.uid() = old.caller_id and new.status in ('ended', 'missed'))) then
                raise exception 'Invalid ringing call transition';
            end if;
        elsif old.status = 'accepted' then
            if new.status <> 'ended' or auth.uid() not in (old.caller_id, old.callee_id) then
                raise exception 'Invalid active call transition';
            end if;
        else
            raise exception 'A completed call cannot be changed';
        end if;
    end if;
    new.updated_at := now();
    if new.status in ('rejected', 'ended', 'missed') and old.status not in ('rejected', 'ended', 'missed') then
        new.ended_at := now();
    end if;
    return new;
end;
$$;
drop trigger if exists call_sessions_touch on public.call_sessions;
create trigger call_sessions_touch before update on public.call_sessions
for each row execute procedure public.touch_call_session();
