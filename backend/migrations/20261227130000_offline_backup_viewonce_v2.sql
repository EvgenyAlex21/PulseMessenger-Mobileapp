-- Pulse Messenger 4.45.0 — offline operation journal, portable backup restore,
-- message revisions, category retention and view-once media.
-- Apply after all migrations shipped through 4.44.0.

-- ---------------------------------------------------------------------------
-- 1) Stable revisions and idempotent offline operations.
-- ---------------------------------------------------------------------------
alter table public.chats add column if not exists sync_revision bigint not null default 1;
alter table public.messages add column if not exists revision bigint not null default 1;
alter table public.messages add column if not exists view_once boolean not null default false;
alter table public.messages add column if not exists view_once_deadline timestamptz;

create or replace function public.bump_message_revision()
returns trigger language plpgsql set search_path=public,pg_temp as $$
begin
  if row(new.body,new.deleted_at,new.edited_at,new.expires_at,new.view_once)
     is distinct from row(old.body,old.deleted_at,old.edited_at,old.expires_at,old.view_once) then
    new.revision := greatest(coalesce(old.revision,1)+1,coalesce(new.revision,1));
  end if;
  return new;
end; $$;
drop trigger if exists messages_bump_revision on public.messages;
create trigger messages_bump_revision before update on public.messages
for each row execute function public.bump_message_revision();

create table if not exists public.chat_operation_receipts (
  user_id uuid not null references auth.users(id) on delete cascade,
  operation_id uuid not null,
  chat_id uuid not null references public.chats(id) on delete cascade,
  kind text not null,
  payload_hash text not null check(length(payload_hash)=64),
  result jsonb not null,
  created_at timestamptz not null default now(),
  primary key(user_id,operation_id)
);
alter table public.chat_operation_receipts enable row level security;
revoke all on public.chat_operation_receipts from public,anon,authenticated;
grant select,insert,update,delete on public.chat_operation_receipts to service_role;

create or replace function public.apply_offline_chat_operation(
  p_operation_id uuid,
  p_chat_id uuid,
  p_kind text,
  p_payload jsonb,
  p_base_revision bigint default null
) returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare
  actor uuid := auth.uid();
  current_revision bigint;
  payload_hash_value text;
  prior public.chat_operation_receipts%rowtype;
  result_json jsonb;
  target_user uuid;
  role_value text;
  target_message public.messages%rowtype;
