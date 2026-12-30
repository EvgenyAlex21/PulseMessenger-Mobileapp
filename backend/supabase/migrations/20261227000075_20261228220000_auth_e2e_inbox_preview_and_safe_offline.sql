begin;

-- Pulse Messenger 4.56.0: E2E-safe inbox preview and search surfaces.
-- The Android client without an audited MLS bridge must not receive plaintext
-- search snippets or inbox previews from E2E-active conversations.

create or replace function public.pulse_chat_inbox_previews(p_chat_ids uuid[])
returns table(
  chat_id uuid,
  id uuid,
  body text,
  sender_id uuid,
  created_at timestamptz,
  message_type text,
  client_message_id uuid,
  topic_id uuid,
  thread_root_id uuid,
  message_receipts jsonb
)
language sql
stable
security invoker
set search_path = public, pg_temp
as $$
  select latest.chat_id,
         latest.id,
         latest.body,
         latest.sender_id,
         latest.created_at,
         latest.message_type,
         latest.client_message_id,
         latest.topic_id,
         latest.thread_root_id,
         coalesce((
           select jsonb_agg(jsonb_build_object(
             'user_id', receipt.user_id,
             'delivered_at', receipt.delivered_at,
             'read_at', receipt.read_at
           ))
           from public.message_receipts receipt
           where receipt.message_id = latest.id
         ), '[]'::jsonb) as message_receipts
    from (
      select distinct on (message.chat_id)
             message.chat_id,
             message.id,
             message.body,
             message.sender_id,
             message.created_at,
             message.message_type,
             message.client_message_id,
             message.topic_id,
             message.thread_root_id
        from public.messages message
       where message.chat_id = any(coalesce(p_chat_ids, '{}'::uuid[]))
         and public.is_chat_member(message.chat_id)
         and not exists (
           select 1
             from public.pulse_e2e_conversations protected
            where protected.chat_id = message.chat_id
              and protected.state = 'active'
         )
       order by message.chat_id, message.created_at desc, message.id desc
    ) latest;
$$;
revoke all on function public.pulse_chat_inbox_previews(uuid[]) from public, anon;
grant execute on function public.pulse_chat_inbox_previews(uuid[]) to authenticated;

-- Keep the existing search implementations intact, but move their original bodies
-- behind non-API names. The public RPC wrappers remove message and attachment hits
-- for MLS-active chats before any preview text is returned to the Android client.
do $$
begin
  if to_regprocedure('public.search_pulse(text,integer)') is not null
     and to_regprocedure('public.search_pulse_unfiltered_internal(text,integer)') is null then
    execute 'alter function public.search_pulse(text,integer) rename to search_pulse_unfiltered_internal';
  end if;
  if to_regprocedure('public.search_pulse_advanced(text,timestamp with time zone,timestamp with time zone,text,text,bigint,bigint,integer,text,integer,text)') is not null
     and to_regprocedure('public.search_pulse_advanced_unfiltered_internal(text,timestamp with time zone,timestamp with time zone,text,text,bigint,bigint,integer,text,integer,text)') is null then
    execute 'alter function public.search_pulse_advanced(text,timestamptz,timestamptz,text,text,bigint,bigint,integer,text,integer,text) rename to search_pulse_advanced_unfiltered_internal';
  end if;
end $$;

revoke all on function public.search_pulse_unfiltered_internal(text,integer) from public, anon, authenticated;
revoke all on function public.search_pulse_advanced_unfiltered_internal(text,timestamptz,timestamptz,text,text,bigint,bigint,integer,text,integer,text) from public, anon, authenticated;

create or replace function public.search_pulse(p_query text, p_limit integer default 80)
returns table(
  result_type text,
  result_id uuid,
  title text,
  subtitle text,
  preview text,
  created_at timestamptz,
  parent_id uuid
)
language sql
stable
security definer
set search_path = public, auth, pg_temp
as $$
  select result.result_type, result.result_id, result.title, result.subtitle,
         result.preview, result.created_at, result.parent_id
    from public.search_pulse_unfiltered_internal(p_query, p_limit) result
   where result.result_type not in ('message', 'message_attachment')
      or not exists (
        select 1 from public.pulse_e2e_conversations protected
         where protected.chat_id = result.parent_id and protected.state = 'active'
      );
