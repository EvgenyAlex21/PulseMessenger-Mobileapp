-- Pulse Messenger 4.41.0 — full channel broadcast capabilities.
-- Apply after 20261226_channel_owner_controls.sql.
-- All mutations are exposed through SECURITY DEFINER RPCs with explicit role checks.

-- 1) Rich media and scheduled publication state.
alter table public.pulse_channel_messages
  add column if not exists media_items jsonb not null default '[]'::jsonb,
  add column if not exists scheduled_at timestamptz,
  add column if not exists published_at timestamptz,
  add column if not exists forward_count bigint not null default 0;

update public.pulse_channel_messages
set published_at = created_at
where published_at is null and scheduled_at is null;

alter table public.pulse_channel_messages
  drop constraint if exists pulse_channel_messages_body_check;
alter table public.pulse_channel_messages
  add constraint pulse_channel_messages_body_or_media_check
  check ((char_length(trim(body)) between 1 and 2000) or jsonb_array_length(media_items) > 0);

create index if not exists pulse_channel_scheduled_idx
  on public.pulse_channel_messages(channel_id, scheduled_at)
  where published_at is null and scheduled_at is not null;

-- 2) Editors are distinct from administrators: editors can publish but cannot manage members.
alter table public.pulse_channel_members
  drop constraint if exists pulse_channel_members_role_check;
alter table public.pulse_channel_members
  add constraint pulse_channel_members_role_check
  check (role in ('owner','admin','editor','member'));

