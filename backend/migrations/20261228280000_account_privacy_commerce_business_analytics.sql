-- Pulse Messenger 4.60.0 — account privacy, social personalization, business operations and commerce.
begin;

-- -----------------------------------------------------------------------------
-- Per-hidden-chat key hierarchy is device-local in Android Keystore. This DB
-- migration only records optional encrypted recovery metadata; no plaintext PIN.
-- -----------------------------------------------------------------------------

-- -----------------------------------------------------------------------------
-- Social-feed feedback (not interested / hide author) and creator analytics.
-- -----------------------------------------------------------------------------
create table if not exists public.social_feed_feedback (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  post_id uuid references public.social_posts(id) on delete cascade,
  author_id uuid references auth.users(id) on delete cascade,
  feedback_type text not null check(feedback_type in ('not_interested','hide_author')),
  created_at timestamptz not null default now(),
  check ((feedback_type='not_interested' and post_id is not null and author_id is null)
      or (feedback_type='hide_author' and post_id is null and author_id is not null))
);
create unique index if not exists social_feed_feedback_post_uq
  on public.social_feed_feedback(user_id,post_id,feedback_type) where post_id is not null;
create unique index if not exists social_feed_feedback_author_uq
  on public.social_feed_feedback(user_id,author_id,feedback_type) where author_id is not null;
alter table public.social_feed_feedback enable row level security;
revoke all on public.social_feed_feedback from public,anon,authenticated;

create or replace function public.set_social_feed_feedback(p_post_id uuid,p_feedback_type text,p_enabled boolean default true)
returns boolean language plpgsql security definer
set search_path=public,auth,pg_temp set row_security=off as $$
declare author_value uuid;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  if p_feedback_type not in ('not_interested','hide_author') then raise exception 'invalid_feed_feedback'; end if;
  select p.author_id into author_value from public.social_posts p
    where p.id=p_post_id and public.can_view_social_post(p.id,auth.uid());
  if author_value is null then raise exception 'post_not_available' using errcode='42501'; end if;
  if p_feedback_type='hide_author' and author_value=auth.uid() then raise exception 'cannot_hide_self'; end if;
  if p_feedback_type='not_interested' then
    if coalesce(p_enabled,true) then
      insert into public.social_feed_feedback(user_id,post_id,feedback_type)
      values(auth.uid(),p_post_id,'not_interested') on conflict(user_id,post_id,feedback_type) where post_id is not null do nothing;
    else
      delete from public.social_feed_feedback where user_id=auth.uid() and post_id=p_post_id and feedback_type='not_interested';
    end if;
  else
    if coalesce(p_enabled,true) then
      insert into public.social_feed_feedback(user_id,author_id,feedback_type)
      values(auth.uid(),author_value,'hide_author') on conflict(user_id,author_id,feedback_type) where author_id is not null do nothing;
    else
      delete from public.social_feed_feedback where user_id=auth.uid() and author_id=author_value and feedback_type='hide_author';
    end if;
  end if;
  return true;
end; $$;
revoke all on function public.set_social_feed_feedback(uuid,text,boolean) from public,anon;
grant execute on function public.set_social_feed_feedback(uuid,text,boolean) to authenticated;

