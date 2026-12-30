-- Pulse Messenger 4.59.0: clip relevance/creator insights and safe cloud schedule lifecycle.
begin;

-- Keep server-stored plaintext only while a cloud-scheduled message is pending/processing.
-- Once sent, cancelled, failed, or invalidated by an E2E upgrade, wipe the duplicate body.
update public.scheduled_messages set message_body=null
  where crypto_protocol='SERVER_STORED' and status in ('sent','cancelled','failed','expired');
alter table public.scheduled_messages drop constraint if exists scheduled_messages_payload_mode_check;
alter table public.scheduled_messages add constraint scheduled_messages_payload_mode_check check (
  (crypto_protocol='MLS' and encrypted_payload is not null and message_body is null)
  or (crypto_protocol='SERVER_STORED' and encrypted_payload is null and message_type='text' and
      ((status in ('pending','processing') and message_body is not null and char_length(btrim(message_body)) between 1 and 20000)
       or (status in ('sent','cancelled','failed','expired') and message_body is null)))
);

create or replace function public.reject_server_stored_schedule_in_e2e()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if new.crypto_protocol='SERVER_STORED' and exists(
    select 1 from public.pulse_e2e_conversations e where e.chat_id=new.chat_id and e.state='active'
  ) then raise exception 'cloud_schedule_disabled_for_e2e_chat'; end if;
  return new;
end; $$;
drop trigger if exists scheduled_messages_e2e_guard on public.scheduled_messages;
create trigger scheduled_messages_e2e_guard before insert or update of chat_id,crypto_protocol
  on public.scheduled_messages for each row execute function public.reject_server_stored_schedule_in_e2e();

create or replace function public.cancel_cloud_schedules_when_e2e_activates()
returns trigger language plpgsql security definer set search_path=public,pg_temp as $$
begin
  if new.state='active' and (tg_op='INSERT' or old.state is distinct from new.state) then
    update public.scheduled_messages
      set status='failed',message_body=null,last_error='chat_became_e2e_before_delivery',updated_at=now()
      where chat_id=new.chat_id and crypto_protocol='SERVER_STORED' and status in ('pending','processing');
  end if;
  return new;
end; $$;
drop trigger if exists pulse_cancel_cloud_schedule_on_e2e on public.pulse_e2e_conversations;
create trigger pulse_cancel_cloud_schedule_on_e2e after insert or update of state
  on public.pulse_e2e_conversations for each row execute function public.cancel_cloud_schedules_when_e2e_activates();

-- Existing pending plaintext schedules in a chat that has since enabled MLS are invalidated.
update public.scheduled_messages s
  set status='failed',message_body=null,last_error='chat_became_e2e_before_delivery',updated_at=now()
  where s.crypto_protocol='SERVER_STORED' and s.status in ('pending','processing')
    and exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=s.chat_id and e.state='active');

create or replace function public.pulse_reschedule_cloud_scheduled_message(
  p_schedule_id uuid,p_body text,p_scheduled_for timestamptz
) returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer; target public.scheduled_messages%rowtype;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  if p_body is null or char_length(btrim(p_body)) not between 1 and 20000 then raise exception 'invalid_scheduled_message_body'; end if;
  if p_scheduled_for is null or p_scheduled_for<now()+interval '1 minute' or p_scheduled_for>now()+interval '365 days' then raise exception 'invalid_scheduled_time'; end if;
  select * into target from public.scheduled_messages where id=p_schedule_id and user_id=auth.uid() for update;
  if target.id is null or target.crypto_protocol<>'SERVER_STORED' or target.status<>'pending' then return false; end if;
  if not public.is_chat_member(target.chat_id) then raise exception 'not_chat_member'; end if;
  if exists(select 1 from public.pulse_e2e_conversations e where e.chat_id=target.chat_id and e.state='active') then raise exception 'cloud_schedule_disabled_for_e2e_chat'; end if;
  update public.scheduled_messages set message_body=trim(p_body),scheduled_for=p_scheduled_for,
    attempts=0,last_error=null,updated_at=now() where id=p_schedule_id and user_id=auth.uid() and status='pending';
  get diagnostics affected=row_count;
  return affected=1;
end; $$;
revoke all on function public.pulse_reschedule_cloud_scheduled_message(uuid,text,timestamptz) from public,anon;
grant execute on function public.pulse_reschedule_cloud_scheduled_message(uuid,text,timestamptz) to authenticated;

-- Cancellation also erases the server-stored plaintext body required only while pending.
create or replace function public.pulse_cancel_cloud_scheduled_message(p_schedule_id uuid)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  update public.scheduled_messages
    set status='cancelled',message_body=null,updated_at=now()
    where id=p_schedule_id and user_id=auth.uid() and status in ('pending','failed')
      and crypto_protocol='SERVER_STORED';
  get diagnostics affected=row_count;
  return affected=1;