-- 3) Post engagement, comments, poll and analytics storage.
create table if not exists public.pulse_channel_post_reactions (
  message_id uuid not null references public.pulse_channel_messages(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  reaction text not null check (reaction in ('like','heart','fire','thumbs_up','clap')),
  created_at timestamptz not null default now(),
  primary key(message_id,user_id,reaction)
);

create table if not exists public.pulse_channel_post_comments (
  id uuid primary key default gen_random_uuid(),
  message_id uuid not null references public.pulse_channel_messages(id) on delete cascade,
  author_id uuid not null references auth.users(id) on delete cascade,
  parent_comment_id uuid references public.pulse_channel_post_comments(id) on delete cascade,
  body text not null check (char_length(trim(body)) between 1 and 1000),
  created_at timestamptz not null default now(),
  updated_at timestamptz
);
create index if not exists pulse_channel_comments_post_idx
  on public.pulse_channel_post_comments(message_id,created_at asc);

create table if not exists public.pulse_channel_post_views (
  message_id uuid not null references public.pulse_channel_messages(id) on delete cascade,
  viewer_id uuid not null references auth.users(id) on delete cascade,
  viewed_at timestamptz not null default now(),
  primary key(message_id,viewer_id)
);
create index if not exists pulse_channel_post_views_date_idx
  on public.pulse_channel_post_views(viewed_at desc);

create table if not exists public.pulse_channel_post_forwards (
  message_id uuid not null references public.pulse_channel_messages(id) on delete cascade,
  forwarder_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key(message_id,forwarder_id)
);

create table if not exists public.pulse_channel_polls (
  id uuid primary key default gen_random_uuid(),
  message_id uuid not null unique references public.pulse_channel_messages(id) on delete cascade,
  channel_id uuid not null references public.pulse_channels(id) on delete cascade,
  question text not null check (char_length(trim(question)) between 3 and 300),
  is_closed boolean not null default false,
  closes_at timestamptz,
  created_at timestamptz not null default now()
);

create table if not exists public.pulse_channel_poll_options (
  id uuid primary key default gen_random_uuid(),
  poll_id uuid not null references public.pulse_channel_polls(id) on delete cascade,
  option_text text not null check (char_length(trim(option_text)) between 1 and 80),
  sort_order integer not null,
  unique(poll_id,sort_order)
);

create table if not exists public.pulse_channel_poll_votes (
  poll_id uuid not null references public.pulse_channel_polls(id) on delete cascade,
  option_id uuid not null references public.pulse_channel_poll_options(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key(poll_id,user_id)
);

create table if not exists public.pulse_channel_admin_actions (
  id uuid primary key default gen_random_uuid(),
  channel_id uuid not null references public.pulse_channels(id) on delete cascade,
  actor_id uuid not null references auth.users(id) on delete cascade,
  target_id uuid references auth.users(id) on delete set null,
  action text not null,
  details text,
  created_at timestamptz not null default now()
);
create index if not exists pulse_channel_admin_actions_idx
  on public.pulse_channel_admin_actions(channel_id,created_at desc);

create table if not exists public.pulse_channel_member_daily (
  channel_id uuid not null references public.pulse_channels(id) on delete cascade,
  day date not null,
  followers_count bigint not null default 0,
  primary key(channel_id,day)
);

-- Keep an approximate daily subscriber history. Before this migration only today's baseline is known.
insert into public.pulse_channel_member_daily(channel_id,day,followers_count)
select c.id,current_date,count(m.user_id)
from public.pulse_channels c
left join public.pulse_channel_members m on m.channel_id=c.id
group by c.id
on conflict(channel_id,day) do update set followers_count=excluded.followers_count;

create or replace function public.pulse_channel_refresh_member_daily()
returns trigger language plpgsql security definer set search_path=public as $$
declare affected_channel uuid; current_total bigint;
begin
  affected_channel := case when tg_op='DELETE' then old.channel_id else new.channel_id end;
  select count(*) into current_total from public.pulse_channel_members where channel_id=affected_channel;
  insert into public.pulse_channel_member_daily(channel_id,day,followers_count)
    values(affected_channel,current_date,current_total)
  on conflict(channel_id,day) do update set followers_count=excluded.followers_count;
  if tg_op='DELETE' then return old; else return new; end if;
end; $$;
drop trigger if exists pulse_channel_member_daily_refresh on public.pulse_channel_members;
create trigger pulse_channel_member_daily_refresh
after insert or delete on public.pulse_channel_members
for each row execute function public.pulse_channel_refresh_member_daily();

-- 4) Storage bucket for channel images, videos and album attachments.
insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values ('pulse-channel-media','pulse-channel-media',false,104857600,
  array['image/jpeg','image/png','image/webp','image/gif','image/avif','video/mp4','video/webm','video/quicktime'])
on conflict (id) do update set
  public=false,
  file_size_limit=104857600,
  allowed_mime_types=excluded.allowed_mime_types;

drop policy if exists pulse_channel_media_public_read on storage.objects;
drop policy if exists pulse_channel_media_member_read on storage.objects;
create policy pulse_channel_media_member_read on storage.objects
for select to authenticated using (
  bucket_id='pulse-channel-media' and exists(
    select 1 from public.pulse_channel_members cm
    where cm.channel_id=(storage.foldername(name))[2]::uuid and cm.user_id=auth.uid()
  )
);
drop policy if exists pulse_channel_media_member_upload on storage.objects;
create policy pulse_channel_media_member_upload on storage.objects
for insert to authenticated with check (
  bucket_id='pulse-channel-media' and (storage.foldername(name))[1]=auth.uid()::text
  and (storage.foldername(name))[2] is not null
  and exists(select 1 from public.pulse_channel_members cm where cm.channel_id=(storage.foldername(name))[2]::uuid and cm.user_id=auth.uid() and cm.role in ('owner','admin','editor'))
);
drop policy if exists pulse_channel_media_owner_delete on storage.objects;
create policy pulse_channel_media_owner_delete on storage.objects
for delete to authenticated using (bucket_id='pulse-channel-media' and (storage.foldername(name))[1]=auth.uid()::text);

-- RLS is intentionally restrictive; authenticated access is mediated by RPCs.
alter table public.pulse_channel_post_reactions enable row level security;
alter table public.pulse_channel_post_comments enable row level security;
alter table public.pulse_channel_post_views enable row level security;
alter table public.pulse_channel_post_forwards enable row level security;
alter table public.pulse_channel_polls enable row level security;
alter table public.pulse_channel_poll_options enable row level security;
alter table public.pulse_channel_poll_votes enable row level security;
alter table public.pulse_channel_admin_actions enable row level security;
alter table public.pulse_channel_member_daily enable row level security;
revoke all on public.pulse_channel_post_reactions,public.pulse_channel_post_comments,
  public.pulse_channel_post_views,public.pulse_channel_post_forwards,public.pulse_channel_polls,
  public.pulse_channel_poll_options,public.pulse_channel_poll_votes,public.pulse_channel_admin_actions,
  public.pulse_channel_member_daily from anon,authenticated;

-- 5) Unified feed read RPC. Only published posts are visible to channel members.
drop function if exists public.list_channel_messages(uuid);
create function public.list_channel_messages(p_channel_id uuid)
returns table(
  message_id uuid,author_name text,body text,created_at timestamptz,is_pinned boolean,
  media_items jsonb,likes_count bigint,liked_by_me boolean,comments_count bigint,
  views_count bigint,forwards_count bigint,poll_id uuid,poll_question text,poll_closed boolean,
  poll_options jsonb,my_option_id uuid
)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists(
    select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()
  ) then raise exception 'Подпишитесь на канал, чтобы читать публикации'; end if;
  return query
  select m.id,coalesce(nullif(pr.display_name,''),pr.username,'Автор'),m.body,m.created_at,m.is_pinned,
    coalesce(m.media_items,'[]'::jsonb),
    (select count(*) from public.pulse_channel_post_reactions r where r.message_id=m.id),
    exists(select 1 from public.pulse_channel_post_reactions r where r.message_id=m.id and r.user_id=auth.uid() and r.reaction='like'),
    (select count(*) from public.pulse_channel_post_comments c where c.message_id=m.id),
    (select count(*) from public.pulse_channel_post_views v where v.message_id=m.id),
    (select count(*) from public.pulse_channel_post_forwards f where f.message_id=m.id),
    po.id,po.question,coalesce(po.is_closed,false),
    coalesce((select jsonb_agg(jsonb_build_object(
      'option_id',o.id,'text',o.option_text,'votes',(select count(*) from public.pulse_channel_poll_votes v where v.option_id=o.id),
      'voted_by_me',exists(select 1 from public.pulse_channel_poll_votes v where v.option_id=o.id and v.user_id=auth.uid())
    ) order by o.sort_order) from public.pulse_channel_poll_options o where o.poll_id=po.id),'[]'::jsonb),
    (select v.option_id from public.pulse_channel_poll_votes v where v.poll_id=po.id and v.user_id=auth.uid() limit 1)
  from public.pulse_channel_messages m
  left join public.profiles pr on pr.id=m.author_id
  left join public.pulse_channel_polls po on po.message_id=m.id
  where m.channel_id=p_channel_id and m.published_at is not null and m.published_at<=now()
  order by m.is_pinned desc,m.published_at desc limit 100;