create or replace function public.list_social_feed_v2(
  p_sort text default 'latest',p_hashtag text default null,p_clips_only boolean default false,
  p_limit integer default 40,p_before timestamptz default null
) returns table(
  post_id uuid,author_id uuid,author_name text,username text,body text,created_at timestamptz,
  audience text,post_kind text,repost_of uuid,original_author_name text,original_body text,
  likes_count bigint,liked_by_me boolean,comments_count bigint,shares_count bigint,views_count bigint,
  media_items jsonb,hashtags text[]
) language sql stable security definer
set search_path=public,auth set row_security=off as $$
  select p.id,p.author_id,coalesce(pr.display_name,pr.username,'Пользователь')::text,pr.username::text,
    p.body,p.created_at,p.audience,p.post_kind,p.repost_of,
    coalesce(opr.display_name,opr.username,'Пользователь')::text,op.body,
    (select count(*) from public.social_post_likes l where l.post_id=p.id),
    exists(select 1 from public.social_post_likes l where l.post_id=p.id and l.user_id=auth.uid()),
    (select count(*) from public.social_post_comments c where c.post_id=p.id),
    ((select count(*) from public.social_posts rp where rp.repost_of=p.id and rp.moderation_status='visible')
      +(select count(*) from public.social_post_shares sh where sh.post_id=p.id)),
    (select count(distinct i.viewer_id) from public.social_post_impressions i where i.post_id=p.id),
    coalesce((select jsonb_agg(jsonb_build_object('storage_path',m.storage_path,'mime_type',m.mime_type,
      'position',m.position,'duration_ms',m.duration_ms,'width',m.width,'height',m.height) order by m.position)
      from public.social_post_media m where m.post_id=p.id),
      case when p.media_path is not null then jsonb_build_array(jsonb_build_object('storage_path',p.media_path,'mime_type',p.media_type,'position',0,'duration_ms',0)) else '[]'::jsonb end),
    coalesce((select array_agg(h.tag order by h.tag) from public.social_post_hashtags h where h.post_id=p.id),'{}'::text[])
  from public.social_posts p
  left join public.profiles pr on pr.id=p.author_id
  left join public.social_posts op on op.id=p.repost_of and public.can_view_social_post(op.id,auth.uid())
  left join public.profiles opr on opr.id=op.author_id
  where auth.uid() is not null
    and public.can_view_social_post(p.id,auth.uid())
    and not exists (
      select 1 from public.social_feed_feedback f where f.user_id=auth.uid()
        and ((f.feedback_type='not_interested' and f.post_id=p.id)
          or (f.feedback_type='hide_author' and f.author_id=p.author_id))
    )
    and (not coalesce(p_clips_only,false) or p.post_kind='clip')
    and (p_before is null or p.created_at<p_before)
    and (nullif(lower(trim(leading '#' from coalesce(p_hashtag,''))),'') is null or exists(
      select 1 from public.social_post_hashtags h where h.post_id=p.id and h.tag=lower(trim(leading '#' from p_hashtag))
    ))
  order by
    case when p_sort='recommended' then
      (((select count(*) from public.social_post_likes l where l.post_id=p.id)*2
       +(select count(*) from public.social_post_comments c where c.post_id=p.id)*3
       +((select count(*) from public.social_posts rp where rp.repost_of=p.id)
         +(select count(*) from public.social_post_shares sh where sh.post_id=p.id))*4
       +(select count(distinct i.viewer_id) from public.social_post_impressions i where i.post_id=p.id))::numeric
       +case when exists(select 1 from public.social_creator_follows f where f.creator_id=p.author_id and f.follower_id=auth.uid()) then 10 else 0 end
       +case when exists(select 1 from public.social_post_likes l join public.social_posts liked on liked.id=l.post_id where l.user_id=auth.uid() and liked.author_id=p.author_id and l.created_at>=now()-interval '30 days') then 3 else 0 end
       +case when exists(select 1 from public.social_post_comments c join public.social_posts commented on commented.id=c.post_id where c.author_id=auth.uid() and commented.author_id=p.author_id and c.created_at>=now()-interval '30 days') then 2 else 0 end
       -(select count(*)*1.5 from public.social_post_impressions seen where seen.post_id=p.id and seen.viewer_id=auth.uid() and seen.view_date>=current_date-6))
       / (1+greatest(extract(epoch from (now()-p.created_at))/86400,0))
      else 0 end desc,
    p.created_at desc
  limit least(greatest(coalesce(p_limit,40),1),50);
$$;
revoke all on function public.list_social_feed_v2(text,text,boolean,integer,timestamptz) from public,anon;
grant execute on function public.list_social_feed_v2(text,text,boolean,integer,timestamptz) to authenticated;

