-- Pulse Messenger: account session/device inventory and remote refresh-session revocation.
-- Apply with the Supabase SQL editor or the project's migration workflow before enabling the UI.
-- This does not revoke already-issued access JWTs immediately; they remain valid until exp.

create table if not exists public.pulse_auth_session_devices (
    session_id uuid primary key,
    user_id uuid not null references auth.users(id) on delete cascade,
    device_name text not null default 'Unknown device',
    platform text not null default 'unknown',
    app_version text,
    created_at timestamptz not null default now(),
    last_seen_at timestamptz not null default now()
);

create index if not exists pulse_auth_session_devices_user_idx
    on public.pulse_auth_session_devices(user_id, last_seen_at desc);

alter table public.pulse_auth_session_devices enable row level security;
revoke all on table public.pulse_auth_session_devices from public, anon, authenticated;

create or replace function public.pulse_register_auth_session_device(
    p_device_name text,
    p_platform text,
    p_app_version text
)
returns void
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_session_id uuid := nullif(auth.jwt() ->> 'session_id', '')::uuid;
begin
    if v_user_id is null or v_session_id is null then
        raise exception 'Authenticated session id is required' using errcode = '28000';
    end if;

    if not exists (
        select 1 from auth.sessions s
        where s.id = v_session_id and s.user_id = v_user_id
    ) then
        raise exception 'Current authentication session was not found' using errcode = '28000';
    end if;

    insert into public.pulse_auth_session_devices(
        session_id, user_id, device_name, platform, app_version, last_seen_at
    ) values (
        v_session_id,
        v_user_id,
        left(coalesce(nullif(trim(p_device_name), ''), 'Android device'), 120),
        left(coalesce(nullif(trim(p_platform), ''), 'unknown'), 32),
        left(nullif(trim(p_app_version), ''), 40),
        now()
    )
    on conflict (session_id) do update set
        device_name = excluded.device_name,
        platform = excluded.platform,
        app_version = excluded.app_version,
        last_seen_at = now()
    where public.pulse_auth_session_devices.user_id = excluded.user_id;
end;
$$;

create or replace function public.pulse_list_auth_sessions()
returns table(
    session_id uuid,
    device_name text,
    platform text,
    app_version text,
    created_at timestamptz,
    last_seen_at timestamptz,
    is_current boolean
)
language plpgsql
stable
security definer
set search_path = public, auth, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_current_session_id uuid := nullif(auth.jwt() ->> 'session_id', '')::uuid;
begin
    if v_user_id is null or v_current_session_id is null then
        raise exception 'Authenticated session id is required' using errcode = '28000';
    end if;

    return query
    select
        s.id,
        coalesce(d.device_name, 'Unknown device')::text,
        coalesce(d.platform, 'unknown')::text,
        d.app_version,
        s.created_at,
        coalesce(d.last_seen_at, s.created_at),
        s.id = v_current_session_id
    from auth.sessions s
    left join public.pulse_auth_session_devices d
        on d.session_id = s.id and d.user_id = v_user_id
    where s.user_id = v_user_id
    order by (s.id = v_current_session_id) desc, coalesce(d.last_seen_at, s.created_at) desc;
end;
$$;

create or replace function public.pulse_revoke_auth_session(p_session_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_current_session_id uuid := nullif(auth.jwt() ->> 'session_id', '')::uuid;
    v_deleted integer := 0;
begin
    if v_user_id is null or v_current_session_id is null then
        raise exception 'Authenticated session id is required' using errcode = '28000';
    end if;
    if p_session_id is null or p_session_id = v_current_session_id then
        raise exception 'Cannot revoke the current session from itself' using errcode = '22023';
    end if;

    delete from auth.sessions s
    where s.id = p_session_id and s.user_id = v_user_id;
    get diagnostics v_deleted = row_count;

    delete from public.pulse_auth_session_devices d
    where d.session_id = p_session_id and d.user_id = v_user_id;

    return v_deleted = 1;
end;
$$;

revoke all on function public.pulse_register_auth_session_device(text, text, text) from public, anon;
revoke all on function public.pulse_list_auth_sessions() from public, anon;
revoke all on function public.pulse_revoke_auth_session(uuid) from public, anon;
grant execute on function public.pulse_register_auth_session_device(text, text, text) to authenticated;
grant execute on function public.pulse_list_auth_sessions() to authenticated;
grant execute on function public.pulse_revoke_auth_session(uuid) to authenticated;

comment on table public.pulse_auth_session_devices is
    'Non-secret device labels for Supabase Auth sessions. Tokens and IP addresses are not stored here.';
comment on function public.pulse_revoke_auth_session(uuid) is
    'Deletes an owned auth.sessions row and its refresh-session lineage. Existing access JWTs may remain valid until exp.';


create or replace function public.pulse_revoke_other_auth_sessions()
returns integer
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
    v_user_id uuid := auth.uid();
    v_current_session_id uuid := nullif(auth.jwt() ->> 'session_id', '')::uuid;
    v_deleted integer := 0;
begin
    if v_user_id is null or v_current_session_id is null then
        raise exception 'Authenticated session id is required' using errcode = '28000';
    end if;

    delete from auth.sessions s
    where s.user_id = v_user_id and s.id <> v_current_session_id;
    get diagnostics v_deleted = row_count;

    delete from public.pulse_auth_session_devices d
    where d.user_id = v_user_id and d.session_id <> v_current_session_id;

    return v_deleted;
end;
$$;

revoke all on function public.pulse_revoke_other_auth_sessions() from public, anon;
grant execute on function public.pulse_revoke_other_auth_sessions() to authenticated;
comment on function public.pulse_revoke_other_auth_sessions() is
    'Revokes all other refresh sessions for the authenticated user, preserving the current session. Existing access JWTs may remain valid until exp.';
