-- Pulse Messenger 4.54.0 — business analytics instrumentation and configuration guards.
begin;

-- IANA timezone validation prevents a typo in a business profile from aborting
-- message inserts in the auto-reply trigger. Currency is normalized separately.
create or replace function public.validate_business_profile_settings()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  has_products boolean;
begin
  if not exists (select 1 from pg_timezone_names z where z.name = new.timezone) then
    raise exception 'invalid_business_timezone' using errcode = '22023';
  end if;
  new.currency := upper(new.currency);
  if new.currency !~ '^[A-Z]{3}$' then
    raise exception 'invalid_business_currency' using errcode = '22023';
  end if;
  -- Prevent a currency change from making the existing catalogue/revenue mix ambiguous.
  if tg_op = 'UPDATE' and new.currency is distinct from old.currency then
    select exists(select 1 from public.business_products p where p.business_id = new.id and p.currency <> new.currency)
      into has_products;
    if has_products then
      raise exception 'business_currency_change_requires_product_repricing' using errcode = '23514';
    end if;
  end if;
  return new;
end;
$$;
revoke all on function public.validate_business_profile_settings() from public, anon, authenticated;
drop trigger if exists business_profile_settings_validate on public.business_profiles;
create trigger business_profile_settings_validate
before insert or update of timezone, currency on public.business_profiles
for each row execute function public.validate_business_profile_settings();

-- Products use the business profile's reporting currency. This keeps revenue
-- aggregates meaningful instead of adding unlike currencies together.
create or replace function public.validate_business_product_currency()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare profile_currency text;
begin
  select currency into profile_currency
    from public.business_profiles where id = new.business_id;
  if profile_currency is null then
    raise exception 'business_profile_not_found' using errcode = '23503';
  end if;
  new.currency := upper(new.currency);
  if new.currency <> profile_currency then
    raise exception 'business_product_currency_must_match_profile' using errcode = '22023';
  end if;
  return new;
end;
$$;
drop trigger if exists business_product_currency_validate on public.business_products;
create trigger business_product_currency_validate
before insert or update of business_id, currency on public.business_products
for each row execute function public.validate_business_product_currency();
revoke all on function public.validate_business_product_currency() from public, anon, authenticated;

-- Require exactly one row for every weekday. Seven repeated weekday rows are
-- not accepted as a valid schedule.
create or replace function public.save_business_hours(p_business_id uuid, p_rows jsonb)
returns boolean
language plpgsql
security invoker
set search_path = public, auth, pg_temp
as $$
declare
  row_value jsonb;
  day_value integer;
  open_value time;
  close_value time;
  closed_value boolean;
  distinct_days integer;
begin
  if not public.is_business_member(p_business_id, 'admin') then
    raise exception 'business_access_denied' using errcode = '42501';
  end if;
  if jsonb_typeof(p_rows) <> 'array' or jsonb_array_length(p_rows) <> 7 then
    raise exception 'invalid_business_hours';
  end if;
  select count(distinct (row_item->>'weekday')::integer)
    into distinct_days from jsonb_array_elements(p_rows) as hour_rows(row_item);
  if distinct_days <> 7 then raise exception 'business_hours_must_cover_all_weekdays'; end if;

  for row_value in select * from jsonb_array_elements(p_rows) loop
    day_value := (row_value->>'weekday')::integer;
    if day_value not between 0 and 6 then raise exception 'invalid_weekday'; end if;
    closed_value := coalesce((row_value->>'is_closed')::boolean, false);
    open_value := nullif(row_value->>'opens_at', '')::time;
    close_value := nullif(row_value->>'closes_at', '')::time;
    if not closed_value and (open_value is null or close_value is null or open_value = close_value) then
      raise exception 'invalid_opening_hours';
    end if;
    insert into public.business_hours(business_id, weekday, opens_at, closes_at, is_closed)
    values(p_business_id, day_value, open_value, close_value, closed_value)
    on conflict(business_id, weekday) do update
      set opens_at = excluded.opens_at, closes_at = excluded.closes_at, is_closed = excluded.is_closed;
  end loop;
  return true;
