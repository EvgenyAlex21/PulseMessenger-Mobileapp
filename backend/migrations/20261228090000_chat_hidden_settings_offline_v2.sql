-- Pulse Messenger 4.53.0: offline/idempotent synchronization for per-user hidden chats
-- and per-chat notification preview masking.
create or replace function public.apply_chat_settings_v2(
  p_operation_id uuid,
  p_chat_id uuid,
  p_payload jsonb,
  p_base_revision bigint default null
) returns jsonb
language plpgsql security definer
set search_path = public, auth, pg_temp
as $$
declare
  actor uuid := auth.uid();
  current_revision bigint;
  payload_hash_value text;
  prior public.chat_operation_receipts%rowtype;
  result_json jsonb;
  hidden_value boolean;
  mask_value boolean;
  folder_value text;
begin
  if actor is null then raise exception 'authentication required'; end if;
  if p_operation_id is null or p_chat_id is null or jsonb_typeof(coalesce(p_payload,'{}'::jsonb)) <> 'object'
     or octet_length(p_payload::text) > 16384 then
    raise exception 'invalid_chat_settings_payload';
  end if;
  if not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;

  hidden_value := coalesce((p_payload->>'is_hidden')::boolean,false);
  mask_value := coalesce((p_payload->>'hide_notification_content')::boolean,hidden_value);
  folder_value := nullif(left(trim(coalesce(p_payload->>'folder_name','')),32),'');
  payload_hash_value := encode(public.digest(convert_to('chat_settings|' || p_payload::text,'UTF8'),'sha256'),'hex');

  select * into prior from public.chat_operation_receipts
    where user_id=actor and operation_id=p_operation_id for update;
  if found then
    if prior.payload_hash <> payload_hash_value or prior.chat_id <> p_chat_id or prior.kind <> 'chat_settings' then
      raise exception 'operation_id_reused_with_different_payload';
    end if;
    return prior.result;
  end if;

  select sync_revision into current_revision from public.chats where id=p_chat_id for update;
  if current_revision is null then raise exception 'chat_not_found'; end if;
  if p_base_revision is not null and p_base_revision <> current_revision then
    result_json := jsonb_build_object('status','conflict','current_revision',current_revision);
  else
    insert into public.chat_user_settings(
      user_id,chat_id,is_archived,is_favorite,is_pinned,folder_name,is_hidden,hide_notification_content
    ) values (
      actor,p_chat_id,
      coalesce((p_payload->>'is_archived')::boolean,false),
      coalesce((p_payload->>'is_favorite')::boolean,false),
      coalesce((p_payload->>'is_pinned')::boolean,false),
      folder_value,hidden_value,mask_value
    ) on conflict(user_id,chat_id) do update set
      is_archived=excluded.is_archived,
      is_favorite=excluded.is_favorite,
      is_pinned=excluded.is_pinned,
      folder_name=excluded.folder_name,
      is_hidden=excluded.is_hidden,
      hide_notification_content=excluded.hide_notification_content,
      updated_at=now();

    update public.chats set sync_revision=sync_revision+1 where id=p_chat_id returning sync_revision into current_revision;
    result_json := jsonb_build_object('status','applied','revision',current_revision);
  end if;

  insert into public.chat_operation_receipts(user_id,operation_id,chat_id,kind,payload_hash,result)
    values(actor,p_operation_id,p_chat_id,'chat_settings',payload_hash_value,result_json);
  return result_json;
end;
$$;
revoke all on function public.apply_chat_settings_v2(uuid,uuid,jsonb,bigint) from public, anon;
grant execute on function public.apply_chat_settings_v2(uuid,uuid,jsonb,bigint) to authenticated;

comment on function public.apply_chat_settings_v2(uuid,uuid,jsonb,bigint) is
  'Idempotent offline sync for per-user chat organization, hidden state and notification preview masking.';