begin
  if actor is null then raise exception 'authentication required'; end if;
  if p_operation_id is null or p_chat_id is null or p_kind not in (
    'group_member_role','group_member_remove','group_rename','group_permissions',
    'group_invite_revoke','retention_policy','chat_settings','edit','delete','reaction','pin'
  ) then raise exception 'invalid_offline_operation'; end if;
  if jsonb_typeof(coalesce(p_payload,'{}'::jsonb)) <> 'object' or octet_length(p_payload::text)>16384 then
    raise exception 'invalid_operation_payload';
  end if;
  if not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;
  select sync_revision into current_revision from public.chats where id=p_chat_id for update;
  if current_revision is null then raise exception 'chat_not_found'; end if;
  payload_hash_value := encode(public.digest(convert_to(p_kind || '|' || p_payload::text,'UTF8'),'sha256'),'hex');

  select * into prior from public.chat_operation_receipts
    where user_id=actor and operation_id=p_operation_id for update;
  if found then
    if prior.payload_hash <> payload_hash_value or prior.chat_id <> p_chat_id or prior.kind <> p_kind then
      raise exception 'operation_id_reused_with_different_payload';
    end if;
    return prior.result;
  end if;

  if p_kind in ('edit','delete','reaction','pin') then
    select * into target_message from public.messages where id=(p_payload->>'message_id')::uuid and chat_id=p_chat_id for update;
    if not found then raise exception 'message_not_found'; end if;
    if p_base_revision is not null and p_base_revision <> target_message.revision then
      result_json := jsonb_build_object('status','conflict','current_revision',target_message.revision);
    else
      case p_kind
        when 'edit' then
          if target_message.sender_id <> actor then raise exception 'message_edit_forbidden'; end if;
          if length(trim(coalesce(p_payload->>'body',''))) not between 1 and 20000 then raise exception 'invalid_message_body'; end if;
          update public.messages set body=p_payload->>'body',edited_at=now() where id=target_message.id;
        when 'delete' then
          if target_message.sender_id <> actor then raise exception 'message_delete_forbidden'; end if;
          update public.messages set body='Сообщение удалено',deleted_at=coalesce(deleted_at,now()) where id=target_message.id;
        when 'reaction' then
          if length(coalesce(p_payload->>'emoji','')) not between 1 and 16 then raise exception 'invalid_reaction'; end if;
          if coalesce((p_payload->>'desired')::boolean,false) then
            insert into public.message_reactions(message_id,user_id,reaction) values(target_message.id,actor,p_payload->>'emoji') on conflict do nothing;
          else
            delete from public.message_reactions where message_id=target_message.id and user_id=actor and reaction=p_payload->>'emoji';
          end if;
        when 'pin' then
          if coalesce((p_payload->>'pinned')::boolean,false) then
            insert into public.pinned_messages(chat_id,message_id,pinned_by) values(p_chat_id,target_message.id,actor) on conflict(message_id) do nothing;
          else
            delete from public.pinned_messages where chat_id=p_chat_id and message_id=target_message.id and (pinned_by=actor or exists(select 1 from public.chat_members cm where cm.chat_id=p_chat_id and cm.user_id=actor and cm.role in ('owner','admin')));
          end if;
      end case;
      update public.chats set sync_revision=sync_revision+1 where id=p_chat_id returning sync_revision into current_revision;
      result_json := jsonb_build_object('status','applied','revision',current_revision,'message_revision',(select revision from public.messages where id=target_message.id));
    end if;
  elsif p_base_revision is not null and p_base_revision <> current_revision then
    result_json := jsonb_build_object('status','conflict','current_revision',current_revision);
  else
    case p_kind
      when 'group_member_role' then
        target_user := nullif(p_payload->>'target_user_id','')::uuid;
        role_value := p_payload->>'role';
        perform public.set_group_member_role(p_chat_id,target_user,role_value);
      when 'group_member_remove' then
        target_user := nullif(p_payload->>'target_user_id','')::uuid;
        perform public.remove_group_member(p_chat_id,target_user);
      when 'group_rename' then
        perform public.rename_group(p_chat_id,coalesce(p_payload->>'title',''));
      when 'group_permissions' then
        perform public.update_group_permissions_v2(
          p_chat_id,
          coalesce((p_payload->>'members_can_send')::boolean,true),
          coalesce((p_payload->>'admins_can_edit_info')::boolean,true),
          coalesce((p_payload->>'admins_can_pin')::boolean,true),
          coalesce((p_payload->>'members_can_send_media')::boolean,true),
          coalesce((p_payload->>'members_can_create_topics')::boolean,true),
          coalesce((p_payload->>'members_can_invite')::boolean,false),
          coalesce((p_payload->>'require_join_approval')::boolean,false),
          coalesce((p_payload->>'slow_mode_seconds')::integer,0),
          coalesce((p_payload->>'max_messages_per_10s')::integer,8),
          coalesce((p_payload->>'anti_spam_enabled')::boolean,true)
        );
      when 'group_invite_revoke' then
        perform public.revoke_group_invite_link(p_chat_id,(p_payload->>'invite_id')::uuid);
      when 'retention_policy' then
        if (p_payload->>'ttl_seconds')::integer not in (0,3600,86400,604800,2592000) then raise exception 'invalid_retention_ttl'; end if;
        if coalesce(p_payload->>'start_from','after_read') not in ('after_send','after_read') then raise exception 'invalid_retention_mode'; end if;
        if coalesce(p_payload->>'category','all')='all' then
          insert into public.chat_retention_settings(chat_id,changed_by,ttl_seconds,start_from,excluded_sender_ids)
            values(p_chat_id,actor,(p_payload->>'ttl_seconds')::integer,coalesce(p_payload->>'start_from','after_read'),
              coalesce(array(select jsonb_array_elements_text(coalesce(p_payload->'excluded_sender_ids','[]'::jsonb))::uuid),'{}'))
          on conflict(chat_id) do update set changed_by=actor,ttl_seconds=excluded.ttl_seconds,start_from=excluded.start_from,
            excluded_sender_ids=excluded.excluded_sender_ids,updated_at=now();
        else
          if p_payload->>'category' not in ('text','media','voice','file','sticker') then raise exception 'invalid_retention_category'; end if;
          insert into public.chat_retention_category_settings(chat_id,category,ttl_seconds,start_from,excluded_sender_ids,updated_by)
            values(p_chat_id,p_payload->>'category',(p_payload->>'ttl_seconds')::integer,coalesce(p_payload->>'start_from','after_read'),
              coalesce(array(select jsonb_array_elements_text(coalesce(p_payload->'excluded_sender_ids','[]'::jsonb))::uuid),'{}'),actor)
          on conflict(chat_id,category) do update set ttl_seconds=excluded.ttl_seconds,start_from=excluded.start_from,
            excluded_sender_ids=excluded.excluded_sender_ids,updated_by=actor,updated_at=now();
        end if;
      when 'chat_settings' then
        insert into public.chat_user_settings(user_id,chat_id,is_archived,is_favorite,is_pinned,folder_name)
        values(actor,p_chat_id,coalesce((p_payload->>'is_archived')::boolean,false),
          coalesce((p_payload->>'is_favorite')::boolean,false),coalesce((p_payload->>'is_pinned')::boolean,false),
          nullif(left(trim(coalesce(p_payload->>'folder_name','')),32),''))
        on conflict(user_id,chat_id) do update set is_archived=excluded.is_archived,
          is_favorite=excluded.is_favorite,is_pinned=excluded.is_pinned,folder_name=excluded.folder_name;
    end case;
    update public.chats set sync_revision=sync_revision+1 where id=p_chat_id returning sync_revision into current_revision;
    result_json := jsonb_build_object('status','applied','revision',current_revision);
  end if;

  insert into public.chat_operation_receipts(user_id,operation_id,chat_id,kind,payload_hash,result)
    values(actor,p_operation_id,p_chat_id,p_kind,payload_hash_value,result_json);
  return result_json;
