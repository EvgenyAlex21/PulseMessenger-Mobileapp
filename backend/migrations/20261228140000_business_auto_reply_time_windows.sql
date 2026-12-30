-- Business auto-replies: enforce the rule's active time window and correctly
-- handle overnight opening hours (for example 20:00–02:00).
-- This is intentionally a replacement of the trigger function only; existing
-- rule data and the idempotency key (rule_id, inbound_message_id) are retained.

create or replace function public.apply_business_auto_reply()
returns trigger
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
  link_row public.business_chat_links%rowtype;
  biz public.business_profiles%rowtype;
  hours_row public.business_hours%rowtype;
  previous_hours public.business_hours%rowtype;
  chosen public.business_auto_replies%rowtype;
  local_now timestamp;
  local_time time;
  day_value smallint;
  previous_day smallint;
  rule_day smallint;
  is_working boolean := false;
  out_of_hours boolean := true;
  rule_time_matches boolean;
  reply_id uuid;
begin
  if new.sender_id is null
     or new.body is null
     or new.message_type <> 'text'
     or coalesce(new.is_archive_import, false) then
    return new;
  end if;

  select * into link_row
    from public.business_chat_links l
   where l.chat_id = new.chat_id
   order by l.created_at desc
   limit 1;
  if not found then return new; end if;

  -- Only explicitly linked customer messages may trigger an automatic reply.
  -- Business/operator replies and imported archive rows never recurse.
  if new.sender_id <> link_row.customer_id then return new; end if;

  select * into biz from public.business_profiles b where b.id = link_row.business_id;
  if not found then return new; end if;

  local_now := new.created_at at time zone biz.timezone;
  local_time := local_now::time;
  day_value := extract(dow from local_now)::smallint;
  previous_day := ((day_value + 6) % 7)::smallint;

  select * into hours_row
    from public.business_hours h
   where h.business_id = biz.id and h.weekday = day_value;

  if found and not coalesce(hours_row.is_closed, true) then
    if hours_row.opens_at < hours_row.closes_at then
      is_working := local_time >= hours_row.opens_at and local_time < hours_row.closes_at;
    elsif hours_row.opens_at > hours_row.closes_at then
      -- The shift that belongs to today's weekday starts today; its early
      -- morning tail is evaluated against yesterday's row below.
      is_working := local_time >= hours_row.opens_at;
    end if;
  end if;

  -- Early-morning part of yesterday's overnight shift belongs to yesterday's
  -- business schedule, even if today's schedule has different opening hours.
  if not is_working then
    select * into previous_hours
      from public.business_hours h
     where h.business_id = biz.id and h.weekday = previous_day;
    if found
       and not coalesce(previous_hours.is_closed, true)
       and previous_hours.opens_at > previous_hours.closes_at
       and local_time < previous_hours.closes_at then
      is_working := true;
    end if;
  end if;
  rule_day := case when is_working and local_time < coalesce(previous_hours.closes_at, time '00:00')
                   and previous_hours.opens_at > previous_hours.closes_at
              then previous_day else day_value end;
  out_of_hours := not is_working;

  select * into chosen
    from public.business_auto_replies r
   where r.business_id = biz.id
     and r.enabled
     and (r.weekdays is null or rule_day = any(r.weekdays))
     and (
       (r.active_from is null and r.active_until is null)
       or (r.active_from is not null and r.active_until is not null
           and r.active_from < r.active_until
           and local_time >= r.active_from and local_time < r.active_until)
       or (r.active_from is not null and r.active_until is not null
           and r.active_from > r.active_until
           and (local_time >= r.active_from or local_time < r.active_until))
       or (r.active_from is not null and r.active_until is null and local_time >= r.active_from)
       or (r.active_from is null and r.active_until is not null and local_time < r.active_until)
     )
     and (
       (r.trigger_type = 'welcome' and not exists (
          select 1 from public.messages m
           where m.chat_id = new.chat_id
             and m.sender_id = link_row.customer_id
             and m.id <> new.id
             and m.created_at < new.created_at
       ))
       or (r.trigger_type = 'away' and out_of_hours)
       or (r.trigger_type = 'keyword' and length(r.keyword) > 0
           and position(lower(r.keyword) in lower(new.body)) > 0)
     )
   order by case r.trigger_type when 'welcome' then 1 when 'away' then 2 else 3 end,
            r.updated_at desc
   limit 1;
  if not found then return new; end if;

  insert into public.business_auto_reply_events(rule_id, inbound_message_id)
  values (chosen.id, new.id)
  on conflict do nothing;
  if not found then return new; end if;

  insert into public.messages(chat_id, sender_id, body, message_type, created_at)
  values (new.chat_id, biz.owner_id, chosen.body, 'text', now())
  returning id into reply_id;

  update public.business_auto_reply_events
     set reply_message_id = reply_id
   where rule_id = chosen.id and inbound_message_id = new.id;

  insert into public.business_events(business_id, event_key, event_type, entity_id, actor_id, metadata)
  values (biz.id, 'auto-reply:' || new.id::text, 'message_sent', reply_id, biz.owner_id,
          jsonb_build_object('trigger', chosen.trigger_type))
  on conflict (business_id, event_key) do nothing;

  return new;
end;
$$;

revoke all on function public.apply_business_auto_reply() from public, anon, authenticated;