end; $$;
revoke all on function public.pulse_cancel_cloud_scheduled_message(uuid) from public,anon;
grant execute on function public.pulse_cancel_cloud_scheduled_message(uuid) to authenticated;

-- Make watch accumulation idempotent per playback session rather than keeping only the
-- maximum from all sessions in a day. Existing aggregates are retained as a synthetic session.
alter table public.social_clip_watch_events add column if not exists watch_session_id uuid;
update public.social_clip_watch_events set watch_session_id=gen_random_uuid() where watch_session_id is null;
alter table public.social_clip_watch_events alter column watch_session_id set default gen_random_uuid();
alter table public.social_clip_watch_events alter column watch_session_id set not null;
alter table public.social_clip_watch_events drop constraint if exists social_clip_watch_events_pkey;
alter table public.social_clip_watch_events add constraint social_clip_watch_events_pkey
  primary key(post_id,viewer_id,watch_date,watch_session_id);

-- Clients send the same cumulative total with each sampler tick; session id makes retries
-- idempotent while different view sessions accumulate independently.
drop function if exists public.record_social_clip_watch(uuid,integer,integer,boolean,boolean);
create function public.record_social_clip_watch(
  p_post_id uuid,p_watch_session_id uuid,p_watched_ms integer,p_duration_ms integer,
  p_completed boolean default false,p_skipped boolean default false
) returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
begin
  if auth.uid() is null or not public.can_view_social_post(p_post_id,auth.uid()) then return false; end if;
  if p_watch_session_id is null or p_watched_ms not between 0 and 90000 or p_duration_ms not between 1 and 90000 then
    raise exception 'invalid_clip_watch_duration';
  end if;
  if p_completed and (p_duration_ms<1000 or p_watched_ms<p_duration_ms*0.8) then raise exception 'invalid_clip_completion'; end if;
  if p_skipped and p_watched_ms>10000 then raise exception 'invalid_clip_skip'; end if;
  if not exists(select 1 from public.social_posts p where p.id=p_post_id and p.post_kind='clip') then raise exception 'not_a_clip'; end if;
  insert into public.social_clip_watch_events(post_id,viewer_id,watch_date,watch_session_id,watched_ms,duration_ms,completed,skipped)
  values(p_post_id,auth.uid(),current_date,p_watch_session_id,p_watched_ms,p_duration_ms,coalesce(p_completed,false),coalesce(p_skipped,false))
  on conflict(post_id,viewer_id,watch_date,watch_session_id) do update set
    watched_ms=greatest(social_clip_watch_events.watched_ms,excluded.watched_ms),
    duration_ms=greatest(social_clip_watch_events.duration_ms,excluded.duration_ms),
    completed=social_clip_watch_events.completed or excluded.completed,
    skipped=social_clip_watch_events.skipped or excluded.skipped,updated_at=now();
  return true;
end; $$;
revoke all on function public.record_social_clip_watch(uuid,uuid,integer,integer,boolean,boolean) from public,anon;
grant execute on function public.record_social_clip_watch(uuid,uuid,integer,integer,boolean,boolean) to authenticated;

-- A bounded, personalized candidate ranker. It uses observable signals, not an ML model.
create or replace function public.list_social_recommended_clips_v3(p_limit integer default 40)
returns table(
  post_id uuid,author_id uuid,author_name text,username text,body text,created_at timestamptz,
  audience text,post_kind text,repost_of uuid,original_author_name text,original_body text,
  likes_count bigint,liked_by_me boolean,comments_count bigint,shares_count bigint,views_count bigint,
  media_items jsonb,hashtags text[]
) language sql stable security definer
set search_path=public,auth set row_security=off as $$
  with candidates as (
    select * from public.list_social_feed_v2('latest',null,true,50,null)
  ), signals as (
    select c.post_id,
      count(distinct w.viewer_id) filter(where w.completed) as completions,
      count(distinct w.viewer_id) filter(where w.skipped) as skips,
      coalesce(avg(w.watched_ms::numeric/nullif(w.duration_ms,0)),0) as avg_watch_ratio
    from candidates c left join public.social_clip_watch_events w
      on w.post_id=c.post_id and w.viewer_id=auth.uid() and w.watch_date>=current_date-6
    group by c.post_id
  )
  select c.post_id,c.author_id,c.author_name,c.username,c.body,c.created_at,c.audience,c.post_kind,c.repost_of,
    c.original_author_name,c.original_body,c.likes_count,c.liked_by_me,c.comments_count,c.shares_count,c.views_count,c.media_items,c.hashtags
  from candidates c join signals s on s.post_id=c.post_id
  order by (
      (ln(1+c.likes_count::numeric)*0.45 + ln(1+c.comments_count::numeric)*0.75 + ln(1+c.views_count::numeric)*0.20)
      + least(s.avg_watch_ratio,1.0)*4.0 + least(s.completions,3)*0.75 - least(s.skips,4)*0.8
      + case when exists(select 1 from public.social_creator_follows f where f.creator_id=c.author_id and f.follower_id=auth.uid()) then 1.5 else 0 end
    ) / (1 + greatest(extract(epoch from (now()-c.created_at))/86400,0)/3) desc,
    c.created_at desc
  limit least(greatest(coalesce(p_limit,40),1),50);
