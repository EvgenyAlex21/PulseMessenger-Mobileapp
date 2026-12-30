-- Pulse Messenger 1.0.0: anonymous group polls.
-- Votes remain stored per user for one-vote-per-member enforcement, but no RPC exposes voter identities.
alter table public.group_polls
    add column if not exists is_anonymous boolean not null default false;

drop function if exists public.list_group_polls(uuid);
drop function if exists public.create_group_poll(uuid,text,jsonb);

create or replace function public.list_group_polls(p_chat_id uuid)
returns table(
    id uuid, question text, created_by uuid, created_at timestamptz,
    is_closed boolean, is_anonymous boolean, options jsonb
)
language plpgsql stable security definer set search_path=public,auth as $$
begin
    if auth.uid() is null or not exists (
        select 1 from public.chat_members
        where chat_id=p_chat_id and user_id=auth.uid()
    ) then
        raise exception 'Вы не состоите в этой группе';
    end if;

    return query
    select p.id, p.question, p.created_by, p.created_at, p.is_closed, p.is_anonymous,
        coalesce((
            select jsonb_agg(jsonb_build_object(
                'id', o.id,
                'text', o.option_text,
                'votes', (select count(*) from public.group_poll_votes v where v.option_id=o.id),
                'voted_by_me', exists(
                    select 1 from public.group_poll_votes v
                    where v.option_id=o.id and v.user_id=auth.uid()
                )
            ) order by o.created_at, o.id)
            from public.group_poll_options o where o.poll_id=p.id
        ), '[]'::jsonb)
    from public.group_polls p
    where p.chat_id=p_chat_id
    order by p.created_at desc;
end; $$;

create or replace function public.create_group_poll(
    p_chat_id uuid, p_question text, p_options jsonb, p_is_anonymous boolean default false
)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare new_poll uuid; cnt integer;
begin
    if auth.uid() is null or not exists (
        select 1 from public.chat_members where chat_id=p_chat_id and user_id=auth.uid()
    ) then raise exception 'Вы не состоите в группе'; end if;
    if not exists(select 1 from public.chats where id=p_chat_id and type='group') then
        raise exception 'Это не групповая беседа';
    end if;
    if length(trim(coalesce(p_question,''))) not between 3 and 240 then
        raise exception 'Некорректный вопрос';
    end if;
    if jsonb_typeof(p_options)<>'array' then raise exception 'Нужны варианты ответа'; end if;
    select count(distinct lower(trim(value))) into cnt
    from jsonb_array_elements_text(p_options) as value;
    if cnt not between 2 and 10 then raise exception 'Нужно от 2 до 10 разных вариантов'; end if;

    insert into public.group_polls(chat_id,created_by,question,is_anonymous)
    values(p_chat_id,auth.uid(),trim(p_question),coalesce(p_is_anonymous,false))
    returning id into new_poll;
    insert into public.group_poll_options(poll_id,option_text)
    select new_poll,trim(value) from jsonb_array_elements_text(p_options) as value;
    return new_poll;
end; $$;

revoke all on function public.list_group_polls(uuid) from public;
revoke all on function public.create_group_poll(uuid,text,jsonb,boolean) from public;
grant execute on function public.list_group_polls(uuid) to authenticated;
grant execute on function public.create_group_poll(uuid,text,jsonb,boolean) to authenticated;
