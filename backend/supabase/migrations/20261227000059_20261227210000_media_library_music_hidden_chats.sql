-- Pulse Messenger 4.53.0 — music library and per-user hidden chat metadata.
-- This migration does not enable public music distribution by default.

-- Hidden chats remain user-private metadata; they are still members' ordinary chats.
alter table public.chat_user_settings
  add column if not exists is_hidden boolean not null default false,
  add column if not exists hide_notification_content boolean not null default false;
create index if not exists chat_user_settings_hidden_idx
  on public.chat_user_settings(user_id, is_hidden) where is_hidden = true;
comment on column public.chat_user_settings.is_hidden is
  'Per-user hidden inbox state. Does not remove membership or hide the chat from other members.';
comment on column public.chat_user_settings.hide_notification_content is
  'Per-user push privacy preference. Client notification service must fail closed and mask content when lookup fails.';

create table if not exists public.music_tracks (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  title text not null check (char_length(trim(title)) between 1 and 120),
  artist text not null check (char_length(trim(artist)) between 1 and 120),
  album text check (album is null or char_length(album) <= 120),
  mime_type text not null check (mime_type in ('audio/mpeg','audio/mp4','audio/aac','audio/flac','audio/ogg','audio/opus','audio/wav','audio/x-wav','audio/webm')),
  duration_ms bigint not null default 0 check (duration_ms between 0 and 86400000),
  storage_path text not null unique,
  is_public boolean not null default false,
  is_deleted boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint music_track_path_owner check (storage_path like owner_id::text || '/%')
);
create index if not exists music_tracks_owner_created_idx on public.music_tracks(owner_id, created_at desc) where not is_deleted;
create index if not exists music_tracks_search_idx on public.music_tracks using gin (to_tsvector('simple', coalesce(title,'') || ' ' || coalesce(artist,''))) where not is_deleted and is_public;
alter table public.music_tracks enable row level security;
drop policy if exists music_tracks_visible_select on public.music_tracks;
create policy music_tracks_visible_select on public.music_tracks for select to authenticated
  using (not is_deleted and (owner_id=auth.uid() or is_public));
drop policy if exists music_tracks_owner_insert on public.music_tracks;
create policy music_tracks_owner_insert on public.music_tracks for insert to authenticated
  with check (owner_id=auth.uid() and storage_path like auth.uid()::text || '/%');
drop policy if exists music_tracks_owner_update on public.music_tracks;
create policy music_tracks_owner_update on public.music_tracks for update to authenticated
  using (owner_id=auth.uid()) with check (owner_id=auth.uid() and storage_path like auth.uid()::text || '/%');
drop policy if exists music_tracks_owner_delete on public.music_tracks;
create policy music_tracks_owner_delete on public.music_tracks for delete to authenticated using (owner_id=auth.uid());
revoke all on public.music_tracks from anon;
grant select, insert, update, delete on public.music_tracks to authenticated;

