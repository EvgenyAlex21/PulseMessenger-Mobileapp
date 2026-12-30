-- Pulse Messenger 1.0.0: event attendance, cancellation and refreshed activity summaries.
create table if not exists public.group_event_responses (
    event_id uuid not null references public.group_events(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    status text not null check (status in ('going','maybe','declined')),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    primary key (event_id, user_id)
);
create index if not exists group_event_responses_event_status_idx
    on public.group_event_responses(event_id, status);
alter table public.group_event_responses enable row level security;
revoke all on public.group_event_responses from anon, authenticated;

drop function if exists public.list_group_events(uuid);

create or replace function public.list_group_events(p_chat_id uuid)
returns table(
    id uuid, title text, description text, starts_at timestamptz,
    created_by uuid, created_at timestamptz,
    going_count bigint, maybe_count bigint, declined_count bigint, my_status text
)
language plpgsql stable security definer set search_path=public,auth as $$
begin
    if auth.uid() is null or not exists (
        select 1 from public.chat_members
        where chat_id=p_chat_id and user_id=auth.uid()
    ) then raise exception 'Вы не состоите в группе'; end if;

    return query
    select e.id, e.title, e.description, e.starts_at, e.created_by, e.created_at,
        (select count(*) from public.group_event_responses r where r.event_id=e.id and r.status='going'),
        (select count(*) from public.group_event_responses r where r.event_id=e.id and r.status='maybe'),
        (select count(*) from public.group_event_responses r where r.event_id=e.id and r.status='declined'),
        coalesce((select r.status from public.group_event_responses r
                  where r.event_id=e.id and r.user_id=auth.uid()), '')
    from public.group_events e
    where e.chat_id=p_chat_id
    order by e.starts_at;
end; $$;

create or replace function public.respond_group_event(p_event_id uuid, p_status text)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare group_id uuid;
begin
    if p_status not in ('going','maybe','declined') then
        raise exception 'Недопустимый вариант ответа';
    end if;
    select chat_id into group_id from public.group_events where id=p_event_id;
    if group_id is null then raise exception 'Событие не найдено'; end if;
    if auth.uid() is null or not exists (
        select 1 from public.chat_members where chat_id=group_id and user_id=auth.uid()
    ) then raise exception 'Нет доступа к событию'; end if;

    insert into public.group_event_responses(event_id,user_id,status,updated_at)
    values(p_event_id,auth.uid(),p_status,now())
    on conflict(event_id,user_id) do update
      set status=excluded.status, updated_at=now();
    return true;
end; $$;

create or replace function public.delete_group_event(p_event_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare creator uuid; group_id uuid; member_role text;
begin
    select created_by,chat_id into creator,group_id
    from public.group_events where id=p_event_id;
    if group_id is null then raise exception 'Событие не найдено'; end if;
    select role into member_role from public.chat_members
    where chat_id=group_id and user_id=auth.uid();
    if auth.uid() is null or (auth.uid()<>creator and coalesce(member_role,'') not in ('owner','admin')) then
        raise exception 'Недостаточно прав для отмены события';
    end if;
    delete from public.group_events where id=p_event_id;
    return true;
end; $$;

revoke all on function public.list_group_events(uuid) from public;
revoke all on function public.respond_group_event(uuid,text) from public;
revoke all on function public.delete_group_event(uuid) from public;
grant execute on function public.list_group_events(uuid) to authenticated;
grant execute on function public.respond_group_event(uuid,text) to authenticated;
grant execute on function public.delete_group_event(uuid) to authenticated;
