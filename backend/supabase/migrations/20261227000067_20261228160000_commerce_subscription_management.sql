-- Customer-controlled subscription cancellation/resume state.
alter table public.commerce_subscriptions
  add column if not exists cancel_at_period_end boolean not null default false;

create index if not exists commerce_subscriptions_payer_active_idx
  on public.commerce_subscriptions(payer_id,status,current_period_end desc);

-- Keep client table access read-only; state transitions are performed by the
-- authenticated Edge Function after ownership and Stripe state are verified.
revoke insert, update, delete on public.commerce_subscriptions from anon, authenticated;
grant select on public.commerce_subscriptions to authenticated;

do $$ begin
  if exists (
    select 1 from pg_constraint
     where conname = 'commerce_subscriptions_status_check'
       and conrelid = 'public.commerce_subscriptions'::regclass
  ) then
    alter table public.commerce_subscriptions drop constraint commerce_subscriptions_status_check;
  end if;
end $$;
update public.commerce_subscriptions set status = 'cancelled' where status = 'canceled';
alter table public.commerce_subscriptions
  add constraint commerce_subscriptions_status_check
  check (status in ('incomplete','incomplete_expired','active','past_due','cancelled','unpaid','trialing','paused'));
