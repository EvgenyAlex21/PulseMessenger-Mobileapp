-- Pulse Messenger 4.25.0: account-wide quiet-hours schedule for push notifications.
-- Apply after 20261226_notification_delivery_preferences.sql.

create table if not exists public.user_notification_quiet_hours (
  user_id uuid primary key references auth.users(id) on delete cascade,
  enabled boolean not null default false,
  start_time time not null default time '22:00',
  end_time time not null default time '07:00',
  days_mask smallint not null default 127, -- Monday=bit 0 ... Sunday=bit 6
  allow_calls boolean not null default true,
  allow_high_priority boolean not null default false,
  time_zone text not null default 'UTC',
  updated_at timestamptz not null default now(),
  constraint user_notification_quiet_hours_days_mask_check check (days_mask between 1 and 127),
  constraint user_notification_quiet_hours_time_check check (start_time <> end_time)
);

alter table public.user_notification_quiet_hours enable row level security;
revoke all on public.user_notification_quiet_hours from anon, authenticated;
grant select on public.user_notification_quiet_hours to service_role;

create or replace function public.get_my_notification_quiet_hours()
returns table(
  enabled boolean,
  start_time text,
  end_time text,
  days_mask integer,
  allow_calls boolean,
  allow_high_priority boolean,
  time_zone text
)
language sql stable security definer set search_path=public,auth as $$
  select
    coalesce(s.enabled, false),
    to_char(coalesce(s.start_time, time '22:00'), 'HH24:MI'),
    to_char(coalesce(s.end_time, time '07:00'), 'HH24:MI'),
    coalesce(s.days_mask, 127)::integer,
    coalesce(s.allow_calls, true),
    coalesce(s.allow_high_priority, false),
    coalesce(s.time_zone, 'UTC')
  from (select auth.uid() as user_id) current_user_row
  left join public.user_notification_quiet_hours s on s.user_id = current_user_row.user_id
  where current_user_row.user_id is not null;
$$;

create or replace function public.set_my_notification_quiet_hours(
  p_enabled boolean,
  p_start_time text,
  p_end_time text,
  p_days_mask integer,
  p_allow_calls boolean,
  p_allow_high_priority boolean,
  p_time_zone text
)
returns boolean
language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if p_start_time !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'
     or p_end_time !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$' then
    raise exception 'Время должно быть в формате ЧЧ:ММ';
  end if;
  if p_start_time = p_end_time then raise exception 'Время начала и окончания не должно совпадать'; end if;
  if p_days_mask < 1 or p_days_mask > 127 then raise exception 'Выберите хотя бы один день недели'; end if;
  if p_time_zone is null or length(p_time_zone) > 80
     or not exists (select 1 from pg_timezone_names where name = p_time_zone) then
    raise exception 'Недопустимый часовой пояс';
  end if;
  insert into public.user_notification_quiet_hours(
    user_id,enabled,start_time,end_time,days_mask,allow_calls,allow_high_priority,time_zone,updated_at
  ) values (
    auth.uid(),p_enabled,p_start_time::time,p_end_time::time,p_days_mask::smallint,
    p_allow_calls,p_allow_high_priority,p_time_zone,now()
  )
  on conflict(user_id) do update set
    enabled=excluded.enabled,
    start_time=excluded.start_time,
    end_time=excluded.end_time,
    days_mask=excluded.days_mask,
    allow_calls=excluded.allow_calls,
    allow_high_priority=excluded.allow_high_priority,
    time_zone=excluded.time_zone,
    updated_at=now();
  return true;
end;
$$;

revoke all on function public.get_my_notification_quiet_hours() from public;
revoke all on function public.set_my_notification_quiet_hours(boolean,text,text,integer,boolean,boolean,text) from public;
grant execute on function public.get_my_notification_quiet_hours() to authenticated;
grant execute on function public.set_my_notification_quiet_hours(boolean,text,text,integer,boolean,boolean,text) to authenticated;

notify pgrst, 'reload schema';
