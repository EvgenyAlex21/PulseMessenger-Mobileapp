-- Pulse Messenger 1.0.0: per-category in-app notification preferences.
-- Apply after 20261226_notification_center.sql.

create table if not exists public.app_notification_preferences (
  user_id uuid not null references auth.users(id) on delete cascade,
  event_type text not null check (event_type in ('social_comment','social_like','friend_request','channel_post')),
  enabled boolean not null default true,
  updated_at timestamptz not null default now(),
  primary key(user_id,event_type)
);
alter table public.app_notification_preferences enable row level security;
drop policy if exists app_notification_preferences_select_own on public.app_notification_preferences;
create policy app_notification_preferences_select_own on public.app_notification_preferences
  for select to authenticated using (user_id=auth.uid());
drop policy if exists app_notification_preferences_insert_own on public.app_notification_preferences;
create policy app_notification_preferences_insert_own on public.app_notification_preferences
  for insert to authenticated with check (user_id=auth.uid());
drop policy if exists app_notification_preferences_update_own on public.app_notification_preferences;
create policy app_notification_preferences_update_own on public.app_notification_preferences
  for update to authenticated using (user_id=auth.uid()) with check (user_id=auth.uid());

create or replace function public.notification_category_enabled(p_user_id uuid,p_event_type text)
returns boolean language sql stable security definer set search_path=public,auth as $$
  select coalesce((select enabled from public.app_notification_preferences
    where user_id=p_user_id and event_type=p_event_type),true);
$$;

create or replace function public.list_notification_preferences()
returns table(event_type text,enabled boolean)
language sql stable security definer set search_path=public,auth as $$
  select kinds.event_type, coalesce(p.enabled,true)
  from (values ('social_comment'),('social_like'),('friend_request'),('channel_post')) as kinds(event_type)
  left join public.app_notification_preferences p
    on p.user_id=auth.uid() and p.event_type=kinds.event_type
  where auth.uid() is not null
  order by kinds.event_type;
$$;

create or replace function public.set_notification_preference(p_event_type text,p_enabled boolean)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if p_event_type not in ('social_comment','social_like','friend_request','channel_post') then
    raise exception 'Недопустимая категория уведомлений';
  end if;
  insert into public.app_notification_preferences(user_id,event_type,enabled,updated_at)
  values(auth.uid(),p_event_type,p_enabled,now())
  on conflict(user_id,event_type) do update set enabled=excluded.enabled,updated_at=now();
  return true;
end; $$;

-- Replace the trigger bodies from 3.2.0 so preferences are enforced server-side.
create or replace function public.notify_social_comment()
returns trigger language plpgsql security definer set search_path=public,auth as $$
declare owner_id uuid; actor_name text;
begin
  select author_id into owner_id from public.social_posts where id=new.post_id;
  if owner_id is null or owner_id=new.author_id or not public.notification_category_enabled(owner_id,'social_comment') then return new; end if;
  select coalesce(display_name,username,'Пользователь') into actor_name from public.profiles where id=new.author_id;
  insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
  values(owner_id,new.author_id,'social_comment',coalesce(actor_name,'Пользователь') || ' прокомментировал публикацию',left(new.body,180),new.post_id);
  return new;
end; $$;

create or replace function public.notify_social_like()
returns trigger language plpgsql security definer set search_path=public,auth as $$
declare owner_id uuid; actor_name text;
begin
  select author_id into owner_id from public.social_posts where id=new.post_id;
  if owner_id is null or owner_id=new.user_id or not public.notification_category_enabled(owner_id,'social_like') then return new; end if;
  select coalesce(display_name,username,'Пользователь') into actor_name from public.profiles where id=new.user_id;
  insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
  values(owner_id,new.user_id,'social_like',coalesce(actor_name,'Пользователь') || ' оценил вашу публикацию','Новая отметка «Нравится»',new.post_id);
  return new;
end; $$;

create or replace function public.notify_friend_request()
returns trigger language plpgsql security definer set search_path=public,auth as $$
declare actor_name text;
begin
  if new.status <> 'pending' or not public.notification_category_enabled(new.receiver_id,'friend_request') then return new; end if;
  select coalesce(display_name,username,'Пользователь') into actor_name from public.profiles where id=new.sender_id;
  insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
  values(new.receiver_id,new.sender_id,'friend_request','Новая заявка в друзья',coalesce(actor_name,'Пользователь') || ' хочет добавить вас в друзья',new.id);
  return new;
end; $$;

create or replace function public.notify_channel_post()
returns trigger language plpgsql security definer set search_path=public,auth as $$
declare channel_title text; actor_name text;
begin
  select title into channel_title from public.pulse_channels where id=new.channel_id;
  select coalesce(display_name,username,'Администратор') into actor_name from public.profiles where id=new.author_id;
  insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
  select m.user_id,new.author_id,'channel_post',coalesce(channel_title,'Новый пост в канале'),
         left(coalesce(actor_name,'Администратор') || ': ' || new.body,200),new.channel_id
  from public.pulse_channel_members m
  where m.channel_id=new.channel_id and m.user_id <> new.author_id
    and public.notification_category_enabled(m.user_id,'channel_post');
  return new;
end; $$;

revoke all on function public.notification_category_enabled(uuid,text) from public;
revoke all on function public.list_notification_preferences() from public;
revoke all on function public.set_notification_preference(text,boolean) from public;
grant execute on function public.notification_category_enabled(uuid,text) to authenticated,service_role;
grant execute on function public.list_notification_preferences() to authenticated;
grant execute on function public.set_notification_preference(text,boolean) to authenticated;
