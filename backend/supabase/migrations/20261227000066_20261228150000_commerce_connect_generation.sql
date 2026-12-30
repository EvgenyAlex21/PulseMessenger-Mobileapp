-- Track Stripe Connect account generations so a deleted/deauthorized account can
-- be replaced without reusing an old Stripe idempotency key.
alter table public.commerce_connected_accounts
  add column if not exists generation integer not null default 1;

do $$ begin
  if not exists (
    select 1 from pg_constraint
     where conname = 'commerce_connected_accounts_generation_check'
       and conrelid = 'public.commerce_connected_accounts'::regclass
  ) then
    alter table public.commerce_connected_accounts
      add constraint commerce_connected_accounts_generation_check
      check (generation between 1 and 1000);
  end if;
end $$;