$$;
revoke all on function public.search_pulse(text,integer) from public, anon;
grant execute on function public.search_pulse(text,integer) to authenticated;

create or replace function public.search_pulse_advanced(
  p_query text,
  p_from timestamptz default null,
  p_to timestamptz default null,
  p_author_query text default null,
  p_message_type text default null,
  p_min_size bigint default null,
  p_max_size bigint default null,
  p_limit integer default 51,
  p_sort_mode text default 'relevance',
  p_offset integer default 0,
  p_chat_query text default null
)
returns table(
  result_type text,
  result_id uuid,
  title text,
  subtitle text,
  preview text,
  created_at timestamptz,
  parent_id uuid
)
language sql
stable
security definer
set search_path = public, auth, pg_temp
as $$
  select result.result_type, result.result_id, result.title, result.subtitle,
         result.preview, result.created_at, result.parent_id
    from public.search_pulse_advanced_unfiltered_internal(
      p_query, p_from, p_to, p_author_query, p_message_type,
      p_min_size, p_max_size, p_limit, p_sort_mode, p_offset, p_chat_query
    ) result
   where result.result_type not in ('message', 'message_attachment')
      or not exists (
        select 1 from public.pulse_e2e_conversations protected
         where protected.chat_id = result.parent_id and protected.state = 'active'
      );
$$;
revoke all on function public.search_pulse_advanced(
  text,timestamptz,timestamptz,text,text,bigint,bigint,integer,text,integer,text
) from public, anon;
grant execute on function public.search_pulse_advanced(
  text,timestamptz,timestamptz,text,text,bigint,bigint,integer,text,integer,text
) to authenticated;

comment on function public.pulse_chat_inbox_previews(uuid[]) is
  'Returns the latest message only for member chats that are not MLS/E2E active; never transfers plaintext previews for protected chats.';
comment on function public.search_pulse(text,integer) is
  'Permission-scoped global search with message and attachment previews filtered for MLS/E2E-active chats.';
comment on function public.search_pulse_advanced(text,timestamptz,timestamptz,text,text,bigint,bigint,integer,text,integer,text) is
  'Advanced global search with message and attachment previews filtered for MLS/E2E-active chats.';

-- View-once state is metadata, but its claim/complete RPCs must not be used to
-- consume protected content without an MLS-capable client.
create or replace function public.claim_view_once_message(p_message_id uuid)
returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare msg public.messages%rowtype; lease timestamptz;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  select * into msg from public.messages where id=p_message_id for update;
  if not found or not public.is_chat_member(msg.chat_id) or not msg.view_once or msg.deleted_at is not null then
    raise exception 'view_once_unavailable';
  end if;
  if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=msg.chat_id and e.state='active') then
    raise exception 'E2E view-once content requires a supported MLS client';
  end if;
  if msg.sender_id=auth.uid() then return jsonb_build_object('status','sender','message_id',p_message_id); end if;
  if msg.view_once_deadline is not null and msg.view_once_deadline<=now() then raise exception 'view_once_expired'; end if;
  if exists(select 1 from public.message_view_once_receipts where message_id=p_message_id and user_id=auth.uid()) then
    raise exception 'view_once_already_opened';
  end if;
  lease := now()+interval '90 seconds';
  insert into public.message_view_once_receipts(message_id,user_id,access_expires_at)
    values(p_message_id,auth.uid(),lease);
  update public.messages set view_once_deadline=coalesce(view_once_deadline,now()+interval '7 days') where id=p_message_id;
  return jsonb_build_object('status','claimed','access_expires_at',lease,'message_id',p_message_id);
end; $$;

create or replace function public.complete_view_once_message(p_message_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor uuid:=auth.uid(); changed integer; target public.messages%rowtype;
begin
 if actor is null then raise exception 'authentication_required'; end if;
 select * into target from public.messages where id=p_message_id and view_once=true and public.is_chat_member(chat_id);
 if target.id is null then raise exception 'view_once_unavailable'; end if;
 if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=target.chat_id and e.state='active') then
   raise exception 'E2E view-once content requires a supported MLS client';
 end if;
 update public.message_view_once_receipts r set access_expires_at=least(r.access_expires_at,now())
 where r.message_id=p_message_id and r.user_id=actor;
 get diagnostics changed=row_count;
 if changed=1 and not exists(
   select 1 from public.chat_members cm where cm.chat_id=target.chat_id and cm.user_id<>target.sender_id
    and not exists(select 1 from public.message_view_once_receipts r where r.message_id=p_message_id and r.user_id=cm.user_id)
 ) then
   insert into public.expired_media_cleanup(storage_path,bucket_id)
   select a.storage_path,'pulse-media' from public.message_attachments a where a.message_id=p_message_id
   on conflict(bucket_id,storage_path) do nothing;
 end if;
 return changed=1;