create table if not exists public.music_favorites (
  user_id uuid not null references auth.users(id) on delete cascade,
  track_id uuid not null references public.music_tracks(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key(user_id, track_id)
);
alter table public.music_favorites enable row level security;
drop policy if exists music_favorites_select_self on public.music_favorites;
create policy music_favorites_select_self on public.music_favorites for select to authenticated using(user_id=auth.uid());
drop policy if exists music_favorites_insert_self on public.music_favorites;
create policy music_favorites_insert_self on public.music_favorites for insert to authenticated with check (
  user_id=auth.uid() and exists(select 1 from public.music_tracks t where t.id=track_id and not t.is_deleted and (t.owner_id=auth.uid() or t.is_public))
);
drop policy if exists music_favorites_delete_self on public.music_favorites;
create policy music_favorites_delete_self on public.music_favorites for delete to authenticated using(user_id=auth.uid());
revoke all on public.music_favorites from anon;
grant select,insert,delete on public.music_favorites to authenticated;

create table if not exists public.music_playlists (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  title text not null check(char_length(trim(title)) between 1 and 80),
  is_public boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
alter table public.music_playlists enable row level security;
drop policy if exists music_playlists_select_owner_or_public on public.music_playlists;
create policy music_playlists_select_owner_or_public on public.music_playlists for select to authenticated using(owner_id=auth.uid() or is_public);
drop policy if exists music_playlists_insert_owner on public.music_playlists;
create policy music_playlists_insert_owner on public.music_playlists for insert to authenticated with check(owner_id=auth.uid());
drop policy if exists music_playlists_update_owner on public.music_playlists;
create policy music_playlists_update_owner on public.music_playlists for update to authenticated using(owner_id=auth.uid()) with check(owner_id=auth.uid());
drop policy if exists music_playlists_delete_owner on public.music_playlists;
create policy music_playlists_delete_owner on public.music_playlists for delete to authenticated using(owner_id=auth.uid());
revoke all on public.music_playlists from anon;
grant select,insert,update,delete on public.music_playlists to authenticated;

create table if not exists public.music_playlist_tracks (
  playlist_id uuid not null references public.music_playlists(id) on delete cascade,
  track_id uuid not null references public.music_tracks(id) on delete cascade,
  position integer not null default 0 check(position between 0 and 10000),
  added_at timestamptz not null default now(),
  primary key(playlist_id,track_id)
);
alter table public.music_playlist_tracks enable row level security;
drop policy if exists music_playlist_tracks_select_owner on public.music_playlist_tracks;
create policy music_playlist_tracks_select_owner on public.music_playlist_tracks for select to authenticated using (
  exists(select 1 from public.music_playlists p where p.id=playlist_id and (p.owner_id=auth.uid() or p.is_public))
);
drop policy if exists music_playlist_tracks_insert_owner on public.music_playlist_tracks;
create policy music_playlist_tracks_insert_owner on public.music_playlist_tracks for insert to authenticated with check (
  exists(select 1 from public.music_playlists p where p.id=playlist_id and p.owner_id=auth.uid())
  and exists(select 1 from public.music_tracks t where t.id=track_id and not t.is_deleted and (t.owner_id=auth.uid() or t.is_public))
);
drop policy if exists music_playlist_tracks_delete_owner on public.music_playlist_tracks;
create policy music_playlist_tracks_delete_owner on public.music_playlist_tracks for delete to authenticated using (
  exists(select 1 from public.music_playlists p where p.id=playlist_id and p.owner_id=auth.uid())
);
revoke all on public.music_playlist_tracks from anon;
grant select,insert,delete on public.music_playlist_tracks to authenticated;

insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values('pulse-music','pulse-music',false,104857600,array['audio/mpeg','audio/mp4','audio/aac','audio/flac','audio/ogg','audio/opus','audio/wav','audio/x-wav','audio/webm'])
on conflict(id) do update set public=false,file_size_limit=104857600,allowed_mime_types=excluded.allowed_mime_types;
drop policy if exists pulse_music_owner_insert on storage.objects;
create policy pulse_music_owner_insert on storage.objects for insert to authenticated with check (
  bucket_id='pulse-music' and (storage.foldername(name))[1]=auth.uid()::text
);
drop policy if exists pulse_music_owner_update on storage.objects;
create policy pulse_music_owner_update on storage.objects for update to authenticated using (
  bucket_id='pulse-music' and owner_id=auth.uid()::text
) with check (bucket_id='pulse-music' and owner_id=auth.uid()::text);
drop policy if exists pulse_music_read_visible on storage.objects;
create policy pulse_music_read_visible on storage.objects for select to authenticated using (
  bucket_id='pulse-music' and exists(select 1 from public.music_tracks t where t.storage_path=name and not t.is_deleted and (t.owner_id=auth.uid() or t.is_public))
);
drop policy if exists pulse_music_owner_delete on storage.objects;
create policy pulse_music_owner_delete on storage.objects for delete to authenticated using (
  bucket_id='pulse-music' and owner_id=auth.uid()::text and (storage.foldername(name))[1]=auth.uid()::text
);

-- Sticker management: pack rename + sticker removal, with ownership re-checks.
create or replace function public.rename_sticker_pack(p_pack_id uuid,p_title text,p_description text default '')
returns boolean language plpgsql security definer set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or char_length(trim(coalesce(p_title,''))) not between 1 and 80 or char_length(coalesce(p_description,''))>300 then
    raise exception 'Некорректное название или описание пака';
  end if;
  update public.sticker_packs set title=trim(p_title),description=trim(coalesce(p_description,'')),updated_at=now()
    where id=p_pack_id and creator_id=auth.uid();
  if not found then raise exception 'Пак не найден или недоступен'; end if;
  return true;
end; $$;
revoke all on function public.rename_sticker_pack(uuid,text,text) from public;
grant execute on function public.rename_sticker_pack(uuid,text,text) to authenticated;

create or replace function public.delete_sticker(p_sticker_id uuid)
returns text language plpgsql security definer set search_path=public,auth set row_security=off as $$
declare v_path text; v_pack uuid;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  select s.storage_path,s.pack_id into v_path,v_pack from public.stickers s
    join public.sticker_packs p on p.id=s.pack_id where s.id=p_sticker_id and p.creator_id=auth.uid() for update of s;
  if v_path is null then raise exception 'Стикер не найден или вы не владелец пака'; end if;
  delete from public.stickers where id=p_sticker_id;
  update public.sticker_packs set updated_at=now() where id=v_pack;
  return v_path;
end; $$;
revoke all on function public.delete_sticker(uuid) from public;
grant execute on function public.delete_sticker(uuid) to authenticated;

-- Sticker reactions use a namespaced sticker:<uuid> token; the trigger verifies
-- the sticker is public and sendable before any reaction can be inserted.
create or replace function public.validate_sticker_reaction()
returns trigger language plpgsql security definer set search_path=public set row_security=off as $$
declare v_id uuid;
begin
  if left(new.reaction,8)='sticker:' then
    if substring(new.reaction from 9) !~ '^[0-9a-fA-F-]{36}$' then raise exception 'Некорректная стикерная реакция'; end if;
    v_id := substring(new.reaction from 9)::uuid;
    if not public.get_sendable_sticker(v_id) then raise exception 'Стикер недоступен для реакции'; end if;
  elsif char_length(new.reaction) not between 1 and 16 then
    raise exception 'Некорректная реакция';
  end if;
  return new;
end; $$;
drop trigger if exists message_reactions_validate_sticker on public.message_reactions;
create trigger message_reactions_validate_sticker before insert or update of reaction on public.message_reactions
for each row execute function public.validate_sticker_reaction();

comment on table public.music_tracks is 'Pulse private user-owned audio library. Public visibility is opt-in and distribution rights remain uploader responsibility.';