create or replace function public.get_creator_funnel_analytics(p_days integer default 30)
returns jsonb language plpgsql stable security definer
set search_path=public,auth,pg_temp set row_security=off as $$
declare since_at timestamptz:=now()-make_interval(days=>greatest(1,least(coalesce(p_days,30),365))); result jsonb;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  select jsonb_build_object(
    'posts_count',(select count(*) from public.social_posts p where p.author_id=auth.uid() and p.moderation_status<>'removed' and p.created_at>=since_at),
    'views_count',(select count(*) from public.social_post_impressions i join public.social_posts p on p.id=i.post_id where p.author_id=auth.uid() and i.view_date>=since_at::date),
    'likes_count',(select count(*) from public.social_post_likes l join public.social_posts p on p.id=l.post_id where p.author_id=auth.uid() and l.created_at>=since_at),
    'comments_count',(select count(*) from public.social_post_comments c join public.social_posts p on p.id=c.post_id where p.author_id=auth.uid() and c.created_at>=since_at),
    'shares_count',(select count(*) from public.social_post_shares sh join public.social_posts p on p.id=sh.post_id where p.author_id=auth.uid() and sh.created_at>=since_at),
    'engagement_rate',coalesce((
      ((select count(*) from public.social_post_likes l join public.social_posts p on p.id=l.post_id where p.author_id=auth.uid() and l.created_at>=since_at)
       +(select count(*) from public.social_post_comments c join public.social_posts p on p.id=c.post_id where p.author_id=auth.uid() and c.created_at>=since_at)
       +(select count(*) from public.social_post_shares sh join public.social_posts p on p.id=sh.post_id where p.author_id=auth.uid() and sh.created_at>=since_at))::numeric
      /nullif((select count(*) from public.social_post_impressions i join public.social_posts p on p.id=i.post_id where p.author_id=auth.uid() and i.view_date>=since_at::date),0),0),
    'clip_watch_time_ms',(select coalesce(sum(w.watched_ms),0) from public.social_clip_watch_events w join public.social_posts p on p.id=w.post_id where p.author_id=auth.uid() and w.watch_date>=since_at::date),
    'clip_avg_watch_ratio',(select coalesce(avg(w.watched_ms::numeric/nullif(w.duration_ms,0)),0) from public.social_clip_watch_events w join public.social_posts p on p.id=w.post_id where p.author_id=auth.uid() and p.post_kind='clip' and w.watch_date>=since_at::date),
    'clip_completion_rate',(select coalesce(avg(case when w.completed then 1.0 else 0.0 end),0) from public.social_clip_watch_events w join public.social_posts p on p.id=w.post_id where p.author_id=auth.uid() and p.post_kind='clip' and w.watch_date>=since_at::date),
    'clip_completions',(select count(*) from public.social_clip_watch_events w join public.social_posts p on p.id=w.post_id where p.author_id=auth.uid() and p.post_kind='clip' and w.completed and w.watch_date>=since_at::date),
    'clip_skips',(select count(*) from public.social_clip_watch_events w join public.social_posts p on p.id=w.post_id where p.author_id=auth.uid() and p.post_kind='clip' and w.skipped and w.watch_date>=since_at::date),
    'followers_total',(select count(*) from public.social_creator_follows f where f.creator_id=auth.uid()),
    'follows_period',(select count(*) from public.social_creator_follow_events e where e.creator_id=auth.uid() and e.event_type='follow' and e.occurred_at>=since_at),
    'unfollows_period',(select count(*) from public.social_creator_follow_events e where e.creator_id=auth.uid() and e.event_type='unfollow' and e.occurred_at>=since_at),
    'paid_subscribers',(select count(*) from public.commerce_subscriptions s where s.creator_id=auth.uid() and s.status in ('active','trialing')),
    'tip_revenue_minor',(select coalesce(sum(amount_minor),0) from public.commerce_payments p where p.recipient_id=auth.uid() and p.payment_type='tip' and p.status='succeeded' and p.created_at>=since_at),
    'tip_currency',(select coalesce(max(currency),'EUR') from public.creator_monetization where creator_id=auth.uid()),
    'follower_sources',coalesce((select jsonb_agg(jsonb_build_object('source',x.source,'count',x.count) order by x.count desc) from (select source,count(*) count from public.social_creator_follows where creator_id=auth.uid() group by source) x),'[]'::jsonb)
  ) into result;
  return result;
end; $$;
revoke all on function public.get_creator_funnel_analytics(integer) from public,anon;
grant execute on function public.get_creator_funnel_analytics(integer) to authenticated;

-- Period-aware creator dashboard: historical totals remain available in the legacy
-- RPC, while this function makes every displayed metric use one selected window.
create or replace function public.get_my_social_analytics_period(p_days integer default 30)
returns jsonb language plpgsql stable security definer
set search_path=public,auth,pg_temp set row_security=off as $$
declare
  days_value integer:=greatest(7,least(coalesce(p_days,30),365));
  since_at timestamptz;
  since_day date;
  result jsonb;
begin
  if auth.uid() is null then raise exception 'authentication_required' using errcode='42501'; end if;
  since_at:=now()-make_interval(days=>days_value);
  since_day:=(current_date-(days_value-1));
  with day_buckets as (
    select (since_day + g.i)::date as day from generate_series(0,days_value-1) as g(i)
  )
  select jsonb_build_object(
    'period_days',days_value,
    'posts_count',(select count(*) from public.social_posts p where p.author_id=auth.uid() and p.moderation_status<>'removed' and p.created_at>=since_at),
    'views_count',(select count(*) from public.social_post_impressions i join public.social_posts p on p.id=i.post_id where p.author_id=auth.uid() and i.view_date>=since_day),
    'reach_count',(select count(distinct i.viewer_id) from public.social_post_impressions i join public.social_posts p on p.id=i.post_id where p.author_id=auth.uid() and i.view_date>=since_day),
    'likes_count',(select count(*) from public.social_post_likes l join public.social_posts p on p.id=l.post_id where p.author_id=auth.uid() and l.created_at>=since_at),
    'comments_count',(select count(*) from public.social_post_comments c join public.social_posts p on p.id=c.post_id where p.author_id=auth.uid() and c.created_at>=since_at),
    'shares_count',((select count(*) from public.social_posts r join public.social_posts p on p.id=r.repost_of where p.author_id=auth.uid() and r.created_at>=since_at)
      +(select count(*) from public.social_post_shares sh join public.social_posts p on p.id=sh.post_id where p.author_id=auth.uid() and sh.share_date>=since_day)),
    'daily',coalesce((select jsonb_agg(jsonb_build_object('day',d.day,'views',d.views,'reach',d.reach) order by d.day)
      from (select b.day::text as day,count(i.post_id) as views,count(distinct i.viewer_id) as reach
        from day_buckets b left join public.social_post_impressions i on i.view_date=b.day
          and exists(select 1 from public.social_posts p where p.id=i.post_id and p.author_id=auth.uid())
        group by b.day order by b.day) d),'[]'::jsonb),
    'top_posts',coalesce((select jsonb_agg(jsonb_build_object('id',top_post.id,'body',top_post.body,'views',top_post.views,'likes',top_post.likes)
        order by top_post.views desc,top_post.created_at desc)
      from (
        select p.id,p.body,p.created_at,coalesce(v.views,0) as views,coalesce(l.likes,0) as likes
        from public.social_posts p
        left join lateral (select count(distinct viewer_id) as views from public.social_post_impressions where post_id=p.id and view_date>=since_day) v on true
        left join lateral (select count(*) as likes from public.social_post_likes where post_id=p.id and created_at>=since_at) l on true
        where p.author_id=auth.uid() and p.moderation_status='visible' and p.created_at>=since_at
        order by coalesce(v.views,0) desc,p.created_at desc limit 10
      ) top_post),'[]'::jsonb)
  ) into result;
  return result;
end; $$;
revoke all on function public.get_my_social_analytics_period(integer) from public,anon;
grant execute on function public.get_my_social_analytics_period(integer) to authenticated;

-- -----------------------------------------------------------------------------
-- Business routing: operator skill, capacity and least-loaded auto assignment.
-- -----------------------------------------------------------------------------
create table if not exists public.business_operator_profiles (
  business_id uuid not null references public.business_profiles(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  skills text[] not null default '{}'::text[],
  is_available boolean not null default true,
  max_open_assignments smallint not null default 8 check(max_open_assignments between 1 and 50),
  weight smallint not null default 1 check(weight between 1 and 10),
  updated_at timestamptz not null default now(),
  primary key(business_id,user_id)
);
alter table public.business_operator_profiles enable row level security;
revoke all on public.business_operator_profiles from public,anon,authenticated;

create or replace function public.set_business_operator_profile(p_business_id uuid,p_skills text[] default '{}',p_max_open_assignments integer default 8,p_is_available boolean default true)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp set row_security=off as $$
declare clean_skills text[];
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'operator') then raise exception 'business_access_denied' using errcode='42501'; end if;
  if p_max_open_assignments not between 1 and 50 or coalesce(array_length(p_skills,1),0)>20 then raise exception 'invalid_operator_profile'; end if;
  select coalesce(array_agg(distinct lower(trim(item.skill))) filter(where trim(item.skill)<>''),'{}'::text[]) into clean_skills
    from unnest(coalesce(p_skills,'{}'::text[])) as item(skill);
  if exists(select 1 from unnest(clean_skills) as item(skill) where char_length(item.skill)>40 or item.skill !~ '^[a-z0-9._ -]+$') then raise exception 'invalid_operator_skill'; end if;
  insert into public.business_operator_profiles(business_id,user_id,skills,is_available,max_open_assignments)
    values(p_business_id,auth.uid(),clean_skills,coalesce(p_is_available,true),p_max_open_assignments)
  on conflict(business_id,user_id) do update set skills=excluded.skills,is_available=excluded.is_available,
    max_open_assignments=excluded.max_open_assignments,updated_at=now();
  return true;
end; $$;
revoke all on function public.set_business_operator_profile(uuid,text[],integer,boolean) from public,anon;
grant execute on function public.set_business_operator_profile(uuid,text[],integer,boolean) to authenticated;

create or replace function public.auto_assign_business_conversation(p_business_id uuid,p_chat_id uuid,p_required_skill text default null)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp set row_security=off as $$
declare chosen uuid; skill_value text:=nullif(lower(trim(coalesce(p_required_skill,''))),'');
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'operator') then raise exception 'business_access_denied' using errcode='42501'; end if;
  if not exists(select 1 from public.business_chat_links l where l.business_id=p_business_id and l.chat_id=p_chat_id) then raise exception 'business_chat_not_linked'; end if;
  if not public.is_chat_member(p_chat_id) then raise exception 'not_chat_member' using errcode='42501'; end if;
  select op.user_id into chosen
  from public.business_operator_profiles op
  join public.business_members bm on bm.business_id=op.business_id and bm.user_id=op.user_id and bm.role in ('owner','admin','operator')
  where op.business_id=p_business_id and op.is_available
    and exists(select 1 from public.chat_members cm where cm.chat_id=p_chat_id and cm.user_id=op.user_id)
    and (skill_value is null or skill_value=any(op.skills))
    and (select count(*) from public.business_assignments a where a.business_id=p_business_id and a.operator_id=op.user_id and a.status in ('open','pending'))<op.max_open_assignments
  order by
    (select count(*)::numeric / greatest(op.max_open_assignments,1) from public.business_assignments a where a.business_id=p_business_id and a.operator_id=op.user_id and a.status in ('open','pending')) asc,
    op.weight desc,op.updated_at asc,op.user_id
  limit 1 for update of op skip locked;
  if chosen is null then return null; end if;
  insert into public.business_assignments(business_id,chat_id,operator_id,status,priority,assigned_by)
    values(p_business_id,p_chat_id,chosen,'open',2,auth.uid())
  on conflict(business_id,chat_id) do update set operator_id=excluded.operator_id,status='open',assigned_by=excluded.assigned_by,updated_at=now();
  insert into public.business_events(business_id,event_key,event_type,entity_id,actor_id,metadata)
    values(p_business_id,'auto-assign:'||p_chat_id::text||':'||gen_random_uuid()::text,'conversation_assigned',p_chat_id,auth.uid(),jsonb_build_object('operator_id',chosen,'required_skill',skill_value));
  return chosen;
