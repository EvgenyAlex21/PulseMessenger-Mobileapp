-- Pulse Messenger 4.42.0 — social feed v2: clips, privacy, discovery, reposts,
-- moderation, hashtag indexing, private media and author analytics.

begin;

-- A social publication may contain only media or be a pure repost; the legacy
-- non-empty body constraint is relaxed while retaining the 2,000-character cap.
alter table public.social_posts drop constraint if exists social_posts_body_check;
alter table public.social_posts drop constraint if exists social_posts_body_v2_check;
alter table public.social_posts add constraint social_posts_body_v2_check
  check (char_length(btrim(body)) <= 2000);

alter table public.social_posts
  add column if not exists audience text not null default 'public',
  add column if not exists excluded_user_ids uuid[] not null default '{}'::uuid[],
  add column if not exists post_kind text not null default 'post',
  add column if not exists repost_of uuid references public.social_posts(id) on delete set null,
  add column if not exists moderation_status text not null default 'visible',
  add column if not exists edited_at timestamptz;

do $$
begin
  if not exists (select 1 from pg_constraint where conname='social_posts_audience_check') then
    alter table public.social_posts add constraint social_posts_audience_check
      check (audience in ('public','friends','only_me'));
  end if;
  if not exists (select 1 from pg_constraint where conname='social_posts_kind_check') then
    alter table public.social_posts add constraint social_posts_kind_check
      check (post_kind in ('post','clip'));
  end if;
  if not exists (select 1 from pg_constraint where conname='social_posts_moderation_check') then
    alter table public.social_posts add constraint social_posts_moderation_check
      check (moderation_status in ('visible','limited','removed'));
  end if;
end $$;

create index if not exists social_posts_audience_created_idx
  on public.social_posts(audience, created_at desc) where moderation_status='visible';
create index if not exists social_posts_kind_created_idx
  on public.social_posts(post_kind, created_at desc) where moderation_status='visible';
create index if not exists social_posts_repost_idx on public.social_posts(repost_of) where repost_of is not null;

create table if not exists public.social_post_media (
  id uuid primary key default gen_random_uuid(),
  post_id uuid not null references public.social_posts(id) on delete cascade,
  storage_path text not null unique,
  mime_type text not null check (mime_type in ('image/jpeg','image/png','image/webp','video/mp4')),
  position smallint not null default 0 check (position between 0 and 9),
  width integer,
  height integer,
  duration_ms bigint not null default 0 check (duration_ms between 0 and 900000),
  created_at timestamptz not null default now(),
  unique(post_id, position)
);
create index if not exists social_post_media_post_idx on public.social_post_media(post_id,position);

create table if not exists public.social_post_hashtags (
  post_id uuid not null references public.social_posts(id) on delete cascade,
  tag text not null check (char_length(tag) between 1 and 48),
  created_at timestamptz not null default now(),
  primary key(post_id,tag)
);
create index if not exists social_post_hashtags_tag_idx on public.social_post_hashtags(tag,created_at desc);

create table if not exists public.social_post_impressions (
  post_id uuid not null references public.social_posts(id) on delete cascade,
  viewer_id uuid not null references auth.users(id) on delete cascade,
  view_date date not null default current_date,
  first_viewed_at timestamptz not null default now(),
  last_viewed_at timestamptz not null default now(),
  primary key(post_id,viewer_id,view_date)
);
create index if not exists social_post_impressions_author_date_idx
  on public.social_post_impressions(view_date desc,post_id);

-- External share-sheet launches are recorded separately from in-app repost rows.
-- One user contributes at most one external share per post and target per day.
create table if not exists public.social_post_shares (
  post_id uuid not null references public.social_posts(id) on delete cascade,
  sharer_id uuid not null references auth.users(id) on delete cascade,
  share_date date not null default current_date,
  target text not null default 'external' check(target in ('external','copy_link')),
  created_at timestamptz not null default now(),
  primary key(post_id,sharer_id,share_date,target)
);
create index if not exists social_post_shares_post_date_idx on public.social_post_shares(post_id,share_date desc);

create table if not exists public.social_content_reports (
  id uuid primary key default gen_random_uuid(),
  post_id uuid not null references public.social_posts(id) on delete cascade,
  reporter_id uuid not null references auth.users(id) on delete cascade,
  reason text not null check(reason in ('spam','harassment','hate','violence','sexual_content','scam','copyright','other')),
  details text not null default '',
  status text not null default 'open' check(status in ('open','reviewing','dismissed','removed')),
  created_at timestamptz not null default now(),
  reviewed_at timestamptz,
  reviewed_by uuid references auth.users(id) on delete set null,
  unique(post_id,reporter_id)
);
create index if not exists social_content_reports_open_idx on public.social_content_reports(created_at desc) where status in ('open','reviewing');

create table if not exists public.social_moderators (
  moderator_id uuid primary key references auth.users(id) on delete cascade,
  granted_at timestamptz not null default now(),
  granted_by uuid references auth.users(id) on delete set null
);
create table if not exists public.social_moderation_actions (
  id uuid primary key default gen_random_uuid(),
  report_id uuid references public.social_content_reports(id) on delete set null,
  post_id uuid references public.social_posts(id) on delete set null,
  moderator_id uuid not null references auth.users(id) on delete restrict,
  action text not null check(action in ('dismiss_report','limit_post','remove_post','restore_post')),
  note text not null default '',
  created_at timestamptz not null default now()
);

alter table public.social_post_media enable row level security;
alter table public.social_post_hashtags enable row level security;
alter table public.social_post_impressions enable row level security;
alter table public.social_post_shares enable row level security;
alter table public.social_content_reports enable row level security;
alter table public.social_moderators enable row level security;
alter table public.social_moderation_actions enable row level security;

