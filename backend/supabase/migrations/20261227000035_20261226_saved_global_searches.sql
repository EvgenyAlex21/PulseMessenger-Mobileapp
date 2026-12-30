-- Pulse Messenger 4.21.0: account-scoped saved global-search presets.
-- Apply in Supabase SQL Editor as a project owner.

create table if not exists public.user_saved_searches (
    user_id uuid not null default auth.uid() references auth.users(id) on delete cascade,
    search_key text not null check (length(search_key) = 64),
    query text not null check (length(trim(query)) between 2 and 200),
    filters jsonb not null default '{}'::jsonb,
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    primary key (user_id, search_key)
);

create index if not exists user_saved_searches_updated_idx
    on public.user_saved_searches (user_id, updated_at desc);

alter table public.user_saved_searches enable row level security;

 drop policy if exists "Users can read own saved searches" on public.user_saved_searches;
create policy "Users can read own saved searches"
    on public.user_saved_searches for select
    to authenticated using (auth.uid() = user_id);

 drop policy if exists "Users can insert own saved searches" on public.user_saved_searches;
create policy "Users can insert own saved searches"
    on public.user_saved_searches for insert
    to authenticated with check (auth.uid() = user_id);

 drop policy if exists "Users can update own saved searches" on public.user_saved_searches;
create policy "Users can update own saved searches"
    on public.user_saved_searches for update
    to authenticated using (auth.uid() = user_id) with check (auth.uid() = user_id);

 drop policy if exists "Users can delete own saved searches" on public.user_saved_searches;
create policy "Users can delete own saved searches"
    on public.user_saved_searches for delete
    to authenticated using (auth.uid() = user_id);

grant select, insert, update, delete on public.user_saved_searches to authenticated;

create or replace function public.set_user_saved_search_updated_at()
returns trigger language plpgsql as $$
begin
    new.updated_at = now();
    return new;
end;
$$;

drop trigger if exists user_saved_searches_updated_at on public.user_saved_searches;
create trigger user_saved_searches_updated_at
    before update on public.user_saved_searches
    for each row execute function public.set_user_saved_search_updated_at();
