-- Pulse Messenger 1.0.0: owner controls for channel metadata, ownership and deletion.
-- Apply after 20261226_channel_membership_management.sql.

create or replace function public.update_channel_details(
  p_channel_id uuid, p_title text, p_description text, p_visibility text
) returns boolean
language plpgsql security definer set search_path=public,auth as $$
declare clean_title text := trim(coalesce(p_title,'')); clean_description text := trim(coalesce(p_description,''));
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if char_length(clean_title) not between 3 and 60 then raise exception 'Название должно содержать от 3 до 60 символов'; end if;
  if char_length(clean_description)>280 then raise exception 'Описание не должно превышать 280 символов'; end if;
  if p_visibility not in ('public','private') then raise exception 'Недопустимый тип доступа'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role='owner') then
    raise exception 'Изменять настройки канала может только владелец';
  end if;
  update public.pulse_channels
    set title=clean_title, description=clean_description, visibility=p_visibility,
        invite_code=case when p_visibility='public' then null else invite_code end
    where id=p_channel_id and owner_id=auth.uid();
  if not found then raise exception 'Канал не найден'; end if;
  return true;
end; $$;

create or replace function public.transfer_channel_ownership(p_channel_id uuid,p_new_owner_username text)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare target_user_id uuid; clean_username text := lower(trim(leading '@' from trim(coalesce(p_new_owner_username,''))));
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if clean_username='' then raise exception 'Укажите username нового владельца'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role='owner') then
    raise exception 'Передать владение может только текущий владелец';
  end if;
  select id into target_user_id from public.profiles where lower(username)=clean_username limit 1;
  if target_user_id is null then raise exception 'Пользователь с таким username не найден'; end if;
  if target_user_id=auth.uid() then raise exception 'Вы уже являетесь владельцем'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=target_user_id) then
    raise exception 'Новый владелец должен сначала вступить в канал';
  end if;
  update public.pulse_channel_members set role='member'
    where channel_id=p_channel_id and user_id=auth.uid() and role='owner';
  update public.pulse_channel_members set role='owner'
    where channel_id=p_channel_id and user_id=target_user_id;
  update public.pulse_channels set owner_id=target_user_id where id=p_channel_id;
  return true;
end; $$;

create or replace function public.delete_channel(p_channel_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channels where id=p_channel_id and owner_id=auth.uid())
     or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role='owner') then
    raise exception 'Удалить канал может только его владелец';
  end if;
  delete from public.pulse_channels where id=p_channel_id;
  return true;
end; $$;

revoke all on function public.update_channel_details(uuid,text,text,text) from public;
revoke all on function public.transfer_channel_ownership(uuid,text) from public;
revoke all on function public.delete_channel(uuid) from public;
grant execute on function public.update_channel_details(uuid,text,text,text) to authenticated;
grant execute on function public.transfer_channel_ownership(uuid,text) to authenticated;
grant execute on function public.delete_channel(uuid) to authenticated;
