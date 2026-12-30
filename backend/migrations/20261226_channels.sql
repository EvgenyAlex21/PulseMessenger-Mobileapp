-- Pulse Messenger 1.0.0: public channels and moderated channel posts.
create table if not exists public.pulse_channels (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null references auth.users(id) on delete cascade,
  title text not null check (char_length(title) between 3 and 60),
  description text not null default '' check (char_length(description) <= 280),
  visibility text not null default 'public' check (visibility in ('public')),
  created_at timestamptz not null default now()
);
create index if not exists pulse_channels_created_idx on public.pulse_channels(created_at desc);

create table if not exists public.pulse_channel_members (
  channel_id uuid not null references public.pulse_channels(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null default 'member' check (role in ('owner','admin','member')),
  joined_at timestamptz not null default now(),
  primary key(channel_id,user_id)
);
create index if not exists pulse_channel_members_user_idx on public.pulse_channel_members(user_id,joined_at desc);

create table if not exists public.pulse_channel_messages (
  id uuid primary key default gen_random_uuid(),
  channel_id uuid not null references public.pulse_channels(id) on delete cascade,
  author_id uuid not null references auth.users(id) on delete cascade,
  body text not null check (char_length(body) between 1 and 2000),
  created_at timestamptz not null default now()
);
create index if not exists pulse_channel_messages_channel_idx on public.pulse_channel_messages(channel_id,created_at desc);

alter table public.pulse_channels enable row level security;
alter table public.pulse_channel_members enable row level security;
alter table public.pulse_channel_messages enable row level security;

drop policy if exists pulse_channels_public_read on public.pulse_channels;
create policy pulse_channels_public_read on public.pulse_channels for select to authenticated using (visibility='public');
drop policy if exists pulse_channel_members_self_read on public.pulse_channel_members;
create policy pulse_channel_members_self_read on public.pulse_channel_members for select to authenticated using (user_id=auth.uid());
drop policy if exists pulse_channel_messages_member_read on public.pulse_channel_messages;
create policy pulse_channel_messages_member_read on public.pulse_channel_messages for select to authenticated
using (exists(select 1 from public.pulse_channel_members m where m.channel_id=pulse_channel_messages.channel_id and m.user_id=auth.uid()));

create or replace function public.create_public_channel(p_title text,p_description text default '')
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare new_id uuid; clean_title text := trim(coalesce(p_title,'')); clean_description text := trim(coalesce(p_description,''));
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if char_length(clean_title) not between 3 and 60 then raise exception 'Название должно содержать от 3 до 60 символов'; end if;
  if char_length(clean_description)>280 then raise exception 'Описание слишком длинное'; end if;
  insert into public.pulse_channels(owner_id,title,description) values(auth.uid(),clean_title,clean_description) returning id into new_id;
  insert into public.pulse_channel_members(channel_id,user_id,role) values(new_id,auth.uid(),'owner');
  return new_id;
end; $$;

create or replace function public.list_public_channels()
returns table(channel_id uuid,title text,description text,owner_name text,is_member boolean,members_count bigint,can_post boolean)
language sql stable security definer set search_path=public,auth as $$
  select c.id,c.title,c.description,coalesce(p.display_name,'Автор'),
    exists(select 1 from public.pulse_channel_members mine where mine.channel_id=c.id and mine.user_id=auth.uid()),
    (select count(*) from public.pulse_channel_members allm where allm.channel_id=c.id),
    exists(select 1 from public.pulse_channel_members mine where mine.channel_id=c.id and mine.user_id=auth.uid() and mine.role in ('owner','admin'))
  from public.pulse_channels c left join public.profiles p on p.id=c.owner_id
  where c.visibility='public' order by c.created_at desc limit 200;
$$;

create or replace function public.join_public_channel(p_channel_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channels where id=p_channel_id and visibility='public') then raise exception 'Канал не найден'; end if;
  insert into public.pulse_channel_members(channel_id,user_id) values(p_channel_id,auth.uid()) on conflict do nothing;
  return true;
end; $$;

create or replace function public.list_channel_messages(p_channel_id uuid)
returns table(message_id uuid,author_name text,body text,created_at timestamptz)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then raise exception 'Подпишитесь на канал, чтобы читать публикации'; end if;
  return query select m.id,coalesce(p.display_name,'Автор'),m.body,m.created_at
    from public.pulse_channel_messages m left join public.profiles p on p.id=m.author_id
    where m.channel_id=p_channel_id order by m.created_at desc limit 100;
end; $$;

create or replace function public.send_channel_message(p_channel_id uuid,p_body text)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare new_id uuid; clean_body text := trim(coalesce(p_body,''));
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if char_length(clean_body) not between 1 and 2000 then raise exception 'Текст должен содержать от 1 до 2000 символов'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin')) then raise exception 'Публиковать могут только администраторы канала'; end if;
  insert into public.pulse_channel_messages(channel_id,author_id,body) values(p_channel_id,auth.uid(),clean_body) returning id into new_id;
  return new_id;
end; $$;

revoke all on function public.create_public_channel(text,text) from public;
revoke all on function public.list_public_channels() from public;
revoke all on function public.join_public_channel(uuid) from public;
revoke all on function public.list_channel_messages(uuid) from public;
revoke all on function public.send_channel_message(uuid,text) from public;
grant execute on function public.create_public_channel(text,text) to authenticated;
grant execute on function public.list_public_channels() to authenticated;
grant execute on function public.join_public_channel(uuid) to authenticated;
grant execute on function public.list_channel_messages(uuid) to authenticated;
grant execute on function public.send_channel_message(uuid,text) to authenticated;
