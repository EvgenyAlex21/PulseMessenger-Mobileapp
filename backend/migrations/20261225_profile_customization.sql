-- Pulse Messenger 1.0.0: public profiles and user-owned avatar uploads.
-- Safe to apply after the previous profile/presence migrations.

alter table public.profiles
    add column if not exists avatar_url text,
    add column if not exists bio text;

-- Drop legacy generated names that violate the current public username format.
update public.profiles
   set username = null
 where username is not null
   and username !~ '^[a-z0-9_]{3,24}$';

update public.profiles
   set display_name = coalesce(nullif(left(btrim(display_name), 50), ''), 'Пользователь')
 where display_name is null
    or btrim(display_name) = ''
    or char_length(btrim(display_name)) > 50;

update public.profiles
   set bio = left(bio, 160)
 where bio is not null and char_length(bio) > 160;

with duplicated as (
    select id,
           row_number() over (partition by lower(username) order by created_at, id) as duplicate_rank
      from public.profiles
     where username is not null
)
update public.profiles p
   set username = null
  from duplicated d
 where p.id = d.id
   and d.duplicate_rank > 1;

create or replace function public.handle_new_auth_user()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    base_username text;
    profile_display_name text;
begin
    base_username := lower(regexp_replace(
        coalesce(nullif(split_part(coalesce(new.email, ''), '@', 1), ''), 'user'),
        '[^a-z0-9_]+', '_', 'g'
    ));
    base_username := left(trim(both '_' from base_username), 15);
    if base_username = '' then
        base_username := 'user';
    end if;
    profile_display_name := left(btrim(coalesce(
        nullif(btrim(new.raw_user_meta_data ->> 'display_name'), ''),
        nullif(split_part(coalesce(new.email, ''), '@', 1), ''),
        'Пользователь'
    )), 50);
    if profile_display_name = '' then
        profile_display_name := 'Пользователь';
    end if;

    insert into public.profiles (id, username, display_name)
    values (
        new.id,
        base_username || '_' || left(new.id::text, 8),
        profile_display_name
    )
    on conflict (id) do nothing;
    return new;
end;
$$;

do $$
begin
    alter table public.profiles
        add constraint profiles_username_format
        check (username is null or username ~ '^[a-z0-9_]{3,24}$') not valid;
exception when duplicate_object then null;
end;
$$;

do $$
begin
    alter table public.profiles
        add constraint profiles_display_name_length
        check (char_length(btrim(display_name)) between 1 and 50) not valid;
exception when duplicate_object then null;
end;
$$;

do $$
begin
    alter table public.profiles
        add constraint profiles_bio_length
        check (bio is null or char_length(bio) <= 160) not valid;
exception when duplicate_object then null;
end;
$$;

create unique index if not exists idx_profiles_username_lower
    on public.profiles (lower(username)) where username is not null;

-- Avatars are intentionally public so they can be rendered in chat/profile UI.
-- Only a user can upload or remove objects under their own UUID folder.
insert into storage.buckets(id, name, public, file_size_limit, allowed_mime_types)
values ('pulse-avatars', 'pulse-avatars', true, 5242880,
        array['image/jpeg', 'image/png', 'image/webp', 'image/gif', 'image/heic', 'image/heif', 'image/bmp'])
on conflict (id) do update set
    public = true,
    file_size_limit = 5242880,
    allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists pulse_avatars_read_public on storage.objects;
create policy pulse_avatars_read_public on storage.objects
    for select to public using (bucket_id = 'pulse-avatars');

drop policy if exists pulse_avatars_insert_self on storage.objects;
create policy pulse_avatars_insert_self on storage.objects
    for insert to authenticated with check (
        bucket_id = 'pulse-avatars'
        and (storage.foldername(name))[1] = auth.uid()::text
    );

drop policy if exists pulse_avatars_delete_self on storage.objects;
create policy pulse_avatars_delete_self on storage.objects
    for delete to authenticated using (
        bucket_id = 'pulse-avatars'
        and (storage.foldername(name))[1] = auth.uid()::text
    );

grant select, insert, update on public.profiles to authenticated;