end; $$;

-- Live coordinates are plaintext application data, so protect both the create/update
-- and read paths. Stopping an existing session remains permitted to let users revoke sharing.
create or replace function public.reject_plaintext_live_location_in_e2e()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare target_chat uuid;
begin
  if tg_table_name = 'pulse_live_location_sessions' then
    target_chat := new.chat_id;
  else
    select s.chat_id into target_chat
      from public.pulse_live_location_sessions s where s.id=new.session_id;
  end if;
  if target_chat is not null and exists(
    select 1 from public.pulse_e2e_conversations e
     where e.chat_id=target_chat and e.state='active'
  ) then
    raise exception 'E2E live location must be carried inside the encrypted MLS message';
  end if;
  return new;
end; $$;

drop trigger if exists pulse_live_location_session_e2e_guard on public.pulse_live_location_sessions;
create trigger pulse_live_location_session_e2e_guard
  before insert on public.pulse_live_location_sessions
  for each row execute function public.reject_plaintext_live_location_in_e2e();
drop trigger if exists pulse_live_location_point_e2e_guard on public.pulse_live_location_points;
create trigger pulse_live_location_point_e2e_guard
  before insert or update on public.pulse_live_location_points
  for each row execute function public.reject_plaintext_live_location_in_e2e();

create or replace function public.pulse_list_live_locations(p_chat_id uuid)
returns table(session_id uuid,user_id uuid,display_name text,latitude double precision,longitude double precision,accuracy_m double precision,updated_at timestamptz,expires_at timestamptz,label text)
language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
begin
 if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;
 if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=p_chat_id and e.state='active') then
   raise exception 'E2E live location requires a supported MLS client';
 end if;
 return query select s.id,s.user_id,coalesce(p.display_name,'Участник'),pt.latitude,pt.longitude,pt.accuracy_m,pt.updated_at,s.expires_at,s.label
 from public.pulse_live_location_sessions s join public.pulse_live_location_points pt on pt.session_id=s.id
 left join public.profiles p on p.id=s.user_id
 where s.chat_id=p_chat_id and s.stopped_at is null and s.expires_at>now() and pt.updated_at>now()-interval '3 minutes'
 order by pt.updated_at desc;
end; $$;

comment on function public.pulse_chat_inbox_previews(uuid[]) is
  'Returns the latest message only for member chats that are not MLS/E2E active; never transfers plaintext previews for protected chats.';
comment on function public.search_pulse(text,integer) is
  'Permission-scoped global search with message and attachment previews filtered for MLS/E2E-active chats.';
comment on function public.search_pulse_advanced(text,timestamptz,timestamptz,text,text,bigint,bigint,integer,text,integer,text) is
  'Advanced global search with message and attachment previews filtered for MLS/E2E-active chats.';