revoke all on public.social_post_media, public.social_post_hashtags, public.social_post_impressions,
  public.social_post_shares, public.social_post_likes, public.social_post_comments,
  public.social_content_reports, public.social_moderators, public.social_moderation_actions
  from anon, authenticated;

create or replace function public.social_are_friends(p_left uuid,p_right uuid)
returns boolean language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select p_left is not null and p_right is not null and exists(
    select 1 from public.friend_requests fr
    where fr.status='accepted'
      and ((fr.sender_id=p_left and fr.receiver_id=p_right) or (fr.sender_id=p_right and fr.receiver_id=p_left))
  );
$$;

create or replace function public.can_view_social_post(p_post_id uuid,p_viewer_id uuid)
returns boolean language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select p_viewer_id is not null and p_viewer_id=auth.uid() and exists(
    select 1 from public.social_posts p
    where p.id=p_post_id
      and p.moderation_status='visible'
      and not (p_viewer_id = any(coalesce(p.excluded_user_ids,'{}'::uuid[])))
      and (
        p.author_id=p_viewer_id
        or (p.audience='public')
        or (p.audience='friends' and public.social_are_friends(p.author_id,p_viewer_id))
      )
      and not exists(
        select 1 from public.user_blocks b
        where (b.blocker_id=p.author_id and b.blocked_id=p_viewer_id)
           or (b.blocker_id=p_viewer_id and b.blocked_id=p.author_id)
      )
  );
$$;

-- Do not allow direct table reads to bypass audience checks. The mobile app reads via
-- SECURITY DEFINER RPCs that call can_view_social_post().
drop policy if exists "Authenticated users can read social posts" on public.social_posts;
drop policy if exists social_posts_select_own_v2 on public.social_posts;
create policy social_posts_select_own_v2 on public.social_posts
  for select to authenticated using (author_id=auth.uid());

drop policy if exists "Authenticated users can read likes" on public.social_post_likes;
drop policy if exists social_post_likes_visible_v2 on public.social_post_likes;
create policy social_post_likes_visible_v2 on public.social_post_likes
  for select to authenticated using (public.can_view_social_post(post_id,auth.uid()));

drop policy if exists "Authenticated users can read social comments" on public.social_post_comments;
drop policy if exists social_comments_visible_v2 on public.social_post_comments;
create policy social_comments_visible_v2 on public.social_post_comments
  for select to authenticated using (public.can_view_social_post(post_id,auth.uid()));
drop policy if exists "Users can create their own social comments" on public.social_post_comments;
revoke all on public.social_post_comments from anon,authenticated;
-- New clients create posts through create_social_post_v2(), which validates media and privacy.
drop policy if exists "Users can create their own social posts" on public.social_posts;
revoke insert on public.social_posts from anon,authenticated;

-- New uploads are private. Existing image objects are also moved behind signed URLs;
-- their object bytes are not changed.
insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values ('pulse-social-media-v2','pulse-social-media-v2',false,104857600,
        array['image/jpeg','image/png','image/webp','video/mp4'])
on conflict(id) do update set public=false,file_size_limit=excluded.file_size_limit,
  allowed_mime_types=excluded.allowed_mime_types;
update storage.buckets set public=false where id='pulse-social-media';

-- Storage RLS runs as the calling role. The media metadata tables are intentionally
-- not selectable by authenticated users, so expose only a boolean path-visibility
-- helper instead of granting table reads to make a Storage policy subquery work.
create or replace function public.can_view_social_media_path(p_storage_path text)
returns boolean language sql stable security definer
set search_path=public,auth set row_security=off as $$
  with owning_post as (
    select sm.post_id from public.social_post_media sm where sm.storage_path=p_storage_path
    union all
    select p.id from public.social_posts p where p.media_path=p_storage_path
  )
  select auth.uid() is not null and exists(
    select 1 from owning_post op where public.can_view_social_post(op.post_id,auth.uid())
  );
$$;

drop policy if exists social_media_v2_insert_owner on storage.objects;
create policy social_media_v2_insert_owner on storage.objects for insert to authenticated
  with check (bucket_id='pulse-social-media-v2' and (storage.foldername(name))[1]=auth.uid()::text);
drop policy if exists social_media_v2_read_visible_post on storage.objects;
create policy social_media_v2_read_visible_post on storage.objects for select to authenticated
  using (bucket_id='pulse-social-media-v2' and public.can_view_social_media_path(name));
drop policy if exists social_media_v2_delete_owner on storage.objects;
create policy social_media_v2_delete_owner on storage.objects for delete to authenticated
  using (bucket_id='pulse-social-media-v2' and (storage.foldername(name))[1]=auth.uid()::text);

drop policy if exists social_media_legacy_read_visible_post on storage.objects;
create policy social_media_legacy_read_visible_post on storage.objects for select to authenticated
  using (bucket_id='pulse-social-media' and public.can_view_social_media_path(name));

create or replace function public.refresh_social_post_hashtags()
returns trigger language plpgsql security definer
set search_path=public set row_security=off as $$
begin
  delete from public.social_post_hashtags where post_id=new.id;
  insert into public.social_post_hashtags(post_id,tag)
  select new.id,lower(m[1])
  from regexp_matches(coalesce(new.body,''),'#([[:alnum:]_]{1,48})','g') as m
  on conflict do nothing;
  return new;
end;
$$;
drop trigger if exists social_posts_hashtags_refresh on public.social_posts;
create trigger social_posts_hashtags_refresh after insert or update of body on public.social_posts
  for each row execute function public.refresh_social_post_hashtags();