end; $$;
revoke all on function public.apply_offline_chat_operation(uuid,uuid,text,jsonb,bigint) from public,anon;
grant execute on function public.apply_offline_chat_operation(uuid,uuid,text,jsonb,bigint) to authenticated;

-- ---------------------------------------------------------------------------
-- 2) Compare-and-set for encrypted cross-device drafts.
-- ---------------------------------------------------------------------------
create or replace function public.upsert_chat_draft_cas(
  p_chat_id uuid,p_device_id text,p_base_revision bigint,p_new_revision bigint,
  p_encrypted_payload text,p_payload_hash text
) returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare current_revision bigint; current_hash text;
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;
  if length(p_device_id) not between 8 and 128 or p_new_revision<=0 or p_base_revision<0
    or length(p_encrypted_payload) not between 1 and 65536 or length(p_payload_hash)<>64 then raise exception 'invalid_draft'; end if;
  select revision,payload_hash into current_revision,current_hash from public.chat_drafts
    where user_id=auth.uid() and chat_id=p_chat_id for update;
  if not found then
    if p_base_revision<>0 then return jsonb_build_object('status','conflict','current_revision',0); end if;
    insert into public.chat_drafts(user_id,chat_id,device_id,revision,encrypted_payload,payload_hash)
      values(auth.uid(),p_chat_id,p_device_id,p_new_revision,p_encrypted_payload,p_payload_hash);
    return jsonb_build_object('status','applied','revision',p_new_revision);
  end if;
  if current_revision<>p_base_revision then
    return jsonb_build_object('status','conflict','current_revision',current_revision,'current_hash',current_hash);
  end if;
  update public.chat_drafts set device_id=p_device_id,revision=p_new_revision,
    encrypted_payload=p_encrypted_payload,payload_hash=p_payload_hash,updated_at=now()
    where user_id=auth.uid() and chat_id=p_chat_id;
  return jsonb_build_object('status','applied','revision',p_new_revision);
end; $$;
revoke all on function public.upsert_chat_draft_cas(uuid,text,bigint,bigint,text,text) from public,anon;
grant execute on function public.upsert_chat_draft_cas(uuid,text,bigint,bigint,text,text) to authenticated;

