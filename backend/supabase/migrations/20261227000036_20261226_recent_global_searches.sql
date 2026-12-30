-- Pulse Messenger 4.22.0: synchronize recent global-search history across devices.
-- Apply in Supabase SQL Editor as a project owner.

create table if not exists public.user_recent_searches (
    user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
    search_key text not null check (length(search_key) = 64),
    query text not null check (length(trim(query)) between 2 and 200),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    primary key (user_id, search_key)
);

create index if not exists user_recent_searches_updated_idx
    on public.user_recent_searches (user_id, updated_at desc);

alter table public.user_recent_searches enable row level security;

drop policy if exists "Users can read own recent searches" on public.user_recent_searches;
create policy "Users can read own recent searches"
    on public.user_recent_searches for select
    to authenticated using (auth.uid() = user_id);

drop policy if exists "Users can insert own recent searches" on public.user_recent_searches;
create policy "Users can insert own recent searches"
    on public.user_recent_searches for insert
    to authenticated with check (auth.uid() = user_id);

drop policy if exists "Users can update own recent searches" on public.user_recent_searches;
create policy "Users can update own recent searches"
    on public.user_recent_searches for update
    to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

drop policy if exists "Users can delete own recent searches" on public.user_recent_searches;
create policy "Users can delete own recent searches"
    on public.user_recent_searches for delete
    to authenticated using (auth.uid() = user_id);

grant select, insert, update, delete on public.user_recent_searches to authenticated;

create or replace function public.set_user_recent_search_updated_at()
returns trigger language plpgsql as $$
begin
    new.updated_at = now();
    return new;
end;
$$;

drop trigger if exists user_recent_searches_updated_at on public.user_recent_searches;
create trigger user_recent_searches_updated_at
    before update on public.user_recent_searches
    for each row execute function public.set_user_recent_search_updated_at();

-- Keep the cloud history bounded for each account.
create or replace function public.trim_user_recent_searches()
returns trigger language plpgsql security definer set search_path = public, auth as $$
begin
    delete from public.user_recent_searches
    where user_id = new.user_id
      and search_key in (
          select search_key from public.user_recent_searches
          where user_id = new.user_id
          order by updated_at desc, search_key
          offset 12
      );
    return new;
end;
$$;

drop trigger if exists user_recent_searches_trim on public.user_recent_searches;
create trigger user_recent_searches_trim
    after insert or update on public.user_recent_searches
    for each row execute function public.trim_user_recent_searches();

revoke all on function public.set_user_recent_search_updated_at() from public;
revoke all on function public.trim_user_recent_searches() from public;
