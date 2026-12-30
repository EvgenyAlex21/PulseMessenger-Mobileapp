-- Pulse Messenger 4.43.0 — full Stories/Status and sticker platform.
-- Apply after the existing 4.42.0 migrations. Idempotent where practical.

-- ---------------------------------------------------------------------------
-- Stories: media types, audience, overlays, archive, replies, reactions, viewers.
-- ---------------------------------------------------------------------------
alter table public.social_stories
  drop constraint if exists social_stories_media_type_check;
alter table public.social_stories
  add constraint social_stories_media_type_check check (media_type in (
    'image/jpeg','image/png','image/webp','image/gif',
    'video/mp4','video/webm',
    'audio/mp4','audio/aac','audio/mpeg','audio/ogg','audio/wav','audio/3gpp'
  ));

alter table public.social_stories add column if not exists audience text not null default 'friends'
  check (audience in ('public','friends','close_friends','selected'));
alter table public.social_stories add column if not exists selected_user_ids uuid[] not null default '{}';
alter table public.social_stories add column if not exists excluded_user_ids uuid[] not null default '{}';
alter table public.social_stories add column if not exists caption text not null default '';
alter table public.social_stories add column if not exists overlay_data jsonb not null default '{}'::jsonb;
alter table public.social_stories add column if not exists archived_at timestamptz;
create index if not exists social_stories_author_archive_idx on public.social_stories(author_id, created_at desc);
create index if not exists social_stories_audience_expiry_idx on public.social_stories(audience, expires_at desc);

create table if not exists public.social_story_close_friends (
  owner_id uuid not null references auth.users(id) on delete cascade,
  friend_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key(owner_id, friend_id),
  constraint social_story_close_friends_not_self check(owner_id <> friend_id)
);
alter table public.social_story_close_friends enable row level security;
drop policy if exists social_story_close_friends_read_owner on public.social_story_close_friends;
create policy social_story_close_friends_read_owner on public.social_story_close_friends
  for select to authenticated using(owner_id=auth.uid());
revoke all on public.social_story_close_friends from anon, authenticated;
grant select on public.social_story_close_friends to authenticated;

create table if not exists public.social_story_replies (
  id uuid primary key default gen_random_uuid(),
  story_id uuid not null references public.social_stories(id) on delete cascade,
  author_id uuid not null references auth.users(id) on delete cascade,
  body text not null check(char_length(body) between 1 and 1000),
  created_at timestamptz not null default now()
);
create index if not exists social_story_replies_story_idx on public.social_story_replies(story_id, created_at desc);
alter table public.social_story_replies enable row level security;
drop policy if exists social_story_replies_participant_read on public.social_story_replies;
create policy social_story_replies_participant_read on public.social_story_replies for select to authenticated
  using(author_id=auth.uid() or exists(select 1 from public.social_stories s where s.id=story_id and s.author_id=auth.uid()));
revoke all on public.social_story_replies from anon, authenticated;
grant select on public.social_story_replies to authenticated;