end;
$$;
revoke all on function public.save_business_hours(uuid, jsonb) from public, anon;
grant execute on function public.save_business_hours(uuid, jsonb) to authenticated;

-- Count one conversation when a linked customer first writes after the link
-- is created. Archive imports and operator replies never count as new inquiries.
create or replace function public.capture_business_conversation_event()
returns trigger
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare link_row public.business_chat_links%rowtype;
begin
  if new.sender_id is null or coalesce(new.is_archive_import, false) then return new; end if;
  select * into link_row
    from public.business_chat_links l
   where l.chat_id = new.chat_id
   order by l.created_at desc
   limit 1;
  if not found or new.sender_id <> link_row.customer_id then return new; end if;

  insert into public.business_events(business_id, event_key, event_type, entity_id, actor_id, metadata)
  values (
    link_row.business_id,
    'conversation:' || link_row.chat_id::text || ':' || to_char(link_row.created_at at time zone 'UTC', 'YYYYMMDDHH24MISSMS'),
    'conversation_created', link_row.chat_id, new.sender_id, '{}'::jsonb
  ) on conflict(business_id, event_key) do nothing;
  return new;
end;
$$;
drop trigger if exists messages_business_conversation_analytics on public.messages;
create trigger messages_business_conversation_analytics
  after insert on public.messages
  for each row execute function public.capture_business_conversation_event();
revoke all on function public.capture_business_conversation_event() from public, anon, authenticated;

-- Record assignment and resolution transitions, not every update of the row.
create or replace function public.capture_business_assignment_event()
returns trigger
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
  assignment_changed boolean := false;
  resolution_changed boolean := false;
begin
  if tg_op = 'INSERT' then
    assignment_changed := new.operator_id is not null;
    resolution_changed := new.status = 'resolved';
  else
    assignment_changed := new.operator_id is not null and old.operator_id is distinct from new.operator_id;
    resolution_changed := new.status = 'resolved' and old.status is distinct from new.status;
  end if;
  if assignment_changed then
    insert into public.business_events(business_id, event_key, event_type, entity_id, actor_id, metadata)
    values(new.business_id, 'assignment:' || new.id::text || ':' || gen_random_uuid()::text,
      'conversation_assigned', new.chat_id, new.assigned_by,
      jsonb_build_object('operator_id', new.operator_id, 'priority', new.priority))
    on conflict(business_id, event_key) do nothing;
  end if;
  if resolution_changed then
    insert into public.business_events(business_id, event_key, event_type, entity_id, actor_id, metadata)
    values(new.business_id, 'resolved:' || new.id::text || ':' || gen_random_uuid()::text,
      'conversation_resolved', new.chat_id, new.assigned_by,
      jsonb_build_object('operator_id', new.operator_id))
    on conflict(business_id, event_key) do nothing;
  end if;
  return new;
end;
$$;
drop trigger if exists business_assignments_analytics on public.business_assignments;
create trigger business_assignments_analytics
  after insert or update of operator_id, status on public.business_assignments
  for each row execute function public.capture_business_assignment_event();
revoke all on function public.capture_business_assignment_event() from public, anon, authenticated;

