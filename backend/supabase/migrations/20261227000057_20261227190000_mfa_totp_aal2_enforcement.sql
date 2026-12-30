-- Pulse Messenger: require AAL2 for authenticated access to core messaging data
-- only for users who have a verified MFA factor. Users without MFA retain the
-- existing access behavior; users with MFA must complete a fresh second-factor
-- challenge before reading or mutating protected rows.
--
-- This is intentionally a RESTRICTIVE policy. It is ANDed with the existing
-- chat-membership/ownership policies and cannot grant access on its own.

create or replace function public.pulse_mfa_aal2_allowed()
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select
    not exists (
      select 1
      from auth.mfa_factors as factor
      where factor.user_id = (select auth.uid())
        and factor.status = 'verified'
    )
    or coalesce((select auth.jwt() ->> 'aal'), 'aal1') = 'aal2';
$$;

revoke all on function public.pulse_mfa_aal2_allowed() from public, anon;
grant execute on function public.pulse_mfa_aal2_allowed() to authenticated, authenticator;

-- Defense in depth for write paths implemented by SECURITY DEFINER RPCs. The
-- request JWT remains available to auth.uid()/auth.jwt() inside the trigger.
-- Service-role maintenance jobs have no auth.uid() and are not user MFA flows.
create or replace function public.pulse_mfa_aal2_write_guard()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if (select auth.uid()) is not null
     and not (select public.pulse_mfa_aal2_allowed()) then
    raise exception using
      errcode = '42501',
      message = 'mfa_aal2_required';
  end if;
  if tg_op = 'DELETE' then return old; end if;
  return new;
end;
$$;
revoke all on function public.pulse_mfa_aal2_write_guard() from public, anon, authenticated;

-- Apply the opt-in AAL2 rule to every application table currently present in
-- the exposed public schema, not merely the tables known to this client version.
-- New public tables created by later migrations must call this policy installer
-- or receive equivalent policies/triggers before they are exposed. `TO authenticated` leaves anonymous
-- public content and service-role maintenance behavior unchanged.
do $$
declare
  table_name text;
begin
  for table_name in
    select c.relname
      from pg_class as c
      join pg_namespace as n on n.oid = c.relnamespace
     where n.nspname = 'public'
       and c.relkind in ('r', 'p')
       and c.relname not in ('spatial_ref_sys')
  loop
    execute format('alter table public.%I enable row level security', table_name);
    execute format('drop policy if exists pulse_mfa_aal2_required on public.%I', table_name);
    execute format(
      'create policy pulse_mfa_aal2_required on public.%I as restrictive for all to authenticated using ((select public.pulse_mfa_aal2_allowed())) with check ((select public.pulse_mfa_aal2_allowed()))',
      table_name
    );
    -- Policies are attached to both partitioned roots and leaf tables so that
    -- direct leaf access is protected too. Row triggers are installed only on
    -- ordinary tables (relkind r); a trigger on a partitioned root is cloned
    -- automatically and would collide with separately managed leaf triggers.
    if exists (
      select 1 from pg_class as trigger_table
      join pg_namespace as trigger_schema on trigger_schema.oid = trigger_table.relnamespace
      where trigger_schema.nspname = 'public'
        and trigger_table.relname = table_name
        and trigger_table.relkind = 'r'
    ) then
      execute format('drop trigger if exists pulse_mfa_aal2_write_guard on public.%I', table_name);
      execute format(
        'create trigger pulse_mfa_aal2_write_guard before insert or update or delete on public.%I for each row execute function public.pulse_mfa_aal2_write_guard()',
        table_name
      );
    end if;
  end loop;
end;
$$;

-- Private Storage objects are subject to the same assurance requirement.
-- Existing bucket-specific owner/member policies remain authoritative in
-- addition to this restrictive policy. Public buckets remain public by design;
-- private user media must therefore live in non-public buckets.
do $$
begin
  if to_regclass('storage.objects') is not null then
    execute 'drop policy if exists pulse_mfa_aal2_required on storage.objects';
    execute 'create policy pulse_mfa_aal2_required on storage.objects as restrictive for all to authenticated using ((select public.pulse_mfa_aal2_allowed())) with check ((select public.pulse_mfa_aal2_allowed()))';
  end if;
end;
$$;

-- SECURITY DEFINER RPCs execute with their owner's table privileges and can
-- bypass ordinary RLS policies. Install a PostgREST pre-request guard so that
-- all Data API function calls, including SECURITY DEFINER read RPCs, require
-- AAL2 when the caller has opted into MFA. This hook does not cover Realtime or
-- Storage; the restrictive policies above cover those services.
create or replace function public.pulse_mfa_pre_request()
returns void
language plpgsql
security invoker
set search_path = ''
as $$
begin
  if (select auth.uid()) is not null
     and not (select public.pulse_mfa_aal2_allowed()) then
    raise insufficient_privilege using
      errcode = '42501',
      message = 'mfa_aal2_required';
  end if;
end;
$$;
revoke all on function public.pulse_mfa_pre_request() from public, anon;
grant execute on function public.pulse_mfa_pre_request() to authenticated, authenticator;

-- Do not silently overwrite an existing project's pre-request hook. If there
-- is none, register this guard automatically. If there is one, leave it intact
-- and require the operator to compose this guard into that existing function.
do $$
declare
  existing_hook text;
  authenticator_oid oid := to_regrole('authenticator');
  current_database_oid oid := (select oid from pg_database where datname = current_database());
begin
  if authenticator_oid is null then
    raise warning 'Supabase authenticator role is unavailable; configure pgrst.db_pre_request manually.';
    return;
  end if;
  select split_part(setting, '=', 2)
    into existing_hook
    from pg_db_role_setting as r
    cross join lateral unnest(r.setconfig) as cfg(setting)
   where r.setrole = authenticator_oid
     and r.setdatabase in (0, current_database_oid)
     and cfg.setting like 'pgrst.db_pre_request=%'
   order by case when r.setdatabase = current_database_oid then 0 else 1 end
   limit 1;

  if existing_hook is null or existing_hook = '' then
    execute 'alter role authenticator set pgrst.db_pre_request = ''public.pulse_mfa_pre_request''';
    perform pg_notify('pgrst', 'reload config');
  elsif existing_hook = 'public.pulse_mfa_pre_request' then
    perform pg_notify('pgrst', 'reload config');
  else
    raise warning 'Existing pgrst.db_pre_request hook (%) was preserved. Compose pulse_mfa_pre_request into it, then reload PostgREST config.', existing_hook;
  end if;
end;
$$;

comment on function public.pulse_mfa_aal2_allowed() is
  'Returns true for users without verified MFA, otherwise requires JWT aal=aal2. Used only in restrictive RLS policies.';