create or replace function public.create_social_post_v2(
  p_post_id uuid,p_body text,p_audience text,p_excluded_user_ids jsonb,
  p_post_kind text,p_repost_of uuid,p_media jsonb
) returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare
  v_post_id uuid:=coalesce(p_post_id,gen_random_uuid());
  v_body text:=btrim(coalesce(p_body,''));
  v_audience text:=coalesce(p_audience,'public');
  v_kind text:=coalesce(p_post_kind,'post');
  v_media jsonb:=coalesce(p_media,'[]'::jsonb);
  v_count integer;
  v_video_count integer;
  v_item jsonb;
  v_position integer:=0;
  v_path text;
  v_mime text;
  v_duration bigint;
  v_excluded uuid[];
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if char_length(v_body)>2000 then raise exception 'Текст публикации не должен превышать 2000 символов'; end if;
  if v_audience not in ('public','friends','only_me') then raise exception 'Некорректная аудитория публикации'; end if;
  if v_kind not in ('post','clip') then raise exception 'Некорректный тип публикации'; end if;
  if jsonb_typeof(v_media)<>'array' then raise exception 'Некорректный список медиа'; end if;
  v_count:=jsonb_array_length(v_media);
  if v_count>10 then raise exception 'В публикации допускается не более 10 вложений'; end if;
  if v_body='' and v_count=0 and p_repost_of is null then raise exception 'Добавьте текст, медиафайл или исходную публикацию для репоста'; end if;
  select count(*) into v_video_count from jsonb_array_elements(v_media) e where e->>'mime_type' like 'video/%';
  if v_video_count>1 or (v_video_count=1 and v_count<>1) then raise exception 'Видео публикуется отдельно от фотографий'; end if;
  if v_kind='clip' and (v_video_count<>1 or coalesce((v_media->0->>'duration_ms')::bigint,0) not between 1000 and 90000) then
    raise exception 'Клип должен содержать одно видео длительностью от 1 до 90 секунд';
  end if;
  if p_repost_of is not null and not public.can_view_social_post(p_repost_of,auth.uid()) then
    raise exception 'Исходная публикация недоступна';
  end if;
  if exists(select 1 from jsonb_array_elements(v_media) e where
      e->>'mime_type' not in ('image/jpeg','image/png','image/webp','video/mp4')
      or coalesce(e->>'storage_path','') not like auth.uid()::text||'/'||v_post_id::text||'/%'
      or position('..' in coalesce(e->>'storage_path',''))>0
      or not exists(select 1 from storage.objects so
          where so.bucket_id='pulse-social-media-v2' and so.name=e->>'storage_path')
      or coalesce((e->>'duration_ms')::bigint,0)<0
      or (e->>'mime_type' like 'video/%' and coalesce((e->>'duration_ms')::bigint,0) not between 1000 and 900000)
  ) then raise exception 'Вложение не прошло проверку типа, пути или длительности'; end if;
  if p_excluded_user_ids is null or jsonb_typeof(p_excluded_user_ids)<>'array' or jsonb_array_length(p_excluded_user_ids)>200 then
    raise exception 'Список исключений приватности некорректен';
  end if;
  select coalesce(array_agg(value::uuid),'{}'::uuid[]) into v_excluded
    from jsonb_array_elements_text(p_excluded_user_ids);
  if auth.uid()=any(v_excluded) then raise exception 'Нельзя исключить себя из аудитории'; end if;
  if exists(select 1 from unnest(v_excluded) x where not public.social_are_friends(auth.uid(),x)) then
    raise exception 'Исключать можно только пользователей из списка друзей';
  end if;
  insert into public.social_posts(id,author_id,body,audience,excluded_user_ids,post_kind,repost_of,moderation_status)
  values(v_post_id,auth.uid(),v_body,v_audience,v_excluded,v_kind,p_repost_of,'visible');
  for v_item in select value from jsonb_array_elements(v_media) loop
    v_path:=v_item->>'storage_path';
    v_mime:=v_item->>'mime_type';
    v_duration:=coalesce((v_item->>'duration_ms')::bigint,0);
    insert into public.social_post_media(post_id,storage_path,mime_type,position,width,height,duration_ms)
    values(v_post_id,v_path,v_mime,v_position,nullif(v_item->>'width','')::integer,
      nullif(v_item->>'height','')::integer,v_duration);
    v_position:=v_position+1;
  end loop;
  return v_post_id;
end;
$$;

create or replace function public.toggle_social_post_like(p_post_id uuid)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare v_removed integer;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  if not public.can_view_social_post(p_post_id,auth.uid()) then raise exception 'Публикация недоступна'; end if;
  delete from public.social_post_likes where post_id=p_post_id and user_id=auth.uid();
  get diagnostics v_removed=row_count;
  if v_removed=0 then
    insert into public.social_post_likes(post_id,user_id) values(p_post_id,auth.uid()) on conflict do nothing;
    return true;
  end if;
  return false;
end;
$$;

create or replace function public.create_social_comment(p_post_id uuid,p_body text)
returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare v_id uuid; v_body text:=btrim(coalesce(p_body,''));
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  if not public.can_view_social_post(p_post_id,auth.uid()) then raise exception 'Публикация недоступна'; end if;
  if char_length(v_body) not between 1 and 1000 then raise exception 'Комментарий должен содержать от 1 до 1000 символов'; end if;
  insert into public.social_post_comments(post_id,author_id,body) values(p_post_id,auth.uid(),v_body) returning id into v_id;
  return v_id;
end;
$$;

create or replace function public.list_social_comments(p_post_id uuid)
returns table(comment_id uuid,author_name text,username text,body text,created_at timestamptz)
language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not public.can_view_social_post(p_post_id,auth.uid()) then raise exception 'Публикация недоступна'; end if;
  return query select c.id,coalesce(pr.display_name,pr.username,'Пользователь')::text,pr.username::text,c.body,c.created_at
    from public.social_post_comments c left join public.profiles pr on pr.id=c.author_id
    where c.post_id=p_post_id order by c.created_at asc limit 200;
end;
$$;

