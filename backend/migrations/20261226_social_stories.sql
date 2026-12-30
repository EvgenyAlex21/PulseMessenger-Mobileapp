-- Pulse Messenger 2.5.0: 24-hour photo stories.
create table if not exists public.social_stories (
    id uuid primary key default gen_random_uuid(),
    author_id uuid not null references auth.users(id) on delete cascade,
    media_path text not null,
    media_type text not null check (media_type in ('image/jpeg','image/png','image/webp','image/gif')),
    created_at timestamptz not null default now(),
    expires_at timestamptz not null default (now() + interval '24 hours'),
    constraint social_stories_path_owner check (split_part(media_path, '/', 1) = author_id::text)
);
create index if not exists social_stories_active_idx on public.social_stories(expires_at desc, created_at desc);

create table if not exists public.social_story_views (
    story_id uuid not null references public.social_stories(id) on delete cascade,
    viewer_id uuid not null references auth.users(id) on delete cascade,
    viewed_at timestamptz not null default now(),
    primary key (story_id, viewer_id)
);
create index if not exists social_story_views_viewer_idx on public.social_story_views(viewer_id, viewed_at desc);

alter table public.social_stories enable row level security;
alter table public.social_story_views enable row level security;
drop policy if exists social_stories_select_owner on public.social_stories;
create policy social_stories_select_owner on public.social_stories for select to authenticated using (author_id = auth.uid());
drop policy if exists social_story_views_select_participant on public.social_story_views;
create policy social_story_views_select_participant on public.social_story_views for select to authenticated
using (viewer_id = auth.uid() or exists (select 1 from public.social_stories s where s.id = story_id and s.author_id = auth.uid()));

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('pulse-stories', 'pulse-stories', true, 15728640, array['image/jpeg','image/png','image/webp','image/gif'])
on conflict (id) do update set public = excluded.public, file_size_limit = excluded.file_size_limit, allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists "Users upload their own stories" on storage.objects;
create policy "Users upload their own stories" on storage.objects for insert to authenticated
with check (bucket_id = 'pulse-stories' and (storage.foldername(name))[1] = auth.uid()::text);
drop policy if exists "Users delete their own stories" on storage.objects;
create policy "Users delete their own stories" on storage.objects for delete to authenticated
using (bucket_id = 'pulse-stories' and (storage.foldername(name))[1] = auth.uid()::text);

create or replace function public.create_story(p_media_path text, p_media_type text)
returns uuid language plpgsql security definer set search_path = public, auth as $$
declare v_id uuid;
begin
    if auth.uid() is null then raise exception 'Authentication required'; end if;
    if p_media_type not in ('image/jpeg','image/png','image/webp','image/gif') then raise exception 'Unsupported image type'; end if;
    if p_media_path is null or split_part(p_media_path, '/', 1) <> auth.uid()::text
       or p_media_path !~ '^[0-9a-fA-F-]+/[A-Za-z0-9._-]+$' then raise exception 'Invalid story media path'; end if;
    insert into public.social_stories(author_id, media_path, media_type, expires_at)
    values (auth.uid(), p_media_path, p_media_type, now() + interval '24 hours') returning id into v_id;
    return v_id;
end; $$;

create or replace function public.list_active_stories()
returns table(story_id uuid, author_id uuid, author_name text, username text, media_path text,
              media_type text, created_at timestamptz, expires_at timestamptz,
              viewed_by_me boolean, views_count bigint)
language sql stable security definer set search_path = public, auth as $$
    select s.id, s.author_id, coalesce(p.display_name, p.username, 'Пользователь')::text,
           p.username::text, s.media_path, s.media_type, s.created_at, s.expires_at,
           exists(select 1 from public.social_story_views v where v.story_id=s.id and v.viewer_id=auth.uid()),
           (select count(*) from public.social_story_views v where v.story_id=s.id)
    from public.social_stories s
    left join public.profiles p on p.id=s.author_id
    where auth.uid() is not null and s.expires_at > now()
      and (s.author_id=auth.uid() or exists (
          select 1 from public.friend_requests fr where fr.status='accepted'
            and ((fr.sender_id=auth.uid() and fr.receiver_id=s.author_id)
              or (fr.receiver_id=auth.uid() and fr.sender_id=s.author_id))))
    order by s.created_at desc;
$$;

create or replace function public.mark_story_viewed(p_story_id uuid)
returns boolean language plpgsql security definer set search_path = public, auth as $$
declare v_author uuid;
begin
    if auth.uid() is null then raise exception 'Authentication required'; end if;
    select author_id into v_author from public.social_stories where id=p_story_id and expires_at > now();
    if v_author is null then raise exception 'История не найдена или срок её действия истёк'; end if;
    if v_author <> auth.uid() and not exists (
        select 1 from public.friend_requests fr where fr.status='accepted'
          and ((fr.sender_id=auth.uid() and fr.receiver_id=v_author)
            or (fr.receiver_id=auth.uid() and fr.sender_id=v_author))) then
        raise exception 'История доступна только друзьям';
    end if;
    insert into public.social_story_views(story_id,viewer_id) values(p_story_id,auth.uid())
    on conflict(story_id,viewer_id) do update set viewed_at=excluded.viewed_at;
    return true;
end; $$;

revoke all on function public.create_story(text,text) from public;
revoke all on function public.list_active_stories() from public;
revoke all on function public.mark_story_viewed(uuid) from public;
grant execute on function public.create_story(text,text) to authenticated;
grant execute on function public.list_active_stories() to authenticated;
grant execute on function public.mark_story_viewed(uuid) to authenticated;