create table if not exists public.social_story_reactions (
  story_id uuid not null references public.social_stories(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  reaction text not null check(reaction in ('❤️','😂','😍','🔥','👏','😮','😢')),
  created_at timestamptz not null default now(),
  primary key(story_id,user_id)
);
alter table public.social_story_reactions enable row level security;
drop policy if exists social_story_reactions_participant_read on public.social_story_reactions;
create policy social_story_reactions_participant_read on public.social_story_reactions for select to authenticated
  using(user_id=auth.uid() or exists(select 1 from public.social_stories s where s.id=story_id and s.author_id=auth.uid()));
revoke all on public.social_story_reactions from anon, authenticated;
grant select on public.social_story_reactions to authenticated;

create or replace function public.can_view_social_story(p_story_id uuid, p_viewer_id uuid default auth.uid())
returns boolean language sql stable security definer set search_path=public,auth set row_security=off as $$
  select exists (
    select 1 from public.social_stories s
    where s.id=p_story_id and s.expires_at>now() and s.archived_at is null
      and p_viewer_id is not null
      and (s.author_id=p_viewer_id or (
        not (p_viewer_id = any(coalesce(s.excluded_user_ids,'{}'::uuid[])))
        and not exists(select 1 from public.user_blocks b where
          (b.blocker_id=s.author_id and b.blocked_id=p_viewer_id) or
          (b.blocker_id=p_viewer_id and b.blocked_id=s.author_id))
        and case s.audience
          when 'public' then true
          when 'friends' then exists(select 1 from public.friend_requests fr where fr.status='accepted' and
            ((fr.sender_id=s.author_id and fr.receiver_id=p_viewer_id) or (fr.receiver_id=s.author_id and fr.sender_id=p_viewer_id)))
          when 'close_friends' then exists(select 1 from public.social_story_close_friends cf where cf.owner_id=s.author_id and cf.friend_id=p_viewer_id)
          when 'selected' then p_viewer_id=any(coalesce(s.selected_user_ids,'{}'::uuid[]))
          else false end
      ))
  );
$$;
revoke all on function public.can_view_social_story(uuid,uuid) from public;
grant execute on function public.can_view_social_story(uuid,uuid) to authenticated;

create or replace function public.social_story_storage_read_allowed(p_path text)
returns boolean language sql stable security definer set search_path=public,auth set row_security=off as $$
  select exists(select 1 from public.social_stories s where s.media_path=p_path and (s.author_id=auth.uid() or public.can_view_social_story(s.id,auth.uid())));
$$;
revoke all on function public.social_story_storage_read_allowed(text) from public;
grant execute on function public.social_story_storage_read_allowed(text) to authenticated;

create or replace function public.create_story_v2(
  p_media_path text, p_media_type text, p_audience text default 'friends',
  p_selected_user_ids uuid[] default '{}', p_excluded_user_ids uuid[] default '{}',
  p_caption text default '', p_overlay_data jsonb default '{}'::jsonb
) returns uuid language plpgsql security definer set search_path=public,auth set row_security=off as $$
declare v_id uuid; v_selected uuid[]; v_excluded uuid[];
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_audience not in ('public','friends','close_friends','selected') then raise exception 'Некорректная аудитория истории'; end if;
  if p_media_type not in ('image/jpeg','image/png','image/webp','image/gif','video/mp4','video/webm','audio/mp4','audio/aac','audio/mpeg','audio/ogg','audio/wav','audio/3gpp') then
    raise exception 'Неподдерживаемый тип истории';
  end if;
  if p_media_path is null or split_part(p_media_path,'/',1)<>auth.uid()::text or
     p_media_path !~ '^[0-9a-fA-F-]+/[A-Za-z0-9._-]+$' then raise exception 'Недопустимый путь медиа истории'; end if;
  if not exists(select 1 from storage.objects o where o.bucket_id='pulse-stories' and o.name=p_media_path and o.owner_id=auth.uid()::text) then
    raise exception 'Файл истории не загружен в ваше хранилище';
  end if;
  if char_length(coalesce(p_caption,''))>1000 or octet_length(coalesce(p_overlay_data,'{}'::jsonb)::text)>12000 then
    raise exception 'Текст или оформление истории слишком велики';
  end if;
  select coalesce(array_agg(distinct x), '{}') into v_selected from unnest(coalesce(p_selected_user_ids,'{}'::uuid[])) x
    where x<>auth.uid() and exists(select 1 from public.profiles p where p.id=x);
  select coalesce(array_agg(distinct x), '{}') into v_excluded from unnest(coalesce(p_excluded_user_ids,'{}'::uuid[])) x
    where x<>auth.uid() and exists(select 1 from public.profiles p where p.id=x);
  if p_audience='selected' and cardinality(v_selected)=0 then raise exception 'Выберите хотя бы одного получателя'; end if;
  insert into public.social_stories(author_id,media_path,media_type,expires_at,audience,selected_user_ids,excluded_user_ids,caption,overlay_data)
  values(auth.uid(),p_media_path,p_media_type,now()+interval '24 hours',p_audience,v_selected,v_excluded,left(coalesce(p_caption,''),1000),coalesce(p_overlay_data,'{}'::jsonb))
  returning id into v_id;
  return v_id;
end; $$;
revoke all on function public.create_story_v2(text,text,text,uuid[],uuid[],text,jsonb) from public;
grant execute on function public.create_story_v2(text,text,text,uuid[],uuid[],text,jsonb) to authenticated;

-- Replace the old listing function because the return contract now includes story editor metadata.
drop function if exists public.list_active_stories();
create function public.list_active_stories()
returns table(story_id uuid,author_id uuid,author_name text,username text,media_path text,media_type text,
  created_at timestamptz,expires_at timestamptz,viewed_by_me boolean,views_count bigint,caption text,audience text,
  is_mine boolean,overlay_data jsonb,reactions_count bigint,my_reaction text)
language sql stable security definer set search_path=public,auth set row_security=off as $$
  select s.id,s.author_id,coalesce(p.display_name,p.username,'Пользователь')::text,p.username::text,
    s.media_path,s.media_type,s.created_at,s.expires_at,
    exists(select 1 from public.social_story_views v where v.story_id=s.id and v.viewer_id=auth.uid()),
    (select count(*) from public.social_story_views v where v.story_id=s.id),s.caption,s.audience,s.author_id=auth.uid(),s.overlay_data,
    (select count(*) from public.social_story_reactions sr where sr.story_id=s.id),
    (select sr.reaction from public.social_story_reactions sr where sr.story_id=s.id and sr.user_id=auth.uid())
  from public.social_stories s left join public.profiles p on p.id=s.author_id
  where auth.uid() is not null and s.expires_at>now() and s.archived_at is null
    and public.can_view_social_story(s.id,auth.uid())
  order by (s.author_id=auth.uid()) desc,s.created_at desc;
$$;
revoke all on function public.list_active_stories() from public;
grant execute on function public.list_active_stories() to authenticated;

create or replace function public.mark_story_viewed(p_story_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if not public.can_view_social_story(p_story_id,auth.uid()) then raise exception 'История недоступна'; end if;
  if exists(select 1 from public.social_stories where id=p_story_id and author_id=auth.uid()) then return true; end if;
  insert into public.social_story_views(story_id,viewer_id) values(p_story_id,auth.uid())
    on conflict(story_id,viewer_id) do update set viewed_at=excluded.viewed_at;
  return true;
end; $$;
revoke all on function public.mark_story_viewed(uuid) from public;
grant execute on function public.mark_story_viewed(uuid) to authenticated;

create or replace function public.reply_to_story(p_story_id uuid,p_body text)
returns uuid language plpgsql security definer set search_path=public,auth set row_security=off as $$
declare v_id uuid;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if not public.can_view_social_story(p_story_id,auth.uid()) then raise exception 'История недоступна'; end if;
  if char_length(trim(coalesce(p_body,''))) not between 1 and 1000 then raise exception 'Ответ должен содержать от 1 до 1000 символов'; end if;
  insert into public.social_story_replies(story_id,author_id,body) values(p_story_id,auth.uid(),trim(p_body)) returning id into v_id;
  return v_id;
end; $$;
revoke all on function public.reply_to_story(uuid,text) from public;
grant execute on function public.reply_to_story(uuid,text) to authenticated;

create or replace function public.toggle_story_reaction(p_story_id uuid,p_reaction text)
returns boolean language plpgsql security definer set search_path=public,auth set row_security=off as $$
declare v_existing text;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if p_reaction not in ('❤️','😂','😍','🔥','👏','😮','😢') then raise exception 'Недопустимая реакция'; end if;
  if not public.can_view_social_story(p_story_id,auth.uid()) then raise exception 'История недоступна'; end if;
  select reaction into v_existing from public.social_story_reactions where story_id=p_story_id and user_id=auth.uid();
  if found and v_existing=p_reaction then
    delete from public.social_story_reactions where story_id=p_story_id and user_id=auth.uid();
    return false;
  elsif found then
    update public.social_story_reactions set reaction=p_reaction,created_at=now()
      where story_id=p_story_id and user_id=auth.uid();
    return true;
  else
    insert into public.social_story_reactions(story_id,user_id,reaction) values(p_story_id,auth.uid(),p_reaction);
    return true;
  end if;
end; $$;
revoke all on function public.toggle_story_reaction(uuid,text) from public;
grant execute on function public.toggle_story_reaction(uuid,text) to authenticated;

create or replace function public.list_story_replies(p_story_id uuid)
returns table(reply_id uuid,author_id uuid,author_name text,username text,body text,created_at timestamptz)
language sql stable security definer set search_path=public,auth set row_security=off as $$
  select r.id,r.author_id,coalesce(p.display_name,p.username,'Пользователь')::text,p.username::text,r.body,r.created_at
  from public.social_story_replies r join public.profiles p on p.id=r.author_id
  where r.story_id=p_story_id and exists(select 1 from public.social_stories s where s.id=p_story_id and s.author_id=auth.uid())
  order by r.created_at asc limit 100;
$$;
revoke all on function public.list_story_replies(uuid) from public;
grant execute on function public.list_story_replies(uuid) to authenticated;

create or replace function public.list_story_viewers(p_story_id uuid)
returns table(viewer_id uuid,display_name text,username text,viewed_at timestamptz)
language plpgsql stable security definer set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not exists(select 1 from public.social_stories s where s.id=p_story_id and s.author_id=auth.uid()) then
    raise exception 'Список просмотров доступен только автору истории';
  end if;
  return query select v.viewer_id,coalesce(p.display_name,p.username,'Пользователь')::text,p.username::text,v.viewed_at
    from public.social_story_views v join public.profiles p on p.id=v.viewer_id
    where v.story_id=p_story_id order by v.viewed_at desc;
end; $$;
revoke all on function public.list_story_viewers(uuid) from public;
grant execute on function public.list_story_viewers(uuid) to authenticated;

create or replace function public.set_story_close_friend(p_user_id uuid,p_enabled boolean)
returns boolean language plpgsql security definer set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or p_user_id is null or p_user_id=auth.uid() then raise exception 'Некорректный пользователь'; end if;
  if not exists(select 1 from public.friend_requests fr where fr.status='accepted' and
    ((fr.sender_id=auth.uid() and fr.receiver_id=p_user_id) or (fr.receiver_id=auth.uid() and fr.sender_id=p_user_id))) then
    raise exception 'В список близких друзей можно добавлять только контакты';
  end if;
  if coalesce(p_enabled,false) then insert into public.social_story_close_friends(owner_id,friend_id) values(auth.uid(),p_user_id) on conflict do nothing;
  else delete from public.social_story_close_friends where owner_id=auth.uid() and friend_id=p_user_id; end if;
  return true;
end; $$;
revoke all on function public.set_story_close_friend(uuid,boolean) from public;
grant execute on function public.set_story_close_friend(uuid,boolean) to authenticated;

create or replace function public.list_my_story_archive()
returns table(story_id uuid,media_path text,media_type text,created_at timestamptz,expires_at timestamptz,caption text,audience text,views_count bigint)
language sql stable security definer set search_path=public,auth set row_security=off as $$
  select s.id,s.media_path,s.media_type,s.created_at,s.expires_at,s.caption,s.audience,
    (select count(*) from public.social_story_views v where v.story_id=s.id)
  from public.social_stories s where s.author_id=auth.uid() and (s.expires_at<=now() or s.archived_at is not null)
  order by s.created_at desc limit 200;
$$;
revoke all on function public.list_my_story_archive() from public;
grant execute on function public.list_my_story_archive() to authenticated;

create or replace function public.archive_my_story(p_story_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth set row_security=off as $$
begin
  update public.social_stories set archived_at=coalesce(archived_at,now()) where id=p_story_id and author_id=auth.uid();
  if not found then raise exception 'История не найдена'; end if;
  return true;
end; $$;
revoke all on function public.archive_my_story(uuid) from public;
grant execute on function public.archive_my_story(uuid) to authenticated;

create or replace function public.republish_archived_story(p_story_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth set row_security=off as $$
begin
  if not exists(select 1 from public.social_stories where id=p_story_id and author_id=auth.uid() and (expires_at<=now() or archived_at is not null)) then
    raise exception 'Архивная история не найдена или ещё активна';
  end if;
  -- Republishing is a new viewing cycle: do not carry the previous audience's views/replies/reactions forward.
  delete from public.social_story_views where story_id=p_story_id;
  delete from public.social_story_replies where story_id=p_story_id;
  delete from public.social_story_reactions where story_id=p_story_id;
  update public.social_stories set created_at=now(),expires_at=now()+interval '24 hours',archived_at=null
    where id=p_story_id and author_id=auth.uid();
  return true;
end; $$;
revoke all on function public.republish_archived_story(uuid) from public;
grant execute on function public.republish_archived_story(uuid) to authenticated;

-- Storage is private. Listing RPC filters the audience; signed URLs are short-lived.
insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values('pulse-stories','pulse-stories',false,52428800,array[
  'image/jpeg','image/png','image/webp','image/gif','video/mp4','video/webm',
  'audio/mp4','audio/aac','audio/mpeg','audio/ogg','audio/wav','audio/3gpp'
])
on conflict(id) do update set public=false,file_size_limit=excluded.file_size_limit,allowed_mime_types=excluded.allowed_mime_types;
drop policy if exists "Users upload their own stories" on storage.objects;
create policy "Users upload their own stories" on storage.objects for insert to authenticated
  with check(bucket_id='pulse-stories' and (storage.foldername(name))[1]=auth.uid()::text);
drop policy if exists "Users delete their own stories" on storage.objects;
create policy "Users delete their own stories" on storage.objects for delete to authenticated
  using(bucket_id='pulse-stories' and owner_id=auth.uid()::text);
drop policy if exists social_stories_storage_read_v2 on storage.objects;
create policy social_stories_storage_read_v2 on storage.objects for select to authenticated
  using(bucket_id='pulse-stories' and public.social_story_storage_read_allowed(name));

-- ---------------------------------------------------------------------------
-- Stickers: public/private packs, installation sync, favorites, recents and UX.
-- ---------------------------------------------------------------------------
alter table public.sticker_packs add column if not exists description text not null default '';
alter table public.sticker_packs add column if not exists updated_at timestamptz not null default now();
alter table public.sticker_packs add column if not exists is_featured boolean not null default false;
alter table public.sticker_packs add column if not exists moderation_status text not null default 'approved'
  check(moderation_status in ('pending','approved','rejected'));
alter table public.stickers drop constraint if exists stickers_mime_type_check;
alter table public.stickers add constraint stickers_mime_type_check check(mime_type in ('image/webp','image/png','image/jpeg','image/gif','image/webm','video/webm','video/mp4'));
alter table public.stickers add column if not exists file_size_bytes bigint not null default 0 check(file_size_bytes between 0 and 5242880);
alter table public.stickers add column if not exists created_at timestamptz not null default now();

create table if not exists public.sticker_pack_installs(
  user_id uuid not null references auth.users(id) on delete cascade,
  pack_id uuid not null references public.sticker_packs(id) on delete cascade,
  installed_at timestamptz not null default now(),
  primary key(user_id,pack_id)
);
create table if not exists public.sticker_favorites(
  user_id uuid not null references auth.users(id) on delete cascade,
  sticker_id uuid not null references public.stickers(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key(user_id,sticker_id)
);
create table if not exists public.sticker_recent(
  user_id uuid not null references auth.users(id) on delete cascade,
  sticker_id uuid not null references public.stickers(id) on delete cascade,
  last_used_at timestamptz not null default now(),
  primary key(user_id,sticker_id)
);
alter table public.sticker_pack_installs enable row level security;
alter table public.sticker_favorites enable row level security;
alter table public.sticker_recent enable row level security;
drop policy if exists sticker_pack_installs_self on public.sticker_pack_installs;
create policy sticker_pack_installs_self on public.sticker_pack_installs for select to authenticated using(user_id=auth.uid());
drop policy if exists sticker_favorites_self on public.sticker_favorites;
create policy sticker_favorites_self on public.sticker_favorites for select to authenticated using(user_id=auth.uid());
drop policy if exists sticker_recent_self on public.sticker_recent;
create policy sticker_recent_self on public.sticker_recent for select to authenticated using(user_id=auth.uid());
revoke all on public.sticker_pack_installs,public.sticker_favorites,public.sticker_recent from anon,authenticated;
grant select on public.sticker_pack_installs,public.sticker_favorites,public.sticker_recent to authenticated;

create or replace function public.create_sticker_pack(p_title text,p_description text default '',p_is_public boolean default true)
returns uuid language plpgsql security definer set search_path=public,auth set row_security=off as $$
declare v_id uuid;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if char_length(trim(coalesce(p_title,''))) not between 1 and 80 then raise exception 'Название пака должно содержать от 1 до 80 символов'; end if;
  if char_length(coalesce(p_description,''))>300 then raise exception 'Описание слишком длинное'; end if;
  if (select count(*) from public.sticker_packs where creator_id=auth.uid())>=30 then raise exception 'Достигнут лимит в 30 пользовательских паков'; end if;
  insert into public.sticker_packs(title,description,creator_id,is_public,moderation_status,updated_at)
    values(trim(p_title),trim(coalesce(p_description,'')),auth.uid(),coalesce(p_is_public,true),'approved',now()) returning id into v_id;
  insert into public.sticker_pack_installs(user_id,pack_id) values(auth.uid(),v_id) on conflict do nothing;
  return v_id;
end; $$;
revoke all on function public.create_sticker_pack(text,text,boolean) from public;
grant execute on function public.create_sticker_pack(text,text,boolean) to authenticated;

create or replace function public.register_sticker(p_pack_id uuid,p_storage_path text,p_mime_type text,p_width integer,p_height integer,p_emoji text default null,p_file_size_bytes bigint default 0)
returns uuid language plpgsql security definer set search_path=public,auth set row_security=off as $$
declare v_id uuid;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if not exists(select 1 from public.sticker_packs where id=p_pack_id and creator_id=auth.uid()) then raise exception 'Пак не найден или не принадлежит вам'; end if;
  if p_mime_type not in ('image/webp','image/png','image/jpeg','image/gif','image/webm','video/webm','video/mp4') then raise exception 'Неподдерживаемый формат стикера'; end if;
  if p_storage_path !~ ('^'||p_pack_id::text||'/[A-Za-z0-9._-]+$') then raise exception 'Недопустимый путь стикера'; end if;
  if not exists(select 1 from storage.objects o where o.bucket_id='pulse-stickers' and o.name=p_storage_path and o.owner_id=auth.uid()::text) then
    raise exception 'Файл стикера не загружен в ваш пак';
  end if;
  if coalesce(p_width,0) not between 1 and 2048 or coalesce(p_height,0) not between 1 and 2048 then raise exception 'Размеры стикера должны быть от 1 до 2048 px'; end if;
  if coalesce(p_file_size_bytes,0) not between 1 and 5242880 then raise exception 'Размер стикера не должен превышать 5 МБ'; end if;
  if (select count(*) from public.stickers where pack_id=p_pack_id)>=120 then raise exception 'В одном паке может быть не более 120 стикеров'; end if;
  insert into public.stickers(pack_id,storage_path,mime_type,width,height,emoji,file_size_bytes,sort_order)
    values(p_pack_id,p_storage_path,p_mime_type,p_width,p_height,left(p_emoji,16),p_file_size_bytes,
      coalesce((select max(sort_order)+1 from public.stickers where pack_id=p_pack_id),0)) returning id into v_id;
  update public.sticker_packs set updated_at=now() where id=p_pack_id;
  return v_id;
end; $$;
revoke all on function public.register_sticker(uuid,text,text,integer,integer,text,bigint) from public;
grant execute on function public.register_sticker(uuid,text,text,integer,integer,text,bigint) to authenticated;

create or replace function public.list_sticker_catalog(p_query text default '',p_limit integer default 50)
returns table(pack_id uuid,title text,description text,creator_id uuid,creator_name text,is_public boolean,is_installed boolean,stickers_count bigint,updated_at timestamptz)
language sql stable security definer set search_path=public,auth set row_security=off as $$
  select p.id,p.title,p.description,p.creator_id,coalesce(pr.display_name,pr.username,'Автор')::text,p.is_public,
    exists(select 1 from public.sticker_pack_installs i where i.user_id=auth.uid() and i.pack_id=p.id),
    (select count(*) from public.stickers s where s.pack_id=p.id),p.updated_at
  from public.sticker_packs p left join public.profiles pr on pr.id=p.creator_id
  where auth.uid() is not null and p.moderation_status='approved'
    and (p.is_public or p.creator_id=auth.uid())
    and (coalesce(trim(p_query),'')='' or p.title ilike '%'||left(trim(p_query),80)||'%' or p.description ilike '%'||left(trim(p_query),80)||'%')
  order by p.is_featured desc,p.is_public desc,p.updated_at desc limit greatest(1,least(coalesce(p_limit,50),100));
$$;
revoke all on function public.list_sticker_catalog(text,integer) from public;
grant execute on function public.list_sticker_catalog(text,integer) to authenticated;

drop function if exists public.list_stickers_for_pack(uuid);
create function public.list_stickers_for_pack(p_pack_id uuid)
returns table(sticker_id uuid,pack_id uuid,storage_path text,mime_type text,width integer,height integer,emoji text,is_favorite boolean,sort_order integer,is_public boolean)
language sql stable security definer set search_path=public,auth set row_security=off as $$
  select s.id,s.pack_id,s.storage_path,s.mime_type,s.width,s.height,s.emoji,
    exists(select 1 from public.sticker_favorites f where f.user_id=auth.uid() and f.sticker_id=s.id),s.sort_order,p.is_public
  from public.stickers s join public.sticker_packs p on p.id=s.pack_id
  where s.pack_id=p_pack_id and p.moderation_status='approved'
    and (p.is_public or p.creator_id=auth.uid() or exists(select 1 from public.sticker_pack_installs i where i.pack_id=p.id and i.user_id=auth.uid()))
  order by s.sort_order,s.created_at;
$$;
revoke all on function public.list_stickers_for_pack(uuid) from public;
grant execute on function public.list_stickers_for_pack(uuid) to authenticated;

create or replace function public.set_sticker_pack_installed(p_pack_id uuid,p_installed boolean)
returns boolean language plpgsql security definer set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not exists(select 1 from public.sticker_packs p where p.id=p_pack_id and (p.is_public or p.creator_id=auth.uid())) then raise exception 'Пак недоступен'; end if;
  if coalesce(p_installed,false) then insert into public.sticker_pack_installs(user_id,pack_id) values(auth.uid(),p_pack_id) on conflict do nothing;
  else delete from public.sticker_pack_installs where user_id=auth.uid() and pack_id=p_pack_id; end if;
  return true;
end; $$;
revoke all on function public.set_sticker_pack_installed(uuid,boolean) from public;
grant execute on function public.set_sticker_pack_installed(uuid,boolean) to authenticated;

create or replace function public.set_sticker_favorite(p_sticker_id uuid,p_favorite boolean)
returns boolean language plpgsql security definer set search_path=public,auth set row_security=off as $$
declare v_pack uuid;
begin
  select pack_id into v_pack from public.stickers where id=p_sticker_id;
  if v_pack is null or not exists(select 1 from public.sticker_packs p where p.id=v_pack and (p.is_public or exists(select 1 from public.sticker_pack_installs i where i.user_id=auth.uid() and i.pack_id=p.id))) then raise exception 'В избранное можно добавлять только доступные публичные/установленные стикеры'; end if;
  if coalesce(p_favorite,false) then insert into public.sticker_favorites(user_id,sticker_id) values(auth.uid(),p_sticker_id) on conflict do nothing;
  else delete from public.sticker_favorites where user_id=auth.uid() and sticker_id=p_sticker_id; end if;
  return true;
end; $$;
revoke all on function public.set_sticker_favorite(uuid,boolean) from public;
grant execute on function public.set_sticker_favorite(uuid,boolean) to authenticated;

create or replace function public.record_sticker_used(p_sticker_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth set row_security=off as $$
declare v_pack uuid;
begin
  select pack_id into v_pack from public.stickers where id=p_sticker_id;
  if v_pack is null or not exists(select 1 from public.sticker_packs p where p.id=v_pack and (p.is_public or exists(select 1 from public.sticker_pack_installs i where i.user_id=auth.uid() and i.pack_id=p.id))) then raise exception 'Недоступный для отправки стикер'; end if;
  insert into public.sticker_recent(user_id,sticker_id,last_used_at) values(auth.uid(),p_sticker_id,now())
    on conflict(user_id,sticker_id) do update set last_used_at=now();
  delete from public.sticker_recent where user_id=auth.uid() and sticker_id in (
    select sticker_id from public.sticker_recent where user_id=auth.uid() order by last_used_at desc offset 60
  );
  return true;
end; $$;
revoke all on function public.record_sticker_used(uuid) from public;
grant execute on function public.record_sticker_used(uuid) to authenticated;

drop function if exists public.list_my_sticker_state(text);
create function public.list_my_sticker_state(p_state text default 'recent')
returns table(sticker_id uuid,pack_id uuid,storage_path text,mime_type text,width integer,height integer,emoji text,is_favorite boolean,sort_order integer,is_public boolean)
language sql stable security definer set search_path=public,auth set row_security=off as $$
  select s.id,s.pack_id,s.storage_path,s.mime_type,s.width,s.height,s.emoji,
    exists(select 1 from public.sticker_favorites f where f.user_id=auth.uid() and f.sticker_id=s.id),s.sort_order,p.is_public
  from public.stickers s join public.sticker_packs p on p.id=s.pack_id
  where auth.uid() is not null and (p.is_public or p.creator_id=auth.uid())
    and ((p_state='favorites' and exists(select 1 from public.sticker_favorites f where f.user_id=auth.uid() and f.sticker_id=s.id))
      or (p_state='recent' and p.is_public and exists(select 1 from public.sticker_recent r where r.user_id=auth.uid() and r.sticker_id=s.id)))
  order by case when p_state='recent' then (select r.last_used_at from public.sticker_recent r where r.user_id=auth.uid() and r.sticker_id=s.id) end desc nulls last,
    s.created_at desc limit 60;
$$;
revoke all on function public.list_my_sticker_state(text) from public;
grant execute on function public.list_my_sticker_state(text) to authenticated;

create or replace function public.get_sticker_media(p_sticker_id uuid)
returns table(storage_path text,mime_type text,width integer,height integer)
language sql stable security definer set search_path=public,auth set row_security=off as $$
  select s.storage_path,s.mime_type,s.width,s.height
  from public.stickers s join public.sticker_packs p on p.id=s.pack_id
  where s.id=p_sticker_id and p.moderation_status='approved'
    and (p.is_public or p.creator_id=auth.uid() or exists(select 1 from public.sticker_pack_installs i where i.pack_id=p.id and i.user_id=auth.uid()));
$$;
revoke all on function public.get_sticker_media(uuid) from public;
grant execute on function public.get_sticker_media(uuid) to authenticated;

create or replace function public.get_sendable_sticker(p_sticker_id uuid)
returns boolean language sql stable security definer set search_path=public,auth set row_security=off as $$
  select exists(select 1 from public.stickers s join public.sticker_packs p on p.id=s.pack_id
    where s.id=p_sticker_id and p.is_public and p.moderation_status='approved');
$$;
revoke all on function public.get_sendable_sticker(uuid) from public;
grant execute on function public.get_sendable_sticker(uuid) to authenticated;

-- The pack ID is the first storage folder, so the existing private bucket remains compatible.
insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values('pulse-stickers','pulse-stickers',false,5242880,array['image/webp','image/png','image/jpeg','image/gif','image/webm','video/webm','video/mp4'])
on conflict(id) do update set public=false,file_size_limit=5242880,allowed_mime_types=excluded.allowed_mime_types;
drop policy if exists pulse_stickers_read_visible_pack on storage.objects;
create policy pulse_stickers_read_visible_pack on storage.objects for select to authenticated
  using(bucket_id='pulse-stickers' and exists(select 1 from public.sticker_packs p
    where p.id=(storage.foldername(name))[1]::uuid and (p.is_public or p.creator_id=auth.uid() or exists(
      select 1 from public.sticker_pack_installs i where i.pack_id=p.id and i.user_id=auth.uid()))));
drop policy if exists pulse_stickers_upload_creator on storage.objects;
create policy pulse_stickers_upload_creator on storage.objects for insert to authenticated
  with check(bucket_id='pulse-stickers' and exists(select 1 from public.sticker_packs p
    where p.id=(storage.foldername(name))[1]::uuid and p.creator_id=auth.uid()));
drop policy if exists pulse_stickers_delete_creator on storage.objects;
create policy pulse_stickers_delete_creator on storage.objects for delete to authenticated
  using(bucket_id='pulse-stickers' and owner_id=auth.uid()::text and exists(select 1 from public.sticker_packs p
    where p.id=(storage.foldername(name))[1]::uuid and p.creator_id=auth.uid()));

-- Public-pack assets can be sent as typed sticker messages; private packs cannot leak to chat peers.

create or replace function public.list_story_close_friends()
returns table(user_id uuid,display_name text,username text)
language sql stable security definer set search_path=public,auth set row_security=off as $$
  select p.id,coalesce(p.display_name,p.username,'Пользователь')::text,p.username::text
  from public.social_story_close_friends cf join public.profiles p on p.id=cf.friend_id
  where cf.owner_id=auth.uid() order by lower(coalesce(p.display_name,p.username,'Пользователь'));
$$;
revoke all on function public.list_story_close_friends() from public;
grant execute on function public.list_story_close_friends() to authenticated;

-- Story replies/reactions are private notifications for the story owner.
create or replace function public.notify_social_story_reply()
returns trigger language plpgsql security definer set search_path=public,auth set row_security=off as $$
declare v_owner uuid; v_actor text;
begin
  select author_id into v_owner from public.social_stories where id=new.story_id;
  if v_owner is null or v_owner=new.author_id then return new; end if;
  select coalesce(display_name,username,'Пользователь') into v_actor from public.profiles where id=new.author_id;
  insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
    values(v_owner,new.author_id,'story_reply',coalesce(v_actor,'Пользователь')||' ответил на вашу историю',left(new.body,180),new.story_id);
  return new;
end; $$;
drop trigger if exists trg_notify_social_story_reply on public.social_story_replies;
create trigger trg_notify_social_story_reply after insert on public.social_story_replies
  for each row execute function public.notify_social_story_reply();
revoke all on function public.notify_social_story_reply() from public;

create or replace function public.notify_social_story_reaction()
returns trigger language plpgsql security definer set search_path=public,auth set row_security=off as $$
declare v_owner uuid; v_actor text;
begin
  select author_id into v_owner from public.social_stories where id=new.story_id;
  if v_owner is null or v_owner=new.user_id then return new; end if;
  select coalesce(display_name,username,'Пользователь') into v_actor from public.profiles where id=new.user_id;
  insert into public.app_notifications(user_id,actor_id,event_type,title,body,target_id)
    values(v_owner,new.user_id,'story_reaction',coalesce(v_actor,'Пользователь')||' отреагировал на вашу историю',new.reaction,new.story_id);
  return new;
end; $$;
drop trigger if exists trg_notify_social_story_reaction on public.social_story_reactions;
create trigger trg_notify_social_story_reaction after insert or update of reaction on public.social_story_reactions
  for each row execute function public.notify_social_story_reaction();
revoke all on function public.notify_social_story_reaction() from public;
