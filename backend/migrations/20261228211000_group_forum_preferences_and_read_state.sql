-- Pulse Messenger 4.55.0: group forum preferences, unread markers and editable topics.
-- Run after 20261226_pulse_foundation_hardening.sql.

begin;

-- A composite unique target is needed by the preference table's chat/topic FK.
create unique index if not exists group_topics_chat_id_id_uniq on public.group_topics(chat_id,id);

create table if not exists public.group_topic_preferences (
  chat_id uuid not null references public.chats(id) on delete cascade,
  topic_id uuid not null references public.group_topics(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  notification_mode text not null default 'all'
    check (notification_mode in ('all','mentions','muted')),
  is_pinned boolean not null default false,
  last_read_at timestamptz,
  updated_at timestamptz not null default now(),
  primary key (topic_id,user_id),
  constraint group_topic_preferences_chat_topic_fk
    foreign key (chat_id,topic_id) references public.group_topics(chat_id,id) on delete cascade
);

create index if not exists group_topic_preferences_user_pinned_idx
  on public.group_topic_preferences(user_id,is_pinned desc,updated_at desc);
create index if not exists messages_topic_activity_idx
  on public.messages(topic_id,created_at desc) where topic_id is not null;

alter table public.group_topic_preferences enable row level security;
revoke all on public.group_topic_preferences from anon,authenticated;

-- The function remains the only client-readable interface to per-user topic state.
drop function if exists public.list_group_topics(uuid);
create function public.list_group_topics(p_chat_id uuid)
returns table(
  id uuid,title text,description text,created_by uuid,created_at timestamptz,
  is_closed boolean,message_count bigint,last_message_at timestamptz,
  notification_mode text,is_pinned boolean,unread_count bigint
)
language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then
    raise exception 'Нет доступа к группе';
  end if;
  return query
    select
      t.id,t.title,t.description,t.created_by,t.created_at,t.is_closed,
      count(m.id) filter (where m.thread_root_id is null)::bigint,
      max(m.created_at),
      coalesce(pref.notification_mode,'all'),
      coalesce(pref.is_pinned,false),
      count(m.id) filter (
        where m.sender_id <> auth.uid()
          and m.created_at > coalesce(pref.last_read_at,t.created_at)
      )::bigint
    from public.group_topics t
    left join public.messages m on m.topic_id=t.id
    left join public.group_topic_preferences pref
      on pref.topic_id=t.id and pref.user_id=auth.uid()
    where t.chat_id=p_chat_id
    group by t.id,pref.notification_mode,pref.is_pinned,pref.last_read_at
    order by coalesce(pref.is_pinned,false) desc,max(m.created_at) desc nulls last,t.created_at desc;
end; $$;

create or replace function public.set_group_topic_preferences(
  p_chat_id uuid,p_topic_id uuid,p_notification_mode text default null,p_is_pinned boolean default null
) returns boolean
language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then
    raise exception 'Нет доступа к группе';
  end if;
  if not exists(select 1 from public.group_topics where id=p_topic_id and chat_id=p_chat_id) then
    raise exception 'Тема не найдена';
  end if;
  if p_notification_mode is not null and p_notification_mode not in ('all','mentions','muted') then
    raise exception 'Недопустимый режим уведомлений';
  end if;
  insert into public.group_topic_preferences(chat_id,topic_id,user_id,notification_mode,is_pinned,updated_at)
  values(p_chat_id,p_topic_id,auth.uid(),coalesce(p_notification_mode,'all'),coalesce(p_is_pinned,false),now())
  on conflict(topic_id,user_id) do update set
    notification_mode=coalesce(p_notification_mode,group_topic_preferences.notification_mode),
    is_pinned=coalesce(p_is_pinned,group_topic_preferences.is_pinned),
    updated_at=now();
  return true;
end; $$;

create or replace function public.mark_group_topic_read(p_chat_id uuid,p_topic_id uuid)
returns boolean
language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then
    raise exception 'Нет доступа к группе';
  end if;
  if not exists(select 1 from public.group_topics where id=p_topic_id and chat_id=p_chat_id) then
    raise exception 'Тема не найдена';
  end if;
  insert into public.group_topic_preferences(chat_id,topic_id,user_id,last_read_at,updated_at)
  values(p_chat_id,p_topic_id,auth.uid(),now(),now())
  on conflict(topic_id,user_id) do update set last_read_at=now(),updated_at=now();
  return true;
end; $$;

create or replace function public.update_group_topic(
  p_chat_id uuid,p_topic_id uuid,p_title text,p_description text default ''
) returns boolean
language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare clean_title text:=btrim(coalesce(p_title,'')); clean_description text:=btrim(coalesce(p_description,''));
begin
  if auth.uid() is null or not exists(
    select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')
  ) then raise exception 'Изменять тему могут только владелец и администраторы'; end if;
  if char_length(clean_title) not between 1 and 80 or char_length(clean_description)>500 then
    raise exception 'Название должно содержать 1–80 символов, описание — не более 500';
  end if;
  update public.group_topics set title=clean_title,description=clean_description,updated_at=now()
    where id=p_topic_id and chat_id=p_chat_id;
  if not found then raise exception 'Тема не найдена'; end if;
  return true;
end; $$;

-- Mention notifications also respect a user's topic-level mute choice.
create or replace function public.notify_group_message_mentions()
returns trigger language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare
  chat_kind text; mention_username text; mentioned_user uuid; sender_name text; message_preview text;
begin
  if new.body is null or length(new.body)=0 or new.message_type<>'text' then return new; end if;
  select type into chat_kind from public.chats where id=new.chat_id;
  if chat_kind<>'group' then return new; end if;
  select coalesce(nullif(display_name,''),username,'Участник') into sender_name
    from public.profiles where id=new.sender_id;
  message_preview:=left(regexp_replace(new.body,'\s+',' ','g'),120);
  for mention_username in
    select distinct lower(trim(both '@' from token))
    from regexp_split_to_table(new.body,E'\\s+') as token
    where token ~* '^@[a-z0-9_]{2,32}[,.!?;:]?$'
  loop
    mention_username:=regexp_replace(mention_username,'[,.!?;:]$','');
    select p.id into mentioned_user from public.profiles p
      join public.chat_members cm on cm.user_id=p.id and cm.chat_id=new.chat_id
      where lower(p.username)=mention_username and p.id<>new.sender_id limit 1;
    if mentioned_user is not null
      and public.notification_category_enabled(mentioned_user,'message_mention')
      and not exists(
        select 1 from public.group_topic_preferences pref
        where pref.user_id=mentioned_user and pref.topic_id=new.topic_id and pref.notification_mode='muted'
      ) then
      insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
      values(mentioned_user,new.sender_id,'message_mention','Вас упомянули в группе',
        coalesce(sender_name,'Участник')||': '||message_preview,new.chat_id);
    end if;
    mentioned_user:=null;
  end loop;
  return new;
end; $$;

revoke all on function public.list_group_topics(uuid) from public;
revoke all on function public.set_group_topic_preferences(uuid,uuid,text,boolean) from public;
revoke all on function public.mark_group_topic_read(uuid,uuid) from public;
revoke all on function public.update_group_topic(uuid,uuid,text,text) from public;
grant execute on function public.list_group_topics(uuid) to authenticated;
grant execute on function public.set_group_topic_preferences(uuid,uuid,text,boolean) to authenticated;
grant execute on function public.mark_group_topic_read(uuid,uuid) to authenticated;
grant execute on function public.update_group_topic(uuid,uuid,text,text) to authenticated;

notify pgrst, 'reload schema';

commit;
