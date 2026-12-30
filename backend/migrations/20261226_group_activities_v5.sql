-- Pulse Messenger 4.4.0: allow poll creators and group moderators to delete polls.
-- Votes and options are explicitly removed before the poll for predictable FK behavior.
create or replace function public.delete_group_poll(p_poll_id uuid)
returns boolean
language plpgsql
security definer
set search_path=public,auth
as $$
declare
    poll_creator uuid;
    group_id uuid;
    member_role text;
begin
    if auth.uid() is null then raise exception 'Требуется авторизация'; end if;

    select created_by, chat_id into poll_creator, group_id
    from public.group_polls where id=p_poll_id;
    if group_id is null then raise exception 'Опрос не найден'; end if;

    select role into member_role
    from public.chat_members
    where chat_id=group_id and user_id=auth.uid();

    if auth.uid()<>poll_creator and coalesce(member_role,'') not in ('owner','admin') then
        raise exception 'Недостаточно прав для удаления опроса';
    end if;

    delete from public.group_poll_votes v
    using public.group_poll_options o
    where v.option_id=o.id and o.poll_id=p_poll_id;
    delete from public.group_poll_options where poll_id=p_poll_id;
    delete from public.group_polls where id=p_poll_id;
    return true;
end;
$$;

revoke all on function public.delete_group_poll(uuid) from public;
grant execute on function public.delete_group_poll(uuid) to authenticated;