end; $$;

-- 6) Publishing and role checks.
create or replace function public.send_channel_message(p_channel_id uuid,p_body text)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare new_id uuid; clean_body text := trim(coalesce(p_body,''));
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if char_length(clean_body) not between 1 and 2000 then raise exception 'Текст должен содержать от 1 до 2000 символов'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin','editor')) then
    raise exception 'Публиковать могут владелец, администраторы и редакторы канала';
  end if;
  insert into public.pulse_channel_messages(channel_id,author_id,body,published_at)
    values(p_channel_id,auth.uid(),clean_body,now()) returning id into new_id;
  return new_id;
end; $$;

create or replace function public.send_channel_message_with_media(p_channel_id uuid,p_body text,p_media_items jsonb)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare new_id uuid; clean_body text:=trim(coalesce(p_body,'')); item jsonb; item_count integer;
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin','editor')) then raise exception 'Недостаточно прав для публикации'; end if;
  if jsonb_typeof(p_media_items)<>'array' then raise exception 'Некорректный список вложений'; end if;
  item_count:=jsonb_array_length(p_media_items);
  if item_count not between 1 and 10 then raise exception 'В публикации должно быть от 1 до 10 вложений'; end if;
  if char_length(clean_body)>2000 then raise exception 'Подпись не должна превышать 2000 символов'; end if;
  if clean_body='' and item_count=0 then raise exception 'Добавьте текст или медиа'; end if;
  for item in select value from jsonb_array_elements(p_media_items) loop
    if coalesce(item->>'path','') not like auth.uid()::text || '/' || p_channel_id::text || '/%' then raise exception 'Недопустимый путь медиафайла'; end if;
    if position('..' in item->>'path')>0 then raise exception 'Недопустимый путь медиафайла'; end if;
    if coalesce(item->>'mime_type','') not in ('image/jpeg','image/png','image/webp','image/gif','image/avif','video/mp4','video/webm','video/quicktime') then raise exception 'Неподдерживаемый тип медиа'; end if;
  end loop;
  insert into public.pulse_channel_messages(channel_id,author_id,body,media_items,published_at)
    values(p_channel_id,auth.uid(),coalesce(clean_body,''),p_media_items,now()) returning id into new_id;
  return new_id;
