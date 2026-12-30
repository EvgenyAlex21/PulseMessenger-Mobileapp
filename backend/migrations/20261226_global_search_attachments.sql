-- Pulse Messenger 4.17.0: extend unified search with message attachment names and MIME types.
-- Run after messaging, social feed, channels and profile migrations.

create or replace function public.search_pulse(p_query text,p_limit integer default 80)
returns table(
  result_type text,result_id uuid,title text,subtitle text,preview text,
  created_at timestamptz,parent_id uuid
)
language sql stable security definer set search_path=public,auth as $$
  with q as (
    select '%' || left(trim(coalesce(p_query,'')),120) || '%' as pattern
  ), results as (
    -- Messages are visible only to members of the containing chat.
    select 'message'::text as result_type, msg.id as result_id,
      coalesce(nullif(c.title,''),'Личный чат') as title,
      coalesce(nullif(p.display_name,''),p.username,'Участник чата') as subtitle,
      left(msg.body,220) as preview, msg.created_at, msg.chat_id as parent_id
    from public.messages msg
    join public.chat_members mine on mine.chat_id=msg.chat_id and mine.user_id=auth.uid()
    join public.chats c on c.id=msg.chat_id
    left join public.profiles p on p.id=msg.sender_id
    cross join q
    where msg.body ilike q.pattern

    union all

    -- Attachment names and MIME types are searchable, but only inside chats
    -- where the current authenticated user is a member.
    select 'message_attachment'::text, msg.id,
      coalesce(nullif(c.title,''),'Личный чат'),
      coalesce(nullif(p.display_name,''),p.username,'Участник чата'),
      left('Вложение: ' || ma.file_name ||
        case when nullif(ma.mime_type,'') is not null then ' · ' || ma.mime_type else '' end,220),
      msg.created_at, msg.chat_id
    from public.message_attachments ma
    join public.messages msg on msg.id=ma.message_id
    join public.chat_members mine on mine.chat_id=msg.chat_id and mine.user_id=auth.uid()
    join public.chats c on c.id=msg.chat_id
    left join public.profiles p on p.id=msg.sender_id
    cross join q
    where ma.file_name ilike q.pattern
       or coalesce(ma.mime_type,'') ilike q.pattern

    union all

    -- Chat and group names are searchable even if no message body matches.
    select 'chat'::text,c.id,coalesce(nullif(c.title,''),'Личный чат'),
      case when c.type='group' then 'Групповой чат' else 'Личный чат' end,
      'Открыть переписку',c.created_at,c.id
    from public.chats c
    join public.chat_members mine on mine.chat_id=c.id and mine.user_id=auth.uid()
    cross join q
    where coalesce(c.title,'') ilike q.pattern

    union all

    -- Social posts are public to authenticated users under the feed's RLS policy.
    select 'social_post'::text, sp.id,
      coalesce(nullif(p.display_name,''),p.username,'Пользователь'),
      '@' || coalesce(p.username,''),
      left(sp.body,220),sp.created_at,sp.id
    from public.social_posts sp
    left join public.profiles p on p.id=sp.author_id
    cross join q
    where sp.body ilike q.pattern

    union all

    -- Public channels and private channels joined by the current user.
    select 'channel_message'::text, cm.id, ch.title,
      coalesce(nullif(p.display_name,''),p.username,'Автор канала'),
      left(cm.body,220),cm.created_at,ch.id
    from public.pulse_channel_messages cm
    join public.pulse_channels ch on ch.id=cm.channel_id
    left join public.profiles p on p.id=cm.author_id
    cross join q
    where cm.body ilike q.pattern
      and (ch.visibility='public' or exists(
        select 1 from public.pulse_channel_members mem
        where mem.channel_id=ch.id and mem.user_id=auth.uid()
      ))

    union all

    select 'channel'::text,ch.id,ch.title,ch.description,
      left(ch.description,220),ch.created_at,ch.id
    from public.pulse_channels ch
    cross join q
    where ch.title ilike q.pattern
      and (ch.visibility='public' or exists(
        select 1 from public.pulse_channel_members mem
        where mem.channel_id=ch.id and mem.user_id=auth.uid()
      ))

    union all

    select 'profile'::text,p.id,
      coalesce(nullif(p.display_name,''),p.username,'Пользователь'),
      '@' || coalesce(p.username,''),
      'Профиль Pulse',now(),p.id
    from public.profiles p
    cross join q
    where p.id <> auth.uid()
      and (p.display_name ilike q.pattern or p.username ilike q.pattern)
  )
  select r.result_type,r.result_id,r.title,r.subtitle,r.preview,r.created_at,r.parent_id
  from results r
  where auth.uid() is not null
  order by r.created_at desc
  limit greatest(1,least(coalesce(p_limit,80),100));
$$;

revoke all on function public.search_pulse(text,integer) from public;
grant execute on function public.search_pulse(text,integer) to authenticated;
