begin;
alter table public.commerce_payments add column if not exists creator_tier_id uuid references public.creator_subscription_tiers(id) on delete set null;

-- Keep client-role access out of privileged idempotency / automation ledgers.
alter table public.business_auto_reply_events enable row level security;
alter table public.business_crm_delivery_jobs enable row level security;
alter table public.commerce_webhook_events enable row level security;
alter table public.business_api_rate_limits enable row level security;
revoke all on public.business_auto_reply_events,public.business_crm_delivery_jobs,public.commerce_webhook_events,public.business_api_rate_limits from public,anon,authenticated;
grant all on public.business_auto_reply_events,public.business_crm_delivery_jobs,public.commerce_webhook_events,public.business_api_rate_limits to service_role;
grant select,insert,update on public.creator_monetization to authenticated;
drop policy if exists commerce_subscriptions_read on public.commerce_subscriptions;
create policy commerce_subscriptions_read on public.commerce_subscriptions for select to authenticated
using(payer_id=auth.uid() or creator_id=auth.uid() or (business_id is not null and public.is_business_member(business_id,'analyst')));

-- Ensure CRM auto-replies only trigger on an explicitly linked customer's inbound message.
create or replace function public.apply_business_auto_reply()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare link_row public.business_chat_links%rowtype; biz public.business_profiles%rowtype;
  local_now timestamp; day_value smallint; hours_row public.business_hours%rowtype; out_of_hours boolean:=false;
  chosen public.business_auto_replies%rowtype; reply_id uuid; first_inbound boolean;
begin
  if new.sender_id is null or new.body is null or new.message_type<>'text' or new.is_archive_import then return new; end if;
  select * into link_row from public.business_chat_links l where l.chat_id=new.chat_id limit 1;
  if not found or new.sender_id<>link_row.customer_id then return new; end if;
  select * into biz from public.business_profiles b where b.id=link_row.business_id;
  if not found then return new; end if;
  local_now := new.created_at at time zone biz.timezone;
  day_value := extract(dow from local_now)::smallint;
  select * into hours_row from public.business_hours where business_id=biz.id and weekday=day_value;
  out_of_hours := found and hours_row.is_closed;
  if found and not hours_row.is_closed then
    out_of_hours := (local_now::time < hours_row.opens_at or local_now::time >= hours_row.closes_at);
  end if;
  select not exists(select 1 from public.messages m where m.chat_id=new.chat_id and m.sender_id=link_row.customer_id and m.created_at<new.created_at) into first_inbound;
  select * into chosen from public.business_auto_replies r where r.business_id=biz.id and r.enabled
    and day_value=any(r.weekdays) and (
      (r.trigger_type='welcome' and first_inbound)
      or (r.trigger_type='away' and out_of_hours)
      or (r.trigger_type='keyword' and lower(new.body) like '%'||lower(r.keyword)||'%')
    ) order by case r.trigger_type when 'welcome' then 1 when 'away' then 2 else 3 end limit 1;
  if not found then return new; end if;
  if exists(select 1 from public.business_auto_reply_events where rule_id=chosen.id and inbound_message_id=new.id) then return new; end if;
  insert into public.messages(chat_id,sender_id,body,message_type)
    values(new.chat_id,biz.owner_id,chosen.body,'text') returning id into reply_id;
  insert into public.business_auto_reply_events(rule_id,inbound_message_id,reply_message_id)
    values(chosen.id,new.id,reply_id) on conflict do nothing;
  insert into public.business_events(business_id,event_key,event_type,entity_id,actor_id,metadata)
    values(biz.id,'auto-reply:'||new.id::text,'message_sent',new.chat_id,biz.owner_id,jsonb_build_object('rule_id',chosen.id));
  return new;
end; $$;

-- Link creation must prove the customer belongs to the target conversation.
drop policy if exists business_chat_links_manage on public.business_chat_links;
create policy business_chat_links_manage on public.business_chat_links for all to authenticated
using(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id)
  and exists(select 1 from public.chat_members cm where cm.chat_id=business_chat_links.chat_id and cm.user_id=business_chat_links.customer_id))
with check(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id)
  and exists(select 1 from public.chat_members cm where cm.chat_id=business_chat_links.chat_id and cm.user_id=business_chat_links.customer_id)
  and linked_by=auth.uid());
drop policy if exists business_assignments_manage on public.business_assignments;
create policy business_assignments_manage on public.business_assignments for all to authenticated
using(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id))
with check(public.is_business_member(business_id,'operator') and public.is_chat_member(chat_id) and assigned_by=auth.uid()
  and (operator_id is null or exists(select 1 from public.business_members m where m.business_id=business_assignments.business_id and m.user_id=operator_id and m.role in ('owner','admin','operator'))));
commit;
