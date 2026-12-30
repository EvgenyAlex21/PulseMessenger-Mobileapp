begin;

-- Pulse Messenger 4.55.0: full-text search support over the existing permission-scoped search surface.
-- Run after 20261227160000_global_search_chat_scope_and_indexes.sql.

-- Replace the previous signature to add p_chat_query without PostgREST overload ambiguity.
-- Remove the previous signature before adding sort and offset parameters.
-- This avoids ambiguous PostgREST RPC overload resolution.
drop function if exists public.search_pulse_advanced(
  text, timestamptz, timestamptz, text, text, bigint, bigint, integer
);

drop function if exists public.search_pulse_advanced(text, timestamptz, timestamptz, text, text, bigint, bigint, integer, text, integer);

create or replace function public.search_pulse_advanced(
  p_query text,
  p_from timestamptz default null,
  p_to timestamptz default null,
  p_author_query text default null,
  p_message_type text default null,
  p_min_size bigint default null,
  p_max_size bigint default null,
  p_limit integer default 51,
  p_sort_mode text default 'relevance',
  p_offset integer default 0,
  p_chat_query text default null
)
returns table(
  result_type text,
  result_id uuid,
  title text,
  subtitle text,
  preview text,
  created_at timestamptz,
  parent_id uuid
)
language sql
stable
security definer
set search_path = public, auth
as $$
  with q as (
    select
      '%' || left(trim(coalesce(p_query, '')), 120) || '%' as pattern,
      websearch_to_tsquery('simple', left(trim(coalesce(p_query, '')), 120)) as ts_query
  ),
  filter_state as (
    select (
      p_from is not null
      or p_to is not null
      or nullif(trim(coalesce(p_author_query, '')), '') is not null
      or nullif(trim(coalesce(p_message_type, '')), '') is not null
      or p_min_size is not null
      or p_max_size is not null
      or nullif(trim(coalesce(p_chat_query, '')), '') is not null
    ) as is_active
  ),
  results as (
    -- Message body matches. Membership is explicitly verified because this
    -- function runs as SECURITY DEFINER.
    select
      'message'::text as result_type,
      msg.id as result_id,
      coalesce(nullif(c.title, ''), 'Личный чат') as title,
      coalesce(nullif(p.display_name, ''), p.username, 'Участник чата') as subtitle,
      left(coalesce(msg.body, ''), 220) as preview,
      msg.created_at,
      msg.chat_id as parent_id
    from public.messages msg
    join public.chat_members mine
      on mine.chat_id = msg.chat_id and mine.user_id = auth.uid()
    join public.chats c on c.id = msg.chat_id
    left join public.profiles p on p.id = msg.sender_id
    cross join q
    where (msg.body ilike q.pattern or to_tsvector('simple', coalesce(msg.body, '')) @@ q.ts_query)
      and (p_from is null or msg.created_at >= p_from)
      and (p_to is null or msg.created_at < p_to)
      and (nullif(trim(coalesce(p_chat_query, '')), '') is null or coalesce(c.title, '') ilike '%' || trim(p_chat_query) || '%')
      and (
        nullif(trim(coalesce(p_author_query, '')), '') is null
        or coalesce(p.display_name, '') ilike '%' || trim(p_author_query) || '%'
        or coalesce(p.username, '') ilike '%' || trim(p_author_query) || '%'
      )
      and (
        nullif(trim(coalesce(p_message_type, '')), '') is null
        or msg.message_type = trim(p_message_type)
      )
      and (
        (p_min_size is null and p_max_size is null)
        or exists (
          select 1
          from public.message_attachments size_match
          where size_match.message_id = msg.id
            and size_match.size_bytes is not null
            and (p_min_size is null or size_match.size_bytes >= p_min_size)
            and (p_max_size is null or size_match.size_bytes <= p_max_size)
        )
      )

    union all

    -- Attachment names and MIME types, filtered by author, date, message type
    -- and the stored byte size.
    select
      'message_attachment'::text,
      msg.id,
      coalesce(nullif(c.title, ''), 'Личный чат'),
      coalesce(nullif(p.display_name, ''), p.username, 'Участник чата'),
      left(
        'Вложение: ' || ma.file_name ||
        case when nullif(ma.mime_type, '') is not null then ' · ' || ma.mime_type else '' end ||
        case when ma.size_bytes is not null then ' · ' || round(ma.size_bytes::numeric / 1048576, 2)::text || ' МБ' else '' end,
        220
      ),
      msg.created_at,
      msg.chat_id
    from public.messages msg
    join public.chat_members mine
      on mine.chat_id = msg.chat_id and mine.user_id = auth.uid()
    join public.chats c on c.id = msg.chat_id
    left join public.profiles p on p.id = msg.sender_id
    cross join q
    cross join lateral (
      -- A message can have several matching files. Return one deterministic
      -- representative attachment per message so paging has unique keys.
      select candidate.file_name, candidate.mime_type, candidate.size_bytes
      from public.message_attachments candidate
      where candidate.message_id = msg.id
        and (candidate.file_name ilike q.pattern or coalesce(candidate.mime_type, '') ilike q.pattern or to_tsvector('simple', coalesce(candidate.file_name, '') || ' ' || coalesce(candidate.mime_type, '')) @@ q.ts_query)
        and (p_min_size is null or (candidate.size_bytes is not null and candidate.size_bytes >= p_min_size))
        and (p_max_size is null or (candidate.size_bytes is not null and candidate.size_bytes <= p_max_size))
      order by candidate.created_at desc, candidate.id asc
      limit 1
    ) ma
    where (p_from is null or msg.created_at >= p_from)
      and (p_to is null or msg.created_at < p_to)
      and (nullif(trim(coalesce(p_chat_query, '')), '') is null or coalesce(c.title, '') ilike '%' || trim(p_chat_query) || '%')
      and (
        nullif(trim(coalesce(p_author_query, '')), '') is null
        or coalesce(p.display_name, '') ilike '%' || trim(p_author_query) || '%'
        or coalesce(p.username, '') ilike '%' || trim(p_author_query) || '%'
      )
      and (
        nullif(trim(coalesce(p_message_type, '')), '') is null
        or msg.message_type = trim(p_message_type)
      )

    union all

    -- OCR/transcription matches are private to the user who created the index.
    -- Explicit membership and user_id checks are retained because this RPC is SECURITY DEFINER.
    select
      'message_attachment'::text,
      msg.id,
      coalesce(nullif(c.title, ''), 'Личный чат'),
      coalesce(nullif(p.display_name, ''), p.username, 'Участник чата'),
      left('Текст из вложения: ' || indexed.search_text, 220),
      msg.created_at,
      msg.chat_id
    from public.messages msg
    join public.chat_members mine
      on mine.chat_id = msg.chat_id and mine.user_id = auth.uid()
    join public.chats c on c.id = msg.chat_id
    left join public.profiles p on p.id = msg.sender_id
    cross join q
    cross join lateral (
      select idx.search_text
      from public.message_attachments ma
      join public.message_attachment_search_index idx on idx.attachment_id = ma.id
      where ma.message_id = msg.id
        and idx.user_id = auth.uid()
        and (idx.search_text ilike q.pattern or to_tsvector('simple', coalesce(idx.search_text, '')) @@ q.ts_query)
      order by idx.updated_at desc
      limit 1
    ) indexed
    where (p_from is null or msg.created_at >= p_from)
      and (p_to is null or msg.created_at < p_to)
      and (nullif(trim(coalesce(p_chat_query, '')), '') is null or coalesce(c.title, '') ilike '%' || trim(p_chat_query) || '%')
      and (
        nullif(trim(coalesce(p_author_query, '')), '') is null
        or coalesce(p.display_name, '') ilike '%' || trim(p_author_query) || '%'
        or coalesce(p.username, '') ilike '%' || trim(p_author_query) || '%'
      )
      and (nullif(trim(coalesce(p_message_type, '')), '') is null or msg.message_type = trim(p_message_type))
      and (
        (p_min_size is null and p_max_size is null)
        or exists (
          select 1 from public.message_attachments sized
          where sized.message_id = msg.id
            and sized.size_bytes is not null
            and (p_min_size is null or sized.size_bytes >= p_min_size)
            and (p_max_size is null or sized.size_bytes <= p_max_size)
        )
      )

    union all

    -- Non-message global search results are kept when no advanced filter is set.
    select
      'chat'::text,
      c.id,
      coalesce(nullif(c.title, ''), 'Личный чат'),
      case when c.type = 'group' then 'Групповой чат' else 'Личный чат' end,
      'Открыть переписку',
      c.created_at,
      c.id
    from public.chats c
    join public.chat_members mine on mine.chat_id = c.id and mine.user_id = auth.uid()
    cross join q
    cross join filter_state fs
    where (coalesce(c.title, '') ilike q.pattern or to_tsvector('simple', coalesce(c.title, '')) @@ q.ts_query) and not fs.is_active

    union all

    select
      'social_post'::text,
      sp.id,
      coalesce(nullif(p.display_name, ''), p.username, 'Пользователь'),
      '@' || coalesce(p.username, ''),
      left(sp.body, 220),
      sp.created_at,
      sp.id
    from public.social_posts sp
    left join public.profiles p on p.id = sp.author_id
    cross join q
    cross join filter_state fs
    where (sp.body ilike q.pattern or to_tsvector('simple', coalesce(sp.body, '')) @@ q.ts_query) and not fs.is_active

    union all

    select
      'channel_message'::text,
      cm.id,
      ch.title,
      coalesce(nullif(p.display_name, ''), p.username, 'Автор канала'),
      left(cm.body, 220),
      cm.created_at,
      ch.id
    from public.pulse_channel_messages cm
    join public.pulse_channels ch on ch.id = cm.channel_id
    left join public.profiles p on p.id = cm.author_id
    cross join q
    cross join filter_state fs
    where (cm.body ilike q.pattern or to_tsvector('simple', coalesce(cm.body, '')) @@ q.ts_query)
      and not fs.is_active
      and (
        ch.visibility = 'public'
        or exists (
          select 1 from public.pulse_channel_members mem
          where mem.channel_id = ch.id and mem.user_id = auth.uid()
        )
      )

    union all

    select
      'channel'::text,
      ch.id,
      ch.title,
      ch.description,
      left(ch.description, 220),
      ch.created_at,
      ch.id
    from public.pulse_channels ch
    cross join q
    cross join filter_state fs
    where (ch.title ilike q.pattern or to_tsvector('simple', coalesce(ch.title, '')) @@ q.ts_query)
      and not fs.is_active
      and (
        ch.visibility = 'public'
        or exists (
          select 1 from public.pulse_channel_members mem
          where mem.channel_id = ch.id and mem.user_id = auth.uid()
        )
      )

    union all

    select
      'profile'::text,
      p.id,
      coalesce(nullif(p.display_name, ''), p.username, 'Пользователь'),
      '@' || coalesce(p.username, ''),
      'Профиль Pulse',
      p.created_at,
      p.id
    from public.profiles p
    cross join q
    cross join filter_state fs
    where p.id <> auth.uid()
      and (p.display_name ilike q.pattern or p.username ilike q.pattern or to_tsvector('simple', coalesce(p.display_name, '') || ' ' || coalesce(p.username, '')) @@ q.ts_query)
      and not fs.is_active
  )
  select
    r.result_type, r.result_id, r.title, r.subtitle,
    r.preview, r.created_at, r.parent_id
  from results r
  where auth.uid() is not null
  order by
    case
      when lower(coalesce(p_sort_mode, 'relevance')) = 'newest' then 0
      when lower(coalesce(r.preview, '')) = lower(left(trim(coalesce(p_query, '')), 120)) then 0
      when lower(coalesce(r.title, '')) = lower(left(trim(coalesce(p_query, '')), 120)) then 1
      when lower(coalesce(r.preview, '')) like lower(left(trim(coalesce(p_query, '')), 120)) || '%' then 2
      when lower(coalesce(r.title, '')) like lower(left(trim(coalesce(p_query, '')), 120)) || '%' then 3
      when lower(coalesce(r.subtitle, '')) like '%' || lower(left(trim(coalesce(p_query, '')), 120)) || '%' then 4
      else 5
    end asc,
    r.created_at desc,
    r.result_type asc,
    r.result_id asc
  limit greatest(1, least(coalesce(p_limit, 51), 100))
  offset greatest(0, coalesce(p_offset, 0));