create or replace function public.delete_own_chat_draft(p_chat_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;
  delete from public.chat_drafts where user_id=auth.uid() and chat_id=p_chat_id;
  return true;
end; $$;
revoke all on function public.delete_own_chat_draft(uuid) from public,anon;
grant execute on function public.delete_own_chat_draft(uuid) to authenticated;

-- ---------------------------------------------------------------------------
-- 3) View-once media. A recipient can claim one short viewing lease per message.
-- ---------------------------------------------------------------------------
create table if not exists public.message_view_once_receipts (
  message_id uuid not null references public.messages(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  opened_at timestamptz not null default now(),
  access_expires_at timestamptz not null,
  primary key(message_id,user_id),
  check(access_expires_at > opened_at and access_expires_at <= opened_at + interval '2 minutes')
);
create index if not exists message_view_once_expiry_idx on public.message_view_once_receipts(access_expires_at);
alter table public.message_view_once_receipts enable row level security;
revoke all on public.message_view_once_receipts from public,anon,authenticated;

create or replace function public.claim_view_once_message(p_message_id uuid)
returns jsonb language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare msg public.messages%rowtype; lease timestamptz;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  select * into msg from public.messages where id=p_message_id for update;
  if not found or not public.is_chat_member(msg.chat_id) or not msg.view_once or msg.deleted_at is not null then
    raise exception 'view_once_unavailable';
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
revoke all on function public.claim_view_once_message(uuid) from public,anon;
grant execute on function public.claim_view_once_message(uuid) to authenticated;

create or replace function public.can_read_pulse_media_path(p_path text)
returns boolean language sql stable security definer set search_path=public,auth,pg_temp as $$
  select auth.uid() is not null and exists(
    select 1 from public.message_attachments a
    join public.messages m on m.id=a.message_id
    join public.chat_members cm on cm.chat_id=m.chat_id and cm.user_id=auth.uid()
    where a.storage_path=p_path
      and not exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=m.chat_id and e.state='active')
      and (not m.view_once or m.sender_id=auth.uid() or exists(
        select 1 from public.message_view_once_receipts r
        where r.message_id=m.id and r.user_id=auth.uid() and r.access_expires_at>now()
      ))
  );
$$;
revoke all on function public.can_read_pulse_media_path(text) from public,anon;
grant execute on function public.can_read_pulse_media_path(text) to authenticated;
drop policy if exists pulse_media_read_members on storage.objects;
create policy pulse_media_read_members on storage.objects for select to authenticated
using(bucket_id='pulse-media' and public.can_read_pulse_media_path(name));

-- Keep view-once media on a cleanup queue; deleting the DB row alone does not remove Storage bytes.
create or replace function public.enqueue_expired_message_media()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if old.view_once or (old.expires_at is not null and old.expires_at<=now())
     or (old.view_once_deadline is not null and old.view_once_deadline<=now()) then
    insert into public.expired_media_cleanup(storage_path,bucket_id)
      select a.storage_path,'pulse-media' from public.message_attachments a where a.message_id=old.id
      on conflict(bucket_id,storage_path) do nothing;
  end if;
  return old;
end; $$;
drop trigger if exists messages_enqueue_expired_media on public.messages;
create trigger messages_enqueue_expired_media before delete on public.messages
for each row execute function public.enqueue_expired_message_media();

create or replace function public.purge_expired_messages(p_limit integer default 1000)
returns integer language plpgsql security definer set search_path=public,pg_temp as $$
declare affected integer;
begin
  with doomed as (
    select id from public.messages
    where (expires_at is not null and expires_at<=now())
       or (view_once and view_once_deadline is not null and view_once_deadline<=now())
       or (view_once and view_once_deadline is null and created_at<=now()-interval '7 days'
           and not exists(select 1 from public.chat_members cm where cm.chat_id=messages.chat_id and cm.user_id<>messages.sender_id
             and not exists(select 1 from public.message_view_once_receipts r where r.message_id=messages.id and r.user_id=cm.user_id)))
    order by coalesce(expires_at,view_once_deadline,created_at)
    limit greatest(1,least(p_limit,10000)) for update skip locked
  ), deleted as (delete from public.messages m using doomed d where m.id=d.id returning 1)
  select count(*) into affected from deleted;
  return affected;
end; $$;
revoke all on function public.purge_expired_messages(integer) from public,anon,authenticated;
grant execute on function public.purge_expired_messages(integer) to service_role;

-- ---------------------------------------------------------------------------
-- 4) Category-based retention and exceptions.
-- ---------------------------------------------------------------------------
alter table public.chat_retention_settings
  add column if not exists excluded_sender_ids uuid[] not null default '{}',
  add column if not exists exclude_pinned boolean not null default false;

