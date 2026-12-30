-- Pulse Messenger 1.0.0: edit group events.
create or replace function public.update_group_event(
    p_event_id uuid,
    p_title text,
    p_description text,
    p_starts_at timestamptz
)
returns boolean
language plpgsql
security definer
set search_path=public,auth
as $$
declare
    creator uuid;
    group_id uuid;
    member_role text;
begin
    if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
    if length(trim(coalesce(p_title,''))) not between 2 and 160 then
        raise exception 'Название должно содержать от 2 до 160 символов';
    end if;
    if length(coalesce(p_description,'')) > 2000 then
        raise exception 'Описание слишком длинное';
    end if;

    select created_by, chat_id into creator, group_id
    from public.group_events where id=p_event_id;
    if group_id is null then raise exception 'Событие не найдено'; end if;

    select role into member_role
    from public.chat_members
    where chat_id=group_id and user_id=auth.uid();

    if auth.uid()<>creator and coalesce(member_role,'') not in ('owner','admin') then
        raise exception 'Недостаточно прав для изменения события';
    end if;

    update public.group_events
    set title=trim(p_title),
        description=coalesce(p_description,''),
        starts_at=p_starts_at
    where id=p_event_id;
    return true;
end;
$$;

revoke all on function public.update_group_event(uuid,text,text,timestamptz) from public;
grant execute on function public.update_group_event(uuid,text,text,timestamptz) to authenticated;
