-- Pulse Messenger 3.9.0: @username mentions in group chats.
-- Apply after the group management and notification-center/preferences migrations.

create or replace function public.list_notification_preferences()
returns table(event_type text,enabled boolean)
language sql stable security definer set search_path=public,auth as $$
  select kinds.event_type, coalesce(p.enabled,true)
  from (values
    ('social_comment'),('social_like'),('friend_request'),('channel_post'),('message_mention')
  ) as kinds(event_type)
  left join public.app_notification_preferences p
    on p.user_id=auth.uid() and p.event_type=kinds.event_type
  order by kinds.event_type;
$$;

create or replace function public.notify_group_message_mentions()
returns trigger
language plpgsql
security definer
set search_path=public,auth
as $$
declare
  chat_kind text;
  mention_username text;
  mentioned_user uuid;
  sender_name text;
  message_preview text;
begin
  if new.body is null or length(new.body)=0 or new.message_type<>'text' then
    return new;
  end if;

  select type into chat_kind from public.chats where id=new.chat_id;
  if chat_kind<>'group' then return new; end if;

  select coalesce(nullif(display_name,''),username,'Участник')
    into sender_name from public.profiles where id=new.sender_id;
  message_preview := left(regexp_replace(new.body,'\s+',' ','g'),120);

  for mention_username in
    select distinct lower(trim(both '@' from token))
    from regexp_split_to_table(new.body, E'\\s+') as token
    where token ~* '^@[a-z0-9_]{2,32}[,.!?;:]?$'
  loop
    mention_username := regexp_replace(mention_username,'[,.!?;:]$','');
    select p.id into mentioned_user
      from public.profiles p
      join public.chat_members cm on cm.user_id=p.id and cm.chat_id=new.chat_id
      where lower(p.username)=mention_username
        and p.id<>new.sender_id
      limit 1;

    if mentioned_user is not null
       and public.notification_category_enabled(mentioned_user,'message_mention') then
      insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
      values(
        mentioned_user,new.sender_id,'message_mention',
        'Вас упомянули в группе',
        coalesce(sender_name,'Участник') || ': ' || message_preview,
        new.chat_id
      );
    end if;
    mentioned_user := null;
  end loop;

  return new;
end;
$$;

drop trigger if exists group_message_mentions_notification on public.messages;
create trigger group_message_mentions_notification
after insert on public.messages
for each row execute function public.notify_group_message_mentions();

revoke all on function public.notify_group_message_mentions() from public;
revoke all on function public.list_notification_preferences() from public;
grant execute on function public.list_notification_preferences() to authenticated;
