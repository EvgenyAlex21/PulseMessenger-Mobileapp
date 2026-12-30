-- Pulse Messenger 4.30.0: account deletion must not be blocked by historical authorship.
-- User-owned rows that already use ON DELETE CASCADE are still removed normally.
-- Single-column NO ACTION/RESTRICT references to auth.users become nullable SET NULL references.
-- Shared chats, group activities and moderation/audit history can retain content without a live user.
-- Apply this migration before deploying the account-management Edge Function.

do $$
declare
  fk record;
  col_name text;
begin
  for fk in
    select
      con.conrelid::regclass as relation_name,
      con.conname as constraint_name,
      att.attname as column_name,
      con.conkey
    from pg_constraint con
    join pg_attribute att
      on att.attrelid = con.conrelid
     and att.attnum = con.conkey[1]
    where con.contype = 'f'
      and con.confrelid = 'auth.users'::regclass
      and con.confdeltype in ('a', 'r')
      and array_length(con.conkey, 1) = 1
  loop
    col_name := fk.column_name;

    execute format('alter table %s alter column %I drop not null', fk.relation_name, col_name);
    execute format('alter table %s drop constraint %I', fk.relation_name, fk.constraint_name);
    execute format(
      'alter table %s add constraint %I foreign key (%I) references auth.users(id) on delete set null',
      fk.relation_name,
      fk.constraint_name,
      col_name
    );
  end loop;
end;
$$;

comment on column public.chats.created_by is
  'Nullable after account deletion; original creator may no longer exist.';
comment on column public.messages.sender_id is
  'Nullable after account deletion; message content may remain in shared chats without a live profile.';

notify pgrst, 'reload schema';
