-- Pulse Messenger 4.23.0: account-wide notification categories for in-app and FCM push.
-- Apply after 20261226_notification_preferences.sql and 20261226_group_mentions.sql.

-- The original table allowed only four categories. In particular, message_mention
-- was listed by the group-mentions RPC but could not be stored because of this check.
alter table public.app_notification_preferences
  drop constraint if exists app_notification_preferences_event_type_check;

alter table public.app_notification_preferences
  add constraint app_notification_preferences_event_type_check
  check (event_type in (
    'new_message',
    'message_mention',
    'incoming_call',
    'social_comment',
    'social_like',
    'friend_request',
    'channel_post'
  ));

create or replace function public.notification_category_enabled(p_user_id uuid,p_event_type text)
returns boolean
language sql stable security definer set search_path=public,auth as $$
  select coalesce((
    select enabled
    from public.app_notification_preferences
    where user_id=p_user_id and event_type=p_event_type
  ),true);
$$;

create or replace function public.list_notification_preferences()
returns table(event_type text,enabled boolean)
language sql stable security definer set search_path=public,auth as $$
  select kinds.event_type, coalesce(p.enabled,true)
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

create or replace function public.set_notification_preference(p_event_type text,p_enabled boolean)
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
  insert into public.app_notification_preferences(user_id,event_type,enabled,updated_at)
  values(auth.uid(),p_event_type,p_enabled,now())
  on conflict(user_id,event_type) do update
    set enabled=excluded.enabled,updated_at=now();
  return true;
end;
$$;

revoke all on function public.notification_category_enabled(uuid,text) from public;
revoke all on function public.list_notification_preferences() from public;
revoke all on function public.set_notification_preference(text,boolean) from public;
grant execute on function public.notification_category_enabled(uuid,text) to authenticated,service_role;
grant execute on function public.list_notification_preferences() to authenticated;
grant execute on function public.set_notification_preference(text,boolean) to authenticated;