create table if not exists public.chat_retention_category_settings (
  chat_id uuid not null references public.chats(id) on delete cascade,
  category text not null check(category in ('text','media','voice','file','sticker')),
  ttl_seconds integer not null check(ttl_seconds in (0,3600,86400,604800,2592000)),
  start_from text not null default 'after_read' check(start_from in ('after_send','after_read')),
  excluded_sender_ids uuid[] not null default '{}',
  updated_by uuid not null references auth.users(id),
  updated_at timestamptz not null default now(),
  primary key(chat_id,category)
);
alter table public.chat_retention_category_settings enable row level security;
drop policy if exists chat_retention_category_read_member on public.chat_retention_category_settings;
create policy chat_retention_category_read_member on public.chat_retention_category_settings for select to authenticated using(public.is_chat_member(chat_id));
revoke all on public.chat_retention_category_settings from anon;
grant select on public.chat_retention_category_settings to authenticated;

create or replace function public.update_chat_retention_category(
  p_chat_id uuid,p_category text,p_ttl_seconds integer,p_start_from text,p_excluded_sender_ids uuid[] default '{}'
) returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare actor_role text;
begin
  if auth.uid() is null or not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member'; end if;
  select role into actor_role from public.chat_members where chat_id=p_chat_id and user_id=auth.uid();
  if actor_role not in ('owner','admin','member') then raise exception 'not_authorized'; end if;
  if p_category not in ('text','media','voice','file','sticker') or p_ttl_seconds not in (0,3600,86400,604800,2592000)
    or p_start_from not in ('after_send','after_read') or coalesce(array_length(p_excluded_sender_ids,1),0)>100 then
    raise exception 'invalid_retention_category'; end if;
  insert into public.chat_retention_category_settings(chat_id,category,ttl_seconds,start_from,excluded_sender_ids,updated_by)
    values(p_chat_id,p_category,p_ttl_seconds,p_start_from,coalesce(p_excluded_sender_ids,'{}'),auth.uid())
  on conflict(chat_id,category) do update set ttl_seconds=excluded.ttl_seconds,start_from=excluded.start_from,
    excluded_sender_ids=excluded.excluded_sender_ids,updated_by=auth.uid(),updated_at=now();
  update public.chats set sync_revision=sync_revision+1 where id=p_chat_id;
  return true;
end; $$;
revoke all on function public.update_chat_retention_category(uuid,text,integer,text,uuid[]) from public,anon;
grant execute on function public.update_chat_retention_category(uuid,text,integer,text,uuid[]) to authenticated;

create or replace function public.apply_message_retention_before_insert()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare base_row public.chat_retention_settings%rowtype; category_row public.chat_retention_category_settings%rowtype;
  category_value text; ttl integer; start_mode text; excluded uuid[]; skip_pinned boolean;
begin
  category_value := case when new.message_type='voice' then 'voice'
    when new.message_type in ('image','video','album','audio') then 'media'
    when new.message_type='sticker' then 'sticker'
    when new.message_type='file' then 'file' else 'text' end;
  select * into base_row from public.chat_retention_settings where chat_id=new.chat_id;
  select * into category_row from public.chat_retention_category_settings where chat_id=new.chat_id and category=category_value;
  ttl := coalesce(category_row.ttl_seconds,base_row.ttl_seconds,0);
  start_mode := coalesce(category_row.start_from,base_row.start_from,'after_read');
  excluded := coalesce(category_row.excluded_sender_ids,base_row.excluded_sender_ids,'{}');
  skip_pinned := coalesce(base_row.exclude_pinned,false);
  if new.view_once and new.view_once_deadline is null then
    new.view_once_deadline := coalesce(new.created_at,now()) + interval '7 days';
  end if;
  if ttl>0 and start_mode='after_send' and not (new.sender_id=any(excluded)) and not skip_pinned then
    new.expires_at := coalesce(new.expires_at,now()+make_interval(secs=>ttl));
  end if;
  return new;
end; $$;
drop trigger if exists messages_apply_retention on public.messages;
create trigger messages_apply_retention before insert on public.messages
for each row execute function public.apply_message_retention_before_insert();

create or replace function public.start_message_retention_after_read()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare msg public.messages%rowtype; base_row public.chat_retention_settings%rowtype;
  category_row public.chat_retention_category_settings%rowtype; category_value text; ttl integer; start_mode text; excluded uuid[]; skip_pinned boolean;