$$;

revoke all on function public.search_pulse_advanced(
  text, timestamptz, timestamptz, text, text, bigint, bigint, integer, text, integer, text
) from public;

grant execute on function public.search_pulse_advanced(
  text, timestamptz, timestamptz, text, text, bigint, bigint, integer, text, integer, text
) to authenticated;

create index if not exists messages_created_at_search_idx
  on public.messages (created_at desc);
create index if not exists message_attachments_size_search_idx
  on public.message_attachments (size_bytes);
create index if not exists message_attachments_file_name_search_idx
  on public.message_attachments (file_name);

-- Trigram indexes make substring search practical as message history grows.
create extension if not exists pg_trgm;

-- Full-text GIN indexes complement the trigram indexes: users can search by
-- tokenized words as well as partial substrings. The fixed 'simple' config
-- preserves Russian and other Unicode tokens without language-specific stemming.
create index if not exists messages_body_fts_search_idx
  on public.messages using gin (to_tsvector('simple', coalesce(body, '')));
create index if not exists social_posts_body_fts_search_idx
  on public.social_posts using gin (to_tsvector('simple', coalesce(body, '')));
create index if not exists channel_messages_body_fts_search_idx
  on public.pulse_channel_messages using gin (to_tsvector('simple', coalesce(body, '')));
create index if not exists chats_title_fts_search_idx
  on public.chats using gin (to_tsvector('simple', coalesce(title, '')));
create index if not exists profiles_name_fts_search_idx
  on public.profiles using gin (to_tsvector('simple', coalesce(display_name, '') || ' ' || coalesce(username, '')));
create index if not exists message_attachments_file_fts_search_idx
  on public.message_attachments using gin (to_tsvector('simple', coalesce(file_name, '') || ' ' || coalesce(mime_type, '')));
create index if not exists attachment_search_text_fts_idx
  on public.message_attachment_search_index using gin (to_tsvector('simple', coalesce(search_text, '')));

create index if not exists messages_body_trgm_search_idx on public.messages using gin (body gin_trgm_ops);
create index if not exists chats_title_trgm_search_idx on public.chats using gin (title gin_trgm_ops);
create index if not exists social_posts_body_trgm_search_idx on public.social_posts using gin (body gin_trgm_ops);
create index if not exists channel_messages_body_trgm_search_idx on public.pulse_channel_messages using gin (body gin_trgm_ops);


notify pgrst, 'reload schema';

commit;
