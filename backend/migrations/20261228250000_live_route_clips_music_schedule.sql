-- Pulse Messenger 4.59.0: route history, clip relevance signals, and cloud scheduling.
begin;

-- 3.12 Live location: route recording is explicit opt-in and has short retention.
alter table public.pulse_live_location_sessions
  add column if not exists record_route boolean not null default false;
create table if not exists public.pulse_live_location_route_points (
  id bigint generated always as identity primary key,
  session_id uuid not null references public.pulse_live_location_sessions(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  latitude double precision not null check (latitude between -90 and 90),
  longitude double precision not null check (longitude between -180 and 180),
  accuracy_m double precision check (accuracy_m between 0 and 100000),
  recorded_at timestamptz not null default now()
);
create index if not exists pulse_live_location_route_session_time_idx
  on public.pulse_live_location_route_points(session_id, recorded_at desc);
create index if not exists pulse_live_location_route_retention_idx
  on public.pulse_live_location_route_points(recorded_at);
alter table public.pulse_live_location_route_points enable row level security;
revoke all on public.pulse_live_location_route_points from public, anon, authenticated;

drop function if exists public.pulse_start_live_location(uuid, integer, text);
create function public.pulse_start_live_location(
  p_chat_id uuid, p_duration_minutes integer, p_label text default 'Геопозиция', p_record_route boolean default false
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare sid uuid;
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;
  if p_duration_minutes not in (15,30,60,120,240,480,720,1440) then raise exception 'invalid_live_location_duration'; end if;
  if exists(select 1 from public.pulse_e2e_conversations c where c.chat_id=p_chat_id and c.state='active') then
    raise exception 'live_location_disabled_for_e2e_chat';
  end if;
  insert into public.pulse_live_location_sessions(chat_id,user_id,expires_at,label,record_route)
  values(p_chat_id,auth.uid(),now()+make_interval(mins=>p_duration_minutes),left(trim(coalesce(p_label,'Геопозиция')),80),coalesce(p_record_route,false))
  returning id into sid;
  return sid;
end; $$;

drop function if exists public.pulse_update_live_location(uuid, double precision, double precision, double precision);
create function public.pulse_update_live_location(
  p_session_id uuid, p_latitude double precision, p_longitude double precision,
  p_accuracy_m double precision default null, p_record_route boolean default false
) returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare target public.pulse_live_location_sessions%rowtype; last_route timestamptz;
begin
  if auth.uid() is null or p_latitude is null or p_longitude is null
     or p_latitude not between -90 and 90 or p_longitude not between -180 and 180
     or (p_accuracy_m is not null and p_accuracy_m not between 0 and 100000) then
    raise exception 'invalid_live_location_point';
  end if;
  select * into target from public.pulse_live_location_sessions
   where id=p_session_id and user_id=auth.uid() for update;
  if target.id is null or target.stopped_at is not null or target.expires_at<=now() then
    raise exception 'live_location_session_inactive';
  end if;
  if exists(select 1 from public.pulse_e2e_conversations c where c.chat_id=target.chat_id and c.state='active') then
    raise exception 'live_location_disabled_for_e2e_chat';
  end if;
  insert into public.pulse_live_location_points(session_id,latitude,longitude,accuracy_m,updated_at)
  values(p_session_id,p_latitude,p_longitude,p_accuracy_m,now())
  on conflict(session_id) do update set latitude=excluded.latitude, longitude=excluded.longitude,
    accuracy_m=excluded.accuracy_m, updated_at=now();
  if target.record_route and coalesce(p_record_route,true) then
    select max(recorded_at) into last_route from public.pulse_live_location_route_points where session_id=p_session_id;
    if last_route is null or last_route<=now()-interval '15 seconds' then
      insert into public.pulse_live_location_route_points(session_id,user_id,chat_id,latitude,longitude,accuracy_m)
      values(target.id,target.user_id,target.chat_id,p_latitude,p_longitude,p_accuracy_m);
    end if;
  end if;
  return true;
end; $$;

create or replace function public.pulse_list_live_location_route(p_session_id uuid,p_limit integer default 6000)
returns table(session_id uuid,latitude double precision,longitude double precision,accuracy_m double precision,recorded_at timestamptz)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare target public.pulse_live_location_sessions%rowtype;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  select * into target from public.pulse_live_location_sessions where id=p_session_id;
  if target.id is null or not public.is_chat_member(target.chat_id) then raise exception 'route_not_available'; end if;
  if not target.record_route then raise exception 'route_recording_not_enabled'; end if;
  if target.expires_at<now()-interval '24 hours' or target.stopped_at<now()-interval '24 hours' then raise exception 'route_expired'; end if;
  if exists(select 1 from public.pulse_e2e_conversations c where c.chat_id=target.chat_id and c.state='active') then
    raise exception 'live_location_disabled_for_e2e_chat';
  end if;
  return query
    select chosen.session_id,chosen.latitude,chosen.longitude,chosen.accuracy_m,chosen.recorded_at
    from (
      select rp.session_id,rp.latitude,rp.longitude,rp.accuracy_m,rp.recorded_at
      from public.pulse_live_location_route_points rp
      where rp.session_id=p_session_id and rp.chat_id=target.chat_id
      order by rp.recorded_at desc limit least(greatest(coalesce(p_limit,6000),1),6000)
    ) chosen order by chosen.recorded_at asc;
end; $$;

create or replace function public.pulse_purge_expired_live_locations()
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
  -- Keep the complete route until 24h after the session expires or is explicitly stopped.
  -- Deleting the parent session then cascades its route points; pruning by point timestamp
  -- would truncate a 24h session while it is still active.
  delete from public.pulse_live_location_sessions
   where expires_at<now()-interval '24 hours' or stopped_at<now()-interval '24 hours';
  get diagnostics affected=row_count;
  return affected;
end; $$;
revoke all on function public.pulse_start_live_location(uuid,integer,text,boolean) from public,anon;
revoke all on function public.pulse_update_live_location(uuid,double precision,double precision,double precision,boolean) from public,anon;
revoke all on function public.pulse_list_live_location_route(uuid,integer) from public,anon;
grant execute on function public.pulse_start_live_location(uuid,integer,text,boolean) to authenticated;
grant execute on function public.pulse_update_live_location(uuid,double precision,double precision,double precision,boolean) to authenticated;
grant execute on function public.pulse_list_live_location_route(uuid,integer) to authenticated;

-- 3.14 Clips: bounded per-viewer/per-post/day watch signals; 4.60 adds playback-session keys.
create table if not exists public.social_clip_watch_events (
  post_id uuid not null references public.social_posts(id) on delete cascade,
  viewer_id uuid not null references auth.users(id) on delete cascade,
  watch_date date not null default current_date,
  watched_ms integer not null default 0 check (watched_ms between 0 and 90000),
  duration_ms integer not null default 0 check (duration_ms between 0 and 90000),
  completed boolean not null default false,
  skipped boolean not null default false,
  updated_at timestamptz not null default now(),
  primary key(post_id,viewer_id,watch_date)
);
create index if not exists social_clip_watch_viewer_idx on public.social_clip_watch_events(viewer_id,watch_date desc);
alter table public.social_clip_watch_events enable row level security;
revoke all on public.social_clip_watch_events from public,anon,authenticated;
create or replace function public.record_social_clip_watch(
  p_post_id uuid,p_watched_ms integer,p_duration_ms integer,p_completed boolean default false,p_skipped boolean default false
) returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare duration_limit integer;
begin
  if auth.uid() is null or not public.can_view_social_post(p_post_id,auth.uid()) then return false; end if;
  if p_watched_ms not between 0 and 90000 or p_duration_ms not between 0 and 90000 then raise exception 'invalid_clip_watch_duration'; end if;
  if p_completed and (p_duration_ms<1000 or p_watched_ms<p_duration_ms*0.8) then raise exception 'invalid_clip_completion'; end if;
  if p_skipped and p_watched_ms>10000 then raise exception 'invalid_clip_skip'; end if;
  if not exists(select 1 from public.social_posts p where p.id=p_post_id and p.post_kind='clip') then raise exception 'not_a_clip'; end if;
  insert into public.social_clip_watch_events(post_id,viewer_id,watch_date,watched_ms,duration_ms,completed,skipped)
  values(p_post_id,auth.uid(),current_date,p_watched_ms,p_duration_ms,coalesce(p_completed,false),coalesce(p_skipped,false))
  on conflict(post_id,viewer_id,watch_date) do update set
    watched_ms=greatest(social_clip_watch_events.watched_ms,excluded.watched_ms),
    duration_ms=greatest(social_clip_watch_events.duration_ms,excluded.duration_ms),
    completed=social_clip_watch_events.completed or excluded.completed,
    skipped=social_clip_watch_events.skipped or excluded.skipped,updated_at=now();
  return true;
end; $$;
revoke all on function public.record_social_clip_watch(uuid,integer,integer,boolean,boolean) from public,anon;
grant execute on function public.record_social_clip_watch(uuid,integer,integer,boolean,boolean) to authenticated;

-- 3.16 Cloud scheduled messages for ordinary non-MLS chats. Server-stored text has
-- the same at-rest trust boundary as messages.body; MLS payloads remain ciphertext-only.
alter table public.scheduled_messages alter column encrypted_payload drop not null;
alter table public.scheduled_messages add column if not exists message_body text;
alter table public.scheduled_messages add column if not exists message_type text not null default 'text';
alter table public.scheduled_messages drop constraint if exists scheduled_messages_payload_mode_check;
alter table public.scheduled_messages add constraint scheduled_messages_payload_mode_check check (
  (crypto_protocol='MLS' and encrypted_payload is not null and message_body is null)
  or (crypto_protocol='SERVER_STORED' and encrypted_payload is null and message_body is not null and message_type='text')
);
create or replace function public.pulse_schedule_plaintext_message(
  p_chat_id uuid,p_body text,p_scheduled_for timestamptz,p_client_message_id uuid
) returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare schedule_id uuid;
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;
  if p_body is null or length(trim(p_body)) not between 1 and 20000 then raise exception 'invalid_scheduled_message_body'; end if;
  if p_scheduled_for is null or p_scheduled_for<now()+interval '1 minute' or p_scheduled_for>now()+interval '365 days' then raise exception 'invalid_scheduled_time'; end if;
  if p_client_message_id is null then raise exception 'client_message_id_required'; end if;
  if exists(select 1 from public.pulse_e2e_conversations c where c.chat_id=p_chat_id and c.state='active') then
    raise exception 'cloud_schedule_disabled_for_e2e_chat';
  end if;
  insert into public.scheduled_messages(chat_id,user_id,client_message_id,message_body,message_type,crypto_protocol,scheduled_for,status)
  values(p_chat_id,auth.uid(),p_client_message_id,trim(p_body),'text','SERVER_STORED',p_scheduled_for,'pending')
  returning id into schedule_id;
  return schedule_id;
end; $$;
revoke all on function public.pulse_schedule_plaintext_message(uuid,text,timestamptz,uuid) from public,anon;
grant execute on function public.pulse_schedule_plaintext_message(uuid,text,timestamptz,uuid) to authenticated;


-- Cancel a pending cloud-scheduled message without exposing arbitrary row updates.
create or replace function public.pulse_cancel_cloud_scheduled_message(p_schedule_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  update public.scheduled_messages
    set status='cancelled',updated_at=now()
    where id=p_schedule_id and user_id=auth.uid() and status in ('pending','failed')
      and crypto_protocol='SERVER_STORED';
  get diagnostics affected = row_count;
  return affected=1;
end; $$;
revoke all on function public.pulse_cancel_cloud_scheduled_message(uuid) from public,anon;
grant execute on function public.pulse_cancel_cloud_scheduled_message(uuid) to authenticated;

-- Prevent direct PostgREST inserts from bypassing the RPC's E2E guard.
create or replace function public.reject_server_stored_schedule_in_e2e()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if new.crypto_protocol='SERVER_STORED' and exists(
    select 1 from public.pulse_e2e_conversations e where e.chat_id=new.chat_id and e.state='active'
  ) then raise exception 'cloud_schedule_disabled_for_e2e_chat'; end if;
  return new;
end; $$;
drop trigger if exists scheduled_messages_e2e_guard on public.scheduled_messages;
create trigger scheduled_messages_e2e_guard before insert or update of chat_id,crypto_protocol,message_body
  on public.scheduled_messages for each row execute function public.reject_server_stored_schedule_in_e2e();
revoke all on function public.reject_server_stored_schedule_in_e2e() from public,anon,authenticated;

commit;
