-- Pulse Messenger 1.0.0: friend requests and friend list.
create table if not exists public.friend_requests (
  id uuid primary key default gen_random_uuid(),
  sender_id uuid not null references auth.users(id) on delete cascade,
  receiver_id uuid not null references auth.users(id) on delete cascade,
  status text not null default 'pending' check (status in ('pending','accepted','declined','cancelled')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint friend_requests_not_self check (sender_id <> receiver_id),
  constraint friend_requests_unique_pair unique (sender_id, receiver_id)
);
create index if not exists friend_requests_receiver_status_idx on public.friend_requests(receiver_id,status,created_at desc);
create index if not exists friend_requests_sender_status_idx on public.friend_requests(sender_id,status,created_at desc);
alter table public.friend_requests enable row level security;
drop policy if exists friend_requests_select_participant on public.friend_requests;
create policy friend_requests_select_participant on public.friend_requests for select to authenticated
using (auth.uid() = sender_id or auth.uid() = receiver_id);
drop policy if exists friend_requests_insert_sender on public.friend_requests;
create policy friend_requests_insert_sender on public.friend_requests for insert to authenticated
with check (auth.uid() = sender_id and status = 'pending');
drop policy if exists friend_requests_update_receiver on public.friend_requests;
create policy friend_requests_update_receiver on public.friend_requests for update to authenticated
using (auth.uid() = receiver_id and status = 'pending')
with check (auth.uid() = receiver_id and status in ('accepted','declined'));

create or replace function public.send_friend_request(p_username text)
returns uuid language plpgsql security definer set search_path = public, auth as $$
declare target_id uuid; request_id uuid;
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  select id into target_id from public.profiles where lower(username)=lower(trim(leading '@' from p_username)) limit 1;
  if target_id is null then raise exception 'Пользователь не найден'; end if;
  if target_id = auth.uid() then raise exception 'Нельзя добавить самого себя'; end if;
  if exists(select 1 from public.friend_requests where status='accepted' and
      ((sender_id=auth.uid() and receiver_id=target_id) or (sender_id=target_id and receiver_id=auth.uid()))) then
    raise exception 'Вы уже друзья';
  end if;
  select id into request_id from public.friend_requests where
    ((sender_id=auth.uid() and receiver_id=target_id) or (sender_id=target_id and receiver_id=auth.uid()))
    and status='pending' limit 1;
  if request_id is not null then return request_id; end if;
  insert into public.friend_requests(sender_id,receiver_id) values(auth.uid(),target_id)
  on conflict(sender_id,receiver_id) do update set status='pending',updated_at=now()
  returning id into request_id;
  return request_id;
end; $$;

create or replace function public.respond_friend_request(p_request_id uuid,p_accept boolean)
returns boolean language plpgsql security definer set search_path = public, auth as $$
declare changed integer;
begin
  if auth.uid() is null then raise exception 'authentication required'; end if;
  update public.friend_requests set status=case when p_accept then 'accepted' else 'declined' end, updated_at=now()
  where id=p_request_id and receiver_id=auth.uid() and status='pending';
  get diagnostics changed = row_count;
  if changed=0 then raise exception 'Заявка не найдена или уже обработана'; end if;
  return true;
end; $$;

create or replace function public.list_friend_requests()
returns table(request_id uuid,user_id uuid,display_name text,username text,direction text,created_at timestamptz)
language sql stable security definer set search_path = public, auth as $$
  select fr.id, p.id, coalesce(p.display_name,p.username,'Пользователь'),p.username,
         case when fr.sender_id=auth.uid() then 'outgoing' else 'incoming' end,fr.created_at
  from public.friend_requests fr join public.profiles p on p.id=case when fr.sender_id=auth.uid() then fr.receiver_id else fr.sender_id end
  where (fr.sender_id=auth.uid() or fr.receiver_id=auth.uid()) and fr.status='pending'
  order by fr.created_at desc;
$$;

create or replace function public.list_friends()
returns table(user_id uuid,display_name text,username text,avatar_url text)
language sql stable security definer set search_path = public, auth as $$
  select p.id,coalesce(p.display_name,p.username,'Пользователь'),p.username,p.avatar_url
  from public.friend_requests fr join public.profiles p on p.id=case when fr.sender_id=auth.uid() then fr.receiver_id else fr.sender_id end
  where (fr.sender_id=auth.uid() or fr.receiver_id=auth.uid()) and fr.status='accepted'
  order by lower(coalesce(p.display_name,p.username,'Пользователь'));
$$;
revoke all on function public.send_friend_request(text) from public;
revoke all on function public.respond_friend_request(uuid,boolean) from public;
grant execute on function public.send_friend_request(text) to authenticated;
grant execute on function public.respond_friend_request(uuid,boolean) to authenticated;
grant execute on function public.list_friend_requests() to authenticated;
grant execute on function public.list_friends() to authenticated;
revoke all on function public.list_friend_requests() from public;
revoke all on function public.list_friends() from public;
