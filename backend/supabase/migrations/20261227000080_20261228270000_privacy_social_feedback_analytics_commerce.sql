-- Pulse Messenger 4.60.0 — privacy vault, social feedback, creator funnels and commerce operations.
begin;

-- A hidden feed decision is per-user and is never visible to other users.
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

-- Respect viewer feedback in the feed and in the recommended-clips candidate set.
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
      select 1 from public.social_feed_feedback f
      where f.user_id=auth.uid()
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
      ((select count(*) from public.social_post_likes l where l.post_id=p.id)*2
       +(select count(*) from public.social_post_comments c where c.post_id=p.id)*3
       +((select count(*) from public.social_posts rp where rp.repost_of=p.id)
         +(select count(*) from public.social_post_shares sh where sh.post_id=p.id))*4
       +(select count(distinct i.viewer_id) from public.social_post_impressions i where i.post_id=p.id))::numeric
       / (1+greatest(extract(epoch from (now()-p.created_at))/86400,0))
      else 0 end desc,
    p.created_at desc
  limit least(greatest(coalesce(p_limit,40),1),50);
$$;

revoke all on function public.list_social_feed_v2(text,text,boolean,integer,timestamptz) from public,anon;
grant execute on function public.list_social_feed_v2(text,text,boolean,integer,timestamptz) to authenticated;

-- Conversion and engagement metrics are event-derived and bounded to 365 days.
create or replace function public.get_creator_funnel_analytics(p_days integer default 30)
returns jsonb language plpgsql stable security definer
set search_path=public,auth,pg_temp set row_security=off as $$
declare days_value integer:=greatest(1,least(coalesce(p_days,30),365)); since_at timestamptz:=now()-make_interval(days=>greatest(1,least(coalesce(p_days,30),365))); result jsonb;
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

commit;