create or replace function public.list_social_feed_v2(
  p_sort text default 'latest',p_hashtag text default null,p_clips_only boolean default false,
  p_limit integer default 40,p_before timestamptz default null
) returns table(
  post_id uuid,author_id uuid,author_name text,username text,body text,created_at timestamptz,
  audience text,post_kind text,repost_of uuid,original_author_name text,original_body text,
  likes_count bigint,liked_by_me boolean,comments_count bigint,shares_count bigint,views_count bigint,
  media_items jsonb,hashtags text[]
) language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select p.id,p.author_id,coalesce(pr.display_name,pr.username,'Пользователь')::text,pr.username::text,
    p.body,p.created_at,p.audience,p.post_kind,p.repost_of,
    coalesce(opr.display_name,opr.username,'Пользователь')::text,op.body,
    (select count(*) from public.social_post_likes l where l.post_id=p.id),
    exists(select 1 from public.social_post_likes l where l.post_id=p.id and l.user_id=auth.uid()),
    (select count(*) from public.social_post_comments c where c.post_id=p.id),
    ((select count(*) from public.social_posts rp where rp.repost_of=p.id and rp.moderation_status='visible')
      +(select count(*) from public.social_post_shares sh where sh.post_id=p.id)),
    (select count(distinct i.viewer_id) from public.social_post_impressions i where i.post_id=p.id),
    coalesce((select jsonb_agg(jsonb_build_object('storage_path',m.storage_path,'mime_type',m.mime_type,
      'position',m.position,'duration_ms',m.duration_ms,'width',m.width,'height',m.height) order by m.position)
      from public.social_post_media m where m.post_id=p.id),
      case when p.media_path is not null then jsonb_build_array(jsonb_build_object('storage_path',p.media_path,'mime_type',p.media_type,'position',0,'duration_ms',0)) else '[]'::jsonb end),
    coalesce((select array_agg(h.tag order by h.tag) from public.social_post_hashtags h where h.post_id=p.id),'{}'::text[])
  from public.social_posts p
  left join public.profiles pr on pr.id=p.author_id
  left join public.social_posts op on op.id=p.repost_of and public.can_view_social_post(op.id,auth.uid())
  left join public.profiles opr on opr.id=op.author_id
  where auth.uid() is not null
    and public.can_view_social_post(p.id,auth.uid())
    and (not coalesce(p_clips_only,false) or p.post_kind='clip')
    and (p_before is null or p.created_at<p_before)
    and (nullif(lower(trim(leading '#' from coalesce(p_hashtag,''))),'') is null or exists(
      select 1 from public.social_post_hashtags h where h.post_id=p.id and h.tag=lower(trim(leading '#' from p_hashtag))
    ))
  order by
    case when p_sort='recommended' then
      ((select count(*) from public.social_post_likes l where l.post_id=p.id)*2
       +(select count(*) from public.social_post_comments c where c.post_id=p.id)*3
       +((select count(*) from public.social_posts rp where rp.repost_of=p.id)
         +(select count(*) from public.social_post_shares sh where sh.post_id=p.id))*4
       +(select count(distinct i.viewer_id) from public.social_post_impressions i where i.post_id=p.id))::numeric
       / (1+greatest(extract(epoch from (now()-p.created_at))/86400,0))
      else 0 end desc,
    p.created_at desc
  limit least(greatest(coalesce(p_limit,40),1),50);
$$;

create or replace function public.list_social_trending_hashtags(p_limit integer default 12)
returns table(tag text,posts_count bigint)
language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select h.tag,count(distinct h.post_id)
  from public.social_post_hashtags h join public.social_posts p on p.id=h.post_id
  where auth.uid() is not null and public.can_view_social_post(p.id,auth.uid())
    and p.created_at>now()-interval '30 days'
  group by h.tag order by count(distinct h.post_id) desc,h.tag limit least(greatest(coalesce(p_limit,12),1),30);
$$;

create or replace function public.record_social_post_impression(p_post_id uuid)
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not public.can_view_social_post(p_post_id,auth.uid()) then return false; end if;
  insert into public.social_post_impressions(post_id,viewer_id,view_date)
  values(p_post_id,auth.uid(),current_date)
  on conflict(post_id,viewer_id,view_date) do update set last_viewed_at=now();
  return true;
end;
$$;

create or replace function public.record_social_post_share(p_post_id uuid,p_target text default 'external')
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not public.can_view_social_post(p_post_id,auth.uid()) then return false; end if;
  if p_target not in ('external','copy_link') then raise exception 'Некорректный тип распространения'; end if;
  insert into public.social_post_shares(post_id,sharer_id,share_date,target)
  values(p_post_id,auth.uid(),current_date,p_target) on conflict do nothing;
  return true;
end;
$$;

create or replace function public.report_social_post(p_post_id uuid,p_reason text,p_details text default '')
returns uuid language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare v_id uuid;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  if not public.can_view_social_post(p_post_id,auth.uid()) then raise exception 'Публикация недоступна'; end if;
  if p_reason not in ('spam','harassment','hate','violence','sexual_content','scam','copyright','other') then raise exception 'Выберите причину жалобы'; end if;
  if (select count(*) from public.social_content_reports where reporter_id=auth.uid() and created_at>now()-interval '1 hour')>=10 then
    raise exception 'Достигнут лимит жалоб. Повторите позже.';
  end if;
  insert into public.social_content_reports(post_id,reporter_id,reason,details)
  values(p_post_id,auth.uid(),p_reason,left(trim(coalesce(p_details,'')),1000))
  on conflict(post_id,reporter_id) do update set reason=excluded.reason,details=excluded.details,status='open',created_at=now(),reviewed_at=null,reviewed_by=null
  returning id into v_id;
  return v_id;
end;
$$;

