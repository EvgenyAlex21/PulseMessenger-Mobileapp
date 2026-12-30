-- Pulse Messenger 4.54.0 — business workspace, commerce, analytics and portable history import.
-- Run after all migrations bundled with 4.53.0. No PSP credentials or service_role secrets belong in Android.

create extension if not exists pgcrypto;

-- -----------------------------------------------------------------------------
-- 4.14 Business workspace
-- -----------------------------------------------------------------------------
create table if not exists public.business_profiles (
  id uuid primary key default gen_random_uuid(),
  owner_id uuid not null unique references auth.users(id) on delete cascade,
  public_name text not null check (char_length(btrim(public_name)) between 2 and 100),
  description text not null default '' check (char_length(description) <= 2000),
  email text not null default '' check (char_length(email) <= 254),
  phone text not null default '' check (char_length(phone) <= 40),
  website text not null default '' check (char_length(website) <= 500),
  timezone text not null default 'UTC' check (char_length(timezone) between 1 and 80),
  currency text not null default 'EUR' check (currency ~ '^[A-Z]{3}$'),
  is_published boolean not null default false,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.business_members (
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null check (role in ('owner','admin','operator','analyst')),
  invited_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now(),
  primary key (business_id,user_id)
);

create or replace function public.is_business_member(p_business_id uuid, p_min_role text default 'operator')
returns boolean language sql stable security definer set search_path=public,auth,pg_temp as $$
  select exists (
    select 1 from public.business_members m
    where m.business_id=p_business_id and m.user_id=auth.uid()
      and case p_min_role
        when 'owner' then m.role='owner'
        when 'admin' then m.role in ('owner','admin')
        when 'analyst' then m.role in ('owner','admin','analyst')
        else m.role in ('owner','admin','operator')
      end
  );
$$;

create or replace function public.add_business_owner_member()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
begin
  insert into public.business_members(business_id,user_id,role)
  values(new.id,new.owner_id,'owner') on conflict(business_id,user_id) do update set role='owner';
  return new;
end; $$;
drop trigger if exists business_profiles_add_owner on public.business_profiles;
create trigger business_profiles_add_owner after insert on public.business_profiles
for each row execute function public.add_business_owner_member();

create table if not exists public.business_hours (
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  weekday smallint not null check (weekday between 0 and 6),
  opens_at time,
  closes_at time,
  is_closed boolean not null default false,
  primary key (business_id,weekday),
  check (is_closed or (opens_at is not null and closes_at is not null and opens_at<>closes_at))
);

create or replace function public.save_business_hours(p_business_id uuid,p_rows jsonb)
returns boolean language plpgsql security invoker set search_path=public,auth,pg_temp as $$
declare row_value jsonb; day_value integer; open_value time; close_value time; closed_value boolean;
begin
  if not public.is_business_member(p_business_id,'admin') then raise exception 'business_access_denied' using errcode='42501'; end if;
  if jsonb_typeof(p_rows)<>'array' or jsonb_array_length(p_rows)<>7 then raise exception 'invalid_business_hours'; end if;
  for row_value in select * from jsonb_array_elements(p_rows) loop
    day_value := (row_value->>'weekday')::integer;
    if day_value not between 0 and 6 then raise exception 'invalid_weekday'; end if;
    closed_value := coalesce((row_value->>'is_closed')::boolean,false);
    open_value := nullif(row_value->>'opens_at','')::time;
    close_value := nullif(row_value->>'closes_at','')::time;
    if not closed_value and (open_value is null or close_value is null or open_value=close_value) then raise exception 'invalid_opening_hours'; end if;
    insert into public.business_hours(business_id,weekday,opens_at,closes_at,is_closed)
    values(p_business_id,day_value,open_value,close_value,closed_value)
    on conflict(business_id,weekday) do update set opens_at=excluded.opens_at,closes_at=excluded.closes_at,is_closed=excluded.is_closed;
  end loop;
  return true;
end; $$;

create table if not exists public.business_products (
  id uuid primary key default gen_random_uuid(),
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  title text not null check (char_length(btrim(title)) between 1 and 120),
  description text not null default '' check (char_length(description)<=4000),
  product_type text not null default 'service' check (product_type in ('physical','digital','subscription','service')),
  price_minor bigint not null check (price_minor between 0 and 1000000000),
  currency text not null check (currency ~ '^[A-Z]{3}$'),
  billing_interval text check (billing_interval is null or billing_interval in ('week','month','year')),
  digital_storage_path text,
  inventory_count integer check (inventory_count is null or inventory_count>=0),
  is_active boolean not null default true,
  is_public boolean not null default false,
  sort_order integer not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  check ((product_type='subscription')=(billing_interval is not null))
);
create index if not exists business_products_public_idx on public.business_products(business_id,is_public,is_active,sort_order);

create table if not exists public.business_quick_replies (
  id uuid primary key default gen_random_uuid(),
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  shortcut text not null check (shortcut ~ '^/[a-zA-Z0-9_]{1,32}$'),
  title text not null check (char_length(title) between 1 and 80),
  body text not null check (char_length(body) between 1 and 4000),
  created_by uuid not null references auth.users(id),
  updated_at timestamptz not null default now(),
  unique(business_id,shortcut)
);

create table if not exists public.business_auto_replies (
  id uuid primary key default gen_random_uuid(),
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  trigger_type text not null check (trigger_type in ('welcome','away','keyword')),
  keyword text not null default '' check (char_length(keyword)<=100),
  body text not null check (char_length(body) between 1 and 4000),
  enabled boolean not null default false,
  active_from time,
  active_until time,
  weekdays smallint[] not null default array[0,1,2,3,4,5,6]::smallint[],
  updated_at timestamptz not null default now(),
  check (trigger_type<>'keyword' or char_length(btrim(keyword))>0)
);

create table if not exists public.business_chat_links (
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  customer_id uuid not null references auth.users(id) on delete cascade,
  linked_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  primary key(business_id,chat_id),
  check(customer_id<>linked_by)
);

create table if not exists public.business_labels (
  id uuid primary key default gen_random_uuid(),
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  name text not null check (char_length(btrim(name)) between 1 and 40),
  color text not null default '#64748B' check (color ~ '^#[0-9A-Fa-f]{6}$'),
  created_at timestamptz not null default now(),
  unique(business_id,name)
);

create table if not exists public.business_chat_labels (
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  label_id uuid not null references public.business_labels(id) on delete cascade,
  assigned_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  primary key(business_id,chat_id,label_id)
);

create table if not exists public.business_assignments (
  id uuid primary key default gen_random_uuid(),
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  chat_id uuid not null references public.chats(id) on delete cascade,
  operator_id uuid references auth.users(id) on delete set null,
  status text not null default 'open' check (status in ('open','pending','resolved','closed')),
  priority smallint not null default 2 check (priority between 1 and 3),
  assigned_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique(business_id,chat_id)
);

create table if not exists public.business_templates (
  id uuid primary key default gen_random_uuid(),
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  name text not null check(char_length(name) between 1 and 100),
  locale text not null default 'ru' check(char_length(locale)<=16),
  body text not null check(char_length(body) between 1 and 4000),
  category text not null default 'utility' check(category in ('utility','marketing','authentication')),
  status text not null default 'draft' check(status in ('draft','pending_review','approved','rejected')),
  provider_template_id text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.business_crm_connections (
  id uuid primary key default gen_random_uuid(),
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  name text not null check(char_length(name) between 1 and 100),
  endpoint_url text not null check(endpoint_url ~ '^https://'),
  enabled boolean not null default false,
  event_types text[] not null default array['conversation.created','conversation.assigned','conversation.resolved']::text[],
  created_by uuid not null references auth.users(id),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.business_api_keys (
  id uuid primary key default gen_random_uuid(),
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  key_hash text not null unique check(char_length(key_hash)=64),
  key_prefix text not null check(char_length(key_prefix) between 8 and 24),
  scopes text[] not null default array['business.read']::text[],
  created_by uuid not null references auth.users(id),
  last_used_at timestamptz,
  revoked_at timestamptz,
  created_at timestamptz not null default now()
);

create table if not exists public.business_events (
  id uuid primary key default gen_random_uuid(),
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  event_key text not null,
  event_type text not null check(event_type in ('profile_view','product_view','conversation_created','conversation_assigned','conversation_resolved','order_created','payment_succeeded','message_sent','api_call')),
  entity_id uuid,
  actor_id uuid references auth.users(id) on delete set null,
  value_minor bigint not null default 0 check(value_minor>=0),
  currency text not null default 'EUR' check(currency ~ '^[A-Z]{3}$'),
  metadata jsonb not null default '{}'::jsonb check(octet_length(metadata::text)<=8192),
  created_at timestamptz not null default now(),
  unique(business_id,event_key)
);
create index if not exists business_events_analytics_idx on public.business_events(business_id,created_at,event_type);

create table if not exists public.business_auto_reply_events (
  rule_id uuid not null references public.business_auto_replies(id) on delete cascade,
  inbound_message_id uuid not null references public.messages(id) on delete cascade,
  reply_message_id uuid references public.messages(id) on delete set null,
  created_at timestamptz not null default now(),
  primary key(rule_id,inbound_message_id)
);
revoke all on public.business_auto_reply_events from anon,authenticated;

create or replace function public.apply_business_auto_reply()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare link_row public.business_chat_links%rowtype; biz public.business_profiles%rowtype;
  local_now timestamp; day_value smallint; hours_row public.business_hours%rowtype; out_of_hours boolean:=false;
  chosen public.business_auto_replies%rowtype; reply_id uuid; first_inbound boolean;
begin
  if new.sender_id is null or new.body is null or new.message_type<>'text' or new.is_archive_import then return new; end if;
  select * into link_row from public.business_chat_links l where l.chat_id=new.chat_id limit 1;
  if not found or new.sender_id=link_row.customer_id then
    -- Customer messages are the only trigger source; linked_by/owner replies must not recurse.
    if not found then return new; end if;
  end if;
  if new.sender_id<>link_row.customer_id then return new; end if;
  select * into biz from public.business_profiles b where b.id=link_row.business_id;
  if not found then return new; end if;
  local_now := new.created_at at time zone biz.timezone;
  day_value := extract(dow from local_now)::smallint;
  select * into hours_row from public.business_hours h where h.business_id=biz.id and h.weekday=day_value;
  out_of_hours := not found or hours_row.is_closed or local_now::time < hours_row.opens_at or local_now::time >= hours_row.closes_at;
  select * into chosen from public.business_auto_replies r
  where r.business_id=biz.id and r.enabled
    and (r.weekdays is null or day_value=any(r.weekdays))
    and ((r.trigger_type='welcome' and not exists(select 1 from public.messages m where m.chat_id=new.chat_id and m.sender_id=link_row.customer_id and m.id<>new.id and m.created_at<new.created_at))
      or (r.trigger_type='away' and out_of_hours)
      or (r.trigger_type='keyword' and length(r.keyword)>0 and position(lower(r.keyword) in lower(new.body))>0))
  order by case r.trigger_type when 'welcome' then 1 when 'away' then 2 else 3 end, r.updated_at desc
  limit 1;
  if not found then return new; end if;
  insert into public.business_auto_reply_events(rule_id,inbound_message_id)
  values(chosen.id,new.id) on conflict do nothing;
  if not found then return new; end if;
  insert into public.messages(chat_id,sender_id,body,message_type,created_at)
  values(new.chat_id,biz.owner_id,chosen.body,'text',now()) returning id into reply_id;
  update public.business_auto_reply_events set reply_message_id=reply_id where rule_id=chosen.id and inbound_message_id=new.id;
  insert into public.business_events(business_id,event_key,event_type,entity_id,actor_id,metadata)
  values(biz.id,'auto-reply:'||new.id::text,'message_sent',reply_id,biz.owner_id,jsonb_build_object('trigger',chosen.trigger_type))
  on conflict(business_id,event_key) do nothing;
  return new;
end; $$;
drop trigger if exists messages_business_auto_reply on public.messages;
create trigger messages_business_auto_reply after insert on public.messages
for each row execute function public.apply_business_auto_reply();

create table if not exists public.business_crm_delivery_jobs (
  id uuid primary key default gen_random_uuid(),
  connection_id uuid not null references public.business_crm_connections(id) on delete cascade,
  event_id uuid not null references public.business_events(id) on delete cascade,
  status text not null default 'pending' check(status in ('pending','processing','sent','failed')),
  attempts integer not null default 0 check(attempts between 0 and 20),
  available_at timestamptz not null default now(),
  locked_at timestamptz,
  last_error text,
  created_at timestamptz not null default now(),
  unique(connection_id,event_id)
);

create or replace function public.enqueue_business_crm_event()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  insert into public.business_crm_delivery_jobs(connection_id,event_id)
  select c.id,new.id from public.business_crm_connections c
  where c.business_id=new.business_id and c.enabled and new.event_type=any(c.event_types)
  on conflict(connection_id,event_id) do nothing;
  return new;
end; $$;
drop trigger if exists business_events_enqueue_crm on public.business_events;
create trigger business_events_enqueue_crm after insert on public.business_events
for each row execute function public.enqueue_business_crm_event();

-- -----------------------------------------------------------------------------
-- 4.15 Commerce and monetization. Checkout state is written only by trusted Edge Functions.
-- -----------------------------------------------------------------------------
create table if not exists public.commerce_payments (
  id uuid primary key default gen_random_uuid(),
  payer_id uuid not null references auth.users(id) on delete restrict,
  recipient_id uuid references auth.users(id) on delete set null,
  business_id uuid references public.business_profiles(id) on delete set null,
  product_id uuid references public.business_products(id) on delete set null,
  payment_type text not null check(payment_type in ('purchase','tip','subscription')),
  amount_minor bigint not null check(amount_minor between 1 and 1000000000),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  status text not null default 'created' check(status in ('created','pending','succeeded','failed','refunded','cancelled')),
  provider text not null default 'stripe',
  provider_session_id text unique,
  provider_payment_id text,
  idempotency_key uuid not null,
  description text not null default '' check(char_length(description)<=300),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique(payer_id,idempotency_key)
);
create index if not exists commerce_payments_payer_idx on public.commerce_payments(payer_id,created_at desc);
create index if not exists commerce_payments_recipient_idx on public.commerce_payments(recipient_id,created_at desc);

create table if not exists public.commerce_subscriptions (
  id uuid primary key default gen_random_uuid(),
  payment_id uuid not null references public.commerce_payments(id) on delete cascade,
  payer_id uuid not null references auth.users(id) on delete cascade,
  business_id uuid references public.business_profiles(id) on delete cascade,
  product_id uuid not null references public.business_products(id) on delete restrict,
  provider_subscription_id text unique,
  status text not null default 'incomplete' check(status in ('incomplete','active','past_due','cancelled','unpaid','trialing')),
  current_period_end timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.commerce_webhook_events (
  provider_event_id text primary key,
  event_type text not null,
  processed_at timestamptz not null default now(),
  payload_hash text not null check(char_length(payload_hash)=64)
);

create table if not exists public.creator_monetization (
  creator_id uuid primary key references auth.users(id) on delete cascade,
  enabled boolean not null default false,
  currency text not null default 'EUR' check(currency ~ '^[A-Z]{3}$'),
  min_tip_minor bigint not null default 100 check(min_tip_minor between 1 and 100000000),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- -----------------------------------------------------------------------------
-- 4.16 Analytics: event-level source of truth and permission-checked aggregate.
-- -----------------------------------------------------------------------------
create or replace function public.get_business_analytics(p_business_id uuid,p_days integer default 30)
returns jsonb language plpgsql stable security invoker set search_path=public,auth,pg_temp as $$
declare days_count integer:=greatest(1,least(coalesce(p_days,30),365));
  total_views bigint; total_conversations bigint; total_resolved bigint; total_orders bigint; total_revenue bigint;
  daily_rows jsonb;
begin
  if not public.is_business_member(p_business_id,'analyst') then raise exception 'business_access_denied' using errcode='42501'; end if;
  select count(*) filter(where event_type in ('profile_view','product_view')),
    count(*) filter(where event_type='conversation_created'),
    count(*) filter(where event_type='conversation_resolved'),
    count(*) filter(where event_type='order_created'),
    coalesce(sum(value_minor) filter(where event_type='payment_succeeded'),0)
  into total_views,total_conversations,total_resolved,total_orders,total_revenue
  from public.business_events where business_id=p_business_id and created_at>=now()-make_interval(days=>days_count);
  select coalesce(jsonb_agg(jsonb_build_object('day',d.day,'views',coalesce(v.views,0),'conversations',coalesce(v.conversations,0),
    'resolved',coalesce(v.resolved,0),'orders',coalesce(v.orders,0),'revenue_minor',coalesce(v.revenue,0)) order by d.day),'[]'::jsonb)
  into daily_rows
  from generate_series(current_date-(days_count-1),current_date,interval '1 day') as d(day)
  left join lateral (
    select count(*) filter(where e.event_type in ('profile_view','product_view')) as views,
      count(*) filter(where e.event_type='conversation_created') as conversations,
      count(*) filter(where e.event_type='conversation_resolved') as resolved,
      count(*) filter(where e.event_type='order_created') as orders,
      coalesce(sum(e.value_minor) filter(where e.event_type='payment_succeeded'),0) as revenue
    from public.business_events e where e.business_id=p_business_id and e.created_at>=d.day and e.created_at<d.day+interval '1 day'
  ) v on true;
  return jsonb_build_object('days',days_count,'views',total_views,'conversations',total_conversations,'resolved',total_resolved,
    'orders',total_orders,'revenue_minor',total_revenue,'daily',daily_rows);
end; $$;

create or replace function public.record_business_event(p_business_id uuid,p_event_type text,p_event_key text,p_entity_id uuid default null,p_value_minor bigint default 0,p_metadata jsonb default '{}'::jsonb)
returns uuid language plpgsql security invoker set search_path=public,auth,pg_temp as $$
declare result_id uuid;
begin
  if not public.is_business_member(p_business_id,'operator') then raise exception 'business_access_denied' using errcode='42501'; end if;
  if p_event_type not in ('profile_view','product_view','conversation_created','conversation_assigned','conversation_resolved','order_created','payment_succeeded','message_sent','api_call') then raise exception 'invalid_business_event'; end if;
  insert into public.business_events(business_id,event_key,event_type,entity_id,actor_id,value_minor,metadata)
  values(p_business_id,left(p_event_key,180),p_event_type,p_entity_id,auth.uid(),greatest(0,coalesce(p_value_minor,0)),coalesce(p_metadata,'{}'::jsonb))
  on conflict(business_id,event_key) do update set event_key=excluded.event_key
  returning id into result_id;
  return result_id;
end; $$;

-- -----------------------------------------------------------------------------
-- 4.17 Import jobs, source IDs, and media staging. Archive chats remain read-only.
-- -----------------------------------------------------------------------------
alter table public.chats add column if not exists import_source text;
alter table public.chats add column if not exists import_job_id uuid;
alter table public.messages add column if not exists source_message_id text;
create unique index if not exists messages_archive_source_id_idx
  on public.messages(chat_id,source_message_id) where is_archive_import and source_message_id is not null;

create table if not exists public.business_api_rate_limits (
  api_key_id uuid not null references public.business_api_keys(id) on delete cascade,
  window_start timestamptz not null,
  request_count integer not null default 0 check(request_count>=0),
  primary key(api_key_id,window_start)
);

create or replace function public.consume_business_api_rate_limit(p_api_key_id uuid,p_limit integer default 60)
returns boolean language plpgsql security definer set search_path=public,pg_temp as $$
declare bucket timestamptz:=date_trunc('minute',now()); current_count integer;
begin
  if p_limit not between 1 and 600 then return false; end if;
  insert into public.business_api_rate_limits(api_key_id,window_start,request_count)
  values(p_api_key_id,bucket,1) on conflict(api_key_id,window_start)
  do update set request_count=public.business_api_rate_limits.request_count+1
  returning request_count into current_count;
  delete from public.business_api_rate_limits where window_start<now()-interval '10 minutes';
  return current_count<=p_limit;
end; $$;

create table if not exists public.history_import_jobs (
  id uuid primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  source text not null check(source in ('telegram','whatsapp','vk','json')),
  status text not null default 'started' check(status in ('started','completed','failed')),
  imported_chats integer not null default 0,
  imported_messages integer not null default 0,
  imported_attachments integer not null default 0,
  missing_media integer not null default 0,
  result jsonb,
  error_code text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists history_import_jobs_owner_idx on public.history_import_jobs(user_id,created_at desc);

-- Private Storage staging. The Edge Function copies staged media into the archive chat namespace.
insert into storage.buckets(id,name,public,file_size_limit)
values('pulse-history-import-staging','pulse-history-import-staging',false,33554432)
on conflict(id) do update set public=false,file_size_limit=33554432;
drop policy if exists pulse_history_import_stage_insert on storage.objects;
create policy pulse_history_import_stage_insert on storage.objects for insert to authenticated
with check(bucket_id='pulse-history-import-staging' and (storage.foldername(name))[1]=auth.uid()::text);
drop policy if exists pulse_history_import_stage_read on storage.objects;
create policy pulse_history_import_stage_read on storage.objects for select to authenticated
using(bucket_id='pulse-history-import-staging' and (storage.foldername(name))[1]=auth.uid()::text);
drop policy if exists pulse_history_import_stage_delete on storage.objects;
create policy pulse_history_import_stage_delete on storage.objects for delete to authenticated
using(bucket_id='pulse-history-import-staging' and (storage.foldername(name))[1]=auth.uid()::text);

-- RLS/grants.
do $$ declare t text; begin
  foreach t in array array['business_profiles','business_members','business_hours','business_products','business_quick_replies',
    'business_auto_replies','business_chat_links','business_labels','business_chat_labels','business_assignments','business_templates',
    'business_crm_connections','business_api_keys','business_events','commerce_payments','commerce_subscriptions',
    'creator_monetization','history_import_jobs'] loop
    execute format('alter table public.%I enable row level security',t);
  end loop;
end $$;

-- Public business profile and catalogue are readable only when published; members can read their workspace.
drop policy if exists business_profiles_read on public.business_profiles;
create policy business_profiles_read on public.business_profiles for select to authenticated
using(is_published or public.is_business_member(id,'analyst'));
drop policy if exists business_profiles_insert on public.business_profiles;
create policy business_profiles_insert on public.business_profiles for insert to authenticated with check(owner_id=auth.uid());
drop policy if exists business_profiles_update on public.business_profiles;
create policy business_profiles_update on public.business_profiles for update to authenticated using(public.is_business_member(id,'admin')) with check(public.is_business_member(id,'admin'));
drop policy if exists business_members_read on public.business_members;
create policy business_members_read on public.business_members for select to authenticated using(public.is_business_member(business_id,'analyst') or user_id=auth.uid());
drop policy if exists business_members_admin on public.business_members;
create policy business_members_admin on public.business_members for all to authenticated using(public.is_business_member(business_id,'admin')) with check(public.is_business_member(business_id,'admin'));

drop policy if exists business_hours_read on public.business_hours;
create policy business_hours_read on public.business_hours for select to authenticated using(exists(select 1 from public.business_profiles b where b.id=business_id and (b.is_published or public.is_business_member(business_id,'analyst'))));
drop policy if exists business_hours_manage on public.business_hours;
create policy business_hours_manage on public.business_hours for all to authenticated using(public.is_business_member(business_id,'admin')) with check(public.is_business_member(business_id,'admin'));
drop policy if exists business_products_read on public.business_products;
create policy business_products_read on public.business_products for select to authenticated using((is_public and is_active) or public.is_business_member(business_id,'analyst'));
drop policy if exists business_products_manage on public.business_products;
create policy business_products_manage on public.business_products for all to authenticated using(public.is_business_member(business_id,'admin')) with check(public.is_business_member(business_id,'admin'));

-- Team operational data. Operators can read/write inbox primitives only for chats they are also members of.
create policy business_quick_replies_read on public.business_quick_replies for select to authenticated using(public.is_business_member(business_id,'operator'));
create policy business_quick_replies_manage on public.business_quick_replies for all to authenticated using(public.is_business_member(business_id,'admin')) with check(public.is_business_member(business_id,'admin'));
create policy business_auto_replies_read on public.business_auto_replies for select to authenticated using(public.is_business_member(business_id,'admin'));
create policy business_auto_replies_manage on public.business_auto_replies for all to authenticated using(public.is_business_member(business_id,'admin')) with check(public.is_business_member(business_id,'admin'));
create policy business_chat_links_read on public.business_chat_links for select to authenticated using(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id));
create policy business_chat_links_manage on public.business_chat_links for all to authenticated using(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id)) with check(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id) and linked_by=auth.uid() and public.is_chat_member(chat_id));
create policy business_labels_read on public.business_labels for select to authenticated using(public.is_business_member(business_id,'operator'));
create policy business_labels_manage on public.business_labels for all to authenticated using(public.is_business_member(business_id,'admin')) with check(public.is_business_member(business_id,'admin'));
create policy business_chat_labels_read on public.business_chat_labels for select to authenticated using(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id));
create policy business_chat_labels_manage on public.business_chat_labels for all to authenticated using(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id)) with check(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id) and assigned_by=auth.uid());
create policy business_assignments_read on public.business_assignments for select to authenticated using(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id));
create policy business_assignments_manage on public.business_assignments for all to authenticated using(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id)) with check(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id) and (operator_id is null or exists(select 1 from public.business_members m where m.business_id=business_assignments.business_id and m.user_id=operator_id and m.role in ('owner','admin','operator'))));
create policy business_templates_read on public.business_templates for select to authenticated using(public.is_business_member(business_id,'operator'));
create policy business_templates_manage on public.business_templates for all to authenticated using(public.is_business_member(business_id,'admin')) with check(public.is_business_member(business_id,'admin'));
create policy business_crm_read on public.business_crm_connections for select to authenticated using(public.is_business_member(business_id,'admin'));
create policy business_crm_manage on public.business_crm_connections for all to authenticated using(public.is_business_member(business_id,'admin')) with check(public.is_business_member(business_id,'admin'));
-- Hashed API keys are never selectable or writable by ordinary clients.
revoke all on public.business_api_keys from anon,authenticated;
create policy business_events_read on public.business_events for select to authenticated using(public.is_business_member(business_id,'analyst'));
revoke insert,update,delete on public.business_events from authenticated;
create policy commerce_payments_read on public.commerce_payments for select to authenticated using(payer_id=auth.uid() or recipient_id=auth.uid() or (business_id is not null and public.is_business_member(business_id,'analyst')));
create policy commerce_subscriptions_read on public.commerce_subscriptions for select to authenticated using(payer_id=auth.uid() or (business_id is not null and public.is_business_member(business_id,'analyst')));
create policy creator_monetization_read on public.creator_monetization for select to authenticated using(enabled or creator_id=auth.uid());
create policy creator_monetization_manage on public.creator_monetization for all to authenticated using(creator_id=auth.uid()) with check(creator_id=auth.uid());
create policy history_import_jobs_read on public.history_import_jobs for select to authenticated using(user_id=auth.uid());
revoke insert,update,delete on public.history_import_jobs from anon,authenticated;

