-- Pulse Messenger 1.0.0: comments for social feed posts.
create table if not exists public.social_post_comments (
    id uuid primary key default gen_random_uuid(),
    post_id uuid not null references public.social_posts(id) on delete cascade,
    author_id uuid not null references auth.users(id) on delete cascade,
    body text not null check (char_length(btrim(body)) between 1 and 1000),
    created_at timestamptz not null default now()
);

create index if not exists social_post_comments_post_created_idx
    on public.social_post_comments (post_id, created_at asc);

alter table public.social_post_comments enable row level security;

drop policy if exists "Authenticated users can read social comments" on public.social_post_comments;
create policy "Authenticated users can read social comments"
    on public.social_post_comments for select to authenticated using (true);

drop policy if exists "Users can create their own social comments" on public.social_post_comments;
create policy "Users can create their own social comments"
    on public.social_post_comments for insert to authenticated with check (author_id = auth.uid());

create or replace function public.create_social_comment(p_post_id uuid, p_body text)
returns uuid
language plpgsql
security definer
set search_path = public, auth
as $$
declare v_id uuid;
begin
    if auth.uid() is null then raise exception 'Authentication required'; end if;
    if not exists (select 1 from public.social_posts where id = p_post_id) then
        raise exception 'Post not found';
    end if;
    if p_body is null or char_length(btrim(p_body)) not between 1 and 1000 then
        raise exception 'Comment must contain 1 to 1000 characters';
    end if;
    insert into public.social_post_comments(post_id, author_id, body)
    values (p_post_id, auth.uid(), btrim(p_body)) returning id into v_id;
    return v_id;
end;
$$;

create or replace function public.list_social_comments(p_post_id uuid)
returns table (
    comment_id uuid,
    author_name text,
    username text,
    body text,
    created_at timestamptz
)
language sql
stable
security definer
set search_path = public, auth
as $$
    select c.id,
           coalesce(pr.display_name, pr.username, 'Пользователь')::text,
           pr.username::text,
           c.body,
           c.created_at
    from public.social_post_comments c
    left join public.profiles pr on pr.id = c.author_id
    where auth.uid() is not null and c.post_id = p_post_id
    order by c.created_at asc
    limit 200;
$$;

revoke all on function public.create_social_comment(uuid, text) from public;
revoke all on function public.list_social_comments(uuid) from public;
grant execute on function public.create_social_comment(uuid, text) to authenticated;
grant execute on function public.list_social_comments(uuid) to authenticated;
