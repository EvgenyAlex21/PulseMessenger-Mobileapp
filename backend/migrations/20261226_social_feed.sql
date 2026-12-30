-- Pulse Messenger 2.2.0: authenticated social text feed.
create table if not exists public.social_posts (
    id uuid primary key default gen_random_uuid(),
    author_id uuid not null references auth.users(id) on delete cascade,
    body text not null check (char_length(btrim(body)) between 1 and 2000),
    created_at timestamptz not null default now()
);

create index if not exists social_posts_created_at_idx on public.social_posts (created_at desc);

create table if not exists public.social_post_likes (
    post_id uuid not null references public.social_posts(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (post_id, user_id)
);

alter table public.social_posts enable row level security;
alter table public.social_post_likes enable row level security;

drop policy if exists "Authenticated users can read social posts" on public.social_posts;
create policy "Authenticated users can read social posts"
    on public.social_posts for select to authenticated using (true);

drop policy if exists "Users can create their own social posts" on public.social_posts;
create policy "Users can create their own social posts"
    on public.social_posts for insert to authenticated with check (author_id = auth.uid());

drop policy if exists "Users can delete their own social posts" on public.social_posts;
create policy "Users can delete their own social posts"
    on public.social_posts for delete to authenticated using (author_id = auth.uid());

drop policy if exists "Authenticated users can read likes" on public.social_post_likes;
create policy "Authenticated users can read likes"
    on public.social_post_likes for select to authenticated using (true);

create or replace function public.create_social_post(p_body text)
returns uuid
language plpgsql
security definer
set search_path = public, auth
as $$
declare v_id uuid;
begin
    if auth.uid() is null then raise exception 'Authentication required'; end if;
    if p_body is null or char_length(btrim(p_body)) not between 1 and 2000 then
        raise exception 'Post must contain 1 to 2000 characters';
    end if;
    insert into public.social_posts(author_id, body)
    values (auth.uid(), btrim(p_body)) returning id into v_id;
    return v_id;
end;
$$;

create or replace function public.toggle_social_post_like(p_post_id uuid)
returns boolean
language plpgsql
security definer
set search_path = public, auth
as $$
declare v_removed integer;
begin
    if auth.uid() is null then raise exception 'Authentication required'; end if;
    if not exists (select 1 from public.social_posts where id = p_post_id) then
        raise exception 'Post not found';
    end if;
    delete from public.social_post_likes where post_id = p_post_id and user_id = auth.uid();
    get diagnostics v_removed = row_count;
    if v_removed = 0 then
        insert into public.social_post_likes(post_id, user_id) values (p_post_id, auth.uid())
        on conflict do nothing;
        return true;
    end if;
    return false;
end;
$$;

create or replace function public.list_social_feed()
returns table (
    post_id uuid,
    author_id uuid,
    author_name text,
    username text,
    body text,
    created_at timestamptz,
    likes_count bigint,
    liked_by_me boolean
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
           exists (select 1 from public.social_post_likes l where l.post_id = p.id and l.user_id = auth.uid())
    from public.social_posts p
    left join public.profiles pr on pr.id = p.author_id
    where auth.uid() is not null
    order by p.created_at desc
    limit 100;
$$;

revoke all on function public.create_social_post(text) from public;
revoke all on function public.toggle_social_post_like(uuid) from public;
revoke all on function public.list_social_feed() from public;
grant execute on function public.create_social_post(text) to authenticated;
grant execute on function public.toggle_social_post_like(uuid) to authenticated;
grant execute on function public.list_social_feed() to authenticated;