-- Restrict table grants; RPC and Edge Functions own privileged transitions.
grant select,insert,update on public.business_profiles to authenticated;
grant select,insert,update,delete on public.business_members,public.business_hours,public.business_products,
  public.business_quick_replies,public.business_auto_replies,public.business_chat_links,public.business_labels,public.business_chat_labels,
  public.business_assignments,public.business_templates,public.business_crm_connections to authenticated;
grant select on public.business_events,public.commerce_payments,public.commerce_subscriptions,public.creator_monetization,public.history_import_jobs to authenticated;
revoke all on public.business_crm_delivery_jobs,public.commerce_webhook_events,public.business_api_rate_limits from anon,authenticated;
revoke all on function public.consume_business_api_rate_limit(uuid,integer) from public,anon,authenticated;
grant execute on function public.consume_business_api_rate_limit(uuid,integer) to service_role;
grant execute on function public.get_business_analytics(uuid,integer) to authenticated;
grant execute on function public.save_business_hours(uuid,jsonb) to authenticated;
grant execute on function public.record_business_event(uuid,text,text,uuid,bigint,jsonb) to authenticated;
revoke all on function public.is_business_member(uuid,text) from public,anon;
revoke all on function public.apply_business_auto_reply() from public,anon,authenticated;
grant execute on function public.is_business_member(uuid,text) to authenticated,service_role;