begin
  if old.read_at is null and new.read_at is not null then
    select * into msg from public.messages where id=new.message_id;
    if not found then return new; end if;
    category_value := case when msg.message_type='voice' then 'voice'
      when msg.message_type in ('image','video','album','audio') then 'media'
      when msg.message_type='sticker' then 'sticker'
      when msg.message_type='file' then 'file' else 'text' end;
    select * into base_row from public.chat_retention_settings where chat_id=msg.chat_id;
    select * into category_row from public.chat_retention_category_settings where chat_id=msg.chat_id and category=category_value;
    ttl := coalesce(category_row.ttl_seconds,base_row.ttl_seconds,0);
    start_mode := coalesce(category_row.start_from,base_row.start_from,'after_read');
    excluded := coalesce(category_row.excluded_sender_ids,base_row.excluded_sender_ids,'{}');
    skip_pinned := coalesce(base_row.exclude_pinned,false);
    if ttl>0 and start_mode='after_read' and not (msg.sender_id=any(excluded))
       and (not skip_pinned or not exists(select 1 from public.pinned_messages p where p.message_id=msg.id)) then
      update public.messages set expires_at=coalesce(expires_at,now()+make_interval(secs=>ttl)) where id=msg.id;
    end if;
  end if;
  return new;
end; $$;
drop trigger if exists message_receipts_start_retention on public.message_receipts;
create trigger message_receipts_start_retention after update of read_at on public.message_receipts
for each row execute function public.start_message_retention_after_read();

comment on table public.chat_operation_receipts is 'Idempotency ledger for durable offline group/chat mutations; never stores credentials.';
comment on table public.message_view_once_receipts is 'One-time media access leases. Client-side screenshot prevention is best-effort only.';
comment on table public.chat_retention_category_settings is 'Per-chat TTL by content category with sender exclusions. TTL is deletion policy, not a guarantee against prior copies.';


-- ---------------------------------------------------------------------------
-- 5) Imported backup conversations are isolated, read-only archive copies.
-- ---------------------------------------------------------------------------
alter table public.chats add column if not exists is_backup_archive boolean not null default false;
alter table public.messages add column if not exists archived_sender_name text;
alter table public.messages add column if not exists archived_reactions jsonb not null default '[]'::jsonb;
alter table public.messages add column if not exists is_archive_import boolean not null default false;

alter table public.chats add column if not exists archived_member_labels jsonb not null default '[]'::jsonb;

create or replace function public.block_writes_to_backup_archives()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare target_chat uuid;
begin
  target_chat := case when tg_op='DELETE' then old.chat_id else new.chat_id end;
  if auth.uid() is not null and exists(select 1 from public.chats c where c.id=target_chat and c.is_backup_archive) then
    raise exception 'backup_archive_read_only';
  end if;
  if tg_op='DELETE' then return old; else return new; end if;
end; $$;
drop trigger if exists messages_no_write_backup_archive on public.messages;
create trigger messages_no_write_backup_archive before insert or update or delete on public.messages
for each row execute function public.block_writes_to_backup_archives();

-- Private per-user staging area for authenticated restore. Edge Function moves every object
-- into its final private bucket and removes staging bytes after a successful import.
insert into storage.buckets(id,name,public,file_size_limit)
values('pulse-backup-staging','pulse-backup-staging',false,262144000)
on conflict(id) do update set public=false,file_size_limit=262144000;
drop policy if exists pulse_backup_staging_owner_insert on storage.objects;
create policy pulse_backup_staging_owner_insert on storage.objects for insert to authenticated
with check(bucket_id='pulse-backup-staging' and (storage.foldername(name))[1]=auth.uid()::text);
drop policy if exists pulse_backup_staging_owner_read on storage.objects;
create policy pulse_backup_staging_owner_read on storage.objects for select to authenticated
using(bucket_id='pulse-backup-staging' and (storage.foldername(name))[1]=auth.uid()::text);
drop policy if exists pulse_backup_staging_owner_delete on storage.objects;
create policy pulse_backup_staging_owner_delete on storage.objects for delete to authenticated
using(bucket_id='pulse-backup-staging' and (storage.foldername(name))[1]=auth.uid()::text);
revoke all on function public.block_writes_to_backup_archives() from public,anon,authenticated;

