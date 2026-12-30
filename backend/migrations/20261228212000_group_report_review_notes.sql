-- Pulse Messenger 4.55.0: durable moderator review notes for group reports.
-- Run after 20261226_pulse_foundation_hardening.sql.

begin;

alter table public.content_reports
  add column if not exists review_note text not null default ''
  check (char_length(review_note) <= 1000);


-- Expose the stored note to the moderation panel.
drop function if exists public.list_group_reports(uuid,integer);
create function public.list_group_reports(p_chat_id uuid,p_limit integer default 50)
returns table(
  id uuid,message_id uuid,reported_user_id uuid,reporter_name text,reported_user_name text,
  reason text,details text,status text,created_at timestamptz,review_note text
)
language plpgsql stable security definer
set search_path=public,auth set row_security=off as $$
begin
  if auth.uid() is null or not exists(
    select 1 from public.chat_members
    where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')
  ) then raise exception 'Жалобы доступны только администрации'; end if;
  return query
    select r.id,r.message_id,r.reported_user_id,
      coalesce(reporter.display_name,reporter.username,'Пользователь'),
      coalesce(target.display_name,target.username,'Участник'),
      r.reason,r.details,r.status,r.created_at,r.review_note
    from public.content_reports r
    left join public.profiles reporter on reporter.id=r.reporter_id
    left join public.profiles target on target.id=r.reported_user_id
    where r.chat_id=p_chat_id
    order by r.created_at desc
    limit greatest(1,least(coalesce(p_limit,50),100));
end; $$;

-- Replace the previous 3-argument function so PostgREST has one unambiguous RPC.
drop function if exists public.review_group_report(uuid,uuid,text);
create function public.review_group_report(
  p_chat_id uuid,p_report_id uuid,p_status text,p_review_note text default ''
) returns boolean
language plpgsql security definer
set search_path=public,auth set row_security=off as $$
declare target_user uuid; report_reason text;
begin
  if auth.uid() is null or not exists(
    select 1 from public.chat_members
    where chat_id=p_chat_id and user_id=auth.uid() and role in ('owner','admin')
  ) then raise exception 'Недостаточно прав для рассмотрения жалобы'; end if;
  if p_status is null or p_status not in ('reviewing','resolved','dismissed') then
    raise exception 'Недопустимый статус жалобы';
  end if;
  if length(coalesce(p_review_note,''))>1000 then raise exception 'Комментарий модератора слишком длинный'; end if;
  update public.content_reports
    set status=p_status,reviewed_at=now(),reviewed_by=auth.uid(),
        review_note=case when nullif(btrim(coalesce(p_review_note,'')),'') is null then review_note
          else left(btrim(p_review_note),1000) end
    where id=p_report_id and chat_id=p_chat_id and status in ('open','reviewing')
    returning reported_user_id,reason into target_user,report_reason;
  if not found then raise exception 'Жалоба уже обработана или не найдена'; end if;
  insert into public.group_admin_actions(chat_id,actor_id,target_id,action,details)
    values(p_chat_id,auth.uid(),target_user,'report_'||p_status,
      'Рассмотрена жалоба: '||coalesce(report_reason,'other')||case when nullif(btrim(coalesce(p_review_note,'')),'') is null then '' else '. Комментарий: '||left(btrim(p_review_note),700) end);
  return true;
end; $$;

revoke all on function public.list_group_reports(uuid,integer) from public;
revoke all on function public.review_group_report(uuid,uuid,text,text) from public;
grant execute on function public.list_group_reports(uuid,integer) to authenticated;
grant execute on function public.review_group_report(uuid,uuid,text,text) to authenticated;

notify pgrst, 'reload schema';

commit;