comment on table public.business_api_keys is 'SHA-256 hashes only. Raw API tokens are returned once by the trusted business-api-key Edge Function.';
comment on table public.commerce_payments is 'Payment state is written exclusively by the signed Stripe webhook Edge Function.';
comment on table public.history_import_jobs is 'Read-only imported history jobs. Imported chats/messages remain isolated and write-protected.';

-- Atomic CRM delivery claims: concurrent scheduled workers cannot lease the same job.
create or replace function public.claim_business_crm_delivery_jobs(p_limit integer default 50)
returns table(
  job_id uuid,connection_id uuid,endpoint_url text,connection_name text,
  event_id uuid,event_type text,event_key text,business_id uuid,entity_id uuid,actor_id uuid,
  value_minor bigint,currency text,metadata jsonb,event_created_at timestamptz,attempts integer
) language plpgsql security definer set search_path=public,pg_temp as $$
begin
  return query
  with picked as (
    select j.id from public.business_crm_delivery_jobs j
    where (j.status='pending' and j.available_at<=now())
       or (j.status='processing' and j.locked_at<now()-interval '10 minutes')
    order by j.available_at,j.created_at
    for update skip locked limit greatest(1,least(coalesce(p_limit,50),100))
  ), claimed as (
    update public.business_crm_delivery_jobs j set status='processing',attempts=j.attempts+1,locked_at=now()
    from picked p where j.id=p.id
    returning j.id,j.connection_id,j.event_id,j.attempts
  )
  select c.id,c.connection_id,crm.endpoint_url,crm.name,e.id,e.event_type,e.event_key,e.business_id,
    e.entity_id,e.actor_id,e.value_minor,e.currency,e.metadata,e.created_at,c.attempts
  from claimed c join public.business_crm_connections crm on crm.id=c.connection_id
  join public.business_events e on e.id=c.event_id;
end; $$;
revoke all on function public.claim_business_crm_delivery_jobs(integer) from public,anon,authenticated;
grant execute on function public.claim_business_crm_delivery_jobs(integer) to service_role;
