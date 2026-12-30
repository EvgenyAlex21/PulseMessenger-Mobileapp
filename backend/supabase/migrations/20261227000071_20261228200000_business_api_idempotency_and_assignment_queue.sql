-- Pulse Messenger 4.54.0 — idempotent Business API sends and explicit queue access.
begin;

create table if not exists public.business_api_idempotency (
  api_key_id uuid not null references public.business_api_keys(id) on delete cascade,
  idempotency_key text not null check (char_length(idempotency_key) between 8 and 128),
  request_hash text not null check (request_hash ~ '^[0-9a-f]{64}$'),
  response jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  primary key (api_key_id, idempotency_key)
);
alter table public.business_api_idempotency enable row level security;
revoke all on public.business_api_idempotency from public, anon, authenticated;
grant select, insert, update, delete on public.business_api_idempotency to service_role;

-- Perform validation, message insert, analytics event and idempotency response in one
-- database transaction. Concurrent identical requests serialize on the primary key.
create or replace function public.send_business_api_message(
  p_api_key_id uuid,
  p_idempotency_key text,
  p_request_hash text,
  p_required_scope text,
  p_chat_id uuid,
  p_message text
)
returns jsonb
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
  api_row public.business_api_keys%rowtype;
  link_row public.business_chat_links%rowtype;
  assignment_row public.business_assignments%rowtype;
  sender uuid;
  message_row public.messages%rowtype;
  saved_response jsonb;
  inserted_count integer;
  existing_hash text;
  is_archive boolean;
begin
  if p_api_key_id is null or p_chat_id is null
     or p_idempotency_key is null or char_length(p_idempotency_key) not between 8 and 128
     or p_request_hash is null or p_request_hash !~ '^[0-9a-f]{64}$'
     or p_required_scope is null or p_required_scope not in ('messages.send','templates.send')
     or p_message is null or char_length(btrim(p_message)) not between 1 and 4000 then
    raise exception 'invalid_business_api_message' using errcode = '22023';
  end if;

  select * into api_row from public.business_api_keys k
   where k.id = p_api_key_id and k.revoked_at is null for share;
  if not found or not (api_row.scopes @> array[p_required_scope]::text[]) then
    raise exception 'business_api_key_scope_denied' using errcode = '42501';
  end if;

  insert into public.business_api_idempotency(api_key_id,idempotency_key,request_hash)
  values(p_api_key_id,p_idempotency_key,p_request_hash)
  on conflict(api_key_id,idempotency_key) do nothing;
  get diagnostics inserted_count = row_count;
  select i.request_hash,i.response into existing_hash,saved_response
    from public.business_api_idempotency i
   where i.api_key_id=p_api_key_id and i.idempotency_key=p_idempotency_key
   for update;
  if not found then raise exception 'business_api_idempotency_unavailable'; end if;
  if existing_hash <> p_request_hash then
    raise exception 'business_api_idempotency_conflict' using errcode = '23505';
  end if;
  if saved_response is not null then return saved_response; end if;
  if inserted_count = 0 then raise exception 'business_api_request_in_progress' using errcode = '55P03'; end if;

  select * into link_row from public.business_chat_links l
   where l.business_id=api_row.business_id and l.chat_id=p_chat_id;
  if not found then raise exception 'business_chat_not_linked' using errcode = '42501'; end if;

  select c.is_backup_archive into is_archive from public.chats c where c.id=p_chat_id;
  if not found then raise exception 'chat_not_found' using errcode = 'P0002'; end if;
  if coalesce(is_archive,false) then raise exception 'archive_chat_is_read_only' using errcode = '55000'; end if;
  if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=p_chat_id and e.state='active') then
    raise exception 'e2e_chat_requires_supported_encrypted_client' using errcode = '55000';
  end if;
  if not exists(select 1 from public.chat_members m where m.chat_id=p_chat_id and m.user_id=link_row.customer_id) then
    raise exception 'linked_customer_is_no_longer_chat_member' using errcode = '42501';
  end if;

  select a.* into assignment_row from public.business_assignments a
   where a.business_id=api_row.business_id and a.chat_id=p_chat_id;
  if found and assignment_row.operator_id is not null
     and assignment_row.status not in ('resolved','closed')
     and exists(select 1 from public.business_members bm where bm.business_id=api_row.business_id and bm.user_id=assignment_row.operator_id and bm.role in ('owner','admin','operator'))
     and exists(select 1 from public.chat_members cm where cm.chat_id=p_chat_id and cm.user_id=assignment_row.operator_id) then
    sender := assignment_row.operator_id;
  else
    select cm.user_id into sender
      from public.chat_members cm join public.business_members bm
        on bm.business_id=api_row.business_id and bm.user_id=cm.user_id
     where cm.chat_id=p_chat_id and bm.role in ('owner','admin','operator')
     order by case bm.role when 'owner' then 1 when 'admin' then 2 else 3 end, bm.created_at
     limit 1;
  end if;
  if sender is null then raise exception 'no_business_operator_in_chat' using errcode = '42501'; end if;

  insert into public.messages(chat_id,sender_id,body,message_type)
  values(p_chat_id,sender,btrim(p_message),'text') returning * into message_row;

  insert into public.business_events(business_id,event_key,event_type,entity_id,actor_id,metadata)
  values(api_row.business_id,'api-message:'||message_row.id::text,'message_sent',p_chat_id,sender,
    jsonb_build_object('message_id',message_row.id,'channel','business_api','api_key_id',p_api_key_id))
  on conflict(business_id,event_key) do nothing;

  saved_response := jsonb_build_object('message_id',message_row.id,'created_at',message_row.created_at);
  update public.business_api_idempotency
     set response=saved_response,updated_at=now()
   where api_key_id=p_api_key_id and idempotency_key=p_idempotency_key;
  update public.business_api_keys set last_used_at=now() where id=p_api_key_id;
  return saved_response;
end;
$$;
revoke all on function public.send_business_api_message(uuid,text,text,text,uuid,text) from public,anon,authenticated;
grant execute on function public.send_business_api_message(uuid,text,text,text,uuid,text) to service_role;

comment on table public.business_api_idempotency is 'Service-role only durable idempotency ledger for Business API sends; request hash prevents key reuse with a different payload.';
comment on function public.send_business_api_message(uuid,text,text,text,uuid,text) is 'Atomic permission-checked Business API send with request idempotency and archive/E2E protections.';

commit;