create or replace function public.list_social_moderation_queue(p_limit integer default 50)
returns table(report_id uuid,post_id uuid,post_body text,author_name text,reason text,details text,reporter_name text,created_at timestamptz,status text)
language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not exists(select 1 from public.social_moderators m where m.moderator_id=auth.uid()) then
    raise exception 'Недостаточно прав для социальной модерации';
  end if;
  return query select r.id,r.post_id,p.body,coalesce(a.display_name,a.username,'Пользователь')::text,
    r.reason,r.details,coalesce(u.display_name,u.username,'Пользователь')::text,r.created_at,r.status
  from public.social_content_reports r join public.social_posts p on p.id=r.post_id
  left join public.profiles a on a.id=p.author_id left join public.profiles u on u.id=r.reporter_id
  where r.status in ('open','reviewing','removed') order by r.created_at asc limit least(greatest(coalesce(p_limit,50),1),100);
end;
$$;

create or replace function public.review_social_report(p_report_id uuid,p_action text,p_note text default '')
returns boolean language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare v_post_id uuid;
begin
  if auth.uid() is null or not exists(select 1 from public.social_moderators m where m.moderator_id=auth.uid()) then
    raise exception 'Недостаточно прав для социальной модерации';
  end if;
  if p_action not in ('dismiss_report','limit_post','remove_post','restore_post') then raise exception 'Некорректное действие модерации'; end if;
  select post_id into v_post_id from public.social_content_reports where id=p_report_id for update;
  if v_post_id is null then raise exception 'Жалоба не найдена'; end if;
  if p_action='dismiss_report' then
    update public.social_content_reports set status='dismissed',reviewed_at=now(),reviewed_by=auth.uid() where id=p_report_id;
  elsif p_action='limit_post' then
    update public.social_posts set moderation_status='limited' where id=v_post_id;
    update public.social_content_reports set status='reviewing',reviewed_at=now(),reviewed_by=auth.uid() where id=p_report_id;
  elsif p_action='remove_post' then
    update public.social_posts set moderation_status='removed' where id=v_post_id;
    update public.social_content_reports set status='removed',reviewed_at=now(),reviewed_by=auth.uid() where id=p_report_id;
  elsif p_action='restore_post' then
    update public.social_posts set moderation_status='visible' where id=v_post_id;
    update public.social_content_reports set status='dismissed',reviewed_at=now(),reviewed_by=auth.uid() where id=p_report_id;
  end if;
  insert into public.social_moderation_actions(report_id,post_id,moderator_id,action,note)
  values(p_report_id,v_post_id,auth.uid(),p_action,left(trim(coalesce(p_note,'')),1000));
  return true;
end;
$$;

create or replace function public.get_my_social_analytics()
returns jsonb language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select jsonb_build_object(
    'posts_count',(select count(*) from public.social_posts p where p.author_id=auth.uid() and p.moderation_status<>'removed'),
    'views_count',(select count(*) from public.social_post_impressions i join public.social_posts p on p.id=i.post_id where p.author_id=auth.uid()),
    'reach_count',(select count(distinct i.viewer_id) from public.social_post_impressions i join public.social_posts p on p.id=i.post_id where p.author_id=auth.uid()),
    'likes_count',(select count(*) from public.social_post_likes l join public.social_posts p on p.id=l.post_id where p.author_id=auth.uid()),
    'comments_count',(select count(*) from public.social_post_comments c join public.social_posts p on p.id=c.post_id where p.author_id=auth.uid()),
    'shares_count',((select count(*) from public.social_posts r join public.social_posts p on p.id=r.repost_of where p.author_id=auth.uid())
      +(select count(*) from public.social_post_shares sh join public.social_posts p on p.id=sh.post_id where p.author_id=auth.uid())),
    'daily',coalesce((select jsonb_agg(jsonb_build_object('day',d.day,'views',d.views,'reach',d.reach) order by d.day)
      from (select i.view_date::text as day,count(*) as views,count(distinct i.viewer_id) as reach
        from public.social_post_impressions i join public.social_posts p on p.id=i.post_id
        where p.author_id=auth.uid() and i.view_date>=current_date-29 group by i.view_date) d),'[]'::jsonb),
    'top_posts',coalesce((select jsonb_agg(jsonb_build_object('id',top_post.id,'body',top_post.body,'views',top_post.views,'likes',top_post.likes)
        order by top_post.views desc,top_post.created_at desc)
      from (
        select p.id,p.body,p.created_at,coalesce(v.views,0) as views,coalesce(l.likes,0) as likes
        from public.social_posts p
        left join lateral (select count(distinct viewer_id) as views from public.social_post_impressions where post_id=p.id) v on true
        left join lateral (select count(*) as likes from public.social_post_likes where post_id=p.id) l on true
        where p.author_id=auth.uid() and p.moderation_status='visible'
        order by coalesce(v.views,0) desc,p.created_at desc limit 10
      ) top_post),'[]'::jsonb)
  ) where auth.uid() is not null;
$$;