end; $$;

create or replace function public.schedule_channel_message(p_channel_id uuid,p_body text,p_scheduled_at timestamptz)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare new_id uuid; clean_body text:=trim(coalesce(p_body,''));
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin','editor')) then raise exception 'Недостаточно прав для отложенной публикации'; end if;
  if char_length(clean_body) not between 1 and 2000 then raise exception 'Для отложенной публикации требуется текст (1–2000 символов)'; end if;
  if p_scheduled_at is null or p_scheduled_at < now()+interval '1 minute' or p_scheduled_at>now()+interval '90 days' then
    raise exception 'Выберите время от 1 минуты до 90 дней от текущего момента';
  end if;
  insert into public.pulse_channel_messages(channel_id,author_id,body,scheduled_at,published_at)
    values(p_channel_id,auth.uid(),clean_body,p_scheduled_at,null) returning id into new_id;
  return new_id;
end; $$;

create or replace function public.list_scheduled_channel_messages(p_channel_id uuid)
returns table(message_id uuid,body text,scheduled_at timestamptz,author_name text)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin','editor')) then raise exception 'Отложенные публикации доступны только редакторам канала'; end if;
  return query select m.id,m.body,m.scheduled_at,coalesce(p.display_name,'Автор')
    from public.pulse_channel_messages m left join public.profiles p on p.id=m.author_id
    where m.channel_id=p_channel_id and m.published_at is null and m.scheduled_at is not null
    order by m.scheduled_at asc limit 100;
end; $$;

create or replace function public.cancel_scheduled_channel_message(p_channel_id uuid,p_message_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  delete from public.pulse_channel_messages m where m.id=p_message_id and m.channel_id=p_channel_id
    and m.published_at is null and m.scheduled_at is not null
    and (m.author_id=auth.uid() or exists(select 1 from public.pulse_channel_members cm where cm.channel_id=p_channel_id and cm.user_id=auth.uid() and cm.role in ('owner','admin')));
  if not found then raise exception 'Отложенная публикация не найдена или уже опубликована'; end if;
  return true;
end; $$;

create or replace function public.publish_due_channel_posts()
returns integer language plpgsql security definer set search_path=public as $$
declare published_count integer;
begin
  if coalesce(current_setting('request.jwt.claim.role',true),'')<>'service_role' then raise exception 'service role required'; end if;
  update public.pulse_channel_messages set published_at=now()
    where published_at is null and scheduled_at is not null and scheduled_at<=now();
  get diagnostics published_count=row_count;
  return published_count;
end; $$;

-- 7) Reactions and threaded discussions/comments.
create or replace function public.toggle_channel_post_reaction(p_channel_id uuid,p_message_id uuid,p_reaction text)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare did_add boolean;
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if p_reaction not in ('like','heart','fire','thumbs_up','clap') then raise exception 'Недопустимая реакция'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then raise exception 'Вы не состоите в канале'; end if;
  if not exists(select 1 from public.pulse_channel_messages where id=p_message_id and channel_id=p_channel_id and published_at is not null and published_at<=now()) then raise exception 'Публикация не найдена'; end if;
  delete from public.pulse_channel_post_reactions where message_id=p_message_id and user_id=auth.uid() and reaction=p_reaction;
  did_add:=not found;
  if did_add then insert into public.pulse_channel_post_reactions(message_id,user_id,reaction) values(p_message_id,auth.uid(),p_reaction); end if;
  return did_add;
end; $$;