end; $$;
revoke all on function public.auto_assign_business_conversation(uuid,uuid,text) from public,anon;
grant execute on function public.auto_assign_business_conversation(uuid,uuid,text) to authenticated;

create or replace function public.record_business_crm_test_event(p_business_id uuid,p_connection_id uuid)
returns uuid language plpgsql security definer set search_path=public,auth,pg_temp set row_security=off as $$
declare event_value uuid;
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'admin') then raise exception 'business_access_denied' using errcode='42501'; end if;
  update public.business_crm_connections set event_types=array(select distinct unnest(event_types||array['api_call']::text[])),updated_at=now()
    where id=p_connection_id and business_id=p_business_id and enabled=true;
  if not found then raise exception 'crm_connection_not_enabled'; end if;
  insert into public.business_events(business_id,event_key,event_type,actor_id,metadata)
    values(p_business_id,'crm-test:'||p_connection_id::text||':'||gen_random_uuid()::text,'api_call',auth.uid(),jsonb_build_object('test',true,'connection_id',p_connection_id,'target_connection_id',p_connection_id))
    returning id into event_value;
  return event_value;
end; $$;
revoke all on function public.record_business_crm_test_event(uuid,uuid) from public,anon;
grant execute on function public.record_business_crm_test_event(uuid,uuid) to authenticated;