-- Global search is SECURITY DEFINER, so explicitly apply post audience, exclusions,
-- moderation and block checks before returning social-post snippets.
create or replace function public.search_pulse(p_query text,p_limit integer default 80)
returns table(
  result_type text,result_id uuid,title text,subtitle text,preview text,
  created_at timestamptz,parent_id uuid
)
language sql stable security definer set search_path=public,auth as $$
  with q as (
    select '%' || left(trim(coalesce(p_query,'')),120) || '%' as pattern
  ), results as (
    -- Messages are visible only to members of the containing chat.
    select 'message'::text as result_type, msg.id as result_id,
      coalesce(nullif(c.title,''),'Личный чат') as title,
      coalesce(nullif(p.display_name,''),p.username,'Участник чата') as subtitle,
      left(msg.body,220) as preview, msg.created_at, msg.chat_id as parent_id
    from public.messages msg
    join public.chat_members mine on mine.chat_id=msg.chat_id and mine.user_id=auth.uid()
    join public.chats c on c.id=msg.chat_id
    left join public.profiles p on p.id=msg.sender_id
    cross join q
    where msg.body ilike q.pattern

    union all

    -- Attachment names and MIME types are searchable, but only inside chats
    -- where the current authenticated user is a member.
    select 'message_attachment'::text, msg.id,
      coalesce(nullif(c.title,''),'Личный чат'),
      coalesce(nullif(p.display_name,''),p.username,'Участник чата'),
      left('Вложение: ' || ma.file_name ||
        case when nullif(ma.mime_type,'') is not null then ' · ' || ma.mime_type else '' end,220),
      msg.created_at, msg.chat_id
    from public.message_attachments ma
    join public.messages msg on msg.id=ma.message_id
    join public.chat_members mine on mine.chat_id=msg.chat_id and mine.user_id=auth.uid()
    join public.chats c on c.id=msg.chat_id
    left join public.profiles p on p.id=msg.sender_id
    cross join q
    where ma.file_name ilike q.pattern
       or coalesce(ma.mime_type,'') ilike q.pattern

    union all

    -- Chat and group names are searchable even if no message body matches.
    select 'chat'::text,c.id,coalesce(nullif(c.title,''),'Личный чат'),
      case when c.type='group' then 'Групповой чат' else 'Личный чат' end,
      'Открыть переписку',c.created_at,c.id
    from public.chats c
    join public.chat_members mine on mine.chat_id=c.id and mine.user_id=auth.uid()
    cross join q
    where coalesce(c.title,'') ilike q.pattern

    union all

    -- Social posts are public to authenticated users under the feed's RLS policy.
    select 'social_post'::text, sp.id,
      coalesce(nullif(p.display_name,''),p.username,'Пользователь'),
      '@' || coalesce(p.username,''),
      left(sp.body,220),sp.created_at,sp.id
    from public.social_posts sp
    left join public.profiles p on p.id=sp.author_id
    cross join q
    where sp.body ilike q.pattern and public.can_view_social_post(sp.id,auth.uid())

    union all

    -- Public channels and private channels joined by the current user.
    select 'channel_message'::text, cm.id, ch.title,
      coalesce(nullif(p.display_name,''),p.username,'Автор канала'),
      left(cm.body,220),cm.created_at,ch.id
    from public.pulse_channel_messages cm
    join public.pulse_channels ch on ch.id=cm.channel_id
    left join public.profiles p on p.id=cm.author_id
    cross join q
    where cm.body ilike q.pattern
      and (ch.visibility='public' or exists(
        select 1 from public.pulse_channel_members mem
        where mem.channel_id=ch.id and mem.user_id=auth.uid()
      ))

    union all

    select 'channel'::text,ch.id,ch.title,ch.description,
      left(ch.description,220),ch.created_at,ch.id
    from public.pulse_channels ch
    cross join q
    where ch.title ilike q.pattern
      and (ch.visibility='public' or exists(
        select 1 from public.pulse_channel_members mem
        where mem.channel_id=ch.id and mem.user_id=auth.uid()
      ))

    union all

    select 'profile'::text,p.id,
      coalesce(nullif(p.display_name,''),p.username,'Пользователь'),
      '@' || coalesce(p.username,''),
      'Профиль Pulse',now(),p.id
    from public.profiles p
    cross join q
    where p.id <> auth.uid()
      and (p.display_name ilike q.pattern or p.username ilike q.pattern)
  )
  select r.result_type,r.result_id,r.title,r.subtitle,r.preview,r.created_at,r.parent_id
  from results r
  where auth.uid() is not null
  order by r.created_at desc
  limit greatest(1,least(coalesce(p_limit,80),100));
$$;

revoke all on function public.search_pulse(text,integer) from public;
grant execute on function public.search_pulse(text,integer) to authenticated;

