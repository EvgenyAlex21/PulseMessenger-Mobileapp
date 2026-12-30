-- Pulse Messenger 4.44.0: relay-only ICE fallback signaling and account-wide push master setting.
-- Apply after 20261226_call_reconnect.sql and notification preference/quiet-hours migrations.

-- Explicitly distinguish relay fallback requests from ordinary ICE restarts.
alter table public.call_signaling_events
  drop constraint if exists call_signaling_events_event_type_check;
alter table public.call_signaling_events
  add constraint call_signaling_events_event_type_check
  check (event_type in ('restart_request','relay_restart_request','offer','answer'));
alter table public.call_signaling_events
  drop constraint if exists call_signaling_events_sdp;
alter table public.call_signaling_events
  drop constraint if exists call_signaling_events_sdp_check;
alter table public.call_signaling_events
  add constraint call_signaling_events_sdp_check
  check (
    (event_type in ('restart_request','relay_restart_request') and sdp is null) or
    (event_type in ('offer','answer') and sdp is not null and length(sdp) <= 200000)
  );

create table if not exists public.user_notification_settings (
  user_id uuid primary key references auth.users(id) on delete cascade,
  notifications_enabled boolean not null default true,
  updated_at timestamptz not null default now()
);
alter table public.user_notification_settings enable row level security;
revoke all on public.user_notification_settings from anon, authenticated;
grant select on public.user_notification_settings to service_role;

drop function if exists public.get_my_notifications_enabled();
create function public.get_my_notifications_enabled()
returns jsonb
language sql stable security definer set search_path=public,auth as $$
  select jsonb_build_object(
    'enabled', coalesce((select s.notifications_enabled from public.user_notification_settings s where s.user_id=auth.uid()),true),
    'updated_at_epoch_ms', coalesce((select floor(extract(epoch from s.updated_at)*1000)::bigint from public.user_notification_settings s where s.user_id=auth.uid()),0)
  );
$$;

drop function if exists public.set_my_notifications_enabled(boolean);
create function public.set_my_notifications_enabled(p_enabled boolean)
returns jsonb
language plpgsql security definer set search_path=public,auth as $$
declare saved public.user_notification_settings%rowtype;
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  insert into public.user_notification_settings(user_id,notifications_enabled,updated_at)
  values(auth.uid(),coalesce(p_enabled,true),now())
  on conflict(user_id) do update set notifications_enabled=excluded.notifications_enabled,updated_at=now()
  returning * into saved;
  return jsonb_build_object(
    'enabled', saved.notifications_enabled,
    'updated_at_epoch_ms', floor(extract(epoch from saved.updated_at)*1000)::bigint
  );
end;
$$;
revoke all on function public.get_my_notifications_enabled() from public;
revoke all on function public.set_my_notifications_enabled(boolean) from public;
grant execute on function public.get_my_notifications_enabled() to authenticated;
grant execute on function public.set_my_notifications_enabled(boolean) to authenticated;

notify pgrst, 'reload schema';