create or replace function public.get_business_crm_health(p_business_id uuid)
returns table(connection_id uuid,connection_name text,enabled boolean,pending_jobs bigint,failed_jobs bigint,sent_jobs bigint,last_sent_at timestamptz)
language plpgsql stable security definer set search_path=public,auth,pg_temp set row_security=off as $$
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'admin') then raise exception 'business_access_denied' using errcode='42501'; end if;
  return query select c.id,c.name,c.enabled,
    count(j.id) filter(where j.status in ('pending','processing')),
    count(j.id) filter(where j.status='failed'),
    count(j.id) filter(where j.status='sent'),
    max(j.sent_at) filter(where j.status='sent')
  from public.business_crm_connections c left join public.business_crm_delivery_jobs j on j.connection_id=c.id
  where c.business_id=p_business_id group by c.id,c.name,c.enabled order by c.created_at desc;
end; $$;
revoke all on function public.get_business_crm_health(uuid) from public,anon;
grant execute on function public.get_business_crm_health(uuid) to authenticated;

create or replace function public.retry_business_crm_failed_jobs(p_business_id uuid,p_limit integer default 20)
returns integer language plpgsql security definer set search_path=public,auth,pg_temp set row_security=off as $$
declare count_value integer;
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'admin') then raise exception 'business_access_denied' using errcode='42501'; end if;
  with candidates as (
    select j.id from public.business_crm_delivery_jobs j
    join public.business_crm_connections c on c.id=j.connection_id
    where c.business_id=p_business_id and c.enabled and j.status='failed' and j.attempts<20
    order by j.created_at asc limit least(greatest(coalesce(p_limit,20),1),100)
    for update of j skip locked
  ), reset as (
    update public.business_crm_delivery_jobs j set status='pending',available_at=now(),locked_at=null,last_error=null
    where j.id in (select id from candidates) returning j.id
  ) select count(*) into count_value from reset;
  return count_value;
end; $$;
revoke all on function public.retry_business_crm_failed_jobs(uuid,integer) from public,anon;
grant execute on function public.retry_business_crm_failed_jobs(uuid,integer) to authenticated;

-- Record actual CRM delivery completion time; created_at is enqueue time, not delivery time.
alter table public.business_crm_delivery_jobs add column if not exists sent_at timestamptz;

-- Test events must be sent only to the CRM connection that the operator selected.
create or replace function public.enqueue_business_crm_event()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  insert into public.business_crm_delivery_jobs(connection_id,event_id)
  select c.id,new.id from public.business_crm_connections c
  where c.business_id=new.business_id and c.enabled and new.event_type=any(c.event_types)
    and case when new.metadata ? 'target_connection_id' then
      case when new.metadata->>'target_connection_id' ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
        then c.id=(new.metadata->>'target_connection_id')::uuid else false end
      else true end
  on conflict(connection_id,event_id) do nothing;
  return new;
end; $$;

create table if not exists public.business_sla_policies (
  business_id uuid primary key references public.business_profiles(id) on delete cascade,
  first_response_minutes integer not null default 15 check(first_response_minutes between 1 and 10080),
  resolution_minutes integer not null default 480 check(resolution_minutes between 1 and 43200),
  updated_by uuid references auth.users(id) on delete set null,
  updated_at timestamptz not null default now(),
  check(resolution_minutes>=first_response_minutes)
);
alter table public.business_sla_policies enable row level security;
revoke all on public.business_sla_policies from public,anon,authenticated;
grant all on public.business_sla_policies to service_role;

