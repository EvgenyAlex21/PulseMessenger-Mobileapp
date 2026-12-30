-- Pulse Messenger 1.0.0: edit a group poll before the first vote.
-- Poll options are replaced atomically; editing is blocked after voting or closing.
create or replace function public.update_group_poll(
    p_poll_id uuid,
    p_question text,
    p_options jsonb,
    p_is_anonymous boolean default false
)
returns boolean
language plpgsql
security definer
set search_path=public,auth
as $$
declare
    poll_creator uuid;
    group_id uuid;
    poll_closed boolean;
    member_role text;
    option_count integer;
begin
    if auth.uid() is null then raise exception 'Требуется авторизация'; end if;

    if length(trim(coalesce(p_question,''))) < 3 or length(trim(p_question)) > 240 then
        raise exception 'Вопрос должен содержать от 3 до 240 символов';
    end if;
    if jsonb_typeof(p_options) <> 'array' then
        raise exception 'Варианты ответа должны быть списком';
    end if;

    select count(*) into option_count
    from (
        select distinct trim(value)
        from jsonb_array_elements_text(p_options) as x(value)
        where length(trim(value)) between 1 and 120
    ) options_clean;
    if option_count < 2 or option_count > 10 then
        raise exception 'Нужно от 2 до 10 непустых вариантов ответа';
    end if;

    select created_by, chat_id, is_closed
      into poll_creator, group_id, poll_closed
    from public.group_polls
    where id = p_poll_id
    for update;
    if group_id is null then raise exception 'Опрос не найден'; end if;

    select role into member_role
    from public.chat_members
    where chat_id = group_id and user_id = auth.uid();

    if auth.uid() <> poll_creator and coalesce(member_role,'') not in ('owner','admin') then
        raise exception 'Недостаточно прав для изменения опроса';
    end if;
    if poll_closed then raise exception 'Завершённый опрос нельзя изменить'; end if;
    if exists (
        select 1
        from public.group_poll_votes v
        join public.group_poll_options o on o.id = v.option_id
        where o.poll_id = p_poll_id
    ) then
        raise exception 'Нельзя изменить опрос после первого голоса';
    end if;

    update public.group_polls
       set question = trim(p_question),
           is_anonymous = coalesce(p_is_anonymous, false)
     where id = p_poll_id;

    delete from public.group_poll_options where poll_id = p_poll_id;
    insert into public.group_poll_options(poll_id, option_text)
    select p_poll_id, trimmed
    from (
        select distinct trim(value) as trimmed
        from jsonb_array_elements_text(p_options) as x(value)
        where length(trim(value)) between 1 and 120
    ) clean_options
    order by trimmed;

    return true;
end;
$$;

revoke all on function public.update_group_poll(uuid,text,jsonb,boolean) from public;
grant execute on function public.update_group_poll(uuid,text,jsonb,boolean) to authenticated;