comment on column public.chats.archived_member_labels is 'Non-auth display-name/role snapshots for members of imported read-only backup chats.';
comment on column public.chats.is_backup_archive is 'Read-only imported conversation created from a portable backup; it is not a live group and has one owner only.';
comment on column public.messages.is_archive_import is 'Historical record imported from a backup; sender identity is represented by archived_sender_name rather than a foreign auth user id.';
comment on column public.messages.view_once_deadline is 'View-once server-side expiry. Clients cannot guarantee against copies made before expiry.';

-- Idempotent, retryable full-account restore jobs. A failed transfer can be cleaned
-- and replayed without silently creating multiple archive copies.
alter table public.chats add column if not exists backup_restore_id uuid;
alter table public.chats add column if not exists backup_source_chat_id text;
create index if not exists chats_backup_restore_owner_idx
  on public.chats(created_by,backup_restore_id) where is_backup_archive and backup_restore_id is not null;

create table if not exists public.account_backup_restore_jobs (
  user_id uuid not null references auth.users(id) on delete cascade,
  restore_id uuid not null,
  status text not null check(status in ('started','failed','completed')),
  result jsonb,
  error_code text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  primary key(user_id,restore_id)
);
alter table public.account_backup_restore_jobs enable row level security;
revoke all on public.account_backup_restore_jobs from public,anon,authenticated;
grant select,insert,update,delete on public.account_backup_restore_jobs to service_role;
comment on table public.account_backup_restore_jobs is 'Service-role only idempotency ledger for portable archive restore attempts.';

-- Keep chat-level optimistic versions current for every online/offline mutation path,
-- not only the new operation RPC. This lets clients detect changes performed elsewhere.
create or replace function public.bump_chat_sync_revision_from_row()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare target_chat uuid;
begin
  target_chat := case when tg_op='DELETE' then old.chat_id else new.chat_id end;
  if target_chat is not null then
    update public.chats set sync_revision=sync_revision+1 where id=target_chat;
  end if;
  if tg_op='DELETE' then return old; else return new; end if;
end; $$;

create or replace function public.bump_chat_sync_revision_on_chat_update()
returns trigger language plpgsql set search_path=public,pg_temp as $$
begin
  if row(new.title,new.type) is distinct from row(old.title,old.type) then
    new.sync_revision := greatest(coalesce(old.sync_revision,1)+1,coalesce(new.sync_revision,1));
  end if;
  return new;
end; $$;
drop trigger if exists chats_bump_sync_revision on public.chats;
create trigger chats_bump_sync_revision before update on public.chats
for each row execute function public.bump_chat_sync_revision_on_chat_update();

drop trigger if exists chat_members_bump_sync_revision on public.chat_members;
create trigger chat_members_bump_sync_revision after insert or update or delete on public.chat_members
for each row execute function public.bump_chat_sync_revision_from_row();
drop trigger if exists chat_group_settings_bump_sync_revision on public.chat_group_settings;
create trigger chat_group_settings_bump_sync_revision after insert or update or delete on public.chat_group_settings
for each row execute function public.bump_chat_sync_revision_from_row();
drop trigger if exists group_member_permission_overrides_bump_sync_revision on public.group_member_permission_overrides;
create trigger group_member_permission_overrides_bump_sync_revision after insert or update or delete on public.group_member_permission_overrides
for each row execute function public.bump_chat_sync_revision_from_row();
drop trigger if exists group_member_restrictions_bump_sync_revision on public.group_member_restrictions;
create trigger group_member_restrictions_bump_sync_revision after insert or update or delete on public.group_member_restrictions
for each row execute function public.bump_chat_sync_revision_from_row();
drop trigger if exists chat_retention_settings_bump_sync_revision on public.chat_retention_settings;
create trigger chat_retention_settings_bump_sync_revision after insert or update or delete on public.chat_retention_settings
for each row execute function public.bump_chat_sync_revision_from_row();
drop trigger if exists chat_retention_category_settings_bump_sync_revision on public.chat_retention_category_settings;
create trigger chat_retention_category_settings_bump_sync_revision after insert or update or delete on public.chat_retention_category_settings
for each row execute function public.bump_chat_sync_revision_from_row();
revoke all on function public.bump_chat_sync_revision_from_row() from public,anon,authenticated;
revoke all on function public.bump_chat_sync_revision_on_chat_update() from public,anon,authenticated;