create or replace function public.search_pulse_advanced(
  p_query text,
  p_from timestamptz default null,
  p_to timestamptz default null,
  p_author_query text default null,
  p_message_type text default null,
  p_min_size bigint default null,
  p_max_size bigint default null,
  p_limit integer default 51,
  p_sort_mode text default 'relevance',
  p_offset integer default 0,
  p_chat_query text default null
)
returns table(
  result_type text,
  result_id uuid,
  title text,
  subtitle text,
  preview text,
  created_at timestamptz,
  parent_id uuid
)
language sql
stable
security definer
set search_path = public, auth
as $$
  with q as (
    select '%' || left(trim(coalesce(p_query, '')), 120) || '%' as pattern
  ),
  filter_state as (
    select (
      p_from is not null
      or p_to is not null
      or nullif(trim(coalesce(p_author_query, '')), '') is not null
      or nullif(trim(coalesce(p_message_type, '')), '') is not null
      or p_min_size is not null
      or p_max_size is not null
      or nullif(trim(coalesce(p_chat_query, '')), '') is not null
    ) as is_active
  ),
  results as (
    -- Message body matches. Membership is explicitly verified because this
    -- function runs as SECURITY DEFINER.
    select
      'message'::text as result_type,
      msg.id as result_id,
      coalesce(nullif(c.title, ''), 'Личный чат') as title,
      coalesce(nullif(p.display_name, ''), p.username, 'Участник чата') as subtitle,
      left(coalesce(msg.body, ''), 220) as preview,
      msg.created_at,
      msg.chat_id as parent_id
    from public.messages msg
    join public.chat_members mine
      on mine.chat_id = msg.chat_id and mine.user_id = auth.uid()
    join public.chats c on c.id = msg.chat_id
    left join public.profiles p on p.id = msg.sender_id
    cross join q
    where msg.body ilike q.pattern
      and (p_from is null or msg.created_at >= p_from)
      and (p_to is null or msg.created_at < p_to)
      and (
        nullif(trim(coalesce(p_author_query, '')), '') is null
        or coalesce(p.display_name, '') ilike '%' || trim(p_author_query) || '%'
        or coalesce(p.username, '') ilike '%' || trim(p_author_query) || '%'
      )
      and (
        nullif(trim(coalesce(p_message_type, '')), '') is null
        or msg.message_type = trim(p_message_type)
      )
      and (nullif(trim(coalesce(p_chat_query, '')), '') is null
        or coalesce(c.title, 'Личный чат') ilike '%' || trim(p_chat_query) || '%')
      and (
        (p_min_size is null and p_max_size is null)
        or exists (
          select 1
          from public.message_attachments size_match
          where size_match.message_id = msg.id
            and size_match.size_bytes is not null
            and (p_min_size is null or size_match.size_bytes >= p_min_size)
            and (p_max_size is null or size_match.size_bytes <= p_max_size)
        )
      )

    union all

    -- Attachment names and MIME types, filtered by author, date, message type
    -- and the stored byte size.
    select
      'message_attachment'::text,
      msg.id,
      coalesce(nullif(c.title, ''), 'Личный чат'),
      coalesce(nullif(p.display_name, ''), p.username, 'Участник чата'),
      left(
        'Вложение: ' || ma.file_name ||
        case when nullif(ma.mime_type, '') is not null then ' · ' || ma.mime_type else '' end ||
        case when ma.size_bytes is not null then ' · ' || round(ma.size_bytes::numeric / 1048576, 2)::text || ' МБ' else '' end,
        220
      ),
      msg.created_at,
      msg.chat_id
    from public.messages msg
    join public.chat_members mine
      on mine.chat_id = msg.chat_id and mine.user_id = auth.uid()
    join public.chats c on c.id = msg.chat_id
    left join public.profiles p on p.id = msg.sender_id
    cross join q
    cross join lateral (
      -- A message can have several matching files. Return one deterministic
      -- representative attachment per message so paging has unique keys.
      select candidate.file_name, candidate.mime_type, candidate.size_bytes
      from public.message_attachments candidate
      where candidate.message_id = msg.id
        and (candidate.file_name ilike q.pattern or coalesce(candidate.mime_type, '') ilike q.pattern)
        and (p_min_size is null or (candidate.size_bytes is not null and candidate.size_bytes >= p_min_size))
        and (p_max_size is null or (candidate.size_bytes is not null and candidate.size_bytes <= p_max_size))
      order by candidate.created_at desc, candidate.id asc
      limit 1
    ) ma
    where (p_from is null or msg.created_at >= p_from)
      and (p_to is null or msg.created_at < p_to)
      and (
        nullif(trim(coalesce(p_author_query, '')), '') is null
        or coalesce(p.display_name, '') ilike '%' || trim(p_author_query) || '%'
        or coalesce(p.username, '') ilike '%' || trim(p_author_query) || '%'
      )
      and (
        nullif(trim(coalesce(p_message_type, '')), '') is null
        or msg.message_type = trim(p_message_type)
      )
      and (nullif(trim(coalesce(p_chat_query, '')), '') is null
        or coalesce(c.title, 'Личный чат') ilike '%' || trim(p_chat_query) || '%')

    union all

    -- Private OCR/transcription matches. Each user searches only their own extracted index.
    select
      'message_attachment'::text,
      msg.id,
      coalesce(nullif(c.title, ''), 'Личный чат'),
      coalesce(nullif(p.display_name, ''), p.username, 'Участник чата'),
      left('Текст из вложения: ' || indexed.search_text, 220),
      msg.created_at,
      msg.chat_id
    from public.messages msg
    join public.chat_members mine on mine.chat_id=msg.chat_id and mine.user_id=auth.uid()
    join public.chats c on c.id=msg.chat_id
    left join public.profiles p on p.id=msg.sender_id
    cross join q
    cross join lateral (
      select idx.search_text
      from public.message_attachments ma
      join public.message_attachment_search_index idx on idx.attachment_id=ma.id
      where ma.message_id=msg.id and idx.user_id=auth.uid() and idx.search_text ilike q.pattern
      order by idx.updated_at desc limit 1
    ) indexed
    where (p_from is null or msg.created_at >= p_from)
      and (p_to is null or msg.created_at < p_to)
      and (nullif(trim(coalesce(p_author_query, '')), '') is null
        or coalesce(p.display_name, '') ilike '%' || trim(p_author_query) || '%'
        or coalesce(p.username, '') ilike '%' || trim(p_author_query) || '%')
      and (nullif(trim(coalesce(p_message_type, '')), '') is null or msg.message_type = trim(p_message_type))
      and (nullif(trim(coalesce(p_chat_query, '')), '') is null or coalesce(c.title, 'Личный чат') ilike '%' || trim(p_chat_query) || '%')
      and (p_min_size is null or exists(select 1 from public.message_attachments a where a.message_id=msg.id and a.size_bytes>=p_min_size))
      and (p_max_size is null or exists(select 1 from public.message_attachments a where a.message_id=msg.id and a.size_bytes<=p_max_size))

    union all

    -- Non-message global search results are kept when no advanced filter is set.
    select
      'chat'::text,
      c.id,
      coalesce(nullif(c.title, ''), 'Личный чат'),
      case when c.type = 'group' then 'Групповой чат' else 'Личный чат' end,
      'Открыть переписку',
      c.created_at,
      c.id
    from public.chats c
    join public.chat_members mine on mine.chat_id = c.id and mine.user_id = auth.uid()
    cross join q
    cross join filter_state fs
    where coalesce(c.title, '') ilike q.pattern and not fs.is_active

    union all

    select
      'social_post'::text,
      sp.id,
      coalesce(nullif(p.display_name, ''), p.username, 'Пользователь'),
      '@' || coalesce(p.username, ''),
      left(sp.body, 220),
      sp.created_at,
      sp.id
    from public.social_posts sp
    left join public.profiles p on p.id = sp.author_id
    cross join q
    cross join filter_state fs
    where sp.body ilike q.pattern and not fs.is_active and public.can_view_social_post(sp.id,auth.uid())

    union all

    select
      'channel_message'::text,
      cm.id,
      ch.title,
      coalesce(nullif(p.display_name, ''), p.username, 'Автор канала'),
      left(cm.body, 220),
      cm.created_at,
      ch.id
    from public.pulse_channel_messages cm
    join public.pulse_channels ch on ch.id = cm.channel_id
    left join public.profiles p on p.id = cm.author_id
    cross join q
    cross join filter_state fs
    where cm.body ilike q.pattern
      and not fs.is_active
      and (
        ch.visibility = 'public'
        or exists (
          select 1 from public.pulse_channel_members mem
          where mem.channel_id = ch.id and mem.user_id = auth.uid()
        )
      )

    union all

    select
      'channel'::text,
      ch.id,
      ch.title,
      ch.description,
      left(ch.description, 220),
      ch.created_at,
      ch.id
    from public.pulse_channels ch
    cross join q
    cross join filter_state fs
    where ch.title ilike q.pattern
      and not fs.is_active
      and (
        ch.visibility = 'public'
        or exists (
          select 1 from public.pulse_channel_members mem
          where mem.channel_id = ch.id and mem.user_id = auth.uid()
        )
      )

    union all

    select
      'profile'::text,
      p.id,
      coalesce(nullif(p.display_name, ''), p.username, 'Пользователь'),
      '@' || coalesce(p.username, ''),
      'Профиль Pulse',
      p.created_at,
      p.id
    from public.profiles p
    cross join q
    cross join filter_state fs
    where p.id <> auth.uid()
      and (p.display_name ilike q.pattern or p.username ilike q.pattern)
      and not fs.is_active
  )
  select
    r.result_type, r.result_id, r.title, r.subtitle,
    r.preview, r.created_at, r.parent_id
  from results r
  where auth.uid() is not null
  order by
    case
      when lower(coalesce(p_sort_mode, 'relevance')) = 'newest' then 0
      when lower(coalesce(r.preview, '')) = lower(left(trim(coalesce(p_query, '')), 120)) then 0
      when lower(coalesce(r.title, '')) = lower(left(trim(coalesce(p_query, '')), 120)) then 1
      when lower(coalesce(r.preview, '')) like lower(left(trim(coalesce(p_query, '')), 120)) || '%' then 2
      when lower(coalesce(r.title, '')) like lower(left(trim(coalesce(p_query, '')), 120)) || '%' then 3
      when lower(coalesce(r.subtitle, '')) like '%' || lower(left(trim(coalesce(p_query, '')), 120)) || '%' then 4
      else 5
    end asc,
    r.created_at desc,
    r.result_type asc,
    r.result_id asc
  limit greatest(1, least(coalesce(p_limit, 51), 100))
  offset greatest(0, coalesce(p_offset, 0));
