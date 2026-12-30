begin;

-- Stripe Connect destination accounts. Sensitive provider identifiers are visible
-- only to service_role; authenticated users use the read-only status RPC below.
create table if not exists public.commerce_connected_accounts (
  id uuid primary key default gen_random_uuid(),
  user_id uuid references auth.users(id) on delete cascade,
  business_id uuid references public.business_profiles(id) on delete cascade,
  stripe_account_id text not null unique,
  country_code text not null check(country_code ~ '^[A-Z]{2}$'),
  charges_enabled boolean not null default false,
  payouts_enabled boolean not null default false,
  details_submitted boolean not null default false,
  disabled_reason text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  check ((user_id is null) <> (business_id is null)),
  unique(user_id), unique(business_id)
);
alter table public.commerce_connected_accounts enable row level security;
revoke all on public.commerce_connected_accounts from public,anon,authenticated;
grant all on public.commerce_connected_accounts to service_role;

create or replace function public.get_my_commerce_connect_status(p_business_id uuid default null)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare row_value public.commerce_connected_accounts%rowtype;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if p_business_id is null then
    select * into row_value from public.commerce_connected_accounts where user_id=auth.uid();
  else
    if not public.is_business_member(p_business_id,'admin') then raise exception 'business_access_denied' using errcode='42501'; end if;
    select * into row_value from public.commerce_connected_accounts where business_id=p_business_id;
  end if;
  if not found then return jsonb_build_object('connected',false,'charges_enabled',false,'payouts_enabled',false,'details_submitted',false); end if;
  return jsonb_build_object('connected',true,'charges_enabled',row_value.charges_enabled,
    'payouts_enabled',row_value.payouts_enabled,'details_submitted',row_value.details_submitted,
    'country_code',row_value.country_code,'ready',row_value.charges_enabled and row_value.payouts_enabled and row_value.details_submitted);
end; $$;
revoke all on function public.get_my_commerce_connect_status(uuid) from public,anon;
grant execute on function public.get_my_commerce_connect_status(uuid) to authenticated;

