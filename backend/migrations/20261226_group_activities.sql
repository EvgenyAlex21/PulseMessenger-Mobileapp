-- Pulse Messenger 1.0.0: group polls and scheduled events.
create table if not exists public.group_polls (
 id uuid primary key default gen_random_uuid(),
 chat_id uuid not null references public.chats(id) on delete cascade,
 created_by uuid not null references auth.users(id),
 question text not null check(length(trim(question)) between 3 and 240),
 is_closed boolean not null default false,
 created_at timestamptz not null default now()
);
create table if not exists public.group_poll_options (
 id uuid primary key default gen_random_uuid(),
 poll_id uuid not null references public.group_polls(id) on delete cascade,
 option_text text not null check(length(trim(option_text)) between 1 and 100),
 created_at timestamptz not null default now()
);
create table if not exists public.group_poll_votes (
 poll_id uuid not null references public.group_polls(id) on delete cascade,
 option_id uuid not null references public.group_poll_options(id) on delete cascade,
 user_id uuid not null references auth.users(id) on delete cascade,
 created_at timestamptz not null default now(),
 primary key(poll_id,user_id)
);
create table if not exists public.group_events (
 id uuid primary key default gen_random_uuid(),
 chat_id uuid not null references public.chats(id) on delete cascade,
 created_by uuid not null references auth.users(id),
 title text not null check(length(trim(title)) between 2 and 160),
 description text not null default '',
 starts_at timestamptz not null,
 created_at timestamptz not null default now()
);
create index if not exists group_polls_chat_created_idx on public.group_polls(chat_id,created_at desc);
create index if not exists group_events_chat_starts_idx on public.group_events(chat_id,starts_at);
alter table public.group_polls enable row level security;
alter table public.group_poll_options enable row level security;
alter table public.group_poll_votes enable row level security;
alter table public.group_events enable row level security;
revoke all on public.group_polls,public.group_poll_options,public.group_poll_votes,public.group_events from anon,authenticated;

create or replace function public.list_group_polls(p_chat_id uuid)
returns table(id uuid,question text,created_by uuid,created_at timestamptz,is_closed boolean,options jsonb)
language plpgsql stable security definer set search_path=public,auth as $$
begin
 if auth.uid() is null or not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid()) then raise exception 'Вы не состоите в этой группе'; end if;
 return query select p.id,p.question,p.created_by,p.created_at,p.is_closed,
 coalesce((select jsonb_agg(jsonb_build_object('id',o.id,'text',o.option_text,
 'votes',(select count(*) from public.group_poll_votes v where v.option_id=o.id),
 'voted_by_me',exists(select 1 from public.group_poll_votes v where v.option_id=o.id and v.user_id=auth.uid()))
 order by o.created_at,o.id) from public.group_poll_options o where o.poll_id=p.id),'[]'::jsonb)
 from public.group_polls p where p.chat_id=p_chat_id order by p.created_at desc;
end; $$;

create or replace function public.create_group_poll(p_chat_id uuid,p_question text,p_options jsonb)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare new_poll uuid; cnt integer;
begin
 if auth.uid() is null or not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid()) then raise exception 'Вы не состоите в группе'; end if;
 if not exists(select 1 from public.chats where id=p_chat_id and type='group') then raise exception 'Это не групповая беседа'; end if;
 if length(trim(coalesce(p_question,''))) not between 3 and 240 then raise exception 'Некорректный вопрос'; end if;
 if jsonb_typeof(p_options)<>'array' then raise exception 'Нужны варианты ответа'; end if;
 select count(distinct lower(trim(value))) into cnt from jsonb_array_elements_text(p_options) as value;
 if cnt not between 2 and 10 then raise exception 'Нужно от 2 до 10 разных вариантов'; end if;
 insert into public.group_polls(chat_id,created_by,question) values(p_chat_id,auth.uid(),trim(p_question)) returning id into new_poll;
 insert into public.group_poll_options(poll_id,option_text) select new_poll,trim(value) from jsonb_array_elements_text(p_options) as value;
 return new_poll;