$$;

revoke all on function public.search_pulse_advanced(
  text, timestamptz, timestamptz, text, text, bigint, bigint, integer, text, integer, text
) from public;
grant execute on function public.search_pulse_advanced(
  text, timestamptz, timestamptz, text, text, bigint, bigint, integer, text, integer, text
) to authenticated;

-- Grant only RPC access to protected tables and helpers.
revoke all on function public.social_are_friends(uuid,uuid) from public;
revoke all on function public.can_view_social_post(uuid,uuid) from public;
revoke all on function public.can_view_social_media_path(text) from public;
revoke all on function public.create_social_post_v2(uuid,text,text,jsonb,text,uuid,jsonb) from public;
revoke all on function public.list_social_feed_v2(text,text,boolean,integer,timestamptz) from public;
revoke all on function public.list_social_trending_hashtags(integer) from public;
revoke all on function public.record_social_post_impression(uuid) from public;
revoke all on function public.record_social_post_share(uuid,text) from public;
revoke all on function public.report_social_post(uuid,text,text) from public;
revoke all on function public.list_social_feed() from public,authenticated;
revoke all on function public.create_social_post(text) from public,authenticated;
revoke all on function public.create_social_post_with_media(text,text,text) from public,authenticated;
revoke all on function public.list_social_moderation_queue(integer) from public;
revoke all on function public.review_social_report(uuid,text,text) from public;
revoke all on function public.get_my_social_analytics() from public;
revoke all on function public.toggle_social_post_like(uuid) from public;
revoke all on function public.create_social_comment(uuid,text) from public;
revoke all on function public.list_social_comments(uuid) from public;

-- Keep the friend-graph helper private. can_view_social_post() is needed by Storage RLS,
-- but it rejects attempts to pass another user's id.
grant execute on function public.can_view_social_post(uuid,uuid) to authenticated;
grant execute on function public.can_view_social_media_path(text) to authenticated;
grant execute on function public.create_social_post_v2(uuid,text,text,jsonb,text,uuid,jsonb) to authenticated;
grant execute on function public.list_social_feed_v2(text,text,boolean,integer,timestamptz) to authenticated;
grant execute on function public.list_social_trending_hashtags(integer) to authenticated;
grant execute on function public.record_social_post_impression(uuid) to authenticated;
grant execute on function public.record_social_post_share(uuid,text) to authenticated;
grant execute on function public.report_social_post(uuid,text,text) to authenticated;
grant execute on function public.list_social_moderation_queue(integer) to authenticated;
grant execute on function public.review_social_report(uuid,text,text) to authenticated;
grant execute on function public.get_my_social_analytics() to authenticated;
grant execute on function public.toggle_social_post_like(uuid) to authenticated;
grant execute on function public.create_social_comment(uuid,text) to authenticated;
grant execute on function public.list_social_comments(uuid) to authenticated;

commit;