create or replace function public.list_channel_post_comments(p_channel_id uuid,p_message_id uuid)
returns table(comment_id uuid,author_name text,username text,body text,created_at timestamptz,parent_comment_id uuid)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then raise exception 'Только участники канала могут читать обсуждение'; end if;
  if not exists(select 1 from public.pulse_channel_messages where id=p_message_id and channel_id=p_channel_id and published_at is not null and published_at<=now()) then raise exception 'Публикация не найдена'; end if;
  return query select c.id,coalesce(nullif(p.display_name,''),p.username,'Пользователь'),p.username,c.body,c.created_at,c.parent_comment_id
    from public.pulse_channel_post_comments c left join public.profiles p on p.id=c.author_id
    where c.message_id=p_message_id order by c.created_at asc limit 200;
end; $$;

create or replace function public.create_channel_post_comment(p_channel_id uuid,p_message_id uuid,p_body text,p_parent_comment_id uuid default null)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare new_id uuid; clean_body text:=trim(coalesce(p_body,''));
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if char_length(clean_body) not between 1 and 1000 then raise exception 'Комментарий должен содержать от 1 до 1000 символов'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then raise exception 'Вступите в канал, чтобы комментировать'; end if;
  if not exists(select 1 from public.pulse_channel_messages where id=p_message_id and channel_id=p_channel_id and published_at is not null and published_at<=now()) then raise exception 'Публикация не найдена'; end if;
  if p_parent_comment_id is not null and not exists(select 1 from public.pulse_channel_post_comments where id=p_parent_comment_id and message_id=p_message_id and parent_comment_id is null) then raise exception 'Комментарий для ответа не найден'; end if;
  insert into public.pulse_channel_post_comments(message_id,author_id,parent_comment_id,body)
    values(p_message_id,auth.uid(),p_parent_comment_id,clean_body) returning id into new_id;
  return new_id;
end; $$;

