-- Pulse Messenger 3.8.0: group message moderation, pin permissions and audit trail.
-- Apply after 3.5.0 group management, 3.6.0 group permissions and 3.7.0 moderation migrations.

-- Audit changes to membership, role assignments, group title, and moderation.
create or replace function public.audit_group_membership_change()
returns trigger language plpgsql security definer set search_path=public,auth as $$
declare
  target_user uuid;
  action_name text;
  actor_user uuid := auth.uid();
  group_id uuid;
  detail_text text;
begin
  if tg_op='INSERT' then
    target_user := new.user_id; group_id := new.chat_id;
    action_name := case when new.role='admin' then 'admin_added' when new.role='owner' then 'owner_assigned' else 'member_added' end;
    detail_text := 'Роль: ' || coalesce(new.role,'member');
  elsif tg_op='UPDATE' then
    target_user := new.user_id; group_id := new.chat_id;
    if old.role is distinct from new.role then
      action_name := 'role_changed';
      detail_text := coalesce(old.role,'member') || ' → ' || coalesce(new.role,'member');
    else
      return new;
    end if;
  else
    target_user := old.user_id; group_id := old.chat_id;
    action_name := 'member_removed';
    detail_text := 'Участник удалён из группы';
  end if;
  if actor_user is not null then
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
    values(group_id,actor_user,target_user,action_name,detail_text);
  end if;
  if tg_op='DELETE' then return old; else return new; end if;
end; $$;

drop trigger if exists group_membership_audit_trigger on public.chat_members;
create trigger group_membership_audit_trigger
after insert or update of role or delete on public.chat_members
for each row execute function public.audit_group_membership_change();

create or replace function public.audit_group_title_change()
returns trigger language plpgsql security definer set search_path=public,auth as $$
begin
  if new.title is distinct from old.title and auth.uid() is not null and new.type='group' then
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
    values(new.id,auth.uid(),null,'group_renamed','«' || coalesce(old.title,'') || '» → «' || coalesce(new.title,'') || '»');
  end if;
  return new;
end; $$;

drop trigger if exists group_title_audit_trigger on public.chats;
create trigger group_title_audit_trigger
after update of title on public.chats
for each row execute function public.audit_group_title_change();

-- A message can be removed by its author, or by a group owner/admin.
create or replace function public.moderate_delete_group_message(p_chat_id uuid,p_message_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth as $$
declare actor_role text; message_chat uuid; message_sender uuid;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  select role into actor_role from public.chat_members
    where chat_id=p_chat_id and user_id=auth.uid();
  if coalesce(actor_role,'') not in ('owner','admin') then raise exception 'Удалять чужие сообщения могут только владелец и администраторы'; end if;
  select chat_id,sender_id into message_chat,message_sender from public.messages where id=p_message_id;
  if message_chat is null or message_chat<>p_chat_id then raise exception 'Сообщение не найдено в этой группе'; end if;
  if message_sender=auth.uid() then raise exception 'Собственное сообщение можно удалить обычной командой'; end if;
  update public.messages set deleted_at=coalesce(deleted_at,now()),body='Сообщение удалено'
    where id=p_message_id;
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
    values(p_chat_id,auth.uid(),message_sender,'message_moderated_deleted','Сообщение удалено модератором');
  return true;
end; $$;

-- Pin/unpin is authorized on the server. Members can manage their own pins;
-- admins require the admins_can_pin setting; owners always can.
create or replace function public.set_group_message_pin(
  p_chat_id uuid,p_message_id uuid,p_pinned boolean
) returns boolean language plpgsql security definer set search_path=public,auth as $$
declare actor_role text; message_chat uuid; message_sender uuid; setting_allowed boolean;
begin
  if auth.uid() is null then raise exception 'Требуется авторизация'; end if;
  select role into actor_role from public.chat_members
    where chat_id=p_chat_id and user_id=auth.uid();
  if actor_role is null then raise exception 'Вы не состоите в группе'; end if;
  select chat_id,sender_id into message_chat,message_sender from public.messages where id=p_message_id;
  if message_chat is null or message_chat<>p_chat_id then raise exception 'Сообщение не найдено в этой группе'; end if;
  select coalesce(admins_can_pin,true) into setting_allowed
    from public.chat_group_settings where chat_id=p_chat_id;
  if actor_role='owner' then
    null;
  elsif actor_role='admin' then
    if not coalesce(setting_allowed,true) then raise exception 'Владельцем запрещено закрепление для администраторов'; end if;
  elsif message_sender<>auth.uid() then
    raise exception 'Участник может закреплять только собственные сообщения';
  end if;

  if p_pinned then
    insert into public.pinned_messages(chat_id,message_id,pinned_by)
      values(p_chat_id,p_message_id,auth.uid())
      on conflict(message_id) do update set pinned_by=excluded.pinned_by,created_at=now();
  else
    delete from public.pinned_messages
      where chat_id=p_chat_id and message_id=p_message_id
        and (actor_role in ('owner','admin') or pinned_by=auth.uid());
  end if;
  if actor_role in ('owner','admin') then
    insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
      values(p_chat_id,auth.uid(),message_sender,case when p_pinned then 'message_pinned' else 'message_unpinned' end,
        case when p_pinned then 'Сообщение закреплено' else 'Сообщение откреплено' end);
  end if;
  return true;
end; $$;

revoke all on function public.moderate_delete_group_message(uuid,uuid) from public;
revoke all on function public.set_group_message_pin(uuid,uuid,boolean) from public;
grant execute on function public.moderate_delete_group_message(uuid,uuid) to authenticated;
grant execute on function public.set_group_message_pin(uuid,uuid,boolean) to authenticated;
