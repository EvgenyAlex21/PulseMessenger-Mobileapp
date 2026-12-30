-- Pulse Messenger 4.53.0: privacy-aware creator video pages.
create or replace function public.list_social_author_clips_v2(
  p_author_id uuid,
  p_limit integer default 40,
  p_before timestamptz default null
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
  where auth.uid() is not null and p.author_id=p_author_id and p.post_kind='clip'
    and public.can_view_social_post(p.id,auth.uid())
    and (p_before is null or p.created_at<p_before)
  order by p.created_at desc
  limit least(greatest(coalesce(p_limit,40),1),50);
$$;
revoke all on function public.list_social_author_clips_v2(uuid,integer,timestamptz) from public;
grant execute on function public.list_social_author_clips_v2(uuid,integer,timestamptz) to authenticated;
comment on function public.list_social_author_clips_v2(uuid,integer,timestamptz) is
  'Returns only clips visible to the requesting user under can_view_social_post; used for creator video pages.';
