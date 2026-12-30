-- Pulse Messenger 1.0.0: channel post moderation and invite revocation.
-- Apply after 20261226_private_channels.sql.

alter table public.pulse_channel_messages
  add column if not exists is_pinned boolean not null default false,
  add column if not exists updated_at timestamptz;

-- Keep at most one pinned announcement per channel.
create unique index if not exists pulse_channel_one_pinned_message
  on public.pulse_channel_messages(channel_id) where is_pinned = true;

drop function if exists public.list_channel_messages(uuid);
create function public.list_channel_messages(p_channel_id uuid)
returns table(message_id uuid,author_name text,body text,created_at timestamptz,is_pinned boolean)
language plpgsql stable security definer set search_path=public,auth as $$
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid()) then
    raise exception 'Подпишитесь на канал, чтобы читать публикации';
  end if;
  return query
    select m.id,coalesce(p.display_name,'Автор'),m.body,m.created_at,m.is_pinned
    from public.pulse_channel_messages m
    left join public.profiles p on p.id=m.author_id
    where m.channel_id=p_channel_id
    order by m.is_pinned desc,m.created_at desc limit 100;
end; $$;

create or replace function public.set_channel_message_pinned(p_channel_id uuid,p_message_id uuid,p_pinned boolean)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Недостаточно прав для управления публикациями';
  end if;
  if not exists(select 1 from public.pulse_channel_messages where id=p_message_id and channel_id=p_channel_id) then
    raise exception 'Публикация не найдена';
  end if;
  if p_pinned then
    update public.pulse_channel_messages set is_pinned=false where channel_id=p_channel_id and is_pinned=true;
  end if;
  update public.pulse_channel_messages set is_pinned=p_pinned where id=p_message_id and channel_id=p_channel_id;
  return true;
end; $$;

create or replace function public.delete_channel_message(p_channel_id uuid,p_message_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Удалять публикации могут только администраторы';
  end if;
  delete from public.pulse_channel_messages where id=p_message_id and channel_id=p_channel_id;
  if not found then raise exception 'Публикация не найдена'; end if;
  return true;
end; $$;

create or replace function public.revoke_channel_invite(p_channel_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Отозвать приглашение может только администратор';
  end if;
  update public.pulse_channels set invite_code=null where id=p_channel_id;
  return true;
end; $$;

revoke all on function public.list_channel_messages(uuid) from public;
revoke all on function public.set_channel_message_pinned(uuid,uuid,boolean) from public;
revoke all on function public.delete_channel_message(uuid,uuid) from public;
revoke all on function public.revoke_channel_invite(uuid) from public;
grant execute on function public.list_channel_messages(uuid) to authenticated;
grant execute on function public.set_channel_message_pinned(uuid,uuid,boolean) to authenticated;
grant execute on function public.delete_channel_message(uuid,uuid) to authenticated;
grant execute on function public.revoke_channel_invite(uuid) to authenticated;
