-- Pulse Messenger 2.4.0: image attachments in social feed.
alter table public.social_posts
    add column if not exists media_path text,
    add column if not exists media_type text;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('pulse-social-media', 'pulse-social-media', true, 15728640,
        array['image/jpeg','image/png','image/webp','image/gif'])
on conflict (id) do update
set public = excluded.public,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists "Users upload their own social images" on storage.objects;
create policy "Users upload their own social images"
on storage.objects for insert to authenticated
with check (
    bucket_id = 'pulse-social-media'
    and (storage.foldername(name))[1] = auth.uid()::text
);

drop policy if exists "Users delete their own social images" on storage.objects;
create policy "Users delete their own social images"
on storage.objects for delete to authenticated
using (
    bucket_id = 'pulse-social-media'
    and (storage.foldername(name))[1] = auth.uid()::text
);

create or replace function public.create_social_post_with_media(
    p_body text,
    p_media_path text,
    p_media_type text
)
returns uuid
language plpgsql
security definer
set search_path = public, auth
as $$
declare v_id uuid;
begin
    if auth.uid() is null then raise exception 'Authentication required'; end if;
    if p_body is null then p_body := ''; end if;
    if char_length(p_body) > 2000 then raise exception 'Post text is too long'; end if;
    if p_media_path is null
       or split_part(p_media_path, '/', 1) <> auth.uid()::text
       or p_media_path !~ '^[0-9a-fA-F-]+/[A-Za-z0-9._-]+$' then
        raise exception 'Invalid media path';
    end if;
    if p_media_type is null or p_media_type not in ('image/jpeg','image/png','image/webp','image/gif') then
        raise exception 'Unsupported image type';
    end if;
    if char_length(btrim(p_body)) = 0 and p_media_path is null then
        raise exception 'Post cannot be empty';
    end if;
    insert into public.social_posts(author_id, body, media_path, media_type)
    values (auth.uid(), btrim(p_body), p_media_path, p_media_type)
    returning id into v_id;
    return v_id;
end;
$$;

drop function if exists public.list_social_feed();
create function public.list_social_feed()
returns table (
    post_id uuid,
    author_id uuid,
    author_name text,
    username text,
    body text,
    created_at timestamptz,
    likes_count bigint,
    liked_by_me boolean,
    media_path text,
    media_type text
)
language sql
stable
security definer
set search_path = public, auth
as $$
    select p.id, p.author_id,
           coalesce(pr.display_name, pr.username, 'Пользователь')::text,
           pr.username::text, p.body, p.created_at,
           (select count(*) from public.social_post_likes l where l.post_id = p.id),
           exists (select 1 from public.social_post_likes l where l.post_id = p.id and l.user_id = auth.uid()),
           p.media_path, p.media_type
    from public.social_posts p
    left join public.profiles pr on pr.id = p.author_id
    where auth.uid() is not null
    order by p.created_at desc
    limit 100;
$$;

revoke all on function public.create_social_post_with_media(text,text,text) from public;
grant execute on function public.create_social_post_with_media(text,text,text) to authenticated;
revoke all on function public.list_social_feed() from public;
grant execute on function public.list_social_feed() to authenticated;