alter table public.business_assignments add column if not exists first_response_due_at timestamptz;
alter table public.business_assignments add column if not exists resolution_due_at timestamptz;
alter table public.business_assignments add column if not exists first_response_at timestamptz;
alter table public.business_assignments add column if not exists resolved_at timestamptz;
update public.business_assignments set
  first_response_due_at=coalesce(first_response_due_at,created_at+interval '15 minutes'),
  resolution_due_at=coalesce(resolution_due_at,created_at+interval '8 hours'),
  resolved_at=case when status in ('resolved','closed') then coalesce(resolved_at,updated_at) else resolved_at end;
create index if not exists business_assignments_sla_due_idx
  on public.business_assignments(business_id,first_response_due_at,resolution_due_at)
  where status in ('open','pending');

create or replace function public.apply_business_assignment_sla()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
declare response_minutes integer:=15; resolution_minutes integer:=480;
begin
  select p.first_response_minutes,p.resolution_minutes into response_minutes,resolution_minutes
    from public.business_sla_policies p where p.business_id=new.business_id;
  response_minutes:=coalesce(response_minutes,15); resolution_minutes:=coalesce(resolution_minutes,480);
  if tg_op='INSERT' then
    new.first_response_due_at:=coalesce(new.first_response_due_at,now()+make_interval(mins=>response_minutes));
    new.resolution_due_at:=coalesce(new.resolution_due_at,now()+make_interval(mins=>resolution_minutes));
  else
    if new.operator_id is distinct from old.operator_id and new.first_response_at is null then
      new.first_response_due_at:=now()+make_interval(mins=>response_minutes);
    end if;
    if old.status in ('resolved','closed') and new.status not in ('resolved','closed') then
      new.resolved_at:=null;
      new.resolution_due_at:=now()+make_interval(mins=>resolution_minutes);
    end if;
  end if;
  if new.status in ('resolved','closed') then new.resolved_at:=coalesce(new.resolved_at,now()); end if;
  new.updated_at:=now();
  return new;
end; $$;
drop trigger if exists business_assignment_sla_before_write on public.business_assignments;
create trigger business_assignment_sla_before_write before insert or update on public.business_assignments
for each row execute function public.apply_business_assignment_sla();

create or replace function public.record_business_first_response()
returns trigger language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare business_value uuid;
begin
  if new.sender_id is null or coalesce(new.is_archive_import,false) then return new; end if;
  select l.business_id into business_value
  from public.business_chat_links l
  join public.business_members bm on bm.business_id=l.business_id and bm.user_id=new.sender_id
    and bm.role in ('owner','admin','operator')
  where l.chat_id=new.chat_id and l.customer_id<>new.sender_id
  limit 1;
  if business_value is not null then
    update public.business_assignments a set first_response_at=coalesce(a.first_response_at,new.created_at),updated_at=now()
      where a.business_id=business_value and a.chat_id=new.chat_id and a.first_response_at is null;
  end if;
  return new;
end; $$;
drop trigger if exists messages_business_first_response on public.messages;
create trigger messages_business_first_response after insert on public.messages
for each row execute function public.record_business_first_response();

create or replace function public.save_business_sla_policy(p_business_id uuid,p_first_response_minutes integer,p_resolution_minutes integer)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp set row_security=off as $$
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'admin') then raise exception 'business_access_denied' using errcode='42501'; end if;
  if p_first_response_minutes not between 1 and 10080 or p_resolution_minutes not between 1 and 43200 or p_resolution_minutes<p_first_response_minutes then
    raise exception 'invalid_sla_policy';
  end if;
  insert into public.business_sla_policies(business_id,first_response_minutes,resolution_minutes,updated_by,updated_at)
  values(p_business_id,p_first_response_minutes,p_resolution_minutes,auth.uid(),now())
  on conflict(business_id) do update set first_response_minutes=excluded.first_response_minutes,
    resolution_minutes=excluded.resolution_minutes,updated_by=excluded.updated_by,updated_at=now();
  -- Apply policy changes to currently open assignments as well as future ones.
  -- Preserve the original created_at anchor; do not silently reset elapsed SLA time.
  update public.business_assignments a set
    first_response_due_at = case when a.first_response_at is null
      then a.created_at + make_interval(mins=>p_first_response_minutes) else a.first_response_due_at end,
    resolution_due_at = case when a.status in ('open','pending')
      then a.created_at + make_interval(mins=>p_resolution_minutes) else a.resolution_due_at end
  where a.business_id=p_business_id and a.status in ('open','pending');
  return true;
end; $$;
revoke all on function public.save_business_sla_policy(uuid,integer,integer) from public,anon;
grant execute on function public.save_business_sla_policy(uuid,integer,integer) to authenticated;

create or replace function public.get_business_sla_policy(p_business_id uuid)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp set row_security=off as $$
declare result jsonb;
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'admin') then raise exception 'business_access_denied' using errcode='42501'; end if;
  select jsonb_build_object('first_response_minutes',coalesce(p.first_response_minutes,15),
    'resolution_minutes',coalesce(p.resolution_minutes,480)) into result
  from (select 1) seed left join public.business_sla_policies p on p.business_id=p_business_id;
  return coalesce(result,jsonb_build_object('first_response_minutes',15,'resolution_minutes',480));