end; $$;

create or replace function public.vote_group_poll(p_poll_id uuid,p_option_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare group_id uuid; closed boolean;
begin
 select chat_id,is_closed into group_id,closed from public.group_polls where id=p_poll_id;
 if group_id is null then raise exception 'Опрос не найден'; end if;
 if auth.uid() is null or not exists(select 1 from public.chat_members where chat_id=group_id and user_id=auth.uid()) then raise exception 'Нет доступа'; end if;
 if closed then raise exception 'Опрос завершён'; end if;
 if not exists(select 1 from public.group_poll_options where id=p_option_id and poll_id=p_poll_id) then raise exception 'Вариант не найден'; end if;
 insert into public.group_poll_votes(poll_id,option_id,user_id) values(p_poll_id,p_option_id,auth.uid())
 on conflict(poll_id,user_id) do update set option_id=excluded.option_id,created_at=now();
 return true;
end; $$;

create or replace function public.close_group_poll(p_poll_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare creator uuid; group_id uuid; member_role text;
begin
 select created_by,chat_id into creator,group_id from public.group_polls where id=p_poll_id;
 if group_id is null then raise exception 'Опрос не найден'; end if;
 select role into member_role from public.chat_members where chat_id=group_id and user_id=auth.uid();
 if auth.uid()<>creator and coalesce(member_role,'') not in ('owner','admin') then raise exception 'Недостаточно прав'; end if;
 update public.group_polls set is_closed=true where id=p_poll_id;
 return true;
end; $$;

create or replace function public.list_group_events(p_chat_id uuid)
returns table(id uuid,title text,description text,starts_at timestamptz,created_by uuid,created_at timestamptz)
language plpgsql stable security definer set search_path=public,auth as $$
begin
 if auth.uid() is null or not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid()) then raise exception 'Вы не состоите в группе'; end if;
 return query select e.id,e.title,e.description,e.starts_at,e.created_by,e.created_at from public.group_events e
 where e.chat_id=p_chat_id order by e.starts_at;
end; $$;

create or replace function public.create_group_event(p_chat_id uuid,p_title text,p_description text,p_starts_at timestamptz)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare new_event uuid;
begin
 if auth.uid() is null or not exists(select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid()) then raise exception 'Вы не состоите в группе'; end if;
 if not exists(select 1 from public.chats where id=p_chat_id and type='group') then raise exception 'Это не групповая беседа'; end if;
 if length(trim(coalesce(p_title,''))) not between 2 and 160 then raise exception 'Некорректное название'; end if;
 if p_starts_at<=now() then raise exception 'Событие должно быть в будущем'; end if;
 insert into public.group_events(chat_id,created_by,title,description,starts_at)
 values(p_chat_id,auth.uid(),trim(p_title),left(coalesce(p_description,''),1000),p_starts_at) returning id into new_event;
 return new_event;
end; $$;

revoke all on function public.list_group_polls(uuid) from public;
revoke all on function public.create_group_poll(uuid,text,jsonb) from public;
revoke all on function public.vote_group_poll(uuid,uuid) from public;
revoke all on function public.close_group_poll(uuid) from public;
revoke all on function public.list_group_events(uuid) from public;
revoke all on function public.create_group_event(uuid,text,text,timestamptz) from public;
grant execute on function public.list_group_polls(uuid) to authenticated;
grant execute on function public.create_group_poll(uuid,text,jsonb) to authenticated;
grant execute on function public.vote_group_poll(uuid,uuid) to authenticated;
grant execute on function public.close_group_poll(uuid) to authenticated;
grant execute on function public.list_group_events(uuid) to authenticated;
grant execute on function public.create_group_event(uuid,text,text,timestamptz) to authenticated;