-- Authenticated public storefront views are deduplicated per viewer/product/day.
-- Owners and team members do not inflate their own audience analytics.
create or replace function public.record_public_business_view(p_business_id uuid, p_product_id uuid default null)
returns boolean
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare business_owner uuid;
  event_key_value text;
  event_type_value text;
  target_entity uuid;
  inserted_count integer;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode = '42501'; end if;
  select owner_id into business_owner from public.business_profiles
   where id = p_business_id and is_published = true;
  if business_owner is null then raise exception 'business_not_found' using errcode = 'P0002'; end if;
  if business_owner = auth.uid() or exists(
    select 1 from public.business_members m where m.business_id = p_business_id and m.user_id = auth.uid()
  ) then return false; end if;

  if p_product_id is null then
    event_type_value := 'profile_view';
    target_entity := p_business_id;
    event_key_value := 'profile-view:' || auth.uid()::text || ':' || current_date::text;
  else
    if not exists(select 1 from public.business_products p where p.id = p_product_id and p.business_id = p_business_id and p.is_public and p.is_active) then
      raise exception 'product_not_found' using errcode = 'P0002';
    end if;
    event_type_value := 'product_view';
    target_entity := p_product_id;
    event_key_value := 'product-view:' || p_product_id::text || ':' || auth.uid()::text || ':' || current_date::text;
  end if;

  insert into public.business_events(business_id, event_key, event_type, entity_id, actor_id, metadata)
  values(p_business_id, event_key_value, event_type_value, target_entity, auth.uid(), '{}'::jsonb)
  on conflict(business_id, event_key) do nothing;
  get diagnostics inserted_count = row_count;
  return inserted_count > 0;
end;
$$;
revoke all on function public.record_public_business_view(uuid, uuid) from public, anon;
grant execute on function public.record_public_business_view(uuid, uuid) to authenticated;

-- Report revenue only in the business's configured currency. The product guard
-- above ensures future catalog entries follow this currency.
create or replace function public.get_business_analytics(p_business_id uuid, p_days integer default 30)
returns jsonb
language plpgsql
stable
security invoker
set search_path = public, auth, pg_temp
as $$
declare
  days_count integer := greatest(1, least(coalesce(p_days, 30), 365));
  currency_value text;
  total_views bigint;
  total_conversations bigint;
  total_resolved bigint;
  total_orders bigint;
  total_revenue bigint;
  daily_rows jsonb;
begin
  if not public.is_business_member(p_business_id, 'analyst') then
    raise exception 'business_access_denied' using errcode = '42501';
  end if;
  select currency into currency_value from public.business_profiles where id = p_business_id;
  if currency_value is null then raise exception 'business_not_found' using errcode = 'P0002'; end if;

  select count(*) filter(where event_type in ('profile_view', 'product_view')),
         count(*) filter(where event_type = 'conversation_created'),
         count(*) filter(where event_type = 'conversation_resolved'),
         count(*) filter(where event_type = 'order_created'),
         coalesce(sum(value_minor) filter(where event_type = 'payment_succeeded' and currency = currency_value), 0)
    into total_views, total_conversations, total_resolved, total_orders, total_revenue
    from public.business_events
   where business_id = p_business_id and created_at >= now() - make_interval(days => days_count);

  select coalesce(jsonb_agg(jsonb_build_object(
    'day', d.day, 'views', coalesce(v.views, 0), 'conversations', coalesce(v.conversations, 0),
    'resolved', coalesce(v.resolved, 0), 'orders', coalesce(v.orders, 0),
    'revenue_minor', coalesce(v.revenue, 0)
  ) order by d.day), '[]'::jsonb)
    into daily_rows
    from generate_series(current_date - (days_count - 1), current_date, interval '1 day') as d(day)
    left join lateral (
      select count(*) filter(where e.event_type in ('profile_view', 'product_view')) as views,
             count(*) filter(where e.event_type = 'conversation_created') as conversations,
             count(*) filter(where e.event_type = 'conversation_resolved') as resolved,
             count(*) filter(where e.event_type = 'order_created') as orders,
             coalesce(sum(e.value_minor) filter(where e.event_type = 'payment_succeeded' and e.currency = currency_value), 0) as revenue
        from public.business_events e
       where e.business_id = p_business_id and e.created_at >= d.day and e.created_at < d.day + interval '1 day'
    ) v on true;

  return jsonb_build_object('days', days_count, 'currency', currency_value,
    'views', total_views, 'conversations', total_conversations, 'resolved', total_resolved,
    'orders', total_orders, 'revenue_minor', total_revenue, 'daily', daily_rows);
end;
$$;
revoke all on function public.get_business_analytics(uuid, integer) from public, anon;
grant execute on function public.get_business_analytics(uuid, integer) to authenticated;

commit;