-- Enforce the plaintext boundary at PostgreSQL itself, not only in the Android
-- client. These SECURITY DEFINER predicates bypass the protected tables' own RLS
-- while still requiring the caller to be a member of the relevant chat. They
-- reveal only a boolean for resources the caller already belongs to.
create or replace function public.pulse_can_access_plaintext_chat(p_chat_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public, auth, pg_temp
set row_security = off
as $$
  select auth.uid() is not null
     and exists (
       select 1 from public.chat_members cm
        where cm.chat_id = p_chat_id and cm.user_id = auth.uid()
     )
     and not exists (
       select 1 from public.pulse_e2e_conversations protected
        where protected.chat_id = p_chat_id and protected.state = 'active'
     );
$$;

create or replace function public.pulse_message_allows_plaintext(p_message_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public, auth, pg_temp
set row_security = off
as $$
  select auth.uid() is not null and exists (
    select 1 from public.messages message
     where message.id = p_message_id
       and public.pulse_can_access_plaintext_chat(message.chat_id)
  );
$$;

create or replace function public.pulse_attachment_allows_plaintext(p_attachment_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public, auth, pg_temp
set row_security = off
as $$
  select auth.uid() is not null and exists (
    select 1
      from public.message_attachments attachment
      join public.messages message on message.id = attachment.message_id
     where attachment.id = p_attachment_id
       and public.pulse_can_access_plaintext_chat(message.chat_id)
  );
$$;

revoke all on function public.pulse_can_access_plaintext_chat(uuid) from public, anon;
revoke all on function public.pulse_message_allows_plaintext(uuid) from public, anon;
revoke all on function public.pulse_attachment_allows_plaintext(uuid) from public, anon;
grant execute on function public.pulse_can_access_plaintext_chat(uuid) to authenticated;
grant execute on function public.pulse_message_allows_plaintext(uuid) to authenticated;
grant execute on function public.pulse_attachment_allows_plaintext(uuid) to authenticated;

-- Restrictive policies are combined with the existing membership/ownership
-- policies using AND. When an MLS epoch becomes active, older Android clients,
-- direct PostgREST calls and stale app versions can no longer read or mutate
-- plaintext message rows or their related metadata.
create or replace function public.pulse_can_access_mls_message(
  p_chat_id uuid, p_body text, p_ciphertext text, p_crypto_protocol text, p_crypto_epoch bigint
)
returns boolean
language sql
stable
security definer
set search_path = public, auth, pg_temp
set row_security = off
as $$
  select auth.uid() is not null
     and exists (select 1 from public.chat_members cm where cm.chat_id=p_chat_id and cm.user_id=auth.uid())
     and exists (select 1 from public.pulse_e2e_conversations protected where protected.chat_id=p_chat_id and protected.state='active')
     and p_body is null
     and nullif(p_ciphertext,'') is not null
     and p_crypto_protocol = 'MLS'
     and p_crypto_epoch is not null;
$$;
revoke all on function public.pulse_can_access_mls_message(uuid,text,text,text,bigint) from public, anon;
grant execute on function public.pulse_can_access_mls_message(uuid,text,text,text,bigint) to authenticated;

drop policy if exists messages_no_plaintext_in_active_e2e on public.messages;
drop policy if exists messages_select_active_e2e_envelope_only on public.messages;
create policy messages_select_active_e2e_envelope_only on public.messages
  as restrictive for select to authenticated
  using (
    public.pulse_can_access_plaintext_chat(chat_id)
    or public.pulse_can_access_mls_message(chat_id,body,ciphertext,crypto_protocol,crypto_epoch)
  );
drop policy if exists messages_insert_active_e2e_envelope_only on public.messages;
create policy messages_insert_active_e2e_envelope_only on public.messages
  as restrictive for insert to authenticated
  with check (
    public.pulse_can_access_plaintext_chat(chat_id)
    or public.pulse_can_access_mls_message(chat_id,body,ciphertext,crypto_protocol,crypto_epoch)
  );
-- In-place edits and deletes are not MLS protocol operations. They remain blocked
-- for active E2E rows; a capable client must send authenticated MLS application
-- messages/tombstones rather than mutating ciphertext records directly.
drop policy if exists messages_update_plaintext_only on public.messages;
create policy messages_update_plaintext_only on public.messages
  as restrictive for update to authenticated
  using (public.pulse_can_access_plaintext_chat(chat_id))
  with check (public.pulse_can_access_plaintext_chat(chat_id));
drop policy if exists messages_delete_plaintext_only on public.messages;
create policy messages_delete_plaintext_only on public.messages
  as restrictive for delete to authenticated
  using (public.pulse_can_access_plaintext_chat(chat_id));

drop policy if exists attachments_no_plaintext_in_active_e2e on public.message_attachments;
create policy attachments_no_plaintext_in_active_e2e on public.message_attachments
  as restrictive for all to authenticated
  using (public.pulse_message_allows_plaintext(message_id))
  with check (public.pulse_message_allows_plaintext(message_id));

drop policy if exists reactions_no_plaintext_in_active_e2e on public.message_reactions;
create policy reactions_no_plaintext_in_active_e2e on public.message_reactions
  as restrictive for all to authenticated
  using (public.pulse_message_allows_plaintext(message_id))
  with check (public.pulse_message_allows_plaintext(message_id));

drop policy if exists receipts_no_plaintext_in_active_e2e on public.message_receipts;
create policy receipts_no_plaintext_in_active_e2e on public.message_receipts
  as restrictive for all to authenticated
  using (public.pulse_can_access_plaintext_chat(chat_id))
  with check (public.pulse_can_access_plaintext_chat(chat_id));

drop policy if exists pins_no_plaintext_in_active_e2e on public.pinned_messages;
create policy pins_no_plaintext_in_active_e2e on public.pinned_messages
  as restrictive for all to authenticated
  using (public.pulse_can_access_plaintext_chat(chat_id))
  with check (public.pulse_can_access_plaintext_chat(chat_id));

drop policy if exists locations_no_plaintext_in_active_e2e on public.message_locations;
create policy locations_no_plaintext_in_active_e2e on public.message_locations
  as restrictive for all to authenticated
  using (public.pulse_can_access_plaintext_chat(chat_id))
  with check (public.pulse_can_access_plaintext_chat(chat_id));

drop policy if exists attachment_search_no_plaintext_in_active_e2e on public.message_attachment_search_index;
create policy attachment_search_no_plaintext_in_active_e2e on public.message_attachment_search_index
  as restrictive for all to authenticated
  using (user_id = auth.uid() and public.pulse_attachment_allows_plaintext(attachment_id))
  with check (user_id = auth.uid() and public.pulse_attachment_allows_plaintext(attachment_id));

comment on function public.pulse_can_access_plaintext_chat(uuid) is
  'True only for a member chat that is not MLS/E2E active; used by restrictive RLS policies to prevent plaintext access.';


-- Storage is a separate RLS surface. The pulse-media object layout is
-- <chat-uuid>/<generated-file-name>; deny fresh reads/signature generation for
-- plaintext objects belonging to MLS-active chats. Previously issued signed
-- URLs remain valid until their own expiry and cannot be revoked retroactively.
create or replace function public.pulse_media_path_allows_plaintext(p_object_name text)
returns boolean
language plpgsql
stable
security definer
set search_path = public, auth, storage, pg_temp
set row_security = off
as $$
declare path_parts text[];
begin
  if auth.uid() is null then return false; end if;
  path_parts := storage.foldername(coalesce(p_object_name, ''));
  if coalesce(array_length(path_parts, 1), 0) < 1
     or path_parts[1] !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' then
    return false;
  end if;
  return public.pulse_can_access_plaintext_chat(path_parts[1]::uuid);
end;
$$;
revoke all on function public.pulse_media_path_allows_plaintext(text) from public, anon;
grant execute on function public.pulse_media_path_allows_plaintext(text) to authenticated;

drop policy if exists pulse_media_no_plaintext_e2e_read on storage.objects;
create policy pulse_media_no_plaintext_e2e_read on storage.objects
  as restrictive for select to authenticated
  using (bucket_id <> 'pulse-media' or public.pulse_media_path_allows_plaintext(name));
drop policy if exists pulse_media_no_plaintext_e2e_insert on storage.objects;
create policy pulse_media_no_plaintext_e2e_insert on storage.objects
  as restrictive for insert to authenticated
  with check (bucket_id <> 'pulse-media' or public.pulse_media_path_allows_plaintext(name));


-- Reserved private bucket for future client-side MLS ciphertext objects. The
-- backend can enforce that only members of active MLS chats access this bucket;
-- it cannot prove that a client uploaded ciphertext, so activation still requires
-- the signed release attestation and encrypted-media test evidence.
insert into storage.buckets(id,name,public,file_size_limit)
values ('pulse-mls-media','pulse-mls-media',false,31457280)
on conflict (id) do update set public=false,file_size_limit=31457280;

create or replace function public.pulse_mls_media_path_is_active_member(p_object_name text)
returns boolean
language plpgsql
stable
security definer
set search_path = public, auth, storage, pg_temp
set row_security = off
as $$
declare path_parts text[];
begin
  if auth.uid() is null then return false; end if;
  path_parts := storage.foldername(coalesce(p_object_name,''));
  if coalesce(array_length(path_parts,1),0)<1
     or path_parts[1] !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' then
    return false;
  end if;
  return exists(
    select 1 from public.chat_members cm
    join public.pulse_e2e_conversations e on e.chat_id=cm.chat_id and e.state='active'
    where cm.chat_id=path_parts[1]::uuid and cm.user_id=auth.uid()
  );
end;
$$;
revoke all on function public.pulse_mls_media_path_is_active_member(text) from public,anon;
grant execute on function public.pulse_mls_media_path_is_active_member(text) to authenticated;

drop policy if exists pulse_mls_media_active_member_read on storage.objects;
create policy pulse_mls_media_active_member_read on storage.objects
  for select to authenticated
  using (bucket_id='pulse-mls-media' and public.pulse_mls_media_path_is_active_member(name));
drop policy if exists pulse_mls_media_active_member_upload on storage.objects;
create policy pulse_mls_media_active_member_upload on storage.objects
  for insert to authenticated
  with check (bucket_id='pulse-mls-media' and public.pulse_mls_media_path_is_active_member(name));
drop policy if exists pulse_mls_media_owner_delete on storage.objects;
create policy pulse_mls_media_owner_delete on storage.objects
  for delete to authenticated
  using (bucket_id='pulse-mls-media' and owner_id=auth.uid()::text and public.pulse_mls_media_path_is_active_member(name));


-- Keep the existing message constraint compatible with authenticated MLS
-- ciphertext rows (body remains NULL); no cleartext fallback is permitted.
alter table public.messages drop constraint if exists messages_body_or_system;
alter table public.messages add constraint messages_body_or_system check (
  body is not null
  or message_type in ('image','video','audio','file','voice','system','album','sticker','location')
  or (ciphertext is not null and crypto_protocol='MLS' and crypto_epoch is not null)
);
alter table public.messages drop constraint if exists messages_crypto_envelope_consistency;
alter table public.messages add constraint messages_crypto_envelope_consistency check (
  (ciphertext is null and crypto_protocol is null and crypto_epoch is null)
  or (ciphertext is not null and crypto_protocol='MLS' and crypto_epoch is not null and crypto_epoch>=0)
);

-- Run the pre-existing plaintext/ciphertext guard when a row is moved between
-- chats as well as when its body or crypto envelope changes.
drop trigger if exists messages_e2e_plaintext_guard on public.messages;
create trigger messages_e2e_plaintext_guard
  before insert or update of chat_id,body,ciphertext,crypto_protocol,crypto_epoch on public.messages
  for each row execute function public.reject_plaintext_in_e2e_chat();

-- SECURITY DEFINER endpoints may bypass RLS. These triggers keep the auxiliary
-- plaintext tables closed for active E2E chats even when reached through an RPC.
create or replace function public.reject_plaintext_child_data_in_e2e()
returns trigger
language plpgsql
security definer
set search_path = public, auth, pg_temp
set row_security = off
as $$
declare target_chat uuid;
begin
  if tg_table_name = 'pinned_messages' then
    target_chat := new.chat_id;
  elsif tg_table_name = 'message_attachment_search_index' then
    select message.chat_id into target_chat
      from public.message_attachments attachment
      join public.messages message on message.id=attachment.message_id
     where attachment.id=new.attachment_id;
  else
    select message.chat_id into target_chat
      from public.messages message where message.id=new.message_id;
  end if;
  if target_chat is not null and exists(
    select 1 from public.pulse_e2e_conversations protected
     where protected.chat_id=target_chat and protected.state='active'
  ) then
    raise exception 'E2E metadata must be carried inside the encrypted MLS application message';
  end if;
  return new;
end;
$$;

drop trigger if exists message_attachments_e2e_metadata_guard on public.message_attachments;
create trigger message_attachments_e2e_metadata_guard
  before insert or update on public.message_attachments
  for each row execute function public.reject_plaintext_child_data_in_e2e();
drop trigger if exists message_reactions_e2e_metadata_guard on public.message_reactions;
create trigger message_reactions_e2e_metadata_guard
  before insert or update on public.message_reactions
  for each row execute function public.reject_plaintext_child_data_in_e2e();
drop trigger if exists pinned_messages_e2e_metadata_guard on public.pinned_messages;
create trigger pinned_messages_e2e_metadata_guard
  before insert or update on public.pinned_messages
  for each row execute function public.reject_plaintext_child_data_in_e2e();
drop trigger if exists attachment_search_index_e2e_metadata_guard on public.message_attachment_search_index;
create trigger attachment_search_index_e2e_metadata_guard
  before insert or update on public.message_attachment_search_index
  for each row execute function public.reject_plaintext_child_data_in_e2e();

commit;