-- 8) Channel polls: one vote per participant, vote can be changed until the poll is closed.
create or replace function public.create_channel_poll(p_channel_id uuid,p_question text,p_options jsonb,p_closes_at timestamptz default null)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare message_id uuid; poll_id uuid; option_item jsonb; option_index integer:=0; clean_question text:=trim(coalesce(p_question,''));
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin','editor')) then raise exception 'Создавать опросы могут только владелец, администраторы и редакторы'; end if;
  if char_length(clean_question) not between 3 and 300 then raise exception 'Вопрос должен содержать от 3 до 300 символов'; end if;
  if jsonb_typeof(p_options)<>'array' or jsonb_array_length(p_options) not between 2 and 10 then raise exception 'Добавьте от 2 до 10 вариантов'; end if;
  if p_closes_at is not null and p_closes_at<=now() then raise exception 'Время завершения опроса должно быть в будущем'; end if;
  insert into public.pulse_channel_messages(channel_id,author_id,body,published_at)
    values(p_channel_id,auth.uid(),clean_question,now()) returning id into message_id;
  insert into public.pulse_channel_polls(message_id,channel_id,question,closes_at)
    values(message_id,p_channel_id,clean_question,p_closes_at) returning id into poll_id;
  for option_item in select value from jsonb_array_elements(p_options) loop
    option_index:=option_index+1;
    if char_length(trim(coalesce(option_item#>>'{}',''))) not between 1 and 80 then raise exception 'Вариант опроса должен содержать от 1 до 80 символов'; end if;
    insert into public.pulse_channel_poll_options(poll_id,option_text,sort_order)
      values(poll_id,trim(option_item#>>'{}'),option_index);
  end loop;
  return poll_id;
end; $$;

create or replace function public.vote_channel_poll(p_channel_id uuid,p_poll_id uuid,p_option_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then raise exception 'Вступите в канал, чтобы голосовать'; end if;
  if not exists(select 1 from public.pulse_channel_polls p join public.pulse_channel_poll_options o on o.poll_id=p.id
    where p.id=p_poll_id and p.channel_id=p_channel_id and o.id=p_option_id and not p.is_closed and (p.closes_at is null or p.closes_at>now())) then
    raise exception 'Опрос завершён или вариант не найден';
  end if;
  insert into public.pulse_channel_poll_votes(poll_id,option_id,user_id) values(p_poll_id,p_option_id,auth.uid())
  on conflict(poll_id,user_id) do update set option_id=excluded.option_id,created_at=now();
  return true;
end; $$;

create or replace function public.close_channel_poll(p_channel_id uuid,p_poll_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin')) then raise exception 'Закрыть опрос может только владелец или администратор'; end if;
  update public.pulse_channel_polls set is_closed=true where id=p_poll_id and channel_id=p_channel_id;
  if not found then raise exception 'Опрос не найден'; end if;
  return true;
end; $$;

-- 9) Unique view/forward events and analytics aggregate.
create or replace function public.record_channel_post_view(p_channel_id uuid,p_message_id uuid)
returns bigint language plpgsql security definer set search_path=public,auth as $$
declare total_views bigint;
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then raise exception 'Нет доступа к просмотру'; end if;
  insert into public.pulse_channel_post_views(message_id,viewer_id)
    select p_message_id,auth.uid() where exists(select 1 from public.pulse_channel_messages where id=p_message_id and channel_id=p_channel_id and published_at is not null and published_at<=now())
  on conflict(message_id,viewer_id) do nothing;
  select count(*) into total_views from public.pulse_channel_post_views where message_id=p_message_id;
  return total_views;
end; $$;

create or replace function public.record_channel_post_forward(p_channel_id uuid,p_message_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then raise exception 'Нет доступа к пересылке'; end if;
  if not exists(select 1 from public.pulse_channel_messages where id=p_message_id and channel_id=p_channel_id and published_at is not null and published_at<=now()) then raise exception 'Публикация не найдена'; end if;
  insert into public.pulse_channel_post_forwards(message_id,forwarder_id) values(p_message_id,auth.uid()) on conflict do nothing;
  update public.pulse_channel_messages set forward_count=(select count(*) from public.pulse_channel_post_forwards where message_id=p_message_id) where id=p_message_id;
  return true;
end; $$;

create or replace function public.get_channel_statistics(p_channel_id uuid,p_days integer default 30)
returns jsonb language plpgsql stable security definer set search_path=public,auth as $$
declare result jsonb; days_count integer:=greatest(7,least(coalesce(p_days,30),90));
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin','editor')) then raise exception 'Статистика доступна только команде канала'; end if;
  with day_axis as (
    select (current_date-(g.n||' days')::interval)::date as day
    from generate_series(days_count-1,0,-1) g(n)
  ), daily as (
    select d.day,
      coalesce((select md.followers_count from public.pulse_channel_member_daily md where md.channel_id=p_channel_id and md.day<=d.day order by md.day desc limit 1),0) as followers,
      (select count(*) from public.pulse_channel_post_views v join public.pulse_channel_messages m on m.id=v.message_id where m.channel_id=p_channel_id and v.viewed_at::date=d.day) as views,
      (select count(*) from public.pulse_channel_post_forwards f join public.pulse_channel_messages m on m.id=f.message_id where m.channel_id=p_channel_id and f.created_at::date=d.day) as forwards
    from day_axis d
  ), daily_json as (
    select jsonb_agg(jsonb_build_object('day',day,'followers',followers,'views',views,'forwards',forwards) order by day) as value from daily
  ), top_posts as (
    select jsonb_agg(jsonb_build_object('message_id',q.id,'body',left(q.body,120),'views',q.views,'forwards',q.forwards) order by q.views desc,q.forwards desc) as value
    from (
      select m.id,m.body,(select count(*) from public.pulse_channel_post_views v where v.message_id=m.id) views,
        (select count(*) from public.pulse_channel_post_forwards f where f.message_id=m.id) forwards
      from public.pulse_channel_messages m where m.channel_id=p_channel_id and m.published_at is not null
      order by views desc,forwards desc limit 5
    ) q
  )
  select jsonb_build_object(
    'followers_count',(select count(*) from public.pulse_channel_members where channel_id=p_channel_id),
    'posts_count',(select count(*) from public.pulse_channel_messages where channel_id=p_channel_id and published_at is not null),
    'views_total',(select count(*) from public.pulse_channel_post_views v join public.pulse_channel_messages m on m.id=v.message_id where m.channel_id=p_channel_id),
    'forwards_total',(select count(*) from public.pulse_channel_post_forwards f join public.pulse_channel_messages m on m.id=f.message_id where m.channel_id=p_channel_id),
    'daily',coalesce((select value from daily_json),'[]'::jsonb),
    'top_posts',coalesce((select value from top_posts),'[]'::jsonb)
  ) into result;
  return result;
end; $$;

-- 10) Member role workflow and audit trail.
create or replace function public.set_channel_member_role(p_channel_id uuid,p_user_id uuid,p_role text)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare old_role text;
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if p_role not in ('admin','editor','member') then raise exception 'Недопустимая роль'; end if;
  if p_user_id=auth.uid() then raise exception 'Нельзя изменить собственную роль владельца'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role='owner') then
    raise exception 'Назначать администраторов и редакторов может только владелец канала';
  end if;
  select role into old_role from public.pulse_channel_members where channel_id=p_channel_id and user_id=p_user_id;
  if old_role is null or old_role='owner' then raise exception 'Участник не найден или является владельцем'; end if;
  update public.pulse_channel_members set role=p_role where channel_id=p_channel_id and user_id=p_user_id;
  insert into public.pulse_channel_admin_actions(channel_id,actor_id,target_id,action,details)
    values(p_channel_id,auth.uid(),p_user_id,'member_role_changed',old_role||' → '||p_role);
  return true;
end; $$;

create or replace function public.list_channel_admin_actions(p_channel_id uuid,p_limit integer default 30)
returns table(actor_name text,target_name text,action text,details text,created_at timestamptz)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin')) then raise exception 'Журнал доступен только владельцу и администраторам'; end if;
  return query select coalesce(ap.display_name,'Администратор'),coalesce(tp.display_name,'Участник'),a.action,a.details,a.created_at
    from public.pulse_channel_admin_actions a left join public.profiles ap on ap.id=a.actor_id left join public.profiles tp on tp.id=a.target_id
    where a.channel_id=p_channel_id order by a.created_at desc limit greatest(1,least(coalesce(p_limit,30),100));
end; $$;

-- 11) Public web landing data. Only public channels and published posts may be returned to anon.
create or replace function public.public_channel_web_page(p_channel_id uuid)
returns jsonb language plpgsql stable security definer set search_path=public,auth as $$
declare result jsonb;
begin
  select jsonb_build_object(
    'id',c.id,'title',c.title,'description',c.description,
    'owner_name',coalesce(p.display_name,'Автор'),
    'followers_count',(select count(*) from public.pulse_channel_members cm where cm.channel_id=c.id),
    'posts',coalesce((
      select jsonb_agg(jsonb_build_object('id',m.id,'body',m.body,'created_at',m.published_at,
        'views',(select count(*) from public.pulse_channel_post_views v where v.message_id=m.id),
        'media_items',m.media_items) order by m.published_at desc)
      from (select * from public.pulse_channel_messages where channel_id=p_channel_id and published_at is not null and published_at<=now() order by published_at desc limit 20) m
    ),'[]'::jsonb)
  ) into result
  from public.pulse_channels c left join public.profiles p on p.id=c.owner_id
  where c.id=p_channel_id and c.visibility='public';
  return result;
end; $$;


-- list RPCs preserve the existing response columns while treating editors as publishers.
create or replace function public.list_public_channels()
returns table(channel_id uuid,title text,description text,owner_name text,is_member boolean,members_count bigint,can_post boolean)
language sql stable security definer set search_path=public,auth as $$
  select c.id,c.title,c.description,coalesce(p.display_name,'Автор'),
    exists(select 1 from public.pulse_channel_members mine where mine.channel_id=c.id and mine.user_id=auth.uid()),
    (select count(*) from public.pulse_channel_members allm where allm.channel_id=c.id),
    exists(select 1 from public.pulse_channel_members mine where mine.channel_id=c.id and mine.user_id=auth.uid() and mine.role in ('owner','admin','editor'))
  from public.pulse_channels c left join public.profiles p on p.id=c.owner_id
  where c.visibility='public' order by c.created_at desc limit 200;
$$;

create or replace function public.list_my_channels()
returns table(channel_id uuid,title text,description text,owner_name text,is_member boolean,members_count bigint,can_post boolean,is_private boolean)
language sql stable security definer set search_path=public,auth as $$
  select c.id,c.title,c.description,coalesce(p.display_name,'Автор'),true,
    (select count(*) from public.pulse_channel_members allm where allm.channel_id=c.id),
    m.role in ('owner','admin','editor'),c.visibility='private'
  from public.pulse_channels c
  join public.pulse_channel_members m on m.channel_id=c.id and m.user_id=auth.uid()
  left join public.profiles p on p.id=c.owner_id
  order by c.created_at desc limit 200;
$$;

create or replace function public.record_channel_post_views(p_channel_id uuid,p_message_ids uuid[])
returns integer language plpgsql security definer set search_path=public,auth as $$
declare inserted_count integer;
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then raise exception 'Нет доступа к просмотру'; end if;
  insert into public.pulse_channel_post_views(message_id,viewer_id)
    select m.id,auth.uid() from public.pulse_channel_messages m
    where m.channel_id=p_channel_id and m.id=any(coalesce(p_message_ids,'{}'::uuid[]))
      and m.published_at is not null and m.published_at<=now()
    on conflict(message_id,viewer_id) do nothing;
  get diagnostics inserted_count=row_count;
  return inserted_count;
end; $$;

-- RPC privilege boundaries. Functions are callable only by the intended role.
revoke all on function public.list_channel_messages(uuid) from public;
revoke all on function public.send_channel_message(uuid,text) from public;
revoke all on function public.send_channel_message_with_media(uuid,text,jsonb) from public;
revoke all on function public.schedule_channel_message(uuid,text,timestamptz) from public;
revoke all on function public.list_scheduled_channel_messages(uuid) from public;
revoke all on function public.cancel_scheduled_channel_message(uuid,uuid) from public;
revoke all on function public.publish_due_channel_posts() from public,anon,authenticated;
revoke all on function public.toggle_channel_post_reaction(uuid,uuid,text) from public;
revoke all on function public.list_channel_post_comments(uuid,uuid) from public;
revoke all on function public.create_channel_post_comment(uuid,uuid,text,uuid) from public;
revoke all on function public.create_channel_poll(uuid,text,jsonb,timestamptz) from public;
revoke all on function public.vote_channel_poll(uuid,uuid,uuid) from public;
revoke all on function public.close_channel_poll(uuid,uuid) from public;
revoke all on function public.record_channel_post_view(uuid,uuid) from public;
revoke all on function public.record_channel_post_views(uuid,uuid[]) from public;
revoke all on function public.record_channel_post_forward(uuid,uuid) from public;
revoke all on function public.get_channel_statistics(uuid,integer) from public;
revoke all on function public.set_channel_member_role(uuid,uuid,text) from public;
revoke all on function public.list_channel_admin_actions(uuid,integer) from public;
revoke all on function public.public_channel_web_page(uuid) from public;

grant execute on function public.list_channel_messages(uuid) to authenticated;
grant execute on function public.send_channel_message(uuid,text) to authenticated;
grant execute on function public.send_channel_message_with_media(uuid,text,jsonb) to authenticated;
grant execute on function public.schedule_channel_message(uuid,text,timestamptz) to authenticated;
grant execute on function public.list_scheduled_channel_messages(uuid) to authenticated;
grant execute on function public.cancel_scheduled_channel_message(uuid,uuid) to authenticated;
grant execute on function public.publish_due_channel_posts() to service_role;
grant execute on function public.toggle_channel_post_reaction(uuid,uuid,text) to authenticated;
grant execute on function public.list_channel_post_comments(uuid,uuid) to authenticated;
grant execute on function public.create_channel_post_comment(uuid,uuid,text,uuid) to authenticated;
grant execute on function public.create_channel_poll(uuid,text,jsonb,timestamptz) to authenticated;
grant execute on function public.vote_channel_poll(uuid,uuid,uuid) to authenticated;
grant execute on function public.close_channel_poll(uuid,uuid) to authenticated;
grant execute on function public.record_channel_post_view(uuid,uuid) to authenticated;
grant execute on function public.record_channel_post_views(uuid,uuid[]) to authenticated;
grant execute on function public.record_channel_post_forward(uuid,uuid) to authenticated;
grant execute on function public.get_channel_statistics(uuid,integer) to authenticated;
grant execute on function public.set_channel_member_role(uuid,uuid,text) to authenticated;
grant execute on function public.list_channel_admin_actions(uuid,integer) to authenticated;
grant execute on function public.public_channel_web_page(uuid) to anon,authenticated;
