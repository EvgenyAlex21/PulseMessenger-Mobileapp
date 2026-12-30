-- Pulse Messenger 3.2.0: persistent in-app notification center.
-- Apply after social_graph, social_feed, social_comments and channels migrations.

create table if not exists public.app_notifications (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  actor_id uuid references auth.users(id) on delete set null,
  event_type text not null,
  title text not null,
  body text not null default '',
  target_id uuid,
  is_read boolean not null default false,
  created_at timestamptz not null default now()
);
create index if not exists app_notifications_user_created_idx
  on public.app_notifications(user_id, created_at desc);
create index if not exists app_notifications_user_unread_idx
  on public.app_notifications(user_id, is_read, created_at desc);
alter table public.app_notifications enable row level security;

drop policy if exists app_notifications_select_own on public.app_notifications;
create policy app_notifications_select_own on public.app_notifications
  for select to authenticated using (user_id = auth.uid());
drop policy if exists app_notifications_update_own on public.app_notifications;
create policy app_notifications_update_own on public.app_notifications
  for update to authenticated using (user_id = auth.uid()) with check (user_id = auth.uid());
drop policy if exists app_notifications_delete_own on public.app_notifications;
create policy app_notifications_delete_own on public.app_notifications
  for delete to authenticated using (user_id = auth.uid());

create or replace function public.list_my_notifications(p_limit integer default 100)
returns table(notification_id uuid,event_type text,title text,body text,target_id uuid,is_read boolean,created_at timestamptz)
language sql stable security definer set search_path=public,auth as $$
  select n.id,n.event_type,n.title,n.body,n.target_id,n.is_read,n.created_at
  from public.app_notifications n
  where auth.uid() is not null and n.user_id=auth.uid()
  order by n.created_at desc limit greatest(1,least(coalesce(p_limit,100),200));
$$;

create or replace function public.mark_notification_read(p_notification_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  update public.app_notifications set is_read=true where id=p_notification_id and user_id=auth.uid();
  return found;
end; $$;

create or replace function public.mark_all_notifications_read()
returns integer language plpgsql security definer set search_path=public,auth as $$
declare changed integer;
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  update public.app_notifications set is_read=true where user_id=auth.uid() and is_read=false;
  get diagnostics changed = row_count;
  return changed;
end; $$;

create or replace function public.delete_my_notification(p_notification_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  delete from public.app_notifications where id=p_notification_id and user_id=auth.uid();
  return found;
end; $$;

-- Internal trigger helpers insert only for the actual content owner/recipient.
create or replace function public.notify_social_comment()
returns trigger language plpgsql security definer set search_path=public,auth as $$
declare owner_id uuid; actor_name text;
begin
  select author_id into owner_id from public.social_posts where id=new.post_id;
  if owner_id is null or owner_id=new.author_id then return new; end if;
  select coalesce(display_name,username,'Пользователь') into actor_name from public.profiles where id=new.author_id;
  insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
  values(owner_id,new.author_id,'social_comment',coalesce(actor_name,'Пользователь') || ' прокомментировал публикацию',
         left(new.body,180),new.post_id);
  return new;
end; $$;

create or replace function public.notify_social_like()
returns trigger language plpgsql security definer set search_path=public,auth as $$
declare owner_id uuid; actor_name text;
begin
  select author_id into owner_id from public.social_posts where id=new.post_id;
  if owner_id is null or owner_id=new.user_id then return new; end if;
  select coalesce(display_name,username,'Пользователь') into actor_name from public.profiles where id=new.user_id;
  insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
  values(owner_id,new.user_id,'social_like',coalesce(actor_name,'Пользователь') || ' оценил вашу публикацию','Новая отметка «Нравится»',new.post_id);
  return new;
end; $$;

create or replace function public.notify_friend_request()
returns trigger language plpgsql security definer set search_path=public,auth as $$
declare actor_name text;
begin
  if new.status <> 'pending' then return new; end if;
  select coalesce(display_name,username,'Пользователь') into actor_name from public.profiles where id=new.sender_id;
  insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
  values(new.receiver_id,new.sender_id,'friend_request','Новая заявка в друзья',
         coalesce(actor_name,'Пользователь') || ' хочет добавить вас в друзья',new.id);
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
  where m.channel_id=new.channel_id and m.user_id <> new.author_id;
  return new;
end; $$;

drop trigger if exists trg_notify_social_comment on public.social_post_comments;
create trigger trg_notify_social_comment after insert on public.social_post_comments
for each row execute function public.notify_social_comment();
drop trigger if exists trg_notify_social_like on public.social_post_likes;
create trigger trg_notify_social_like after insert on public.social_post_likes
for each row execute function public.notify_social_like();
drop trigger if exists trg_notify_friend_request on public.friend_requests;
create trigger trg_notify_friend_request after insert on public.friend_requests
for each row execute function public.notify_friend_request();
drop trigger if exists trg_notify_channel_post on public.pulse_channel_messages;
create trigger trg_notify_channel_post after insert on public.pulse_channel_messages
for each row execute function public.notify_channel_post();

revoke all on function public.list_my_notifications(integer) from public;
revoke all on function public.mark_notification_read(uuid) from public;
revoke all on function public.mark_all_notifications_read() from public;
revoke all on function public.delete_my_notification(uuid) from public;
grant execute on function public.list_my_notifications(integer) to authenticated;
grant execute on function public.mark_notification_read(uuid) to authenticated;
grant execute on function public.mark_all_notifications_read() to authenticated;
grant execute on function public.delete_my_notification(uuid) to authenticated;