end; $$;
revoke all on function public.get_business_sla_policy(uuid) from public,anon;
grant execute on function public.get_business_sla_policy(uuid) to authenticated;

create or replace function public.get_business_sla_summary(p_business_id uuid,p_days integer default 30)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp set row_security=off as $$
declare since_at timestamptz:=now()-make_interval(days=>greatest(1,least(coalesce(p_days,30),365))); result jsonb;
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'analyst') then raise exception 'business_access_denied' using errcode='42501'; end if;
  select jsonb_build_object(
    'open_assignments',count(*) filter(where status in ('open','pending')),
    'first_response_breached',count(*) filter(where status in ('open','pending') and first_response_at is null and first_response_due_at<now()),
    'resolution_breached',count(*) filter(where status in ('open','pending') and resolved_at is null and resolution_due_at<now()),
    'average_first_response_minutes',coalesce(avg(extract(epoch from (first_response_at-created_at))/60) filter(where first_response_at is not null),0),
    'average_resolution_minutes',coalesce(avg(extract(epoch from (resolved_at-created_at))/60) filter(where resolved_at is not null),0)
  ) into result from public.business_assignments where business_id=p_business_id and created_at>=since_at;
  return coalesce(result,'{}'::jsonb);
end; $$;
revoke all on function public.get_business_sla_summary(uuid,integer) from public,anon;
grant execute on function public.get_business_sla_summary(uuid,integer) to authenticated;

-- -----------------------------------------------------------------------------
-- Payment refunds, dispute state and Connect payout reconciliation.
-- -----------------------------------------------------------------------------
alter table public.commerce_payments drop constraint if exists commerce_payments_status_check;
alter table public.commerce_payments add constraint commerce_payments_status_check
  check(status in ('created','pending','succeeded','failed','refunded','partially_refunded','disputed','cancelled'));
alter table public.commerce_payments add column if not exists refunded_minor bigint not null default 0;
alter table public.commerce_payments drop constraint if exists commerce_payments_refunded_minor_check;
alter table public.commerce_payments add constraint commerce_payments_refunded_minor_check
  check(refunded_minor>=0 and refunded_minor<=amount_minor);

create table if not exists public.commerce_refunds (
  id uuid primary key default gen_random_uuid(),
  payment_id uuid not null references public.commerce_payments(id) on delete restrict,
  created_by uuid not null references auth.users(id) on delete restrict,
  provider text not null default 'stripe',
  provider_refund_id text unique,
  amount_minor bigint not null check(amount_minor>0),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  reason text not null default 'requested_by_customer' check(reason in ('requested_by_customer','duplicate','fraudulent','other')),
  status text not null default 'requested' check(status in ('requested','pending','succeeded','failed','cancelled')),
  idempotency_key uuid not null,
  failure_code text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique(created_by,idempotency_key)
);
create unique index if not exists commerce_refunds_one_active_per_payment
  on public.commerce_refunds(payment_id) where status in ('requested','pending');
create index if not exists commerce_refunds_payment_idx on public.commerce_refunds(payment_id,created_at desc);

create table if not exists public.commerce_disputes (
  provider_dispute_id text primary key,
  payment_id uuid references public.commerce_payments(id) on delete set null,
  provider_charge_id text not null,
  amount_minor bigint not null check(amount_minor>=0),
  currency text not null check(currency ~ '^[A-Z]{3}$'),
  reason text not null default '',
  status text not null,
  evidence_due_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists commerce_disputes_payment_idx on public.commerce_disputes(payment_id,updated_at desc);

create table if not exists public.commerce_payout_events (
  provider_event_id text primary key,
  stripe_account_id text,
  transfer_id text,
  payout_id text,
  event_type text not null,
  status text not null,
  amount_minor bigint not null default 0 check(amount_minor>=0),
  currency text not null default 'EUR' check(currency ~ '^[A-Z]{3}$'),
  occurred_at timestamptz not null default now(),
  payload_hash text not null check(char_length(payload_hash)=64)
);
create index if not exists commerce_payout_events_account_idx on public.commerce_payout_events(stripe_account_id,occurred_at desc);

alter table public.commerce_refunds enable row level security;
alter table public.commerce_disputes enable row level security;
alter table public.commerce_payout_events enable row level security;
revoke all on public.commerce_refunds,public.commerce_disputes,public.commerce_payout_events from public,anon,authenticated;
grant all on public.commerce_refunds,public.commerce_disputes,public.commerce_payout_events to service_role;

create or replace function public.get_business_conversion_funnel(p_business_id uuid,p_days integer default 30)
returns jsonb language plpgsql stable security definer set search_path=public,auth,pg_temp set row_security=off as $$
declare days_value integer:=greatest(1,least(coalesce(p_days,30),365)); since_at timestamptz:=now()-make_interval(days=>greatest(1,least(coalesce(p_days,30),365))); views_value bigint; conversations_value bigint; orders_value bigint; paid_value bigint; refund_value bigint; revenue_value bigint; result jsonb;
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'analyst') then raise exception 'business_access_denied' using errcode='42501'; end if;
  select count(*) filter(where event_type in ('profile_view','product_view')),
    count(*) filter(where event_type='conversation_created'),count(*) filter(where event_type='order_created')
    into views_value,conversations_value,orders_value
    from public.business_events where business_id=p_business_id and created_at>=since_at;
  select count(*),coalesce(sum(amount_minor),0) into paid_value,revenue_value
    from public.commerce_payments where business_id=p_business_id and status in ('succeeded','partially_refunded') and created_at>=since_at;
  select coalesce(sum(refunded_minor),0) into refund_value
    from public.commerce_payments where business_id=p_business_id and created_at>=since_at;
  result:=jsonb_build_object('days',days_value,'views',views_value,'conversations',conversations_value,'orders',orders_value,'paid_payments',paid_value,
    'refund_minor',refund_value,'gross_revenue_minor',revenue_value,'net_revenue_minor',greatest(0,revenue_value-refund_value),
    'view_to_conversation_rate',case when views_value=0 then 0 else round(conversations_value::numeric/views_value,4) end,
    'conversation_to_order_rate',case when conversations_value=0 then 0 else round(orders_value::numeric/conversations_value,4) end,
    'order_to_paid_rate',case when orders_value=0 then 0 else round(paid_value::numeric/orders_value,4) end,
    'disputes',(select count(*) from public.commerce_disputes d join public.commerce_payments p on p.id=d.payment_id where p.business_id=p_business_id and d.created_at>=since_at));
  return result;