$$;
revoke all on function public.list_social_recommended_clips_v3(integer) from public,anon;
grant execute on function public.list_social_recommended_clips_v3(integer) to authenticated;

create or replace function public.list_social_clip_creator_insights(p_days integer default 30)
returns table(
  clip_id uuid,body text,views bigint,unique_viewers bigint,watch_time_ms bigint,
  average_completion numeric,completions bigint,skips bigint
) language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  return query
    with own_clips as (
      select p.id,p.body from public.social_posts p
      where p.author_id=auth.uid() and p.post_kind='clip' and p.moderation_status in ('visible','limited')
    ), impressions as (
      select i.post_id,count(*) as views,count(distinct i.viewer_id) as unique_viewers
      from public.social_post_impressions i join own_clips c on c.id=i.post_id
      where i.view_date>=current_date-least(greatest(coalesce(p_days,30),1),90)+1
      group by i.post_id
    ), watch as (
      select w.post_id,sum(w.watched_ms)::bigint as watch_time_ms,
        avg(w.watched_ms::numeric/nullif(w.duration_ms,0)) as average_completion,
        count(*) filter(where w.completed)::bigint as completions,
        count(*) filter(where w.skipped)::bigint as skips
      from public.social_clip_watch_events w join own_clips c on c.id=w.post_id
      where w.watch_date>=current_date-least(greatest(coalesce(p_days,30),1),90)+1
      group by w.post_id
    )
    select c.id,c.body,coalesce(i.views,0),coalesce(i.unique_viewers,0),coalesce(w.watch_time_ms,0),
      coalesce(w.average_completion,0),coalesce(w.completions,0),coalesce(w.skips,0)
    from own_clips c left join impressions i on i.post_id=c.id left join watch w on w.post_id=c.id
    order by coalesce(i.views,0) desc,c.id;
end; $$;
revoke all on function public.list_social_clip_creator_insights(integer) from public,anon;
grant execute on function public.list_social_clip_creator_insights(integer) to authenticated;

create or replace function public.update_own_social_clip(p_post_id uuid,p_body text)
returns boolean language plpgsql security definer set search_path=public,auth,pg_temp as $$
declare affected integer;
begin
  if auth.uid() is null then raise exception 'authentication_required'; end if;
  if p_body is null or char_length(p_body)>2000 then raise exception 'clip_caption_too_long'; end if;
  update public.social_posts set body=trim(p_body),edited_at=now()
    where id=p_post_id and author_id=auth.uid() and post_kind='clip' and moderation_status<>'removed';
  get diagnostics affected=row_count;
  return affected=1;
end; $$;
revoke all on function public.update_own_social_clip(uuid,text) from public,anon;
grant execute on function public.update_own_social_clip(uuid,text) to authenticated;

-- Indexes keep the per-viewer and creator analytics bounded.
create index if not exists social_clip_watch_post_date_idx on public.social_clip_watch_events(post_id,watch_date desc);


-- Cursor-paginated creator pages now return up to 100 clips per request instead of a hard 50-row wall.
drop function if exists public.list_social_author_clips_v2(uuid,integer,timestamptz);
create function public.list_social_author_clips_v2(
  p_author_id uuid,p_limit integer default 40,p_before timestamptz default null,p_before_id uuid default null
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
  from public.social_posts p left join public.profiles pr on pr.id=p.author_id
  left join public.social_posts op on op.id=p.repost_of and public.can_view_social_post(op.id,auth.uid())
  left join public.profiles opr on opr.id=op.author_id
  where auth.uid() is not null and p.author_id=p_author_id and p.post_kind='clip'
    and public.can_view_social_post(p.id,auth.uid())
    and (p_before is null or p.created_at<p_before or (p.created_at=p_before and p_before_id is not null and p.id<p_before_id))
  order by p.created_at desc,p.id desc limit least(greatest(coalesce(p_limit,40),1),100);
$$;
revoke all on function public.list_social_author_clips_v2(uuid,integer,timestamptz,uuid) from public,anon;
grant execute on function public.list_social_author_clips_v2(uuid,integer,timestamptz,uuid) to authenticated;

commit;
