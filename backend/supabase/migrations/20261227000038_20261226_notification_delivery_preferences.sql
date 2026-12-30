-- Pulse Messenger 4.24.0: synchronized per-category sound, vibration and importance.
-- Apply after 20261226_notification_preferences_v2.sql.

alter table public.app_notification_preferences
  add column if not exists sound_enabled boolean not null default true,
  add column if not exists vibration_enabled boolean not null default true,
  add column if not exists importance smallint not null default 3;

alter table public.app_notification_preferences
  drop constraint if exists app_notification_preferences_importance_check;
alter table public.app_notification_preferences
  add constraint app_notification_preferences_importance_check
  check (importance in (1, 2, 3));

drop function if exists public.list_notification_preferences();

create function public.list_notification_preferences()
returns table(
  event_type text,
  enabled boolean,
  sound_enabled boolean,
  vibration_enabled boolean,
  importance smallint
)
language sql stable security definer set search_path=public,auth as $$
  select kinds.event_type,
         coalesce(p.enabled,true),
         coalesce(p.sound_enabled,true),
         coalesce(p.vibration_enabled,true),
         coalesce(p.importance,3)::smallint
  from (values
    ('new_message'),
    ('message_mention'),
    ('incoming_call'),
    ('social_comment'),
    ('social_like'),
    ('friend_request'),
    ('channel_post')
  ) as kinds(event_type)
  left join public.app_notification_preferences p
    on p.user_id=auth.uid() and p.event_type=kinds.event_type
  where auth.uid() is not null
  order by case kinds.event_type
    when 'new_message' then 1
    when 'message_mention' then 2
    when 'incoming_call' then 3
    when 'social_comment' then 4
    when 'social_like' then 5
    when 'friend_request' then 6
    when 'channel_post' then 7
    else 99
  end;
$$;

create or replace function public.set_notification_delivery_preference(
  p_event_type text,
  p_sound_enabled boolean,
  p_vibration_enabled boolean,
  p_importance integer
)
returns boolean
language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if p_event_type not in (
    'new_message','message_mention','incoming_call',
    'social_comment','social_like','friend_request','channel_post'
  ) then
    raise exception 'Недопустимая категория уведомлений';
  end if;
  if p_importance not in (1,2,3) then
    raise exception 'Недопустимый уровень важности уведомления';
  end if;
  insert into public.app_notification_preferences(
    user_id,event_type,enabled,sound_enabled,vibration_enabled,importance,updated_at
  ) values (
    auth.uid(),p_event_type,true,p_sound_enabled,p_vibration_enabled,p_importance,now()
  )
  on conflict(user_id,event_type) do update set
    sound_enabled=excluded.sound_enabled,
    vibration_enabled=excluded.vibration_enabled,
    importance=excluded.importance,
    updated_at=now();
  return true;
end;
$$;

revoke all on function public.list_notification_preferences() from public;
revoke all on function public.set_notification_delivery_preference(text,boolean,boolean,integer) from public;
grant execute on function public.list_notification_preferences() to authenticated;
grant execute on function public.set_notification_delivery_preference(text,boolean,boolean,integer) to authenticated;

notify pgrst, 'reload schema';