-- Creator tiers are server-priced subscription products, not arbitrary client amounts.
create table if not exists public.creator_subscription_tiers (
  id uuid primary key default gen_random_uuid(),
  creator_id uuid not null references auth.users(id) on delete cascade,
  title text not null check(char_length(btrim(title)) between 1 and 80),
  description text not null default '' check(char_length(description)<=1000),
  amount_minor bigint not null check(amount_minor between 100 and 100000000),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  billing_interval text not null check(billing_interval in ('month','year')),
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists creator_subscription_tiers_public_idx on public.creator_subscription_tiers(creator_id,is_active);
alter table public.creator_subscription_tiers enable row level security;
create policy creator_tiers_public_read on public.creator_subscription_tiers for select to authenticated using(is_active or creator_id=auth.uid());
create policy creator_tiers_owner_manage on public.creator_subscription_tiers for all to authenticated using(creator_id=auth.uid()) with check(creator_id=auth.uid());
grant select,insert,update,delete on public.creator_subscription_tiers to authenticated;

alter table public.commerce_subscriptions alter column product_id drop not null;
alter table public.commerce_subscriptions add column if not exists creator_id uuid references auth.users(id) on delete cascade;
alter table public.commerce_subscriptions add column if not exists creator_tier_id uuid references public.creator_subscription_tiers(id) on delete restrict;
do $$ begin
  if not exists(select 1 from pg_constraint where conname='commerce_subscriptions_target_check') then
    alter table public.commerce_subscriptions add constraint commerce_subscriptions_target_check
      check ((business_id is not null and product_id is not null and creator_id is null and creator_tier_id is null)
          or (business_id is null and product_id is null and creator_id is not null and creator_tier_id is not null));
  end if;
end $$;
create index if not exists commerce_subscriptions_creator_idx on public.commerce_subscriptions(creator_id,status) where creator_id is not null;

-- Attribution and cohort data for channel growth. Legacy memberships are retained
-- and explicitly attributed to 'legacy' instead of guessed retrospectively.
alter table public.pulse_channel_members add column if not exists join_source text not null default 'legacy';
do $$ begin
  if not exists(select 1 from pg_constraint where conname='pulse_channel_members_join_source_check') then
    alter table public.pulse_channel_members add constraint pulse_channel_members_join_source_check
      check(join_source in ('profile','search','shared_link','invite','suggested','direct','legacy'));
  end if;
end $$;
create table if not exists public.pulse_channel_membership_events (
  id bigint generated always as identity primary key,
  channel_id uuid not null references public.pulse_channels(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  event_type text not null check(event_type in ('join','leave')),
  source text not null check(source in ('profile','search','shared_link','invite','suggested','direct','legacy')),
  occurred_at timestamptz not null default now()
);
create index if not exists pulse_channel_membership_events_analytics_idx on public.pulse_channel_membership_events(channel_id,occurred_at desc,event_type,source);
alter table public.pulse_channel_membership_events enable row level security;
revoke all on public.pulse_channel_membership_events from public,anon,authenticated;
grant all on public.pulse_channel_membership_events to service_role;

create or replace function public.log_channel_membership_event()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if tg_op='INSERT' then
    insert into public.pulse_channel_membership_events(channel_id,user_id,event_type,source,occurred_at)
    values(new.channel_id,new.user_id,'join',coalesce(new.join_source,'legacy'),coalesce(new.joined_at,now()));
    return new;
  elsif tg_op='DELETE' then
    insert into public.pulse_channel_membership_events(channel_id,user_id,event_type,source,occurred_at)
    values(old.channel_id,old.user_id,'leave',coalesce(old.join_source,'legacy'),now());
    return old;
  end if;
  return null;
end; $$;
drop trigger if exists pulse_channel_membership_event_log on public.pulse_channel_members;
create trigger pulse_channel_membership_event_log after insert or delete on public.pulse_channel_members
for each row execute function public.log_channel_membership_event();
revoke all on function public.log_channel_membership_event() from public,anon,authenticated;

create or replace function public.join_public_channel_with_source(p_channel_id uuid,p_source text default 'direct')
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare clean_source text:=lower(coalesce(p_source,'direct'));
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if clean_source not in ('profile','search','shared_link','invite','suggested','direct') then raise exception 'invalid_join_source'; end if;
  if not exists(select 1 from public.pulse_channels where id=p_channel_id and visibility='public') then raise exception 'channel_not_found'; end if;
  insert into public.pulse_channel_members(channel_id,user_id,role,join_source)
  values(p_channel_id,auth.uid(),'member',clean_source) on conflict(channel_id,user_id) do nothing;
  return true;
end; $$;
create or replace function public.join_public_channel(p_channel_id uuid)
returns boolean language sql security definer set search_path=public,auth,pg_temp as $$
  select public.join_public_channel_with_source(p_channel_id,'direct');
$$;
create or replace function public.join_channel_by_invite(p_code text)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare target_id uuid; clean_code text:=upper(trim(coalesce(p_code,'')));
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if char_length(clean_code) not between 8 and 20 then raise exception 'invalid_invite_code'; end if;
  select id into target_id from public.pulse_channels where invite_code=clean_code and visibility='private' limit 1;
  if target_id is null then raise exception 'invite_not_found'; end if;
  insert into public.pulse_channel_members(channel_id,user_id,role,join_source)
    values(target_id,auth.uid(),'member','invite') on conflict(channel_id,user_id) do nothing;
  return target_id;
end; $$;
revoke all on function public.join_public_channel_with_source(uuid,text) from public,anon;
revoke all on function public.join_public_channel(uuid) from public,anon;
revoke all on function public.join_channel_by_invite(text) from public,anon;
grant execute on function public.join_public_channel_with_source(uuid,text) to authenticated;
grant execute on function public.join_public_channel(uuid) to authenticated;
grant execute on function public.join_channel_by_invite(text) to authenticated;

-- Creator follows are distinct from friend requests; the relationship is one-way.
create table if not exists public.social_creator_follows (
  creator_id uuid not null references auth.users(id) on delete cascade,
  follower_id uuid not null references auth.users(id) on delete cascade,
  source text not null check(source in ('profile','feed','search','shared_link','suggested','legacy')),
  created_at timestamptz not null default now(),
  primary key(creator_id,follower_id),
  check(creator_id<>follower_id)
);
create index if not exists social_creator_follows_follower_idx on public.social_creator_follows(follower_id,created_at desc);
create table if not exists public.social_creator_follow_events (
  id bigint generated always as identity primary key,
  creator_id uuid not null references auth.users(id) on delete cascade,
  follower_id uuid not null references auth.users(id) on delete cascade,
  event_type text not null check(event_type in ('follow','unfollow')),
  source text not null check(source in ('profile','feed','search','shared_link','suggested','legacy')),
  occurred_at timestamptz not null default now()
);
create index if not exists social_creator_follow_events_analytics_idx on public.social_creator_follow_events(creator_id,occurred_at desc,event_type,source);
alter table public.social_creator_follows enable row level security;
alter table public.social_creator_follow_events enable row level security;
create policy social_creator_follows_read_mine on public.social_creator_follows for select to authenticated using(follower_id=auth.uid() or creator_id=auth.uid());
revoke all on public.social_creator_follow_events from public,anon,authenticated;
grant select on public.social_creator_follows to authenticated;

create or replace function public.follow_creator(p_creator_id uuid,p_source text default 'profile')
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare clean_source text:=lower(coalesce(p_source,'profile')); existing boolean;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if p_creator_id is null or p_creator_id=auth.uid() then raise exception 'invalid_creator'; end if;
  if clean_source not in ('profile','feed','search','shared_link','suggested') then raise exception 'invalid_follow_source'; end if;
  select exists(select 1 from public.social_creator_follows where creator_id=p_creator_id and follower_id=auth.uid()) into existing;
  if existing then
    delete from public.social_creator_follows where creator_id=p_creator_id and follower_id=auth.uid();
    insert into public.social_creator_follow_events(creator_id,follower_id,event_type,source) values(p_creator_id,auth.uid(),'unfollow',clean_source);
    return false;
  end if;
  insert into public.social_creator_follows(creator_id,follower_id,source) values(p_creator_id,auth.uid(),clean_source) on conflict do nothing;
  insert into public.social_creator_follow_events(creator_id,follower_id,event_type,source) values(p_creator_id,auth.uid(),'follow',clean_source);
  return true;
end; $$;
revoke all on function public.follow_creator(uuid,text) from public,anon;
grant execute on function public.follow_creator(uuid,text) to authenticated;

create or replace function public.get_creator_analytics(p_days integer default 30)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare since_day date:=current_date-greatest(1,least(coalesce(p_days,30),365))+1; result jsonb;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  select jsonb_build_object(
    'followers_total',(select count(*) from public.social_creator_follows f where f.creator_id=auth.uid()),
    'follower_sources',coalesce((select jsonb_agg(jsonb_build_object('source',x.source,'count',x.count) order by x.count desc)
      from (select source,count(*) count from public.social_creator_follows where creator_id=auth.uid() group by source) x),'[]'::jsonb),
    'daily_followers',coalesce((select jsonb_agg(jsonb_build_object('day',d.day,'follows',d.follows,'unfollows',d.unfollows) order by d.day)
      from (select occurred_at::date day,count(*) filter(where event_type='follow') follows,count(*) filter(where event_type='unfollow') unfollows
        from public.social_creator_follow_events where creator_id=auth.uid() and occurred_at::date>=since_day group by occurred_at::date) d),'[]'::jsonb),
    'paid_subscribers',(select count(*) from public.commerce_subscriptions s where s.creator_id=auth.uid() and s.status in ('active','trialing')),
    'tip_revenue_minor',(select coalesce(sum(amount_minor),0) from public.commerce_payments p where p.recipient_id=auth.uid() and p.payment_type='tip' and p.status='succeeded'
      and p.created_at >= now() - make_interval(days => greatest(1,least(coalesce(p_days,30),365)))),
    'tip_currency',(select coalesce(max(currency),'EUR') from public.creator_monetization where creator_id=auth.uid())
  ) into result;
  return result;
end; $$;
revoke all on function public.get_creator_analytics(integer) from public,anon;
grant execute on function public.get_creator_analytics(integer) to authenticated;

-- More useful channel analytics, including unique reach, active members, 7-day
-- cohort retention and attributable join sources.
create or replace function public.get_channel_analytics_detailed(p_channel_id uuid,p_days integer default 30)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare days_value integer:=greatest(1,least(coalesce(p_days,30),365)); since_at timestamptz:=now()-make_interval(days=>greatest(1,least(coalesce(p_days,30),365))); result jsonb;
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_channel_members where channel_id=p_channel_id and user_id=auth.uid() and role in ('owner','admin','editor')) then
    raise exception 'channel_analytics_forbidden' using errcode='42501';
  end if;
  select jsonb_build_object(
    'followers_count',(select count(*) from public.pulse_channel_members where channel_id=p_channel_id),
    'posts_count',(select count(*) from public.pulse_channel_messages where channel_id=p_channel_id),
    'views_total',(select count(*) from public.pulse_channel_post_views v join public.pulse_channel_messages m on m.id=v.message_id where m.channel_id=p_channel_id),
    'unique_reach',(select count(distinct v.viewer_id) from public.pulse_channel_post_views v join public.pulse_channel_messages m on m.id=v.message_id where m.channel_id=p_channel_id and v.viewed_at>=since_at),
    'forwards_total',(select count(*) from public.pulse_channel_post_forwards f join public.pulse_channel_messages m on m.id=f.message_id where m.channel_id=p_channel_id),
    'active_members_7d',(select count(distinct actor_id) from (
      select v.viewer_id actor_id from public.pulse_channel_post_views v join public.pulse_channel_messages m on m.id=v.message_id where m.channel_id=p_channel_id and v.viewed_at>=now()-interval '7 days'
      union select f.forwarder_id from public.pulse_channel_post_forwards f join public.pulse_channel_messages m on m.id=f.message_id where m.channel_id=p_channel_id and f.created_at>=now()-interval '7 days'
      union select c.author_id from public.pulse_channel_post_comments c join public.pulse_channel_messages m on m.id=c.message_id where m.channel_id=p_channel_id and c.created_at>=now()-interval '7 days'
    ) a),
    'retention_7d',coalesce((select round(100.0*count(*) filter(where m.user_id is not null)/nullif(count(*),0),1)
      from public.pulse_channel_membership_events e left join public.pulse_channel_members m on m.channel_id=e.channel_id and m.user_id=e.user_id
      where e.channel_id=p_channel_id and e.event_type='join' and e.occurred_at>=now()-interval '14 days' and e.occurred_at<now()-interval '7 days'),0),
    'join_sources',coalesce((select jsonb_agg(jsonb_build_object('source',x.source,'count',x.count) order by x.count desc)
      from (select source,count(*) count from public.pulse_channel_membership_events where channel_id=p_channel_id and event_type='join' and occurred_at>=since_at group by source) x),'[]'::jsonb),
    'daily',coalesce((select jsonb_agg(jsonb_build_object('day',d.day,'joins',d.joins,'leaves',d.leaves,'views',d.views,'forwards',d.forwards) order by d.day)
      from (select cal::date day,
        (select count(*) from public.pulse_channel_membership_events e where e.channel_id=p_channel_id and e.event_type='join' and e.occurred_at::date=cal::date) joins,
        (select count(*) from public.pulse_channel_membership_events e where e.channel_id=p_channel_id and e.event_type='leave' and e.occurred_at::date=cal::date) leaves,
        (select count(*) from public.pulse_channel_post_views v join public.pulse_channel_messages m on m.id=v.message_id where m.channel_id=p_channel_id and v.viewed_at::date=cal::date) views,
        (select count(*) from public.pulse_channel_post_forwards f join public.pulse_channel_messages m on m.id=f.message_id where m.channel_id=p_channel_id and f.created_at::date=cal::date) forwards
        from generate_series(current_date-(days_value-1),current_date,interval '1 day') cal) d),'[]'::jsonb),
    'top_posts',coalesce((select jsonb_agg(jsonb_build_object('message_id',t.id,'body',t.body,'views',t.views,'forwards',t.forwards) order by t.views desc)
      from (select m.id,m.body,(select count(*) from public.pulse_channel_post_views v where v.message_id=m.id) views,
        (select count(*) from public.pulse_channel_post_forwards f where f.message_id=m.id) forwards
        from public.pulse_channel_messages m where m.channel_id=p_channel_id order by m.created_at desc limit 20) t),'[]'::jsonb)
  ) into result;
  return result;
end; $$;
revoke all on function public.get_channel_analytics_detailed(uuid,integer) from public,anon;
grant execute on function public.get_channel_analytics_detailed(uuid,integer) to authenticated;

create or replace function public.get_community_analytics(p_community_id uuid)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp as $$
declare result jsonb;
begin
  if auth.uid() is null or not exists(select 1 from public.pulse_community_members where community_id=p_community_id and user_id=auth.uid() and role in ('owner','admin')) then
    raise exception 'community_analytics_forbidden' using errcode='42501';
  end if;
  select jsonb_build_object(
    'members',(select count(*) from public.pulse_community_members where community_id=p_community_id),
    'groups',(select count(*) from public.pulse_community_chats where community_id=p_community_id),
    'channels',(select count(*) from public.pulse_community_channels where community_id=p_community_id),
    'group_messages_30d',(select count(*) from public.messages m where m.chat_id in (select chat_id from public.pulse_community_chats where community_id=p_community_id) and m.created_at>=now()-interval '30 days'),
    'channel_posts_30d',(select count(*) from public.pulse_channel_messages m where m.channel_id in (select channel_id from public.pulse_community_channels where community_id=p_community_id) and m.created_at>=now()-interval '30 days'),
    'active_members_30d',(select count(distinct actor_id) from (
      select m.sender_id actor_id from public.messages m where m.chat_id in (select chat_id from public.pulse_community_chats where community_id=p_community_id) and m.created_at>=now()-interval '30 days'
      union select m.author_id from public.pulse_channel_messages m where m.channel_id in (select channel_id from public.pulse_community_channels where community_id=p_community_id) and m.created_at>=now()-interval '30 days'
    ) active_rows)
  ) into result;
  return result;
end; $$;
revoke all on function public.get_community_analytics(uuid) from public,anon;
grant execute on function public.get_community_analytics(uuid) to authenticated;

-- Tighten sensitive business bookkeeping and correct link / assignment invariants.
alter table public.business_auto_reply_events enable row level security;
alter table public.business_crm_delivery_jobs enable row level security;
alter table public.commerce_webhook_events enable row level security;
alter table public.business_api_rate_limits enable row level security;
revoke all on public.business_auto_reply_events,public.business_crm_delivery_jobs,public.commerce_webhook_events,public.business_api_rate_limits from public,anon,authenticated;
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
