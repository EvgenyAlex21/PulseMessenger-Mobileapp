-- Pulse Messenger 4.54.0 — paid channel subscriptions with server-enforced membership.
begin;

alter table public.pulse_channels
  add column if not exists subscription_required boolean not null default false;

create table if not exists public.channel_subscription_tiers (
  id uuid primary key default gen_random_uuid(),
  channel_id uuid not null references public.pulse_channels(id) on delete cascade,
  title text not null check (char_length(btrim(title)) between 1 and 80),
  description text not null default '' check (char_length(description) <= 500),
  amount_minor bigint not null check (amount_minor between 100 and 100000000),
  currency text not null check (currency ~ '^[A-Z]{3}$'),
  billing_interval text not null check (billing_interval in ('month','year')),
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists channel_subscription_tiers_public_idx
  on public.channel_subscription_tiers(channel_id, is_active, amount_minor);
alter table public.channel_subscription_tiers enable row level security;
drop policy if exists channel_subscription_tiers_read on public.channel_subscription_tiers;
create policy channel_subscription_tiers_read on public.channel_subscription_tiers
  for select to authenticated using (
    is_active or exists(select 1 from public.pulse_channels c where c.id=channel_id and c.owner_id=auth.uid())
  );
drop policy if exists channel_subscription_tiers_owner_manage on public.channel_subscription_tiers;
create policy channel_subscription_tiers_owner_manage on public.channel_subscription_tiers
  for all to authenticated using (
    exists(select 1 from public.pulse_channels c where c.id=channel_id and c.owner_id=auth.uid())
  ) with check (
    exists(select 1 from public.pulse_channels c where c.id=channel_id and c.owner_id=auth.uid())
  );
grant select, insert, update, delete on public.channel_subscription_tiers to authenticated;

alter table public.commerce_payments
  add column if not exists channel_id uuid references public.pulse_channels(id) on delete set null,
  add column if not exists channel_tier_id uuid references public.channel_subscription_tiers(id) on delete set null;
alter table public.commerce_payments drop constraint if exists commerce_payments_payment_type_check;
alter table public.commerce_payments add constraint commerce_payments_payment_type_check
  check (payment_type in ('purchase','tip','subscription','channel_subscription'));
create index if not exists commerce_payments_channel_idx
  on public.commerce_payments(channel_id, payer_id, created_at desc) where channel_id is not null;

alter table public.commerce_subscriptions alter column product_id drop not null;
alter table public.commerce_subscriptions add column if not exists channel_id uuid references public.pulse_channels(id) on delete cascade;
alter table public.commerce_subscriptions add column if not exists channel_tier_id uuid references public.channel_subscription_tiers(id) on delete restrict;
alter table public.commerce_subscriptions drop constraint if exists commerce_subscriptions_target_check;
alter table public.commerce_subscriptions add constraint commerce_subscriptions_target_check check (
  (business_id is not null and product_id is not null and creator_id is null and creator_tier_id is null and channel_id is null and channel_tier_id is null)
  or (business_id is null and product_id is null and creator_id is not null and creator_tier_id is not null and channel_id is null and channel_tier_id is null)
  or (business_id is null and product_id is null and creator_id is null and creator_tier_id is null and channel_id is not null and channel_tier_id is not null)
);
create index if not exists commerce_subscriptions_channel_idx
  on public.commerce_subscriptions(channel_id,payer_id,status) where channel_id is not null;

-- Keep membership source attribution explicit for paid subscribers.
alter table public.pulse_channel_members drop constraint if exists pulse_channel_members_join_source_check;
alter table public.pulse_channel_members add constraint pulse_channel_members_join_source_check
  check (join_source in ('profile','search','shared_link','invite','suggested','direct','legacy','paid_subscription'));

create or replace function public.has_active_channel_subscription(p_channel_id uuid,p_user_id uuid)
returns boolean
language sql stable security definer
set search_path = public, pg_temp
as $$
  select exists (
    select 1 from public.commerce_subscriptions s
    where s.channel_id=p_channel_id and s.payer_id=p_user_id
      and s.status in ('active','trialing')
      and (s.current_period_end is null or s.current_period_end > now())
  );
$$;
revoke all on function public.has_active_channel_subscription(uuid,uuid) from public,anon,authenticated;
grant execute on function public.has_active_channel_subscription(uuid,uuid) to authenticated,service_role;

-- A paid-only channel cannot acquire ordinary members through legacy join RPCs,
-- invite links, community auto-join or direct table mutations.
create or replace function public.guard_paid_channel_membership()
returns trigger
language plpgsql security definer
set search_path=public,pg_temp
as $$
declare needs_subscription boolean;
begin
  select subscription_required into needs_subscription from public.pulse_channels where id=new.channel_id;
  if coalesce(needs_subscription,false)
     and new.role not in ('owner','admin','editor') then
    if new.join_source <> 'paid_subscription'
       or not public.has_active_channel_subscription(new.channel_id,new.user_id) then
      raise exception 'channel_subscription_required' using errcode='42501';
    end if;
  end if;
  return new;
end;
$$;
drop trigger if exists pulse_channel_paid_membership_guard on public.pulse_channel_members;
create trigger pulse_channel_paid_membership_guard
before insert or update of channel_id,user_id,role,join_source on public.pulse_channel_members
for each row execute function public.guard_paid_channel_membership();
revoke all on function public.guard_paid_channel_membership() from public,anon,authenticated;

create or replace function public.set_channel_subscription_required(p_channel_id uuid,p_required boolean)
returns boolean
language plpgsql security definer
set search_path=public,auth,pg_temp
as $$
begin
  if auth.uid() is null or not exists (
    select 1 from public.pulse_channels c where c.id=p_channel_id and c.owner_id=auth.uid()
  ) then raise exception 'channel_owner_required' using errcode='42501'; end if;
  if p_required and not exists(select 1 from public.channel_subscription_tiers t where t.channel_id=p_channel_id and t.is_active) then
    raise exception 'channel_subscription_tier_required' using errcode='23514';
  end if;
  update public.pulse_channels set subscription_required=p_required where id=p_channel_id;
  if p_required then
    update public.pulse_channel_members m set join_source='paid_subscription'
    where m.channel_id=p_channel_id and m.role='member'
      and public.has_active_channel_subscription(p_channel_id,m.user_id);
    delete from public.pulse_channel_members m
    where m.channel_id=p_channel_id and m.role='member' and m.join_source<>'paid_subscription';
  end if;
  return true;
end;
$$;
revoke all on function public.set_channel_subscription_required(uuid,boolean) from public,anon;
grant execute on function public.set_channel_subscription_required(uuid,boolean) to authenticated;

-- A completed Stripe subscription creates an ordinary channel membership only
-- after its status is active/trialing. Expiry/revocation removes only membership
-- rows that were created solely by a paid subscription.
create or replace function public.sync_paid_channel_subscription_membership()
returns trigger
language plpgsql security definer
set search_path=public,pg_temp
as $$
declare channel_required boolean;
begin
  if new.channel_id is null then return new; end if;
  select subscription_required into channel_required from public.pulse_channels where id=new.channel_id;
  if coalesce(channel_required,false) and new.status in ('active','trialing')
     and (new.current_period_end is null or new.current_period_end > now()) then
    insert into public.pulse_channel_members(channel_id,user_id,role,join_source)
      values(new.channel_id,new.payer_id,'member','paid_subscription')
      on conflict(channel_id,user_id) do nothing;
  elsif new.status in ('cancelled','unpaid','incomplete_expired','past_due') then
    if not exists (
      select 1 from public.commerce_subscriptions s
      where s.channel_id=new.channel_id and s.payer_id=new.payer_id and s.id<>new.id
        and s.status in ('active','trialing') and (s.current_period_end is null or s.current_period_end>now())
    ) then
      delete from public.pulse_channel_members m
      where m.channel_id=new.channel_id and m.user_id=new.payer_id
        and m.join_source='paid_subscription' and m.role='member';
    end if;
  end if;
  return new;
end;
$$;
drop trigger if exists commerce_subscriptions_paid_channel_membership on public.commerce_subscriptions;
create trigger commerce_subscriptions_paid_channel_membership
after insert or update of status,current_period_end,channel_id on public.commerce_subscriptions
for each row execute function public.sync_paid_channel_subscription_membership();
revoke all on function public.sync_paid_channel_subscription_membership() from public,anon,authenticated;


create or replace function public.resolve_channel_invite(p_code text)
returns table(channel_id uuid,title text,description text,subscription_required boolean,is_member boolean)
language plpgsql stable security definer
set search_path=public,auth,pg_temp
as $$
declare clean_code text := upper(trim(coalesce(p_code,'')));
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if char_length(clean_code) not between 8 and 20 then raise exception 'invalid_invite_code'; end if;
  return query
    select c.id,c.title,c.description,c.subscription_required,
      exists(select 1 from public.pulse_channel_members m where m.channel_id=c.id and m.user_id=auth.uid())
    from public.pulse_channels c where c.invite_code=clean_code and c.visibility='private' limit 1;
  if not found then raise exception 'invite_not_found' using errcode='P0002'; end if;
end;
$$;
revoke all on function public.resolve_channel_invite(text) from public,anon;
grant execute on function public.resolve_channel_invite(text) to authenticated;

-- Adding the paywall invalidates previous free memberships. Existing owner/admin/editor
-- roles stay in place; active paying members are retained.
drop function if exists public.list_public_channels();
drop function if exists public.list_my_channels();
create function public.list_public_channels()
returns table(channel_id uuid,title text,description text,owner_name text,is_member boolean,members_count bigint,can_post boolean,subscription_required boolean)
language sql stable security definer set search_path=public,auth,pg_temp as $$
  select c.id,c.title,c.description,coalesce(p.display_name,'Автор'),
    exists(select 1 from public.pulse_channel_members mine where mine.channel_id=c.id and mine.user_id=auth.uid()),
    (select count(*) from public.pulse_channel_members allm where allm.channel_id=c.id),
    exists(select 1 from public.pulse_channel_members mine where mine.channel_id=c.id and mine.user_id=auth.uid() and mine.role in ('owner','admin','editor')),
    c.subscription_required
  from public.pulse_channels c left join public.profiles p on p.id=c.owner_id
  where c.visibility='public' order by c.created_at desc limit 200;
$$;
create function public.list_my_channels()
returns table(channel_id uuid,title text,description text,owner_name text,is_member boolean,members_count bigint,can_post boolean,is_private boolean,subscription_required boolean)
language sql stable security definer set search_path=public,auth,pg_temp as $$
  select c.id,c.title,c.description,coalesce(p.display_name,'Автор'),true,
    (select count(*) from public.pulse_channel_members allm where allm.channel_id=c.id),
    m.role in ('owner','admin','editor'),c.visibility='private',c.subscription_required
  from public.pulse_channels c join public.pulse_channel_members m on m.channel_id=c.id and m.user_id=auth.uid()
  left join public.profiles p on p.id=c.owner_id order by c.created_at desc limit 200;
$$;
revoke all on function public.list_public_channels() from public,anon;
revoke all on function public.list_my_channels() from public,anon;
grant execute on function public.list_public_channels() to authenticated;
grant execute on function public.list_my_channels() to authenticated;

commit;
