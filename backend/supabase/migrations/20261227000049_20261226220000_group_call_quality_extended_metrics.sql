-- Pulse Messenger 4.36.0: extend privacy-bounded LiveKit quality samples.
-- Apply after 20261226210000_group_call_quality_sampling.sql.
-- Only aggregate subscriber bitrate and video FPS are stored; no track IDs, IPs, SDP or media.

begin;

alter table public.group_call_quality_samples
  add column if not exists bitrate_kbps integer,
  add column if not exists video_fps numeric(6,2);

do $$
begin
  if not exists (
    select 1 from pg_constraint
     where conrelid = 'public.group_call_quality_samples'::regclass
       and conname = 'group_call_quality_bitrate_range_check'
  ) then
    alter table public.group_call_quality_samples
      add constraint group_call_quality_bitrate_range_check
      check (bitrate_kbps is null or bitrate_kbps between 0 and 100000);
  end if;
  if not exists (
    select 1 from pg_constraint
     where conrelid = 'public.group_call_quality_samples'::regclass
       and conname = 'group_call_quality_fps_range_check'
  ) then
    alter table public.group_call_quality_samples
      add constraint group_call_quality_fps_range_check
      check (video_fps is null or video_fps between 0 and 240);
  end if;
end $$;

comment on column public.group_call_quality_samples.bitrate_kbps is
  'Approximate aggregate inbound subscriber bitrate in kbit/s, sampled from byte counter deltas.';
comment on column public.group_call_quality_samples.video_fps is
  'Maximum inbound video FPS reported by subscriber RTC stats.';

commit;
