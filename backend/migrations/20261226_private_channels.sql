-- Pulse Messenger 2.7.0: private channels and invite codes.
-- Apply after 20261226_channels.sql.
alter table public.pulse_channels drop constraint if exists pulse_channels_visibility_check;
alter table public.pulse_channels add constraint pulse_channels_visibility_check check (visibility in ('public','private'));
alter table public.pulse_channels add column if not exists invite_code text unique;

create or replace function public.create_private_channel(p_title text,p_description text default '')
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare new_id uuid; clean_title text := trim(coalesce(p_title,'')); clean_description text := trim(coalesce(p_description,''));
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if char_length(clean_title) not between 3 and 60 then raise exception 'Название должно содержать от 3 до 60 символов'; end if;
  if char_length(clean_description)>280 then raise exception 'Описание слишком длинное'; end if;
  insert into public.pulse_channels(owner_id,title,description,visibility)
    values(auth.uid(),clean_title,clean_description,'private') returning id into new_id;
  insert into public.pulse_channel_members(channel_id,user_id,role) values(new_id,auth.uid(),'owner');
  return new_id;
end; $$;

create or replace function public.list_my_channels()
returns table(channel_id uuid,title text,description text,owner_name text,is_member boolean,members_count bigint,can_post boolean,is_private boolean)
language sql stable security definer set search_path=public,auth as $$
  select c.id,c.title,c.description,coalesce(p.display_name,'Автор'),true,
    (select count(*) from public.pulse_channel_members allm where allm.channel_id=c.id),
    m.role in ('owner','admin'),c.visibility='private'
  from public.pulse_channels c
  join public.pulse_channel_members m on m.channel_id=c.id and m.user_id=auth.uid()
  left join public.profiles p on p.id=c.owner_id
  order by c.created_at desc limit 200;
$$;

create or replace function public.create_channel_invite(p_channel_id uuid)
returns text language plpgsql security definer set search_path=public,auth as $$
declare generated_code text;
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'Создавать приглашения могут только администраторы';
  end if;
  select upper(substr(replace(gen_random_uuid()::text,'-',''),1,12)) into generated_code;
  update public.pulse_channels set invite_code=generated_code where id=p_channel_id;
  return generated_code;
end; $$;

create or replace function public.join_channel_by_invite(p_code text)
returns uuid language plpgsql security definer set search_path=public,auth as $$
declare target_id uuid; clean_code text := upper(trim(coalesce(p_code,'')));
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  if char_length(clean_code) not between 8 and 20 then raise exception 'Проверьте код приглашения'; end if;
  select id into target_id from public.pulse_channels where invite_code=clean_code and visibility='private' limit 1;
  if target_id is null then raise exception 'Приглашение не найдено или больше не действует'; end if;
  insert into public.pulse_channel_members(channel_id,user_id,role) values(target_id,auth.uid(),'member') on conflict(channel_id,user_id) do nothing;
  return target_id;
end; $$;

revoke all on function public.create_private_channel(text,text) from public;
revoke all on function public.list_my_channels() from public;
revoke all on function public.create_channel_invite(uuid) from public;
revoke all on function public.join_channel_by_invite(text) from public;
grant execute on function public.create_private_channel(text,text) to authenticated;
grant execute on function public.list_my_channels() to authenticated;
grant execute on function public.create_channel_invite(uuid) to authenticated;
grant execute on function public.join_channel_by_invite(text) to authenticated;