end; $$;
revoke all on function public.get_business_conversion_funnel(uuid,integer) from public,anon;
grant execute on function public.get_business_conversion_funnel(uuid,integer) to authenticated;


create or replace function public.get_business_commerce_reconciliation(p_business_id uuid,p_days integer default 30)
returns jsonb language plpgsql stable security definer
set search_path=public,auth,pg_temp set row_security=off as $$
declare since_at timestamptz:=now()-make_interval(days=>greatest(1,least(coalesce(p_days,30),365))); result jsonb;
begin
  if auth.uid() is null or not public.is_business_member(p_business_id,'analyst') then raise exception 'business_access_denied' using errcode='42501'; end if;
  select jsonb_build_object(
    'refund_count',(select count(*) from public.commerce_refunds r join public.commerce_payments p on p.id=r.payment_id where p.business_id=p_business_id and r.created_at>=since_at),
    'refund_pending',(select count(*) from public.commerce_refunds r join public.commerce_payments p on p.id=r.payment_id where p.business_id=p_business_id and r.status in ('requested','pending') and r.created_at>=since_at),
    'refund_failed',(select count(*) from public.commerce_refunds r join public.commerce_payments p on p.id=r.payment_id where p.business_id=p_business_id and r.status='failed' and r.created_at>=since_at),
    'open_disputes',(select count(*) from public.commerce_disputes d join public.commerce_payments p on p.id=d.payment_id where p.business_id=p_business_id and d.status not in ('won','lost','warning_closed') and d.created_at>=since_at),
    'disputes_won',(select count(*) from public.commerce_disputes d join public.commerce_payments p on p.id=d.payment_id where p.business_id=p_business_id and d.status='won' and d.created_at>=since_at),
    'disputes_lost',(select count(*) from public.commerce_disputes d join public.commerce_payments p on p.id=d.payment_id where p.business_id=p_business_id and d.status='lost' and d.created_at>=since_at),
    'payout_pending',(select count(*) from public.commerce_payout_events e join public.commerce_connected_accounts a on a.stripe_account_id=e.stripe_account_id where a.business_id=p_business_id and e.event_type like 'payout.%' and e.status in ('pending','in_transit') and e.occurred_at>=since_at),
    'payout_paid',(select count(*) from public.commerce_payout_events e join public.commerce_connected_accounts a on a.stripe_account_id=e.stripe_account_id where a.business_id=p_business_id and e.event_type like 'payout.%' and e.status='paid' and e.occurred_at>=since_at),
    'payout_failed',(select count(*) from public.commerce_payout_events e join public.commerce_connected_accounts a on a.stripe_account_id=e.stripe_account_id where a.business_id=p_business_id and e.event_type like 'payout.%' and e.status in ('failed','canceled') and e.occurred_at>=since_at),
    'payout_recent',coalesce((select jsonb_agg(jsonb_build_object('event_type',e.event_type,'status',e.status,'amount_minor',e.amount_minor,'currency',e.currency,'occurred_at',e.occurred_at) order by e.occurred_at desc) from (select e.* from public.commerce_payout_events e join public.commerce_connected_accounts a on a.stripe_account_id=e.stripe_account_id where a.business_id=p_business_id and e.occurred_at>=since_at order by e.occurred_at desc limit 10) e),'[]'::jsonb)
  ) into result;
  return result;
end; $$;
revoke all on function public.get_business_commerce_reconciliation(uuid,integer) from public,anon;
grant execute on function public.get_business_commerce_reconciliation(uuid,integer) to authenticated;

commit;
